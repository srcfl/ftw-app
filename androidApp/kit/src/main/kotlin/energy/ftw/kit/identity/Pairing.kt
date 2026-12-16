package energy.ftw.kit.identity

import energy.ftw.kit.store.SecureStoreUnavailable
import energy.ftw.kit.store.SiteList
import energy.ftw.kit.store.StoredSite

/**
 * From a scanned code to a paired home, in the order that keeps it to two
 * taps and fails before the passkey prompt whenever it can:
 *
 *   1. Parse the QR. A bad code fails before anyone is asked for biometrics.
 *   2. Ask for the passkey, once.
 *   3. Unwrap or create the device key, and make the local copy.
 *   4. Store the home, pinned to the box key from the QR.
 *
 * Only then does anything touch the network. Use it from the main thread.
 */
public class Pairing(
    private val vault: Vault,
    private val sites: SiteList,
    private val passkeys: PasskeyAuthenticator?,
    /** Wall-clock milliseconds since 1970, read when a home is stored. */
    private val now: () -> Long = System::currentTimeMillis,
) {
    /**
     * The home, once it is stored. Throws [EnrollmentError] with a sentence,
     * [PasskeyCancelled], a [Vault.VaultError], or [SecureStoreUnavailable]
     * when the store cannot answer or did not keep the device key or the
     * home. Nothing has reached the network by then, so no box holds this
     * phone to a key or a home it lost.
     */
    @Throws(SecureStoreUnavailable::class)
    public suspend fun pair(scanned: String): StoredSite {
        val enrollment = Enrollment.parseScanned(scanned)
        if (enrollment.home == null) throw EnrollmentError("E_QR_HOME", "Cloud home missing", EnrollmentError.BOX_TOO_OLD)

        val enrolled = vault.isEnrolled
        val wrapping = if (enrolled) vault.unlockWrappingKey(passkeys) else vault.enrollWrappingKey(passkeys)
        vault.deviceKey(wrapping)
        // A phone paired again that knows no passkey gets one now.
        if (enrolled) vault.addPasskey(passkeys, wrapping)
        // The last prompt reading ever costs. PRF keeps guarding enrollment
        // and privileged writes; looking at your own house is not one.
        vault.ensureLocalCopy(wrapping)

        val at = now()
        val siteId = SiteList.siteID(enrollment.boxStaticPublic)
        val known = sites.get(siteId)
        val site = StoredSite(
            siteId = siteId,
            label = known?.label ?: "Home",
            boxStaticKey = enrollment.boxStaticPublic,
            rendezvousSecret = enrollment.rendezvousSecret,
            pairingCode = enrollment.pairingCode,
            lanHint = enrollment.lanHint.ifEmpty { null },
            cloudHome = enrollment.home ?: known?.cloudHome,
            addedAtMs = at,
            lastSeenAtMs = at,
        )
        sites.put(site)
        return site
    }
}
