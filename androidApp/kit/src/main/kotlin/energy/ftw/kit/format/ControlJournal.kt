package energy.ftw.kit.format

import energy.ftw.kit.state.NodeLive
import energy.ftw.shared.charts.ZoneClock
import energy.ftw.wire.protocol.Source
import energy.ftw.wire.support.array
import energy.ftw.wire.support.bool
import energy.ftw.wire.support.get
import energy.ftw.wire.support.number
import energy.ftw.wire.support.obj
import energy.ftw.wire.support.string
import kotlinx.serialization.json.JsonElement
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * One stretch in the box's control journal, from GET /api/control/journal:
 * the time one subject held one verdict. Core owns every field; the phone
 * only puts words to it. Missing numbers stay null, never zero.
 */
public data class JournalSpan(
    val id: Int,
    /** "battery:sungrow", "source:easee", "site:dispatch", "slot:battery". */
    val subject: String,
    val driver: String = "",
    /** battery, ev, pv, v2x_charger, device, source, dispatch, mode or slot. */
    val kind: String,
    val status: String,
    val reason: String = "",
    val severity: String = "warning",
    val mode: String = "",
    val startMs: Double,
    /** Null while the verdict still holds. */
    val endMs: Double?,
    val updatedMs: Double = endMs ?: startMs,
    val samples: Double = 1.0,
    val requested: Power? = null,
    val actual: Power? = null,
    /**
     * The verdict as Core served it when the stretch began and last: for
     * a device, the control_feedback row of GET /api/status.
     */
    val first: JsonElement? = null,
    val last: JsonElement? = null,
) {
    /** Power over the stretch, as Core summed it. */
    public data class Power(val min: Double, val max: Double, val mean: Double, val n: Double) {
        public companion object {
            internal fun from(j: JsonElement?): Power? {
                val mean = j?.get("mean")?.number ?: return null
                if (!mean.isFinite()) return null
                return Power(min = j["min"]?.number ?: mean, max = j["max"]?.number ?: mean, mean = mean, n = j["n"]?.number ?: 1.0)
            }
        }
    }

    val needsLook: Boolean get() = severity == "warning" || severity == "alarm"

    /**
     * Whether this stretch held for all of [other], give or take the time
     * between two of the journal's samples; an open one runs to [nowMs].
     */
    internal fun covers(other: JournalSpan, nowMs: Double): Boolean {
        val margin = ControlFeedback.JOIN_MS * 2
        return startMs <= other.startMs + margin && (endMs ?: nowMs) >= (other.endMs ?: nowMs) - margin
    }

    public companion object {
        /** A span as the box sent it; null without an id, a kind and a start. */
        public fun from(j: JsonElement): JournalSpan? {
            val id = j["id"]?.number ?: return null
            val kind = j["kind"]?.string ?: return null
            val start = j["start_ms"]?.number ?: return null
            val end = j["end_ms"]?.number
            return JournalSpan(
                id = id.toInt(),
                subject = j["subject"]?.string ?: kind,
                driver = j["driver"]?.string ?: "",
                kind = kind,
                status = j["status"]?.string ?: "",
                reason = j["reason"]?.string ?: "",
                severity = j["severity"]?.string ?: "info",
                mode = j["mode"]?.string ?: "",
                startMs = start,
                endMs = end,
                updatedMs = j["updated_ms"]?.number ?: end ?: start,
                samples = j["samples"]?.number ?: 0.0,
                requested = Power.from(j["requested_w"]),
                actual = Power.from(j["actual_w"]),
                first = j["first"]?.takeIf { it.obj != null },
                last = j["last"]?.takeIf { it.obj != null },
            )
        }
    }
}

/** A notice the box sent, or tried to send, in the journal's window. */
public data class JournalNotice(
    val id: Int,
    val tsMs: Double,
    val eventType: String,
    val driver: String = "",
    val title: String,
    val body: String = "",
    /** sent, failed or queued. */
    val status: String,
    val error: String = "",
) {
    public companion object {
        public fun from(j: JsonElement): JournalNotice? {
            val id = j["id"]?.number ?: return null
            val ts = j["ts_ms"]?.number ?: return null
            return JournalNotice(
                id = id.toInt(), tsMs = ts, eventType = j["event_type"]?.string ?: "", driver = j["driver"]?.string ?: "",
                title = j["title"]?.string ?: "", body = j["body"]?.string ?: "", status = j["status"]?.string ?: "", error = j["error"]?.string ?: "",
            )
        }
    }
}

