package energy.ftw.wire.identity

import energy.ftw.wire.carrier.CloudVectors
import energy.ftw.wire.carrier.CloudWire
import energy.ftw.wire.crypto.Noise
import energy.ftw.wire.crypto.Primitives
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.support.Base64url
import energy.ftw.wire.support.bytesFromHex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The twin of CloudEndpointTests in CloudCarrierTests.swift.
 * `aServiceWithAnotherKeyIsNotTheCloud` drives the cloud carrier, so it is
 * `:kit`'s (CloudCarrierTests.kt).
 */
class CloudKeysTests {
    /** Release builds read the fixed address and ignore any override. */
    @Test
    fun onlyADebugBuildMayPointElsewhere() {
        val key = Base64url.encode(Primitives.generateKeyPair().publicKey)
        val local = "wss://127.0.0.1:18443/v1/app"
        val debug = assertNotNull(CloudEndpoint.resolve(debug = true, overrideUrl = local, overrideKey = key))
        assertEquals(local, debug.url.toString())
        assertEquals(CloudEndpoint.RELEASE_URL, CloudEndpoint.resolve(debug = false, overrideUrl = local, overrideKey = key)?.url ?: CloudEndpoint.RELEASE_URL)
        assertEquals("wss://cloud.ftw.energy/v1/app", CloudEndpoint.RELEASE_URL.toString())
        assertNotEquals(debug.url, CloudEndpoint.resolve(debug = true, overrideUrl = local, overrideKey = "not a key")?.url)
    }

    /**
     * A release build dials cloud.ftw.energy with its one Noise key, as a
     * debug build does when nothing points it elsewhere.
     */
    @Test
    fun aReleaseBuildCarriesTheServicesKey() {
        assertEquals(1, CloudEndpoint.RELEASE_KEYS.size)
        assertEquals(CloudEndpoint.RELEASE_KEY_TEXT, CloudEndpoint.RELEASE_KEYS.map { Base64url.encode(it) })
        assertTrue(CloudEndpoint.RELEASE_KEYS.all { it.size == Noise.DH_BYTES })
        for (debug in listOf(false, true)) {
            val e = assertNotNull(CloudEndpoint.resolve(debug))
            assertEquals(CloudEndpoint.RELEASE_URL, e.url)
            assertEquals(CloudEndpoint(CloudEndpoint.RELEASE_URL, CloudEndpoint.RELEASE_KEYS), e)
        }
    }

    /** The identity comes from the box. A home that is not the hash of the key is refused. */
    @Test
    fun theHomeIsTheHashOfTheKey() {
        val v = CloudVectors.load()
        val pk = bytesFromHex(v.boxKey.pk)
        val boot = ByteArray(CloudWire.BOOT_BYTES) { 0xb0.toByte() }
        val good = CloudIdentity.from(
            Cbor.map(
                "pk" to Cbor.Bytes(pk), "home" to Cbor.Text(v.home), "boot" to Cbor.Bytes(boot),
                "sources" to Cbor.map("ACfHt4DWL7g" to Cbor.Text("p1meter")), "loadpoints" to Cbor.EMPTY_MAP,
            ),
        )
        assertEquals(v.home, good?.home)
        assertEquals("p1meter", good?.sources?.get("ACfHt4DWL7g"))
        assertNull(CloudIdentity.from(Cbor.map("pk" to Cbor.Bytes(pk), "home" to Cbor.Text("aaaaaaaaaaaaaaaaaaaaaaaaaa"), "boot" to Cbor.Bytes(boot))))
        assertNull(CloudIdentity.from(Cbor.map("pk" to Cbor.Bytes(pk.copyOf(33)), "boot" to Cbor.Bytes(boot))))
        assertNull(CloudIdentity.from(null))
    }
}
