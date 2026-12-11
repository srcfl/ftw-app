package energy.ftw.kit.identity

import energy.ftw.kit.format.AppWords
import energy.ftw.shared.Words

/**
 * Where FTW lives, decided once. The QR host, the passkey's relying party
 * and the web app's origin are the same string by construction.
 */
public object Origin {
    /** The one origin, and the host in every pairing QR. */
    public const val APP_HOST: String = "app.ftw.energy"

    /**
     * The passkey relying party. The app subdomain, never the registrable
     * domain: PRF output is bound to the RP ID, so its scope decides who may
     * derive the keys. Changing it strands every passkey.
     */
    public const val RP_ID: String = APP_HOST
    public const val RP_NAME: String = "FTW"

    /**
     * The repository. A fork changes this line, as LICENSING.md asks: the
     * links in About FTW must lead to the fork's own source. [BuildSource]
     * pins them to the build's commit.
     */
    public const val SOURCE_URL: String = "https://github.com/srcfl/ftw-app"

    /**
     * The privacy policy, which a store review asks to be easy to find in
     * the app, and the support page beside it. Swedish where the app
     * speaks it.
     */
    public fun privacyURL(language: Words.Language = AppWords.language): String = site(language, "privacy")

    public fun supportURL(language: Words.Language = AppWords.language): String = site(language, "support")

    /**
     * The FTW Cloud terms that pairing accepts: the privacy page's section
     * that names them, on ftw.energy. Swedish where the app speaks it.
     */
    public fun termsURL(language: Words.Language = AppWords.language): String =
        "https://ftw.energy/${if (language == Words.Language.SV) "sv/" else ""}privacy#statistics"

    /**
     * What the box sends FTW research when its owner shares: the privacy
     * page's section on it. Swedish where the app speaks it.
     */
    public fun researchURL(language: Words.Language = AppWords.language): String =
        "https://ftw.energy/${if (language == Words.Language.SV) "sv/" else ""}privacy#research"

    /**
     * Help, first: how to let an assistant such as Claude or ChatGPT read
     * the box, on the start page. Swedish where the app speaks it.
     */
    public fun assistantURL(language: Words.Language = AppWords.language): String =
        "https://ftw.energy/${if (language == Words.Language.SV) "sv/" else ""}start#assistant"

    /**
     * Help, second: the FTW community on Discord. ftw.energy redirects to
     * the current invite, so a new invite never needs a new app; the
     * Swedish address opens the Swedish channel.
     */
    public fun discordURL(language: Words.Language = AppWords.language): String = site(language, "discord")

    /** FTW Energy on Google Play, for a box newer than this app. */
    public const val PLAY_STORE_URL: String = "https://play.google.com/store/apps/details?id=energy.ftw.app"

    /** The one page for someone with no FTW yet: what it runs on and how to start. */
    public const val START_URL: String = "https://ftw.energy/start"

    private fun site(language: Words.Language, page: String): String =
        "https://ftw.energy/${if (language == Words.Language.SV) "sv/" else ""}$page"
}