/**
 * The box's answer to "what happened": its spans newest first, and the
 * notices it sent.
 */
public data class JournalAnswer(
    val sinceMs: Double? = null,
    val untilMs: Double? = null,
    val spans: List<JournalSpan>,
    val more: Boolean = false,
    val notices: List<JournalNotice> = emptyList(),
    val noticesMore: Boolean = false,
) {
    public companion object {
        public fun from(j: JsonElement?): JournalAnswer = JournalAnswer(
            sinceMs = j?.get("since_ms")?.number,
            untilMs = j?.get("until_ms")?.number,
            spans = j?.get("spans")?.array?.mapNotNull { JournalSpan.from(it) } ?: emptyList(),
            more = j?.get("more")?.bool ?: false,
            notices = j?.get("notifications")?.array?.mapNotNull { JournalNotice.from(it) } ?: emptyList(),
            noticesMore = j?.get("notifications_more")?.bool ?: false,
        )
    }
}

/** One line of "What happened" in the control sheet. */
public data class JournalEntry(
    val id: String,
    val mark: Mark,
    val title: String,
    /**
     * What it was about, as the sheet names it elsewhere: "sungrow ·
     * battery". Null for the home as a whole.
     */
    val name: String?,
    val text: String,
    /** "06:14–06:29", "Since 06:14", "05:52 · 3 s". */
    val `when`: String,
    /** Newest first by this. */
    val atMs: Double,
    /**
     * Still holds: only this takes the alarm's colour; what has passed
     * is ink.
     */
    val ongoing: Boolean = false,
) {
    public sealed interface Mark {
        public data class Tone(val tone: ControlFeedback.Tone) : Mark

        public data object NoticeSent : Mark

        public data object NoticeFailed : Mark
    }
}

/**
 * The journal's warnings and alarms in words, with the notices the box
 * sent or failed to send, newest first. A device's line takes the live
 * row's words; a dispatch block says FTW was not in control and why; a
 * source says the device was not reporting; a plan slot behind the plan
 * gets a line of its own. A device line that only repeats a dispatch
 * block or a quiet source for all of its time is left out, and
 * back-to-back stretches of one verdict read as one. Nothing here is the
 * phone's own verdict.
 */
public fun ControlFeedback.happened(answer: JournalAnswer, sources: Map<String, Source> = emptyMap(), zone: ZoneId = ZoneId.systemDefault(), nowMs: Double): List<JournalEntry> {
    val looked = answer.spans.filter { span ->
        if (!span.needsLook) return@filter false
        when (span.kind) {
            "mode" -> false
            "slot" -> span.status == "under_delivered" || span.status == "sign_mismatch"
            else -> true
        }
    }
    val blocks = looked.filter { it.kind == "dispatch" }
    val quiet = looked.filter { it.kind == "source" }
    val kept = looked.filter { span ->
        if (span.kind in listOf("dispatch", "source", "slot")) return@filter true
        if (span.reason in DISPATCH_REASONS && blocks.any { it.reason == span.reason && it.covers(span, nowMs) }) return@filter false
        if (span.reason == "telemetry_stale" && quiet.any { it.driver == span.driver && it.covers(span, nowMs) }) return@filter false
        true
    }
    val entries = joined(kept).map { entry(it, sources, zone, nowMs) }.toMutableList()
    for (notice in answer.notices) {
        if (notice.status == "sent" || notice.status == "failed") entries.add(entry(notice, zone, nowMs))
    }
    // Newest first; at the same moment by id, as Swift's tuple order has it.
    return entries.sortedWith(compareByDescending<JournalEntry> { it.atMs }.thenByDescending { it.id })
}

/**
 * Reasons a device row shares with the site's dispatch block: the
 * dispatch line says them once.
 */
internal val DISPATCH_REASONS: Set<String> = setOf("site_meter_stale", "site_phase_currents_stale")

/** How close two stretches of one verdict must lie to read as one. */
internal val ControlFeedback.JOIN_MS: Double get() = 5_000.0

/**
 * Back-to-back stretches of one subject, status and reason as one: an
 * escalation from warning to alarm is still the same thing happening.
 */
