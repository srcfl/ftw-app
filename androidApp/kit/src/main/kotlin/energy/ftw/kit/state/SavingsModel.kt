package energy.ftw.kit.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import energy.ftw.kit.format.EVText
import energy.ftw.kit.format.Savings
import energy.ftw.kit.identity.HelpfulError
import energy.ftw.kit.support.JsonShape
import energy.ftw.kit.support.long
import energy.ftw.kit.support.present
import energy.ftw.wire.protocol.ApiMethod
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.ZoneId
import kotlin.math.max

/**
 * What the home saved, from `GET /api/savings/daily`: the last seven days,
 * for the day and the week, and the month so far. Each is the box's answer
 * as it gave it, with its totals.
 *
 * Opens on what the last launch kept, dated. Asks only while someone
 * looks, and only when the quarter hour has moved on since the last
 * answer: today's figures grow with the box's ledger, and a quarter is as
 * fresh as a glance needs. No timer runs. The twin of SavingsModel.swift;
 * each ask runs in [scope], the owner's.
 */
public class SavingsModel(private val site: SiteModel, private val scope: CoroutineScope) : Activatable {
    /** The last seven days, today last. */
    public var week: Stamped<Savings.Answer>? by mutableStateOf(null)
        private set

    /** The month so far, today last. */
    public var month: Stamped<Savings.Answer>? by mutableStateOf(null)
        private set

    /** Why nothing has come, while nothing has. */
    public var problem: String? by mutableStateOf(null)
        private set

    private var weekAsk: LiveAsk? = null
    private var monthAsk: LiveAsk? = null
    private var looking = 0
    private var lookingAtMonth = 0

    /** What this model keeps between launches, beside the home file. */
    internal data class File(
        val version: Int = VERSION,
        val week: Stamped<Savings.Answer>?,
        val month: Stamped<Savings.Answer>?,
    ) {
        val json: JsonElement
            get() = buildJsonObject {
                put("version", version)
                week?.let { put("week", it.json { a -> a.json }) }
                month?.let { put("month", it.json { a -> a.json }) }
            }

        companion object {
            const val VERSION: Int = 1

            /** The file, or null for anything JSONDecoder would refuse. */
            fun decode(e: JsonElement): File? = try {
                val m = e as? JsonObject ?: throw JsonShape("the file is not an object")
                val version = m.long("version")
                if (version !in Int.MIN_VALUE..Int.MAX_VALUE) throw JsonShape("version is past an Int")
                File(
                    version = version.toInt(),
                    week = m.present("week")?.let { Stamped.decode(it, Savings.Answer::decode) },
                    month = m.present("month")?.let { Stamped.decode(it, Savings.Answer::decode) },
                )
            } catch (_: JsonShape) {
                null
            }
        }
    }

    init {
        val kept = site.keptFile(FILE)?.let(File::decode)
        if (kept != null && kept.version == File.VERSION) {
            week = kept.week?.cached
            month = kept.month?.cached
        }
        // Written as a later launch reads it, so reading it back changes
        // nothing.
        site.keepFile(FILE) {
            if (week == null && month == null) null else File(week = week?.cached, month = month?.cached).json
        }
    }

    /** The home node's row reads the week. The savings screen reads the month too, so its picker never waits. */
    override fun activate(): Unit = activate(month = false)

    override fun deactivate(): Unit = deactivate(month = false)

    public fun activate(month: Boolean) {
        looking += 1
        if (month) lookingAtMonth += 1
        if (weekAsk == null) {
            weekAsk = LiveAsk(site, scope, want = { if (looking > 0) name(days = 7) else null }, ask = { load(7, Slot.WEEK) })
        }
        if (monthAsk == null) {
            monthAsk = LiveAsk(site, scope, want = { if (lookingAtMonth > 0) name(days = monthDays) else null }, ask = { load(monthDays, Slot.MONTH) })
        }
        weekAsk?.evaluate()
        monthAsk?.evaluate()
    }

    public fun deactivate(month: Boolean) {
        looking = max(0, looking - 1)
        if (month) lookingAtMonth = max(0, lookingAtMonth - 1)
        weekAsk?.evaluate()
        monthAsk?.evaluate()
    }

    private val zone: ZoneId get() = EVText.householdZone(boxTZ = site.session.box?.tz)
    private val monthDays: Int get() = Savings.monthDays(site.nowMs, zone)

    /**
     * The span and the quarter hour on the phone's clock: a new quarter,
     * or a new day, makes the last answer old.
     */
    private fun name(days: Int): String? {
        if (!site.hasPassthrough) return null
        return "savings $days ${(site.nowMs / 900_000).toLong()}"
    }

    /** Swift's key path: which answer a read lands in. */
    internal enum class Slot { WEEK, MONTH }

    internal suspend fun load(days: Int, into: Slot) {
        try {
            val wire = site.callBox(ApiMethod.GET, "/api/savings/daily", query = mapOf("days" to days.toString()))
            val next = Stamped(Savings.answer(wire), asOfMs = site.nowMs, origin = StampOrigin.RELAY)
            val shown = if (into == Slot.WEEK) week else month
            Stamped.taking(next, over = shown)?.let { if (into == Slot.WEEK) week = it else month = it }
            if (problem != null) problem = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // What is on screen stays, dated; the ask heals.
            if (week == null && month == null) problem = (e as? HelpfulError)?.help
            throw e
        }
    }

    private companion object {
        const val FILE: String = "savings"
    }
}
