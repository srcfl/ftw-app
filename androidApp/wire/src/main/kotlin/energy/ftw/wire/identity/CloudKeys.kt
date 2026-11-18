package energy.ftw.wire.identity

import energy.ftw.shared.DebugBuildOnly
import energy.ftw.wire.carrier.CloudWire
import energy.ftw.wire.crypto.Noise
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.support.Base64url
import energy.ftw.wire.support.hex
import java.net.URI

/**
 * Where FTW Cloud is and the keys it answers with.
 *
 * The address is fixed: `wss://cloud.ftw.energy/v1/app`, as the relay's is.
 * The app carries up to two of the service's Noise keys so the service can
 * rotate across an app release. Only a debug build may point elsewhere,
 * for a local `ftwcloudd`: the iPhone keeps that behind `#if DEBUG`, and
 * here the constructor and [debug] need [DebugBuildOnly]. Without it,
 * [current] is the only endpoint a caller can reach.
 */
public class CloudEndpoint @DebugBuildOnly constructor(
    public val url: URI,
    serviceKeys: List<ByteArray>,
) {
    private val keys: List<ByteArray> = serviceKeys.map { it.copyOf() }

    /** X25519 public keys, 32 bytes each, tried in order; copies. */
    public val serviceKeys: List<ByteArray> get() = keys.map { it.copyOf() }

    /** The address for one home's session. */
    public fun url(home: String): URI = URI(url.scheme, url.userInfo, url.host, url.port, url.path, "home=$home", null)

    override fun equals(other: Any?): Boolean = other is CloudEndpoint && url == other.url &&
        keys.size == other.keys.size && keys.indices.all { keys[it].contentEquals(other.keys[it]) }

    override fun hashCode(): Int = listOf(url, keys.map { it.contentHashCode() }).hashCode()

    override fun toString(): String = "CloudEndpoint(url=$url, serviceKeys=${keys.map { it.hex }})"

    public companion object {
        public val RELEASE_URL: URI = URI("wss://cloud.ftw.energy/v1/app")

        /**
         * The service's Noise keys, base64url of the X25519 public half. Up
         * to two, so the key can rotate across an app release: ship the new
         * key beside the old one, switch the service, then drop the old one.
         * The one key is cloud.ftw.energy's, kept as `/ftw-cloud/noise-key`
         * in Parameter Store (srcfl/ftw-cloud `deploy/noise.md`). Empty would
         * mean a release build reads through the relay alone and offers no
         * FTW Cloud.
         */
        internal val RELEASE_KEY_TEXT: List<String> = listOf("6-1WbbDzKvbwODSwhUN24MPemfLNRhcbMP2tpU_QAEk")
        internal val RELEASE_KEYS: List<ByteArray> = RELEASE_KEY_TEXT.mapNotNull { runCatching { Base64url.decode(it) }.getOrNull() }

        /**
         * The endpoint a release uses: [RELEASE_URL] with up to two of the
         * keys it pins, or null when it pins none. Swift's `current` in a
         * release build.
         */
        @OptIn(DebugBuildOnly::class)
        public val current: CloudEndpoint? =
            RELEASE_KEYS.filter { it.size == Noise.DH_BYTES }.take(2).takeIf { it.isNotEmpty() }?.let { CloudEndpoint(RELEASE_URL, it) }

        /**
         * A debug build's endpoint, for a local `ftwcloudd`: a `ws` or `wss`
         * [overrideUrl] with a 32-byte base64url [overrideKey], as Swift's
         * debug build reads `FTWCloudURL` and `FTWCloudKey`. [current] when
         * either is missing or does not read.
         */
        @DebugBuildOnly
        public fun debug(overrideUrl: String?, overrideKey: String?): CloudEndpoint? {
            if (overrideUrl != null && overrideKey != null) {
                val url = runCatching { URI(overrideUrl) }.getOrNull()
                val key = runCatching { Base64url.decode(overrideKey) }.getOrNull()
                if (url != null && (url.scheme == "wss" || url.scheme == "ws") && key != null && key.size == Noise.DH_BYTES) {
                    return CloudEndpoint(url, listOf(key))
                }
            }
            return current
        }
    }
}

/**
 * What the box tells its phones about FTW Cloud, over their own Noise
 * session: the key it signs with, its home id, its current boot and the
 * names behind its anonymous ids. It never comes from the service, which
 * could otherwise sign for the box. Present only while the grant is on.
 */
public class CloudIdentity(
    pk: ByteArray,
    boot: ByteArray,
    /** Anonymous source id to the driver name the box session uses. */
    public val sources: Map<String, String> = emptyMap(),
    /** Anonymous loadpoint id to the loadpoint id the box session uses. */
    public val loadpoints: Map<String, String> = emptyMap(),
    /** Anonymous car id to the car's id, from a box that keeps cars. Null in what an older build kept. */
    public val cars: Map<String, String>? = null,
    /**
     * Left out, it is worked out from [pk]. Given only by a copy this phone
     * kept, which Swift's `Codable` reads back as written.
     */
    home: String? = null,
) {
    private val pkBytes: ByteArray = pk.copyOf()
    private val bootBytes: ByteArray = boot.copyOf()

    /** The box's P-256 key, 65 bytes uncompressed; a copy. */
    public val pk: ByteArray get() = pkBytes.copyOf()

    /** Computed here from [pk], never taken from the box's word for it. */
    public val home: String = home ?: CloudWire.homeId(pkBytes)

    /** The box's current boot; a copy. */
    public val boot: ByteArray get() = bootBytes.copyOf()

    /** The same box and home, whatever its boot or names. */
    public fun sameHome(other: CloudIdentity?): Boolean = other != null && other.pkBytes.contentEquals(pkBytes)

    /**
     * Whether the owner has the readable copy on. The tables are cut with
     * the grant's key, so they are empty while it is off
     * (docs/protocol-cloud.md, Session information).
     */
    public val copyOn: Boolean get() = sources.isNotEmpty() || loadpoints.isNotEmpty()

    override fun equals(other: Any?): Boolean = other is CloudIdentity && pkBytes.contentEquals(other.pkBytes) &&
        home == other.home && bootBytes.contentEquals(other.bootBytes) && sources == other.sources &&
        loadpoints == other.loadpoints && cars == other.cars

    override fun hashCode(): Int = listOf(pkBytes.contentHashCode(), bootBytes.contentHashCode(), sources, loadpoints, cars).hashCode()

    override fun toString(): String = "CloudIdentity(home=$home, boot=${bootBytes.hex}, sources=$sources, loadpoints=$loadpoints, cars=$cars)"

    public companion object {
        /**
         * `hello_ok`'s `cloud`, or null when it is absent or malformed. A
         * home id that is not the hash of the key is refused.
         */
        internal fun from(c: Cbor?): CloudIdentity? {
            if (c == null) return null
            val pk = c["pk"]?.byteString?.takeIf { it.size == CloudWire.PUBLIC_KEY_BYTES } ?: return null
            val boot = c["boot"]?.byteString?.takeIf { it.size == CloudWire.BOOT_BYTES } ?: return null
            val cars = c["cars"]
            val id = CloudIdentity(pk, boot, names(c["sources"]), names(c["loadpoints"]), if (cars == null) null else names(cars))
            val said = c["home"]?.string
            if (said != null && said != id.home) return null
            return id
        }

        private fun names(c: Cbor?): Map<String, String> {
            val out = LinkedHashMap<String, String>()
            for (e in c?.entries ?: emptyList()) {
                val k = e.key.string ?: continue
                out[k] = e.value.string ?: continue
            }
            return out
        }
    }
}