internal fun ControlFeedback.joined(spans: List<JournalSpan>): List<JournalSpan> {
    val out = ArrayList<JournalSpan>()
    val order = compareBy<JournalSpan>({ it.subject }, { it.startMs }, { it.id })
    for (span in spans.sortedWith(order)) {
        val i = out.lastIndex
        val a = out.lastOrNull()
        val end = a?.endMs
        if (a == null || a.subject != span.subject || a.kind == "slot" || a.status != span.status || a.reason != span.reason ||
            end == null || span.startMs - end > JOIN_MS || span.startMs < a.startMs
        ) {
            out.add(span)
            continue
        }
        out[i] = a.copy(
            endMs = span.endMs,
            updatedMs = max(a.updatedMs, span.updatedMs),
            samples = a.samples + span.samples,
            severity = if (span.severity == "alarm") "alarm" else a.severity,
            requested = merge(a.requested, span.requested),
            actual = merge(a.actual, span.actual),
            last = span.last ?: a.last,
        )
    }
    return out
}

internal fun ControlFeedback.merge(a: JournalSpan.Power?, b: JournalSpan.Power?): JournalSpan.Power? {
    if (a == null) return b
    if (b == null) return a
    val n = a.n + b.n
    if (!(n > 0)) return a
    return JournalSpan.Power(min = min(a.min, b.min), max = max(a.max, b.max), mean = (a.mean * a.n + b.mean * b.n) / n, n = n)
}

/**
 * "06:14–06:29"; "Since 06:14" while it holds; "05:52 · 3 s" when it
 * lasted under a minute; "Yesterday 22:10–22:30" before the household's
 * midnight.
 */
public fun ControlFeedback.`when`(startMs: Double, endMs: Double?, nowMs: Double, zone: ZoneId): String {
    val clock = ZoneClock.of(zone)
    val start = stamp(startMs, nowMs, zone)
    if (endMs == null) return capital(ControlWords.format("since %@", start))
    val lasted = endMs - startMs
    if (lasted < 60_000) return capital("$start · ${max(1L, (lasted / 1000).roundHalfAway())} s")
    return capital("$start–${clock.label(endMs)}")
}

private fun Double.roundHalfAway(): Long = if (this >= 0) kotlin.math.floor(this + 0.5).toLong() else -kotlin.math.floor(-this + 0.5).toLong()

/** "06:14", or "yesterday 22:10" before the household's midnight. */
internal fun ControlFeedback.stamp(ms: Double, nowMs: Double, zone: ZoneId): String {
    val clock = ZoneClock.of(zone)
    return if (ms < clock.alignDown(nowMs, 86_400_000.0)) ControlWords.format("yesterday %@", clock.label(ms)) else clock.label(ms)
}

internal fun ControlFeedback.entry(span: JournalSpan, sources: Map<String, Source>, zone: ZoneId, nowMs: Double): JournalEntry {
    val w = ControlWords
    val tone = if (span.severity == "alarm") ControlFeedback.Tone.ALARM else ControlFeedback.Tone.WARNING
    val `when` = `when`(span.startMs, span.endMs, nowMs, zone)
    val ongoing = span.endMs == null
    val id = "span:${span.id}"
    val mark = JournalEntry.Mark.Tone(tone)
    when (span.kind) {
        "dispatch" -> {
            val row = ControlRow(driver = "", kind = "dispatch", status = span.status, reason = span.reason, severity = span.severity)
            return JournalEntry(
                id, mark, w.text(if (ongoing) "FTW is not in control" else "FTW was not in control"), null,
                sentence(row, zone), `when`, span.startMs, ongoing,
            )
        }
        "source" -> {
            val source = sources[span.driver]
            val noun = sourceNoun(source?.kind)
            val name = if (span.driver.isEmpty()) null else source?.let { "${span.driver} · ${w.text(sourceKind(it.kind))}" } ?: span.driver
            if (span.status == "fault" || span.reason == "device_fault") {
                val why = (span.last?.get("device_fault_reason") ?: span.first?.get("device_fault_reason"))?.string?.takeIf { it.isNotEmpty() }
                val text = why?.let { w.format("%@ reported a fault: %@.", capital(noun), it) } ?: w.format("%@ reported a fault.", capital(noun))
                return JournalEntry(id, mark, w.text("Device fault"), name, text, `when`, span.startMs, ongoing)
            }
            return JournalEntry(
                id, mark, w.text("No fresh readings"), name,
                w.format(if (ongoing) "%@ is not reporting." else "%@ was not reporting.", capital(noun)), `when`, span.startMs, ongoing,
            )
        }
        "slot" -> {
            val planned = span.first?.get("planned_wh")?.number
            val delivered = span.first?.get("actual_wh")?.number
            val title = w.text(if (span.status == "sign_mismatch") "Battery went the other way" else "Battery behind the plan")
            val asked = span.requested?.mean
            val got = span.actual?.mean
            val text = if (planned != null && planned.isFinite() && delivered != null && delivered.isFinite()) {
                w.format("Planned %@, delivered %@.", energyFlow(planned), if (sameWay(planned, delivered)) NodeLive.energy(abs(delivered)) else energyFlow(delivered))
            } else if (asked != null && got != null) {
                askedDelivered(ControlRow(driver = "", kind = "battery", status = span.status, reason = span.reason), asked, got)
            } else {
                w.text("The plan’s quarter delivered less than planned.")
            }
            return JournalEntry(id, mark, title, null, text, `when`, span.startMs, ongoing)
        }
        else -> {
            val base = span.last?.let { ControlRow.from(it) } ?: span.first?.let { ControlRow.from(it) }
                ?: ControlRow(driver = span.driver, kind = span.kind, mode = span.mode, status = span.status, reason = span.reason, severity = span.severity)
            // The stretch's own verdict, whatever its latest row carried.
            val row = base.copy(
                driver = if (span.driver.isEmpty()) base.driver else span.driver,
                kind = span.kind,
                status = span.status,
                reason = span.reason,
                severity = span.severity,
            )
            val words = status(row, live = true, zone = zone)
            val asked = span.requested?.mean
            val got = span.actual?.mean
            val text = if (asked != null && got != null) askedDelivered(row, asked, got) else words.text
            return JournalEntry(id, mark, words.title, "${row.driver} · ${kind(row)}", text, `when`, span.startMs, ongoing)
        }
    }
}

