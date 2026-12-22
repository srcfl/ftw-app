package energy.ftw.kit.nearby

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import energy.ftw.kit.identity.HelpfulError
import energy.ftw.kit.state.NodeWords
import energy.ftw.kit.support.Scheduler
import energy.ftw.shared.nearby.NearbyNetwork
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** A box seen over Bluetooth, by what it says of itself. */
public data class NearbyBox(
    /** The radio's own name for it; nothing else reads it. */
    val id: String,
    /** The box's own name, as on its label. */
    val name: String,
)

/** What the radio reports while it looks. */
public sealed interface NearbySighting {
    public data class Box(val box: NearbyBox) : NearbySighting

    /** A box that was seen is out of reach. */
    public data class Gone(val id: String) : NearbySighting

    /** Bluetooth can look. */
    public data object Available : NearbySighting

    /** Bluetooth cannot look, and why. */
    public data class Unavailable(val why: NearbyTrouble) : NearbySighting

    /** The system's own chooser closed with no box chosen. */
    public data object Dismissed : NearbySighting

    /** The system's own chooser is up and looks for as long as it is. */
    public data object Picking : NearbySighting

    /** The owner chose a box and the phone is reaching it. */
    public data object Chosen : NearbySighting

    /** A box the owner chose could not be set up. */
    public data object Failed : NearbySighting
}

/** What the system answers when asked to share the phone's Wi-Fi with the box. */
public enum class WifiShare {
    SHARED,

    /** The owner said no. */
    DECLINED,

    /** This phone cannot share its Wi-Fi: Android never can, an iPhone outside the EU cannot. */
    UNAVAILABLE,
}

/** Why the last network did not get the box online. */
public enum class NetworkTrouble(private val english: String) : HelpfulError {
    PASSWORD("The network said no to that password. Check it and try again."),
    NOT_FOUND("The box can't see that network. Move it closer to the router, or choose another network."),
    ADDRESS("The box joined the network but got no address. Check the router and try again."),
    FAILED("The box could not join that network. Try again."),
    SLOW("The box is not online yet. Check the network and try again."),
    NOT_RECEIVED("The box did not get the network. Share it again, or choose a network and type its password."),
    NO_CABLE("The box is not online through the cable yet. Check that the cable goes to the router, then try again."),
    DECLINED("Wi-Fi was not shared. Share it, or choose a network and type its password."),
    UNAVAILABLE("This phone can't share its Wi-Fi here. Choose a network and type its password."),
    ;

    override val help: String get() = NodeWords.text(english)

    public companion object {
        /** The box's own word for how a join went, when it is a reason why not. */
        public fun fromBox(word: String?): NetworkTrouble? = when (word) {
            "password" -> PASSWORD
            "notfound" -> NOT_FOUND
            "address" -> ADDRESS
            "failed" -> FAILED
            else -> null
        }
    }
}

/** The sentence for a network that cannot go to the box as typed. */
public val NearbyNetwork.Trouble.help: String
    get() = when (this) {
        NearbyNetwork.Trouble.NAME -> NodeWords.text("Type the network's name.")
        NearbyNetwork.Trouble.PASSWORD -> NodeWords.text("A Wi-Fi password is 8 to 63 characters.")
    }

/** Why Bluetooth cannot look, or why an ask got no link. */
public enum class NearbyTrouble(private val english: String) : HelpfulError {
    /** Bluetooth is switched off on the phone. */
    OFF("Turn on Bluetooth to find a new box near you."),

    /** The owner has not let FTW use Bluetooth. */
    NOT_ALLOWED("Allow FTW to find nearby devices in the phone's Settings to find a new box near you."),

    /** No Bluetooth here at all, as in an emulator. */
    UNSUPPORTED("This device has no Bluetooth to find a box with."),

    /** The box did not answer in time, or the link to it dropped. */
    UNREACHABLE("The box did not answer. Stay close to it and try again."),

    /** The box has an owner already. */
    OWNED("This box already has an owner."),

