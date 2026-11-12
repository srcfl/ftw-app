package energy.ftw.kit.format

import energy.ftw.kit.rounded
import energy.ftw.shared.Words
import java.time.Instant
import java.time.ZoneId
import kotlin.math.floor

/**
 * The app's own words in English or Swedish, keyed by the English, so a
 * missing translation shows English rather than a code.
 *
 * A slice of `AppWords` in the iPhone's `FTWKit/Format/EV.swift`: the
 * language, the lookups, and the figures and clock the status line writes.
 * Its Swedish table and the car's words come with the car port; until
 * then every lookup falls back to English, and nothing on Now reaches it.
 */
public object AppWords {
    /** The language the app speaks: the one switch in [Words]. */
    public val language: Words.Language
        get() = Words.language

    /** Runs [block] in [language], as the iPhone's `AppWords.$language.withValue`. */
    public fun <T> withLanguage(language: Words.Language, block: () -> T): T = Words.withLanguage(language, block)

    /** The word for [en] in the current language. */
    public fun text(en: String): String = if (language == Words.Language.SV) sv[en] ?: en else en

    /** [en]'s words with `%@` in order, or `%1$@` by position, replaced with ready text. */
    public fun format(en: String, vararg args: String): String = fill(text(en), args)

    /** A decimal in the language's own way: "7.2" or "7,2". */
    public fun decimal(text: String): String = Words.decimal(text)

    /** "80 %", kept on one line. */
    public fun percent(v: Double): String = "${v.rounded().toInt()} %"

    /** "07:00" in [zone], the 24-hour clock both languages use for FTW. */
    public fun clock(ms: Double, zone: ZoneId): String {
        val offsetMs = zone.rules.getOffset(Instant.ofEpochMilli(floor(ms).toLong())).totalSeconds * 1000.0
        val minute = Math.floorMod(floor((ms + offsetMs) / 60_000).toLong(), 1440L).toInt()
        return clock(minute)
    }

    /** "07:00" for a minute of the day, wrapping past midnight. */
    public fun clock(minute: Int): String {
        val m = Math.floorMod(minute, 1440)
        return "${(m / 60).toString().padStart(2, '0')}:${(m % 60).toString().padStart(2, '0')}"
    }

    private val sv: Map<String, String> = emptyMap()

    /** `%1$@` by position first, then each `%@` in order, as on iPhone. */
    internal fun fill(template: String, args: Array<out String>): String {
        var out = template
        args.forEachIndexed { i, a -> out = out.replace("%${i + 1}\$@", a) }
        for (a in args) {
            val at = out.indexOf("%@")
            if (at < 0) break
            out = out.replaceRange(at, at + 2, a)
        }
        return out
    }
}
