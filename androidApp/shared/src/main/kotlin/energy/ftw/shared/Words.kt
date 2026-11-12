package energy.ftw.shared

import java.util.Locale

/**
 * The words `:shared` puts on screen, in English or Swedish.
 *
 * The English sentence is the key, so a missing translation shows English
 * rather than a code. The Swedish is the table below, copied from the
 * iPhone's `FTWShared/Resources/sv.lproj`.
 *
 * One language switch serves the whole app: `:kit`'s words read
 * [language] too, so the app never speaks two languages at once.
 */
public object Words {
    /** The two languages FTW speaks. */
    public enum class Language {
        EN,
        SV,
        ;

        public companion object {
            /** Swedish for a Swedish locale, English for any other. */
            public fun of(locale: Locale): Language = if (locale.language == "sv") SV else EN
        }
    }

    /**
     * The phone's choice. It starts from the default locale, which Android
     * sets to the app's locale; the app sets it again when the locale
     * changes.
     */
    @Volatile
    public var preferred: Language = Language.of(Locale.getDefault())

    private val scoped = ThreadLocal<Language?>()

    /** The language words resolve to now. */
    public val language: Language
        get() = scoped.get() ?: preferred

    /**
     * Runs [block] with [language] on this thread, then restores what was
     * there. Tests pin a language with it, as the iPhone's tests do with
     * `AppWords.$language.withValue`.
     */
    public fun <T> withLanguage(language: Language, block: () -> T): T {
        val before = scoped.get()
        scoped.set(language)
        try {
            return block()
        } finally {
            scoped.set(before)
        }
    }

    /** The word for [key] in the current language. */
    public fun text(key: String): String = if (language == Language.SV) sv[key] ?: key else key

    /**
     * [key]'s words with [args] in place of its `%@`, `%ld` and `%1$@`
     * marks, as `String(format:)` fills them on iPhone.
     */
    public fun format(key: String, vararg args: Any): String {
        val pattern = text(key).replace("%ld", "%d").replace("\$@", "\$s").replace("%@", "%s")
        return String.format(Locale.ROOT, pattern, *args)
    }

    /**
     * "65,5" in Swedish, "65.5" in English: a figure written with a point
     * takes the language's own decimal mark.
     */
    public fun decimal(text: String): String = if (language == Language.SV) text.replace('.', ',') else text

    /** The Swedish, keyed by the English. */
    internal val sv: Map<String, String> = mapOf(
        // The freshness band
        "Live at home" to "Live hemma",
        "Live via encrypted relay" to "Live via krypterat relä",
        "Home link connected · no reading yet" to "Hemlänk ansluten · inget mätvärde än",
        "Home link connected · a device stopped responding" to "Hemlänk ansluten · en enhet svarar inte",
        "Home link connected · readings" to "Hemlänk ansluten · mätvärden",
        "Encrypted relay connected · no reading yet" to "Krypterat relä anslutet · inget mätvärde än",
        "Encrypted relay connected · a device stopped responding" to "Krypterat relä anslutet · en enhet svarar inte",
        "Encrypted relay connected · readings" to "Krypterat relä anslutet · mätvärden",
        "Live via FTW Cloud" to "Live via FTW Cloud",
        "FTW Cloud connected · no reading yet" to "FTW Cloud anslutet · inget mätvärde än",
        "FTW Cloud connected · a device stopped responding" to "FTW Cloud anslutet · en enhet svarar inte",
        "FTW Cloud connected · readings" to "FTW Cloud anslutet · mätvärden",
        "FTW Cloud · age unverified" to "FTW Cloud · åldern obekräftad",
        "Live, encrypted via FTW Cloud" to "Live, krypterat via FTW Cloud",
        "Encrypted via FTW Cloud · no reading yet" to "Krypterat via FTW Cloud · inget mätvärde än",
        "Encrypted via FTW Cloud · a device stopped responding" to "Krypterat via FTW Cloud · en enhet svarar inte",
        "Encrypted via FTW Cloud · readings" to "Krypterat via FTW Cloud · mätvärden",
        "Access ended" to "Åtkomsten är avslutad",
        "FTW is busy" to "FTW är upptaget",
        "Your box is starting" to "Din box startar",
        "Reconnecting to your box" to "Ansluter till din box igen",
        "Waiting for live readings" to "Väntar på mätvärden",
        "Securing encrypted relay" to "Krypterar anslutningen",
        "Securing link via FTW Cloud" to "Krypterar anslutningen via FTW Cloud",
        "Securing home link" to "Krypterar hemlänken",
        "Connecting to your box" to "Ansluter till din box",
        "Can't reach your box" to "Når inte din box",
        "Can't reach your box · last reading %@" to "Når inte din box · senaste mätvärde %@",
        // The age of a reading
        "unknown" to "okänt",
        "just now" to "nyss",
        "%lds ago" to "för %ld s sedan",
        "%ld min ago" to "för %ld min sedan",
        "%ld h ago" to "för %ld h sedan",
        "%ld d ago" to "för %ld d sedan",
        // The receipt log
        "SENT" to "SKICKAT",
        "ACCEPTED" to "MOTTAGET",
        "MEASURED" to "UPPMÄTT",
        "CONFIRMED" to "BEKRÄFTAT",
        "REFUSED" to "NEKAT",
    )
}
