package energy.ftw.kit.identity

import energy.ftw.kit.format.AppWords
import energy.ftw.shared.Words

// CloudGrant.swift: only `CloudWords`, with the two sentences a ported
// model says (`AppModel.pauseCloud` and a choice not kept). Left out until FTW Cloud's consent
// and its row in About are ported (A7): `CloudConsent`, its `Audience`
// and `Keys`, and the rest of the Swedish table, whose sentences belong
// to those screens.

/**
 * The words of the consent screen and the FTW Cloud row in About, in
 * English or Swedish, with the language [AppWords] uses.
 */
public object CloudWords {
    public fun text(en: String): String = if (AppWords.language == Words.Language.SV) sv[en] ?: en else en

    /** Each `%@` in order, as on iPhone. */
    public fun format(en: String, vararg args: String): String {
        var out = text(en)
        for (a in args) {
            val at = out.indexOf("%@")
            if (at < 0) break
            out = out.replaceRange(at, at + 2, a)
        }
        return out
    }

    internal val sv: Map<String, String> = mapOf(
        "This phone has stopped using FTW Cloud. Your box keeps working locally." to
            "Den här telefonen har slutat använda FTW Cloud. Boxen fungerar vidare lokalt.",
        "Not saved. Your earlier choice stands. Try again." to "Inte sparat. Ditt tidigare val gäller. Försök igen.",
    )
}
