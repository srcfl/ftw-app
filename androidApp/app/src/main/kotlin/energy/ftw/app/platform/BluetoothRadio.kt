package energy.ftw.app.platform

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.util.Log
import energy.ftw.app.BuildConfig
import energy.ftw.kit.nearby.NearbyBox
import energy.ftw.kit.nearby.NearbyException
import energy.ftw.kit.nearby.NearbyRadio
import energy.ftw.kit.nearby.NearbySighting
import energy.ftw.kit.nearby.NearbyTrouble
import energy.ftw.kit.nearby.NearbyWire
import energy.ftw.kit.nearby.WifiShare
import energy.ftw.shared.nearby.NearbyNetwork
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * What Bluetooth did, for a phone nobody reads the system log of: a debug
 * build says it in logcat under `ftw.nearby`. It never holds a pairing link
 * or a network's password. A release build says nothing.
 */
internal object NearbyTrace {
    fun say(words: () -> String) {
        if (BuildConfig.DEBUG) Log.i("ftw.nearby", words())
    }
}

/**
 * Bluetooth for `NearbyFinder`. The app looks for a new box itself: it
 * scans for the box's setup service, connects, reads what the box says of
 * itself, carries one ask to it, and gives it a network the owner types.
 * The network goes over an encrypted link only, so the phone bonds with
 * the box first (LE Secure Connections, Just Works), where Android asks the
 * owner once.
 *
 * Android's own, where the iPhone has iOS's card (AccessorySetupKit): no
 * system chooser stands between the owner and the box, and Android shares
 * no Wi-Fi of its own, so [shareWifi] always answers that it cannot.
 *
 * Every member is touched on the main thread alone: the scan, the link's
 * callbacks (through [main]) and the broadcasts all arrive there, and the
 * finder collects and asks from there.
 */
@SuppressLint("MissingPermission") // every use is behind [allowed]
internal class BluetoothRadio(private val context: Context) : NearbyRadio {
    private val main = Handler(Looper.getMainLooper())
    private val adapter: BluetoothAdapter? get() = context.getSystemService(BluetoothManager::class.java)?.adapter

    private var out: SendChannel<NearbySighting>? = null
    private var scanning = false
    private var device: BluetoothDevice? = null
    private var gatt: BluetoothGatt? = null
    private var characteristics: Map<UUID, BluetoothGattCharacteristic> = emptyMap()

    /** The box on show, once it said it is new. */
    private var shown: NearbyBox? = null

    /** Boxes seen this look that are not this phone's to pair: they have an owner. */
    private val notOurs = mutableSetOf<String>()
    private var connectTries = 0
    private var notifying = false

    private var reading: CompletableDeferred<NearbyWire.Info>? = null
    private var writing: CompletableDeferred<Unit>? = null
    private var describing: CompletableDeferred<Unit>? = null
    private var bonding: CompletableDeferred<Boolean>? = null
    private var asking: Asking? = null

