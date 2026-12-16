package energy.ftw.app

import energy.ftw.kit.state.DeviceSetupBox
import energy.ftw.kit.nearby.NearbyRadio
import androidx.compose.runtime.Composable
import energy.ftw.app.platform.OkHttpWebSocket
import energy.ftw.kit.identity.PasskeyAuthenticator
import energy.ftw.wire.identity.CloudEndpoint
import okhttp3.OkHttpClient

/**
 * A release build points nowhere but where a release pins: FTW Cloud's
 * address and keys, Credential Manager, and TLS 1.3 alone. The debug
 * build's twin of this file may differ; this one opts into nothing.
 */
internal object BuildOverrides {
    fun passkeys(platform: PasskeyAuthenticator): PasskeyAuthenticator = platform

    val cloudEndpoint: CloudEndpoint? get() = CloudEndpoint.current

    fun cloudClient(): OkHttpClient = OkHttpWebSocket.client()

    /** No pretend box in a release: Bluetooth finds a real one. */
    fun pretendRadio(options: LaunchOptions): NearbyRadio? = null

    /** No pretend device setup in a release. */
    fun pretendDevices(options: LaunchOptions): DeviceSetupBox? = null

    /** No chart gallery in a release. */
    val chartGallery: (@Composable (String) -> Unit)? = null
}