internal fun ControlFeedback.entry(notice: JournalNotice, zone: ZoneId, nowMs: Double): JournalEntry {
    val w = ControlWords
    val failed = notice.status == "failed"
    val state = if (failed) {
        if (notice.error.isEmpty()) w.text("Notice not sent") else w.format("Notice not sent: %@", notice.error)
    } else {
        w.text("Notice sent")
    }
    val title = notice.title.ifEmpty { notice.eventType }
    return JournalEntry(
        "notice:${notice.id}", if (failed) JournalEntry.Mark.NoticeFailed else JournalEntry.Mark.NoticeSent, title, state, notice.body,
        capital(stamp(notice.tsMs, nowMs, zone)), notice.tsMs,
    )
}

/**
 * "Asked for 4.2 kW charge, delivered 1.2 kW on average.": the means
 * over the stretch, with the direction named whenever it differs.
 */
internal fun ControlFeedback.askedDelivered(row: ControlRow, asked: Double, got: Double): String {
    val w = ControlWords
    if (row.kind == "pv") return w.format("Asked for %@, produced %@ on average.", w.format("a %@ cap", power(asked)), power(got))
    if (abs(asked) < 100) return w.format("Asked to stay idle, delivered %@ on average.", flow(row, got))
    return w.format("Asked for %@, delivered %@ on average.", flow(row, asked), if (sameWay(asked, got)) power(got) else flow(row, got))
}

/** Whether [got] went the way [asked] did, or too little to say. */
internal fun ControlFeedback.sameWay(asked: Double, got: Double): Boolean = abs(got) < 100 || (asked >= 0) == (got >= 0)

/** "1.1 kWh charge", "300 Wh discharge": the battery's energy by its sign. */
internal fun ControlFeedback.energyFlow(wh: Double): String =
    ControlWords.format(if (wh >= 0) "%@ charge" else "%@ discharge", NodeLive.energy(abs(wh)))

/** The device a source reads, as a noun with its article. */
internal fun ControlFeedback.sourceNoun(kind: String?): String = when (kind) {
    "meter" -> ControlWords.text("the meter")
    "inverter" -> ControlWords.text("the inverter")
    "battery" -> ControlWords.text("the battery")
    "charger", "ev" -> ControlWords.text("the charger")
    "vehicle" -> ControlWords.text("the car")
    else -> ControlWords.text("the device")
}

/** What a source is in a list: "meter", "inverter". */
internal fun ControlFeedback.sourceKind(kind: String): String = when (kind) {
    "meter" -> "meter"
    "inverter" -> "inverter"
    "battery" -> "battery"
    "charger", "ev" -> "charger"
    "vehicle" -> "car"
    else -> "device"
}
