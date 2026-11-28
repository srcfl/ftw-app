package energy.ftw.kit.format

import energy.ftw.kit.state.NodeWords
import energy.ftw.shared.Words
import energy.ftw.shared.charts.TimelineWindow
import energy.ftw.shared.charts.ZoneClock
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.floor

/**
 * What a node's timeline shows, named as a person says it: "Today",
 * "Yesterday" or "Tomorrow" for a whole day on the household's clock,
 * otherwise the day and the times, "Today 14:22–15:22" or "Thu, Oct 22
 * 22:00 – Today 02:00". The twin of TimelineLabel.swift; its `DayWords`
 * extension is [energy.ftw.kit.state.DayWords.line].
 */
public object TimelineLabel {
    public fun window(w: TimelineWindow, nowMs: Double, clock: ZoneClock): String {
        val today = TimelineWindow.today(nowMs, clock)
        if (w.isToday || (w.fromMs == today.fromMs && w.toMs == today.toMs)) return NodeWords.text("Today")
        fun midnight(days: Long): Double = clock.plusDaysMs(today.fromMs, days)
        if (w.fromMs == midnight(-1) && w.toMs == midnight(0)) return NodeWords.text("Yesterday")
        if (w.fromMs == midnight(1) && w.toMs == midnight(2)) return NodeWords.text("Tomorrow")
        val from = day(w.fromMs, today.fromMs, clock)
        // The end at midnight belongs to the day before it.
        val to = day(w.toMs - 1, today.fromMs, clock)
        val a = clock.label(w.fromMs)
        // A day's end reads 24:00 on that day, not 00:00 on the next.
        val b = if (from == to && clock.minuteOfDay(w.toMs) == 0) "24:00" else clock.label(w.toMs)
        return if (from == to) "$from $a–$b" else "$from $a – $to $b"
    }

    /**
     * "Today", "Yesterday", "Tomorrow", or the day in the language's own
     * short form: "Thu, Oct 22", "tors 22 okt.", as Foundation's format
     * with a weekday, a day and a month writes it for en_US and sv_SE.
     */
    internal fun day(ms: Double, today: Double, clock: ZoneClock): String {
        val at = Instant.ofEpochMilli(floor(ms).toLong()).atZone(clock.zone)
        val days = ChronoUnit.DAYS.between(Instant.ofEpochMilli(floor(today).toLong()).atZone(clock.zone).toLocalDate(), at.toLocalDate())
        return when (days) {
            0L -> NodeWords.text("Today")
            -1L -> NodeWords.text("Yesterday")
            1L -> NodeWords.text("Tomorrow")
            else -> if (AppWords.language == Words.Language.SV) at.format(SV) else at.format(EN)
        }
    }

    private val EN: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)
    private val SV: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM", Locale.forLanguageTag("sv-SE"))
}
