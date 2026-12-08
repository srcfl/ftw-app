package energy.ftw.kit.identity

import energy.ftw.kit.format.AppWords
import energy.ftw.shared.Words

/**
 * The words of Source & licenses and of removing this phone, in English or
 * Swedish as the phone prefers. Keyed by the English, so a missing entry
 * shows English rather than nothing; a test reads the views and fails on
 * any sentence without a Swedish entry.
 *
 * Swift keeps a language of its own here, read from the phone's
 * preference as `AppWords` reads it. Android has one switch for the whole
 * app, [Words.language], so About never speaks another language than the
 * screen around it.
 */
public object AboutWords {
    public fun text(en: String): String = if (AppWords.language == Words.Language.SV) sv[en] ?: en else en

    /** `%@` in order, replaced with ready text. */
    public fun format(en: String, vararg args: String): String {
        var out = text(en)
        for (arg in args) {
            val at = out.indexOf("%@")
            if (at < 0) break
            out = out.substring(0, at) + arg + out.substring(at + 2)
        }
        return out
    }

    internal val sv: Map<String, String> = mapOf(
        // Source & licenses
        "About FTW" to "Om FTW",
        "Source code" to "Källkod",
        "Source code of this version" to "Källkoden till den här versionen",
        "Source code on GitHub" to "Källkoden på GitHub",
        "License at this commit" to "Licensen i den här commiten",
        "License on GitHub" to "Licensen på GitHub",
        "FTW is free software. You may run, study, change and share it under the GNU AGPL v3 with the two additional permissions in LICENSE. The link gives the complete source of this exact version, at no charge." to
            "FTW är fri programvara. Du får köra, studera, ändra och dela den enligt GNU AGPL v3 med de två extra tillstånden i LICENSE. Länken ger hela källkoden till exakt den här versionen, utan kostnad.",
        "Built from uncommitted changes on top of %@. The links go to the repository, which does not hold these changes." to
            "Byggd från ändringar som inte är incheckade, ovanpå %@. Länkarna går till repot, som inte har de här ändringarna.",
        "Built without a known commit. The links go to the repository, which may not hold this exact code." to
            "Byggd utan känd commit. Länkarna går till repot, som kanske inte har exakt den här koden.",
        "Done" to "Klar",
        "This version" to "Den här versionen",
        "Version" to "Version",
        "Build" to "Bygge",
        "Commit" to "Commit",
        "Local build" to "Lokalt bygge",
        "Licenses" to "Licenser",
        "License" to "Licens",
        "Notices" to "Notiser",
        "Licensing in plain words" to "Licensen i klartext",
        "Third-party code" to "Tredjepartskod",
        "None. FTW uses only Apple's own frameworks." to "Ingen. FTW använder bara Apples egna ramverk.",
        "© 2026 Sourceful Labs AB and contributors." to "© 2026 Sourceful Labs AB och bidragsgivare.",
        "There is no warranty, to the extent the law allows." to "Det finns ingen garanti, så långt lagen tillåter.",
        "This text is missing from this build." to "Texten saknas i det här bygget.",
        "Privacy" to "Integritet",
        "Privacy policy" to "Integritetspolicy",
        "Support" to "Support",
        "Privacy and support" to "Integritet och support",
        // Help
        "Help" to "Hjälp",
        "Ask your assistant first" to "Fråga din assistent först",
        "Ask the community on Discord" to "Fråga communityn på Discord",
        "Start here for setup, device connections, settings and troubleshooting." to "Börja här för installation, enheter, inställningar och felsökning.",
        "FTW collects nothing about you. Readings and commands travel encrypted between this phone and your box, and Sourceful cannot read them." to
            "FTW samlar inte in något om dig. Mätvärden och kommandon går krypterade mellan telefonen och boxen, och Sourceful kan inte läsa dem.",
        // Android's own: the build carries the libraries that
        // THIRD-PARTY-NOTICES.txt names, where the iPhone's carries none.
        "AndroidX, Jetpack Compose, OkHttp and Kotlin's libraries under the Apache License 2.0, and Google Play services for passkeys under Google's own license." to
            "AndroidX, Jetpack Compose, OkHttp och Kotlins bibliotek under Apache License 2.0, och Google Play-tjänster för lösennycklar under Googles egen licens.",

        // Removing this phone
        "This phone" to "Den här telefonen",
        "Remove this phone" to "Ta bort den här telefonen",
        "This deletes what FTW keeps on this phone: the key to your home, the pairing, the saved readings and what the widgets show. Your box and everything on it stay as they are." to
            "Det här raderar det FTW sparar på telefonen: nyckeln till ditt hem, parkopplingen, sparade mätvärden och det widgetarna visar. Boxen och allt på den blir kvar som det är.",
        "FTW has no account with Sourceful. Your box keeps a row for this phone until you remove it there." to
            "FTW har inget konto hos Sourceful. Boxen har kvar en rad för telefonen tills du tar bort den där.",
        "On your box" to "På boxen",
        "Your box calls this phone" to "Boxen kallar telefonen",
        "Open your box's local dashboard while on your home network." to "Öppna boxens lokala sida medan du är på hemnätverket.",
        "Go to Settings → FTW app." to "Gå till Settings → FTW app.",
        "Choose Remove next to %@." to "Välj Remove bredvid %@.",
        "Once it is gone there, the box no longer lets this phone in. Do it before or after the step below." to
            "När den är borta där släpper boxen inte längre in telefonen. Gör det före eller efter steget nedan.",
        "On this phone" to "På telefonen",
        "Remove from this phone" to "Ta bort från telefonen",
        "If you made a passkey for FTW, it stays in the Passwords app, where you can delete it. Keep it if another device of yours still uses FTW." to
            "Om du skapade en lösennyckel för FTW finns den kvar i appen Lösenord, där du kan radera den. Behåll den om en annan av dina enheter fortfarande använder FTW.",
        // Android's own: a passkey stays in the phone's password manager,
        // which Android names after its provider.
        "If you made a passkey for FTW, it stays in your password manager, where you can delete it. Keep it if another device of yours still uses FTW." to
            "Om du skapade en lösennyckel för FTW finns den kvar i din lösenordshanterare, där du kan radera den. Behåll den om en annan av dina enheter fortfarande använder FTW.",
        "Remove this phone?" to "Ta bort den här telefonen?",
        "FTW forgets your home on this phone. To come back, scan a new pairing QR from your box." to
            "FTW glömmer ditt hem på telefonen. För att komma tillbaka skannar du en ny QR-kod för parkoppling från boxen.",
        "Remove" to "Ta bort",
        "Cancel" to "Avbryt",
    )
}