    /** The box could not make a link, or its answer made no sense. */
    FAILED("The box could not pair right now. Try again."),

    /** The box cannot reach FTW Cloud, which the phone pairs through. */
    OFFLINE("The box can't reach FTW Cloud. Check that it is online, then try again."),
    ;

    override val help: String get() = NodeWords.text(english)
}

/** Swift throws the [NearbyTrouble] itself; an exception carries it here. */
public class NearbyException(public val trouble: NearbyTrouble) : Exception(trouble.name.lowercase()), HelpfulError {
    override val help: String get() = trouble.help
}

/** Bluetooth, kept behind an interface so the model and its tests need none. */
public interface NearbyRadio {
    /** New boxes as they come into range, for as long as the flow is collected. */
    public fun sightings(): Flow<NearbySighting>

    /** Carries one ask to the box and brings its whole reply back. */
    public suspend fun ask(box: NearbyBox, request: ByteArray): ByteArray

    /** What the box says of itself now. */
    public suspend fun info(box: NearbyBox): NearbyWire.Info

    /** Writes a network for the box to join (`NearbyNetwork.bytes`). */
    public suspend fun give(box: NearbyBox, network: ByteArray)

    /** Asks the system to share this phone's Wi-Fi with the box. */
    public suspend fun shareWifi(box: NearbyBox): WifiShare

    /**
     * Android's own: whether the system can share the phone's Wi-Fi at
     * all. Android never can, so its screen never offers to and goes to
     * the typed network at once; the iPhone learns it from the first ask.
     * Every radio says which it is: a default once let the real one go
     * unsaid, and the pairing step was skipped on a phone.
     */
    public val sharesWifi: Boolean

    /**
     * Android's own: makes the link to the box fit to carry a network. A
     * network goes over an encrypted link, so an Android phone bonds with
     * the box first, and Android asks the owner whether to. True once the
     * link is fit; false when the owner said no or did not answer. The
     * iPhone's link is made fit by iOS's card before the app sees the box.
     */
    public suspend fun secure(box: NearbyBox): Boolean = true
}

/**
 * Looks for a new box beside the phone and asks it for its pairing link.
 * It shows one box at a time: the first one found, until that one is gone.
 *
 * A look that sees no box for a while says so, and the owner may look
 * again. The radio keeps listening meanwhile, so a box that turns up late
 * still comes on show by itself.
 *
 * The iPhone's twin is `FTWKit/Nearby/NearbyFinder.swift`. Confined to the
 * models' thread: [scope] runs there, and the radio's flow is collected
 * there. Time comes from [scheduler]; a test ends [patience] and
 * [joinLook] by hand.
 */
