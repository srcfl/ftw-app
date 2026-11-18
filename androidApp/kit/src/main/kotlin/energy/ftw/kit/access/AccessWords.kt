package energy.ftw.kit.access

import energy.ftw.kit.format.AppWords
import energy.ftw.shared.Words

/**
 * The words of Access, Get help and the approval sheets, in English or
 * Swedish, with the language [AppWords] uses.
 *
 * A slice of the iPhone's `FTWKit/Access/AccessWords.swift`: what the
 * approval key's sheet says so far. The access screens bring the rest of
 * its table and its rules (A7).
 */
public object AccessWords {
    /**
     * What this phone unlocks with, as the system names it. The iPhone says
     * "Face ID" or "Touch ID"; Android takes the name of the phone's own
     * biometric setting, which the app sets once at launch.
     */
    @Volatile
    public var biometry: String = "Fingerprint"

    public fun text(en: String): String = if (AppWords.language == Words.Language.SV) sv[en] ?: en else en

    /** `%@` in order, each at the first left, as Swift's `format` places them. */
    public fun format(en: String, vararg args: String): String {
        var out = text(en)
        for (a in args) {
            val at = out.indexOf("%@")
            if (at < 0) break
            out = out.substring(0, at) + a + out.substring(at + 2)
        }
        return out
    }

    internal val sv: Map<String, String> = mapOf(
        "Cancel" to "Avbryt",
        "Set up %@ on this phone to approve from it, or approve on your box's page." to
            "Ställ in %@ på telefonen för att godkänna från den, eller godkänn på boxens sida.",
    )
}
