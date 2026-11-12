package energy.ftw.kit.identity

import energy.ftw.kit.AboutWords

/**
 * Removing this phone, as far as the phone can reach.
 *
 * The registry has no op that lets a phone take itself off its box, so the
 * app does what is in its own hands (`AppModel.leave` on iPhone): the key,
 * the pairing, the sealed readings and the widgets' records go. It then
 * says how the owner removes the phone on the box. That is also the one way
 * that always works: over a session the box refuses to remove its last
 * owner, and on its own page it allows it.
 *
 * FTW creates no account. A pairing is a key on this phone and a row on the
 * household's own box, and this is where both are dealt with.
 */
public object PhoneRemoval {
    /**
     * The row on the box's Settings → FTW app page, which names each phone
     * by the first eight characters of its key ([Vault.deviceIDOnBox]).
     * The box's page is in English, so the name is too.
     */
    public fun nameOnBox(deviceID: String): String = "Phone $deviceID"

    /**
     * The steps on the box, in the app's language. Internal until
     * `AboutWords` is ported: Swift reads the language from it, here the
     * caller passes it.
     */
    internal fun boxSteps(deviceID: String, language: AboutWords.Language): List<String> = listOf(
        AboutWords.text("Open your box's local dashboard while on your home network.", language),
        AboutWords.text("Go to Settings → FTW app.", language),
        AboutWords.format("Choose Remove next to %@.", language, nameOnBox(deviceID)),
    )
}
