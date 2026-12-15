package energy.ftw.app

import energy.ftw.kit.nearby.NearbyBox
import energy.ftw.kit.nearby.NearbyException
import energy.ftw.kit.nearby.NearbyRadio
import energy.ftw.kit.nearby.NearbySighting
import energy.ftw.kit.nearby.NearbyTrouble
import energy.ftw.kit.nearby.NearbyWire
import energy.ftw.kit.nearby.WifiShare
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * A pretend box for the emulator, which has no Bluetooth; the twin of the
 * iPhone's `PretendRadio`. The launch extra `nearby` says how the look
 * goes: `found` shows the box a moment in, `none` never does, `again` shows
 * it only once the owner looks again, and `offline` shows a box with no
 * network, which joins one typed (`wrong password` is refused).
 * `nearbyLink` is what the box hands over. A debug build alone has it.
 */
internal class PretendRadio(private val script: Script, private val link: String?) : NearbyRadio {
    enum class Script { FOUND, NONE, AGAIN, OFFLINE }

    private var looks = 0
    private var online = true
    private var wifi: String? = null
    private var settlesAt: Long? = null
    private var outcome: String? = null

    override val sharesWifi: Boolean get() = false

    override fun sightings(): Flow<NearbySighting> = flow {
        looks += 1
        val shows = when (script) {
            Script.FOUND, Script.OFFLINE -> true
            Script.NONE -> false
            Script.AGAIN -> looks > 1
        }
        if (script == Script.OFFLINE) {
            online = false
            wifi = null
        }
        emit(NearbySighting.Available)
        if (shows) {
            delay(1_200)
            emit(NearbySighting.Box(NearbyBox(id = "pretend", name = NAME)))
        }
        // The look goes on until it is ended, as a radio's does.
        delay(Long.MAX_VALUE)
    }

    override suspend fun ask(box: NearbyBox, request: ByteArray): ByteArray {
        delay(1_500)
        return NearbyWire.answer(request, link ?: throw NearbyException(NearbyTrouble.UNREACHABLE))
    }

    override suspend fun info(box: NearbyBox): NearbyWire.Info {
        settlesAt?.let {
            if (System.nanoTime() >= it) {
                settlesAt = null
                wifi = outcome ?: "joined"
                online = outcome == null
            }
        }
        return NearbyWire.Info(name = NAME, state = "new", online = online, wifi = wifi)
    }

    override suspend fun give(box: NearbyBox, network: ByteArray) {
        // The password is everything after the version, flags, length and name.
        val password = if (network.size > 3) String(network, 3 + network[2], network.size - 3 - network[2], Charsets.UTF_8) else ""
        // The join takes a moment, as a real one does.
        wifi = "joining"
        settlesAt = System.nanoTime() + 4_000_000_000
        outcome = if (password == "wrong password") "password" else null
    }

    override suspend fun shareWifi(box: NearbyBox): WifiShare = WifiShare.UNAVAILABLE

    /** The owner takes a moment to answer Android's question. */
    override suspend fun secure(box: NearbyBox): Boolean {
        delay(2_200)
        return true
    }

    companion object {
        private const val NAME = "FTW-7K2P"

        fun of(script: String?, link: String?): PretendRadio? =
            Script.entries.firstOrNull { it.name.equals(script, ignoreCase = true) }?.let { PretendRadio(it, link) }
    }
}