    /** The radio's own short work, on the main thread: the bond asked for early. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var early: Job? = null

    private class Asking(val done: CompletableDeferred<ByteArray>) {
        val assembler = NearbyWire.Assembler()
    }

    /** The owner let FTW find and connect to devices near the phone. */
    private fun allowed(): Boolean = PERMISSIONS.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    override fun sightings(): Flow<NearbySighting> = callbackFlow {
        out = channel
        notOurs.clear()
        val states = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = heard(intent)
        }
        val wanted = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        }
        // Both are sent by Android's Bluetooth app, which is another app to
        // this one: a receiver kept to itself never hears them. Only the
        // system may send either, so nothing else reaches it.
        context.registerReceiver(states, wanted, Context.RECEIVER_EXPORTED)
        begin()
        awaitClose {
            context.unregisterReceiver(states)
            if (out === channel) {
                out = null
                quiet()
            }
        }
    }

    private fun say(sighting: NearbySighting) {
        out?.trySend(sighting)
    }

    // The look

    private fun begin() {
        val adapter = adapter
        when {
            adapter == null || !context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) ->
                say(NearbySighting.Unavailable(NearbyTrouble.UNSUPPORTED))
            !allowed() -> say(NearbySighting.Unavailable(NearbyTrouble.NOT_ALLOWED))
            !adapter.isEnabled -> say(NearbySighting.Unavailable(NearbyTrouble.OFF))
            else -> {
                say(NearbySighting.Available)
                scan()
            }
        }
    }

    private fun scan() {
        if (scanning || out == null || gatt != null) return
        val scanner = adapter?.bluetoothLeScanner ?: return
        NearbyTrace.say { "scan: looking for a new box" }
        scanning = true
        scanner.startScan(
            listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(SERVICE)).build()),
            ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),
            seen,
        )
    }

    private fun stopScan() {
        if (!scanning) return
        scanning = false
        runCatching { adapter?.bluetoothLeScanner?.stopScan(seen) }
    }

    private val seen = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val found = result.device
            if (out == null || gatt != null || found.address in notOurs) return
            NearbyTrace.say { "scan: a box at ${result.rssi} dBm" }
            stopScan()
            device = found
            connectTries = 0
            // Seen, and now reached: the look does not end as if it saw none.
            say(NearbySighting.Chosen)
            connect()
        }

        override fun onScanFailed(errorCode: Int) {
            NearbyTrace.say { "scan: failed $errorCode" }
            scanning = false
        }
    }

    // The link to the box

    private fun connect() {
        val device = device ?: return
        NearbyTrace.say { "box: connecting" }
        // The overload that takes a Handler is the one Android 13 has; it
        // puts every callback on the main thread.
        @Suppress("DEPRECATION")
        gatt = device.connectGatt(context, false, link, BluetoothDevice.TRANSPORT_LE, BluetoothDevice.PHY_LE_1M_MASK, main)
    }

    private val link = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(changed: BluetoothGatt, status: Int, newState: Int) {
            if (changed !== gatt) return changed.close()
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                NearbyTrace.say { "box: connected" }
                // A longer packet carries the box's reply in fewer pieces.
                if (!changed.requestMtu(MTU)) changed.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                NearbyTrace.say { "box: disconnected $status" }
                dropped()
            }
        }

        override fun onMtuChanged(changed: BluetoothGatt, mtu: Int, status: Int) {
            if (changed === gatt) changed.discoverServices()
        }

        override fun onServicesDiscovered(discovered: BluetoothGatt, status: Int) {
            if (discovered !== gatt) return
            val service = discovered.getService(SERVICE) ?: return dropped()
            characteristics = service.characteristics.associateBy { it.uuid }
            notifying = false
            val info = characteristics[INFO] ?: return dropped()
            if (!discovered.readCharacteristic(info)) dropped()
        }

        override fun onCharacteristicRead(read: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            if (read === gatt && characteristic.uuid == INFO) said(value.takeIf { status == BluetoothGatt.GATT_SUCCESS })
        }

        override fun onCharacteristicChanged(changed: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            if (changed === gatt && characteristic.uuid == PAIR) piece(value)
        }

        override fun onCharacteristicWrite(wrote: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            if (wrote !== gatt) return
            NearbyTrace.say { "box: write ${if (status == BluetoothGatt.GATT_SUCCESS) "taken" else "refused $status"}" }
            val waiting = writing ?: return
            writing = null
            if (status == BluetoothGatt.GATT_SUCCESS) waiting.complete(Unit) else waiting.completeExceptionally(unreachable())
        }

        override fun onDescriptorWrite(wrote: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (wrote !== gatt) return
            val waiting = describing ?: return
            describing = null
            if (status == BluetoothGatt.GATT_SUCCESS) waiting.complete(Unit) else waiting.completeExceptionally(unreachable())
        }
    }

    /**
     * What the box says of itself: the answer to a read under way, or, the
     * first time, a new box comes on show. A box with an owner is not this
     * phone's to pair: the look goes on for another.
     */
    private fun said(value: ByteArray?) {
        val info = value?.let { runCatching { NearbyWire.info(it) }.getOrNull() }
        NearbyTrace.say { "box: says ${info?.let { "${it.name} state ${it.state} online ${it.isOnline} wifi ${it.wifi ?: "-"}" } ?: "nothing readable"}" }
        reading?.let { waiting ->
            reading = null
            if (info != null) waiting.complete(info) else waiting.completeExceptionally(unreachable())
            return
        }
        val device = device
        if (shown != null || info == null || device == null) return
        if (!info.isNew) {
            notOurs += device.address
            close()
            scan()
            return
        }
        // A new box holds no bond with anyone: one this phone kept from the
        // box's earlier life would stop the encrypted link, so it goes.
        if (device.bondState == BluetoothDevice.BOND_BONDED) forget(device)
        val box = NearbyBox(id = device.address, name = info.name)
        shown = box
        say(NearbySighting.Box(box))
        // A box with no network gets one over an encrypted link. Android
        // asks the owner whether to pair now, as the box is found, so the
        // question is answered before a network is typed and not in the
        // middle of joining it.
        if (!info.isOnline) bondEarly(device)
    }

    /** Starts the bond without waiting for it; [bond] waits when the network is given. */
    private fun bondEarly(device: BluetoothDevice) {
        early?.cancel()
        early = scope.launch {
            // A bond just let go of is gone a moment later.
            for (look in 1..10) {
                if (device.bondState == BluetoothDevice.BOND_NONE) break
                delay(200)
            }
            if (gatt == null || device.address != this@BluetoothRadio.device?.address) return@launch
            if (device.bondState == BluetoothDevice.BOND_NONE) {
                NearbyTrace.say { "box: bonding as it is found" }
                bondOverLe(device)
            }
        }
    }

    /** One piece of the box's reply. */
    private fun piece(value: ByteArray) {
        val asking = asking ?: return
        try {
            asking.assembler.add(value)?.let { asking.done.complete(it) }
        } catch (_: NearbyWire.Fault) {
            asking.done.completeExceptionally(NearbyException(NearbyTrouble.FAILED))
        }
    }

    /**
     * The link is gone. A box that was on show is reached again, and the
     * screen says so rather than that it looks for one.
     */
    private fun dropped() {
        val was = shown
        close()
        if (was != null) {
            say(NearbySighting.Gone(was.id))
            if (out != null) say(NearbySighting.Chosen)
        }
        if (out == null) return
        // Android's first try at a link often fails by itself.
        if (was == null && connectTries < CONNECT_TRIES) {
            connectTries += 1
            connect()
        } else {
            scan()
        }
    }

    private fun close() {
        gatt?.let {
            runCatching { it.disconnect() }
            runCatching { it.close() }
        }
        gatt = null
        characteristics = emptyMap()
        notifying = false
        shown = null
        val gone = unreachable()
        reading?.completeExceptionally(gone)
        reading = null
        writing?.completeExceptionally(gone)
        writing = null
        describing?.completeExceptionally(gone)
        describing = null
        bonding?.complete(false)
        bonding = null
        asking?.done?.completeExceptionally(gone)
        asking = null
    }

    private fun quiet() {
        early?.cancel()
        early = null
        stopScan()
        close()
        device = null
    }

    private fun heard(intent: Intent) {
        when (intent.action) {
            BluetoothAdapter.ACTION_STATE_CHANGED -> when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                BluetoothAdapter.STATE_ON -> if (out != null) begin()
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                    val was = shown
                    scanning = false
                    close()
                    if (was != null) say(NearbySighting.Gone(was.id))
                    say(NearbySighting.Unavailable(NearbyTrouble.OFF))
                }
            }
            BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                val about = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                if (about?.address != device?.address) return
                val now = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)
                NearbyTrace.say { "box: bond state $now" }
                when (now) {
                    BluetoothDevice.BOND_BONDED -> bonding?.complete(true)
                    BluetoothDevice.BOND_NONE -> bonding?.complete(false)
                }
            }
        }
    }

    /** The link to [box], when it is up and its service is read. */
    private fun linked(box: NearbyBox): BluetoothGatt {
        val gatt = gatt
        if (gatt == null || device?.address != box.id || characteristics.isEmpty()) throw unreachable()
        return gatt
    }

    private fun unreachable() = NearbyException(NearbyTrouble.UNREACHABLE)

    // Asks

    override suspend fun info(box: NearbyBox): NearbyWire.Info {
        val gatt = linked(box)
        val info = characteristics[INFO] ?: throw unreachable()
        val waiting = reading ?: CompletableDeferred<NearbyWire.Info>().also {
            reading = it
            if (!gatt.readCharacteristic(info)) {
                reading = null
                throw unreachable()
            }
        }
        return withTimeoutOrNull(READ_PATIENCE_MS) { waiting.await() } ?: run {
            if (reading === waiting) reading = null
            throw unreachable()
        }
    }

    override suspend fun ask(box: NearbyBox, request: ByteArray): ByteArray {
        val gatt = linked(box)
        val pair = characteristics[PAIR] ?: throw unreachable()
        if (asking != null) throw unreachable()
        val ask = Asking(CompletableDeferred())
        asking = ask
        try {
            return withTimeoutOrNull(PATIENCE_MS) {
                if (!notifying) {
                    // The reply comes back as notifications: ask for them first.
                    val described = CompletableDeferred<Unit>()
                    describing = described
                    val switch = pair.getDescriptor(NOTIFY) ?: throw unreachable()
                    if (!gatt.setCharacteristicNotification(pair, true) ||
                        gatt.writeDescriptor(switch, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) != BluetoothStatusCodes.SUCCESS
                    ) {
                        throw unreachable()
                    }
                    described.await()
                    notifying = true
                }
                write(gatt, pair, request)
                ask.done.await()
            } ?: throw unreachable()
        } finally {
            if (asking === ask) asking = null
        }
    }

    override suspend fun give(box: NearbyBox, network: ByteArray) {
        val gatt = linked(box)
        val wifi = characteristics[WIFI] ?: throw unreachable()
        bond(gatt.device)
        NearbyTrace.say { "box: giving it a network" }
        withTimeoutOrNull(READ_PATIENCE_MS) { write(linked(box), wifi, network) } ?: throw unreachable()
    }

    private suspend fun write(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
        val wrote = CompletableDeferred<Unit>()
        writing = wrote
        if (gatt.writeCharacteristic(characteristic, value, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) != BluetoothStatusCodes.SUCCESS) {
            writing = null
            throw unreachable()
        }
        wrote.await()
    }

    /**
     * The network goes over an encrypted link only: the phone bonds with
     * the box first. Android asks the owner whether to pair, once.
     */
    private suspend fun bond(device: BluetoothDevice) {
        if (device.bondState == BluetoothDevice.BOND_BONDED) return
        val done = CompletableDeferred<Boolean>()
        bonding = done
        // Asked for as the box was found, it may be under way or waiting
        // for the owner's answer already.
        if (device.bondState != BluetoothDevice.BOND_BONDING) {
            NearbyTrace.say { "box: bonding" }
            if (!bondOverLe(device)) {
                bonding = null
                throw unreachable()
            }
            // The state turns to bonding a moment after the ask.
            delay(BOND_SETTLE_MS)
        }
        // The broadcast says when the bond is made; the state is read too,
        // so a broadcast that never comes does not leave the owner waiting.
        val bonded = withTimeoutOrNull(BOND_PATIENCE_MS) {
            var refused = false
            while (!done.isCompleted) {
                when (device.bondState) {
                    BluetoothDevice.BOND_BONDED -> done.complete(true)
                    // Asked and answered no: the state went back to none.
                    BluetoothDevice.BOND_NONE -> if (refused) done.complete(false) else refused = true
                    else -> refused = false
                }
                if (!done.isCompleted) delay(BOND_LOOK_MS)
            }
            done.await()
        } ?: false
        if (bonding === done) bonding = null
        NearbyTrace.say { "box: ${if (bonded) "bonded" else "not bonded"}" }
        if (!bonded) throw unreachable()
        // The link turns encrypted a moment after the bond is made.
        delay(BOND_SETTLE_MS)
    }

    /**
     * Starts the bond on the link the phone already has to the box. A box
     * has classic Bluetooth too, and left to choose, Android may try to
     * pair over that, where the box's setup does not answer. The public
     * call takes no transport, so the one that does is tried first.
     */
    private fun bondOverLe(device: BluetoothDevice): Boolean {
        val overLe = runCatching {
            device.javaClass.getMethod("createBond", Int::class.javaPrimitiveType).invoke(device, BluetoothDevice.TRANSPORT_LE) as? Boolean
        }.getOrNull()
        NearbyTrace.say { "box: bond over LE ${if (overLe == null) "cannot be asked for, the plain bond is" else if (overLe) "started" else "refused"}" }
        return overLe ?: device.createBond()
    }

    /**
     * Lets go of a bond this phone kept from the box's earlier life.
     * Android gives an app no public way to do it; without this the owner
     * would have to forget the box in the phone's Bluetooth settings.
     */
    private fun forget(device: BluetoothDevice) {
        val gone = runCatching { device.javaClass.getMethod("removeBond").invoke(device) as? Boolean }.getOrNull()
        NearbyTrace.say { "box: an old bond ${if (gone == true) "let go" else "could not be let go"}" }
    }

    /** Android shares no Wi-Fi of its own with another device. */
    override suspend fun shareWifi(box: NearbyBox): WifiShare = WifiShare.UNAVAILABLE

    companion object {
        /** What the owner allows for a look: to find devices near the phone and connect to them. */
        val PERMISSIONS: Array<String> = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)

        private val SERVICE: UUID = UUID.fromString(NearbyWire.SERVICE)
        private val INFO: UUID = UUID.fromString(NearbyWire.INFO)
        private val PAIR: UUID = UUID.fromString(NearbyWire.PAIR)
        private val WIFI: UUID = UUID.fromString(NearbyNetwork.CHARACTERISTIC)

        /** The descriptor that switches a characteristic's notifications on. */
        private val NOTIFY: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        /** One ask, from the write to the last piece of the reply. */
        private const val PATIENCE_MS = 15_000L

        /** One read of what the box says, or one network given. */
        private const val READ_PATIENCE_MS = 6_000L

        /** The owner answers Android's question whether to pair. */
        private const val BOND_PATIENCE_MS = 40_000L
        private const val BOND_SETTLE_MS = 400L
        private const val BOND_LOOK_MS = 300L
        private const val CONNECT_TRIES = 3
        private const val MTU = 247

        /** Whether this phone has Bluetooth to look with at all. */
        fun canLook(context: Context): Boolean =
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) &&
                context.getSystemService(BluetoothManager::class.java)?.adapter != null
    }
}