public class NearbyFinder(
    private val radio: NearbyRadio?,
    private val scope: CoroutineScope,
    private val scheduler: Scheduler,
    patience: (suspend () -> Unit)? = null,
    joinLook: (suspend () -> Unit)? = null,
    /** How long the box may take to come online on a network it was given. */
    private val joinWaitMs: Double = JOIN_WAIT_MS,
) {
    /** This phone has a radio to look with. */
    public val canLook: Boolean get() = radio != null

    public sealed interface Phase {
        /** Not looking: no radio, or not asked to. */
        public data object Off : Phase

        public data object Looking : Phase

        /** Looked for a while and saw no box. */
        public data object Nothing : Phase

        public data class Found(val box: NearbyBox) : Phase

        /** The box has no way to the internet: it needs a network first. */
        public data class Network(val box: NearbyBox) : Phase

        /** The box is joining the network it was given. */
        public data class Joining(val box: NearbyBox) : Phase

        /** Asking the box for its link. */
        public data class Connecting(val box: NearbyBox) : Phase
    }

    public var phase: Phase by mutableStateOf(Phase.Off)
        private set

    /**
     * The owner chose a box and the phone is reaching it: the screen says
     * so, not that it still looks for one.
     */
    public var reaching: Boolean by mutableStateOf(false)
        private set

    /**
     * The system is asking the owner whether to share this phone's Wi-Fi:
     * the box is not joining anything yet.
     */
    public var asking: Boolean by mutableStateOf(false)
        private set

    /**
     * The look ended because a box the owner chose could not be reached.
     * The screen says so; a look with no box at all says nothing.
     */
    public var lost: Boolean by mutableStateOf(false)
        private set

    /** Why Bluetooth cannot look, when it cannot. */
    public var trouble: NearbyTrouble? by mutableStateOf(null)
        private set

    /** Why the last network did not get the box online. */
    public var networkTrouble: NetworkTrouble? by mutableStateOf(null)
        private set

    /** The system can share this phone's Wi-Fi with the box; false once it said it cannot. */
    public var canShare: Boolean by mutableStateOf(radio?.sharesWifi ?: true)
        private set

    /** The box waits for a network cable rather than Wi-Fi. */
    public var byCable: Boolean by mutableStateOf(false)
        private set

    /** Returns when a look has gone on long enough. A test ends it by hand. */
    private val patience: suspend () -> Unit = patience ?: { scheduler.sleep(PATIENCE_MS) }

    /** Returns when the box is due to be read again while it joins. */
    private val joinLook: suspend () -> Unit = joinLook ?: { scheduler.sleep(JOIN_LOOK_MS) }
    private var search: Job? = null
    private var waiting: Job? = null

    /**
     * The ask on its way to the box. One the owner stopped waiting for
     * still ends before the next is sent: the box takes one at a time.
     */
    private var asked: Job? = null

    /** Which ask the phase belongs to: one that ends late leaves the next one's phase alone. */
    private var asks = 0

    /**
     * The owner stopped waiting while the box was joining a network: the
     * box goes on with it, and takes no other until that ends.
     */
    private var leftJoining = false

    /**
     * The box is online, on a network that leads nowhere, and gets another:
     * being online says nothing until it has said it is joining.
     */
    private var switching = false

    /** The box on show, found or being asked. */
    public val box: NearbyBox?
        get() = when (val now = phase) {
            is Phase.Found -> now.box
            is Phase.Network -> now.box
            is Phase.Joining -> now.box
            is Phase.Connecting -> now.box
            Phase.Off, Phase.Looking, Phase.Nothing -> null
        }

    public fun look() {
        val radio = radio ?: return
        if (search != null) return
        trouble = null
        search = scope.launch { radio.sightings().collect { take(it) } }
        lookOn()
    }

    /**
     * Starts over, as the owner asked: what the radio heard is forgotten,
     * so a box it passed by is heard afresh.
     */
    public fun lookAgain() {
        if (radio == null) return
        stop()
        look()
    }

    public fun stop() {
        search?.cancel()
        search = null
        waiting?.cancel()
        waiting = null
        phase = Phase.Off
        reaching = false
        asking = false
        lost = false
        trouble = null
        networkTrouble = null
        leftJoining = false
        switching = false
    }

    /** Looking, for as long as patience lasts. */
    private fun lookOn() {
        phase = Phase.Looking
        waiting?.cancel()
        waiting = scope.launch {
            patience()
            // Bluetooth that cannot look has its own sentence.
            if (phase != Phase.Looking || trouble != null) return@launch
            phase = Phase.Nothing
        }
    }

    private fun take(sighting: NearbySighting) {
        // Bluetooth coming on is no news of the box: it is still reached.
        if (sighting != NearbySighting.Chosen && sighting != NearbySighting.Available) reaching = false
        when (sighting) {
            NearbySighting.Failed -> {
                if (phase != Phase.Looking && phase != Phase.Nothing) return
                waiting?.cancel()
                waiting = null
                lost = true
                phase = Phase.Nothing
            }
            NearbySighting.Chosen -> {
                // Reaching a box just set up takes a moment or two; twice a
                // look's patience, then the screen offers to look again.
                if (phase != Phase.Looking && phase != Phase.Nothing) return
                reaching = true
                phase = Phase.Looking
                waiting?.cancel()
                waiting = scope.launch {
                    patience()
                    patience()
                    if (phase != Phase.Looking || trouble != null) return@launch
                    reaching = false
                    lost = true
                    phase = Phase.Nothing
                }
            }
            is NearbySighting.Box -> {
                trouble = null
                lost = false
                // The first box stays on show; a second one waits its turn.
                if (phase != Phase.Looking && phase != Phase.Nothing) return
                waiting?.cancel()
                waiting = null
                phase = Phase.Found(sighting.box)
            }
            is NearbySighting.Gone -> when (val now = phase) {
                is Phase.Found -> if (now.box.id == sighting.id) lookOn()
                is Phase.Network -> if (now.box.id == sighting.id) lookOn()
                else -> Unit
            }
            NearbySighting.Dismissed -> {
                if (phase != Phase.Looking && phase != Phase.Nothing) return
                waiting?.cancel()
                waiting = null
                phase = Phase.Nothing
            }
            NearbySighting.Picking -> {
                if (phase != Phase.Looking && phase != Phase.Nothing) return
                waiting?.cancel()
                waiting = null
                phase = Phase.Looking
            }
            NearbySighting.Available -> {
                trouble = null
                if (reaching) return
                if (phase == Phase.Looking || phase == Phase.Nothing) lookOn()
            }
            is NearbySighting.Unavailable -> {
                trouble = sighting.why
                if (phase is Phase.Connecting) return
                waiting?.cancel()
                waiting = null
                phase = Phase.Looking
            }
        }
    }

    /**
     * The found box's pairing link. The box stays on show afterwards, so a
     * cancelled passkey can ask again.
     */
    public suspend fun link(): String {
        val radio = radio
        val box = (phase as? Phase.Found)?.box
        if (radio == null || box == null) throw NearbyException(NearbyTrouble.UNREACHABLE)
        phase = Phase.Connecting(box)
        asks += 1
        val mine = asks
        try {
            // An ask the owner stopped waiting for ends first.
            asked?.join()
            if (mine != asks || phase != Phase.Connecting(box)) throw NearbyException(NearbyTrouble.UNREACHABLE)
            val ask = NearbyWire.Ask()
            // The ask runs to its end in the finder's own scope, whoever
            // stops waiting for it.
            val sent = scope.async { runCatching { radio.ask(box, ask.request) } }
            asked = sent
            val reply = try {
                sent.await().getOrThrow()
            } catch (e: CancellationException) {
                throw e
            } catch (e: NearbyException) {
                throw e
            } catch (_: Exception) {
                throw NearbyException(NearbyTrouble.UNREACHABLE)
            }
            try {
                return ask.open(reply)
            } catch (refused: NearbyWire.Fault.Refused) {
                throw NearbyException(
                    when (refused.reason) {
                        "owned" -> NearbyTrouble.OWNED
                        "offline" -> NearbyTrouble.OFFLINE
                        else -> NearbyTrouble.FAILED
                    },
                )
            } catch (_: NearbyWire.Fault) {
                throw NearbyException(NearbyTrouble.FAILED)
            }
        } finally {
            if (mine == asks && phase == Phase.Connecting(box)) phase = Phase.Found(box)
        }
    }

    /**
     * The owner stopped waiting for the box's link: the box is on show
     * again. The ask on its way ends by itself.
     */
    public fun letGo() {
        val box = (phase as? Phase.Connecting)?.box ?: return
        asks += 1
        phase = Phase.Found(box)
    }

    /**
     * The box is online on a network that does not reach FTW Cloud: it
     * gets another, as a box with none does.
     */
    public fun needNetwork() {
        val box = (phase as? Phase.Found)?.box ?: return
        networkTrouble = null
        switching = true
        phase = Phase.Network(box)
    }

    /**
     * Reads the box on show. One with a way out is ready to pair; one
     * without needs a network first, and the phase says so.
     */
    public suspend fun ready(): Boolean {
        val radio = radio
        val box = boxIn(phase)
        if (radio == null || box == null) throw NearbyException(NearbyTrouble.UNREACHABLE)
        val info = try {
            radio.info(box)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            throw NearbyException(NearbyTrouble.UNREACHABLE)
        }
        if (!info.isNew) throw NearbyException(NearbyTrouble.OWNED)
        phase = if (info.isOnline) Phase.Found(box) else Phase.Network(box)
        return info.isOnline
    }

    /**
     * Android's own: makes the link to a box that needs a network fit to
     * carry one, before the owner is asked to type it ([NearbyRadio.secure]).
     * False when the owner turned the pairing down; the network's own
     * write asks again.
     */
    public suspend fun secure(): Boolean {
        val radio = radio ?: return true
        val box = (phase as? Phase.Network)?.box ?: return true
        return try {
            radio.secure(box)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    /** Shares this phone's Wi-Fi with the box; true once the box is online. */
    public suspend fun share(): Boolean {
        val radio = radio ?: return false
        val box = (phase as? Phase.Network)?.box ?: return false
        networkTrouble = null
        // The screen says the box is joining from the tap on: the system
        // takes a moment after the owner's yes to say the network is
        // shared, and the Share button must not come back for that moment.
        phase = Phase.Joining(box)
        // The join the owner stopped waiting for got the box online: there
        // is nothing to ask the system for.
        val online = settled(box)
        if (phase != Phase.Joining(box)) return false
        if (online) {
            phase = Phase.Found(box)
            return true
        }
        asking = true
        val answer = try {
            radio.shareWifi(box)
        } finally {
            asking = false
        }
        // The owner may have gone back while the system asked.
        if (phase != Phase.Joining(box)) return false
        return when (answer) {
            WifiShare.SHARED -> joined(box, given = false)
            WifiShare.DECLINED -> {
                networkTrouble = NetworkTrouble.DECLINED
                phase = Phase.Network(box)
                false
            }
            WifiShare.UNAVAILABLE -> {
                canShare = false
                networkTrouble = NetworkTrouble.UNAVAILABLE
                phase = Phase.Network(box)
                false
            }
        }
    }

    /**
     * Gives the box a network its owner typed; true once the box is online.
     * The password goes to the box and nowhere else. [hidden] is a network
     * that does not say its name: the box asks for it.
     */
    public suspend fun give(name: String, password: String, hidden: Boolean = false): Boolean {
        val radio = radio ?: return false
        val box = (phase as? Phase.Network)?.box ?: return false
        networkTrouble = null
        val network = NearbyNetwork.bytes(name = name, password = password, hidden = hidden)
        phase = Phase.Joining(box)
        settled(box)
        if (phase != Phase.Joining(box)) return false
        try {
            radio.give(box, network)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (phase is Phase.Joining) phase = Phase.Network(box)
            throw NearbyException(NearbyTrouble.UNREACHABLE)
        }
        // The owner may have stopped waiting while the box took it.
        if (phase != Phase.Joining(box)) return false
        return joined(box, given = true)
    }

    /**
     * Waits for the box to come online through a cable the owner plugs in;
     * true once it is.
     */
    public suspend fun cable(): Boolean {
        val box = (phase as? Phase.Network)?.box ?: return false
        networkTrouble = null
        byCable = true
        try {
            return joined(box, given = false, cable = true)
        } finally {
            byCable = false
        }
    }

    /**
     * Stops waiting for the box: the owner chooses another way. A box that
     * is joining a network goes on with it.
     */
    public fun stopWaiting() {
        val box = (phase as? Phase.Joining)?.box ?: return
        leftJoining = !byCable
        phase = Phase.Network(box)
    }

    /**
     * A box still joining the network it was given before takes no other
     * until that ends, so the next waits for it. Only after the owner
     * stopped waiting for a join; otherwise nothing is read. True when that
     * join brought the box online after all.
     */
    private suspend fun settled(box: NearbyBox): Boolean {
        val radio = radio ?: return false
        if (!leftJoining) return false
        leftJoining = false
        repeat(SETTLE_LOOKS) {
            val info = try {
                radio.info(box)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return false
            }
            if (info.wifi != "joining") return info.isOnline
            joinLook()
            if (phase != Phase.Joining(box)) return false
        }
        return false
    }

    /**
     * Reads the box while it joins, until it is online, says why not, or
     * the time is up. A network the system shares reaches the box a moment
     * later, so an old word from an earlier try counts only once the box
     * has said it is joining again. A cable has no words, only online or
     * not.
     */
    private suspend fun joined(box: NearbyBox, given: Boolean, cable: Boolean = false): Boolean {
        val radio = radio ?: return false
        phase = Phase.Joining(box)
        var joining = given
        // A box that was online already is on its old network until it
        // says it is joining the one the system shares.
        val old = switching && !given && !cable
        // Each read may take its full patience on a weak link, so the looks
        // alone do not bound the wait: the clock does too.
        val end = scheduler.monoMs + if (cable) CABLE_WAIT_MS else joinWaitMs
        for (look in 1..(if (cable) CABLE_LOOKS else JOIN_LOOKS)) {
            joinLook()
            if (phase != Phase.Joining(box)) return false
            // The time may be up, as after a while in the background: the
            // box is read once more before anything is said of it.
            val late = scheduler.monoMs >= end
            val info = try {
                radio.info(box)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (info != null) {
                if (!cable && info.wifi == "joining") {
                    joining = true
                } else if (info.isOnline && (!old || joining || look >= FIRST_WORD_LOOKS)) {
                    switching = false
                    phase = Phase.Found(box)
                    return true
                } else if (!cable) {
                    if (joining) {
                        NetworkTrouble.fromBox(info.wifi)?.let { why ->
                            networkTrouble = why
                            phase = Phase.Network(box)
                            return false
                        }
                    }
                    if (!joining && look >= FIRST_WORD_LOOKS) {
                        networkTrouble = NetworkTrouble.NOT_RECEIVED
                        phase = Phase.Network(box)
                        return false
                    }
                }
            }
            if (late) break
        }
        if (phase != Phase.Joining(box)) return false
        networkTrouble = if (cable) NetworkTrouble.NO_CABLE else NetworkTrouble.SLOW
        phase = Phase.Network(box)
        return false
    }

    private fun boxIn(phase: Phase): NearbyBox? = when (phase) {
        is Phase.Found -> phase.box
        is Phase.Network -> phase.box
        else -> null
    }

    public companion object {
        /** How long a look goes on before the screen says no box was found. */
        public const val PATIENCE_MS: Double = 8_000.0

        /**
         * How often, and how many times, the box is read while it joins a
         * network: a minute in all, longer than NetworkManager tries.
         */
        public const val JOIN_LOOK_MS: Double = 700.0
        internal const val JOIN_LOOKS: Int = 110

        /**
         * A shared network reaches the box within seconds; a box that has
         * not started to join after this many looks (about 20 s) never got
         * it.
         */
        internal const val FIRST_WORD_LOOKS: Int = 28

        /** However slowly the box answers, waiting for Wi-Fi ends after this. */
        public const val JOIN_WAIT_MS: Double = 75_000.0

        /**
         * How many times a box still joining the last network is read
         * before it is given the next: longer than the box tries (90 s).
         */
        internal const val SETTLE_LOOKS: Int = 140

        /** A cable may take the owner a while to find: three minutes. */
        internal const val CABLE_LOOKS: Int = 260
        internal const val CABLE_WAIT_MS: Double = 180_000.0
    }
}

/** Waits [ms] on the scheduler's clock, so a test moves it by hand. */
internal suspend fun Scheduler.sleep(ms: Double): Unit = suspendCancellableCoroutine { waiter ->
    val timer = after(ms) { if (waiter.isActive) waiter.resume(Unit) }
    waiter.invokeOnCancellation { timer.cancel() }
}
