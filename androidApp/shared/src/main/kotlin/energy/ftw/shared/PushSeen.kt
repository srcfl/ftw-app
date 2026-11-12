package energy.ftw.shared

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.math.BigDecimal
import java.math.BigInteger

/**
 * Events this phone has shown, so a push that arrives twice is shown once.
 *
 * The box numbers what it sends: `seq` rises by one per message within a
 * boot. Events and notices share the count, and a notice can arrive after
 * a later event, so per home and boot this keeps the numbers it showed,
 * the newest [RECENT] of them, and a floor below which everything counts
 * as shown: the numbers that fell out, and for a file from before this
 * list, the highest shown. A new boot starts its own count. The file keeps
 * the most recent few boots and sits beside the cache, in [files] under
 * [name].
 */
public class PushSeen(public val files: SharedFiles, public val name: String = FILE) {
    public companion object {
        /** The file's name beside the cache, as on iPhone. */
        public const val FILE: String = "push-seen"

        /**
         * Homes times boots worth remembering. Each box starts a new boot on
         * every restart; the oldest goes first.
         */
        public const val LIMIT: Int = 32

        /**
         * Numbers kept per boot. Far more than a box raises in a day under
         * FTW Cloud's caps; a notice lives a day.
         */
        public const val RECENT: Int = 64

        /** One lock for every reader in the process, as Swift's static Mutex. */
        private val lock = Any()
    }

    internal class Entry(
        val home: String,
        boot: ByteArray,
        /** The floor: anything at or below it counts as shown. */
        var seq: ULong,
        /**
         * The numbers shown above the floor, rising. Null in a file from
         * before them, whose [seq] is the highest shown.
         */
        var shown: MutableList<ULong>?,
        /** The phone's clock when it was last moved, to drop the oldest. */
        var atMs: Double,
    ) {
        private val bootBytes = boot.copyOf()

        val boot: ByteArray get() = bootBytes.copyOf()

        fun isFor(home: String, boot: ByteArray): Boolean = this.home == home && bootBytes.contentEquals(boot)
    }

    /**
     * Whether to show this alert. A new event is remembered before the
     * answer, so a second copy that arrives meanwhile is not. Only events
     * carry a number; the rest are always shown. If the file cannot be
     * written the event is shown anyway: a duplicate is better than a
     * missed alert.
     */
    public fun accept(alert: PushAlert, nowMs: Double): Boolean {
        if (alert.verdict != PushAlert.Verdict.EVENT) return true
        val boot = alert.boot ?: ByteArray(0)
        synchronized(lock) {
            val entries = load().toMutableList()
            val found = entries.firstOrNull { it.isFor(alert.home, boot) }
            if (found != null) {
                val shown = found.shown ?: mutableListOf()
                if (alert.seq <= found.seq || alert.seq in shown) return false
                val at = shown.indexOfFirst { it > alert.seq }
                shown.add(if (at < 0) shown.size else at, alert.seq)
                if (shown.size > RECENT) found.seq = maxOf(found.seq, shown.removeAt(0))
                found.shown = shown
                found.atMs = nowMs
            } else {
                entries.add(Entry(alert.home, boot, 0uL, mutableListOf(alert.seq), nowMs))
            }
            // Stable, newest first, as Swift's sort keeps equal elements in place.
            entries.sortByDescending { it.atMs }
            try {
                save(entries.take(LIMIT))
            } catch (_: java.io.IOException) {
                // Shown anyway.
            }
            return true
        }
    }

    internal fun load(): List<Entry> {
        val bytes = files.read(name) ?: return emptyList()
        val array = parseJson(bytes) as? JsonArray ?: return emptyList()
        return try {
            array.map {
                val o = it as? JsonObject ?: throw JsonShape("an entry is not an object")
                Entry(
                    home = o.string("home"),
                    boot = o.optData("boot") ?: throw JsonShape("boot is missing"),
                    seq = uint64(o["seq"]) ?: throw JsonShape("seq is missing"),
                    shown = o.optArray("shown")?.mapTo(mutableListOf()) { n -> uint64(n) ?: throw JsonShape("shown holds a null") },
                    atMs = o.double("atMs"),
                )
            }
        } catch (_: JsonShape) {
            emptyList()
        }
    }

    /** A UInt64, as JSONDecoder reads one: a whole number from 0 to 2^64 - 1. Null when absent. */
    private fun uint64(e: JsonElement?): ULong? {
        if (e == null || e == JsonNull) return null
        val p = e as? JsonPrimitive
        if (p == null || p.isString) throw JsonShape("not a number")
        p.content.toULongOrNull()?.let { return it }
        val d = p.content.toDoubleOrNull() ?: throw JsonShape("not a number")
        if (d < 0 || d != Math.floor(d) || d >= 1.8446744073709552e19) throw JsonShape("not a UInt64")
        // The low 64 bits of the whole number, which is the ULong itself.
        return BigDecimal(d).toBigInteger().toLong().toULong()
    }

    private fun save(entries: List<Entry>) {
        val json = JsonArray(
            entries.map { e ->
                buildJsonObject {
                    put("home", e.home)
                    put("boot", base64(e.boot))
                    put("seq", JsonPrimitive(BigInteger(e.seq.toString())))
                    e.shown?.let { shown -> put("shown", JsonArray(shown.map { JsonPrimitive(BigInteger(it.toString())) })) }
                    put("atMs", e.atMs)
                }
            },
        )
        files.write(name, json.toString().encodeToByteArray())
    }
}
