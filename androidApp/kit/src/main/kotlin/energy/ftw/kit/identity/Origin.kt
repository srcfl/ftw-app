package energy.ftw.kit.identity

import energy.ftw.kit.AboutWords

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

    /** Earlier open versions retain their original licenses and exact history. */
    public const val SOURCE_ARCHIVE_URL: String = "https://github.com/srcfl/ftw-app-source-archive"

    /**
     * The privacy policy, which a store review asks to be easy to find in
     * the app, and the support page beside it. Swedish where the app speaks
     * it. Internal until `AboutWords` is ported: Swift reads the language
     * from it, here the caller passes it.
     */
    internal fun privacyURL(language: AboutWords.Language): String = site(language, "privacy")

    internal fun supportURL(language: AboutWords.Language): String = site(language, "support")

    private fun site(language: AboutWords.Language, page: String): String =
        "https://ftw.sourceful.energy/${if (language == AboutWords.Language.SV) "sv/" else ""}$page"
}
