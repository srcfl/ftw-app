@file:OptIn(DebugBuildOnly::class)

package energy.ftw.app

import energy.ftw.kit.state.DeviceSetupBox
import energy.ftw.kit.nearby.NearbyRadio
import androidx.compose.runtime.Composable
import energy.ftw.app.gallery.ChartGallery
import energy.ftw.app.platform.OkHttpWebSocket
import energy.ftw.kit.identity.PasskeyAuthenticator
import energy.ftw.kit.identity.PasskeyOutcome
import energy.ftw.shared.DebugBuildOnly
import energy.ftw.wire.identity.CloudEndpoint
import energy.ftw.wire.support.Base64url
import okhttp3.OkHttpClient

/**
 * A debug build may point at a local `ftwcloudd` and pair on an emulator
 * without Google Password Manager, as the iPhone's debug build reads
 * `-FTWCloudURL` and `-FTWCloudKey`. Every value comes from the build
 * (BuildConfig, set by `-Pftw.cloudUrl`, `-Pftw.cloudKey` and
 * `-Pftw.fakePasskey`), never from a launch. Without them a debug build
 * takes what a release takes. A release build has neither this file nor
 * [FixedPasskeys] (`src/release`, DebugBuildTest).
 */
internal object BuildOverrides {
    fun passkeys(platform: PasskeyAuthenticator): PasskeyAuthenticator =
        if (BuildConfig.FAKE_PASSKEY) FixedPasskeys() else platform

    val cloudEndpoint: CloudEndpoint? by lazy { CloudEndpoint.debug(BuildConfig.CLOUD_URL, BuildConfig.CLOUD_KEY) }

    /** Cleartext only toward a local service that asked for `ws://`. */
    fun cloudClient(): OkHttpClient = OkHttpWebSocket.client(cleartext = cloudEndpoint?.url?.scheme == "ws")

    /**
     * A pretend box for a launch with `--es nearby found|none|again|offline`,
     * as the iPhone's debug build has `-FTWNearby`: the emulator has no
     * Bluetooth to find a real one with.
     */
    fun pretendRadio(options: LaunchOptions): NearbyRadio? = PretendRadio.of(options.nearby, options.nearbyLink)

    /** A pretend box for the device setup alone, for a launch with `--es deviceSetup pretend`. */
    fun pretendDevices(options: LaunchOptions): DeviceSetupBox? = if (options.deviceSetup == "pretend") PretendSetupBox() else null

    /** The chart gallery, for a launch with `--es chartGallery on|slot|span|auto`. */
    val chartGallery: (@Composable (String) -> Unit)? = { mode -> ChartGallery(mode) }
}

/**
 * A passkey that always answers, with one fixed PRF output: a vault it
 * wraps opens on every debug build, so it protects nothing. For pairing
 * on an emulator, where no provider vouches for this build.
 */
@DebugBuildOnly
internal class FixedPasskeys : PasskeyAuthenticator {
    override val isAvailable: Boolean get() = true

    override suspend fun register(label: String, userHandle: ByteArray, excludeCredentialIDs: List<String>): PasskeyOutcome =
        PasskeyOutcome(CREDENTIAL_ID, PRF_OUTPUT)

    override suspend fun assert(credentialIDs: List<String>): PasskeyOutcome = PasskeyOutcome(CREDENTIAL_ID, PRF_OUTPUT)

    companion object {
        /** base64url of "ftw-debug-passkey". */
        val CREDENTIAL_ID: String = Base64url.encode("ftw-debug-passkey".encodeToByteArray())

        /** 32 bytes anyone can read here: never a secret. */
        val PRF_OUTPUT: ByteArray = ByteArray(32) { (0xd0 + it).toByte() }
    }
}
