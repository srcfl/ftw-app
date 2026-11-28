package energy.ftw.shared

import java.util.Locale

/**
 * The words `:shared` puts on screen, in English or Swedish.
 *
 * The English sentence is the key, so a missing translation shows English
 * rather than a code. The Swedish is the table below, copied from the
 * iPhone's `FTWShared/Resources/sv.lproj/Localizable.strings`; the other
 * tables there live beside their words (`PlanWord`, `PriceWord`,
 * `DialWord`, `GridWord`), and `WordTablesTest` holds every one equal to
 * its file.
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
     * The language the words resolve to, for the names the system spells,
     * such as weekdays, so a Swedish sentence never names an English day.
     */
    public val locale: Locale
        get() = if (language == Language.SV) SWEDISH else Locale.ENGLISH

    private val SWEDISH: Locale = Locale.forLanguageTag("sv")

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
     * The word for [key] from another table, as Swift's `Words.bundle`
     * reads `Plan.strings` and the rest: English is the key.
     */
    internal fun text(key: String, sv: Map<String, String>): String = if (language == Language.SV) sv[key] ?: key else key

    /**
     * [text] with each of [args] at the first `%@` left, as the iPhone's
     * word tables fill their sentences. An argument that holds `%@` itself
     * takes the next one, as there.
     */
    internal fun fill(text: String, args: Array<out String>): String {
        var out = text
        for (a in args) {
            val i = out.indexOf("%@")
            if (i < 0) break
            out = out.substring(0, i) + a + out.substring(i + 2)
        }
        return out
    }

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
        // Freshness band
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
        // Age of a reading
        "unknown" to "okänt",
        "just now" to "nyss",
        "%lds ago" to "för %ld s sedan",
        "%ld min ago" to "för %ld min sedan",
        "%ld h ago" to "för %ld h sedan",
        "%ld d ago" to "för %ld d sedan",
        // Price widgets
        "Electricity price" to "Elpris",
        "The price now and when it is cheapest next, from what FTW last fetched." to "Priset nu och när det blir billigast härnäst, från det FTW senast hämtade.",
        "Price now" to "Pris nu",
        "Cheapest %@" to "Billigast %@",
        "Cheapest now until %@" to "Billigast nu till %@",
        "tomorrow %@" to "i morgon %@",
        "cheapest %@" to "billigast %@",
        "cheapest now" to "billigast nu",
        "No prices after %@ · open FTW" to "Inga priser efter %@ · öppna FTW",
        "No price until %@ · open FTW" to "Inget pris förrän %@ · öppna FTW",
        "Open FTW to see prices" to "Öppna FTW för att se priser",
        "No prices · open FTW" to "Inga priser · öppna FTW",
        "Fetched %@" to "Hämtat %@",
        "AS OF %@" to "PER %@",
        "incl. grid fee and VAT" to "inkl. nätavgift och moms",
        "incl. VAT" to "inkl. moms",
        "incl. grid fee" to "inkl. nätavgift",
        "spot price only" to "endast spotpris",
        "incl. surcharges" to "inkl. påslag",
        // Charge now: the Control and the Live Activity
        "Charge now" to "Ladda nu",
        "Starts charging the car at once, until you go back to the plan." to "Börjar ladda bilen direkt, tills du går tillbaka till planen.",
        "Back to the plan" to "Tillbaka till planen",
        "No time limit" to "Ingen tidsgräns",
        "Charge now on since %@" to "Ladda nu på sedan %@",
        "Last confirmed %@ · open FTW" to "Senast bekräftat %@ · öppna FTW",
        "It may have changed since." to "Det kan ha ändrats sedan dess.",
        "Sending Charge now…" to "Skickar Ladda nu…",
        "Waiting for FTW" to "Väntar på FTW",
        "FTW received Charge now" to "FTW tog emot Ladda nu",
        "Waiting for the charger" to "Väntar på laddaren",
        "No answer from FTW · open FTW" to "Inget svar från FTW · öppna FTW",
        "Charge now may not have started." to "Ladda nu kanske inte startade.",
        "On" to "På",
        "Off" to "Av",
        "No car plugged in" to "Ingen bil inkopplad",
        "Open FTW to check" to "Öppna FTW för att se",
        "Open FTW to charge now." to "Öppna FTW för att ladda nu.",
        "Open FTW, then try again." to "Öppna FTW och försök igen.",
        // The receipt log under a car command, in the terminal's caps
        "SENT" to "SKICKAT",
        "ACCEPTED" to "MOTTAGET",
        "MEASURED" to "UPPMÄTT",
        "CONFIRMED" to "BEKRÄFTAT",
        "REFUSED" to "NEKAT",
    )
}
