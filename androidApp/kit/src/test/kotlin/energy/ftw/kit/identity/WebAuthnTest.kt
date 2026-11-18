package energy.ftw.kit.identity

import energy.ftw.kit.runNow
import energy.ftw.kit.store.MemoryStore
import energy.ftw.wire.support.Base64url
import energy.ftw.wire.support.bytesFromHex
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Android's own: the JSON Credential Manager takes and gives, against the
 * web client's options (`prf.ts` in ftw-webapp) and the iPhone's request
 * (`Passkeys.swift`).
 */
class WebAuthnTest {
    private val challenge = ByteArray(32) { it.toByte() }
    private val handle = bytesFromHex("00112233445566778899aabbccddeeff")
    private val prf = ByteArray(32) { (0xa0 + it).toByte() }

    private fun obj(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

    private fun JsonObject.text(key: String): String = getValue(key).jsonPrimitive.content

    private fun JsonObject.o(key: String): JsonObject = getValue(key).jsonObject

    /** The vault salt as the authenticator gets it: base64url of "ftw.prf.v1.vault". */
    private val saltText = "ZnR3LnByZi52MS52YXVsdA"

    @Test
    fun aRegistrationAsksAsTheWebClientAsks() {
        val o = obj(WebAuthn.registration("FTW", handle, listOf("Y3JlZC0x", "not base64url!"), challenge))
        assertEquals(Base64url.encode(challenge), o.text("challenge"))
        assertEquals("app.ftw.energy", o.o("rp").text("id"))
        assertEquals("FTW", o.o("rp").text("name"))
        assertEquals("ABEiM0RVZneImaq7zN3u_w", o.o("user").text("id"))
        assertEquals("FTW", o.o("user").text("name"))
        assertEquals("FTW", o.o("user").text("displayName"))
        assertEquals(listOf(-7, -257), o.getValue("pubKeyCredParams").jsonArray.map { it.jsonObject.getValue("alg").jsonPrimitive.int })
        assertTrue(o.getValue("pubKeyCredParams").jsonArray.all { it.jsonObject.text("type") == "public-key" })
        val selection = o.o("authenticatorSelection")
        assertEquals("required", selection.text("residentKey"))
        assertEquals("true", selection.text("requireResidentKey"))
        assertEquals("required", selection.text("userVerification"))
        assertEquals("none", o.text("attestation"))
        // An id that does not read is left out, as Swift's descriptors drop it.
        val excluded = o.getValue("excludeCredentials").jsonArray
        assertEquals(1, excluded.size)
        assertEquals("Y3JlZC0x", excluded[0].jsonObject.text("id"))
        assertEquals("public-key", excluded[0].jsonObject.text("type"))
        assertEquals(saltText, o.o("extensions").o("prf").o("eval").text("first"))
        assertContentEquals(PRF.vaultSalt, Base64url.decode(saltText))
        // Nothing the web client does not send: no attachment, no hints.
        assertFalse("authenticatorAttachment" in selection)
    }

    @Test
    fun anAssertionAsksForThePRFWithUserVerification() {
        val o = obj(WebAuthn.assertion(listOf("Y3JlZC0x"), challenge))
        assertEquals(Base64url.encode(challenge), o.text("challenge"))
        assertEquals("app.ftw.energy", o.text("rpId"))
        assertEquals("required", o.text("userVerification"))
        assertEquals("Y3JlZC0x", o.getValue("allowCredentials").jsonArray.single().jsonObject.text("id"))
        assertEquals(saltText, o.o("extensions").o("prf").o("eval").text("first"))
        // No ids: any discoverable credential for the RP, as a fresh install needs.
        assertEquals(JsonArray(emptyList()), obj(WebAuthn.assertion(emptyList(), challenge))["allowCredentials"])
    }

    @Test
    fun eachCeremonyHasItsOwnChallenge() {
        val a = obj(WebAuthn.assertion(emptyList())).text("challenge")
        val b = obj(WebAuthn.assertion(emptyList())).text("challenge")
        assertNotEquals(a, b)
        assertEquals(32, Base64url.decode(a).size)
    }

    /** A registration response as Google Password Manager writes one. */
    private fun registration(prfJson: String?): String {
        val ext = prfJson?.let { """{"prf":$it}""" } ?: "{}"
        return """{"id":"Y3JlZC0x","rawId":"Y3JlZC0x","type":"public-key","authenticatorAttachment":"platform",""" +
            """"response":{"clientDataJSON":"e30","attestationObject":"o2Nmb3JtZG5vbmU","transports":["internal","hybrid"]},""" +
            """"clientExtensionResults":$ext}"""
    }

    @Test
    fun aRegistrationWithThePRFGivesItsOutput() {
        val out = WebAuthn.registered(registration("""{"enabled":true,"results":{"first":"${Base64url.encode(prf)}"}}"""))
        assertEquals("Y3JlZC0x", out.credentialID)
        assertContentEquals(prf, out.prfOutput)
        assertTrue(out.prfEnabled)
    }

    /** Some providers turn PRF on at registration and evaluate it only on an assertion. */
    @Test
    fun aRegistrationThatOnlyEnablesThePRFSaysSo() {
        val out = WebAuthn.registered(registration("""{"enabled":true}"""))
        assertNull(out.prfOutput)
        assertTrue(out.prfEnabled)
        val none = WebAuthn.registered(registration(null))
        assertNull(none.prfOutput)
        assertFalse(none.prfEnabled)
        val off = WebAuthn.registered(registration("""{"enabled":false}"""))
        assertFalse(off.prfEnabled)
    }

    @Test
    fun anAssertionGivesTheCredentialAndItsOutput() {
        val json = """{"id":"Y3JlZC0x","rawId":"Y3JlZC0x","type":"public-key","response":{"clientDataJSON":"e30",""" +
            """"authenticatorData":"AA","signature":"AA","userHandle":"ABEiM0RVZneImaq7zN3u_w"},""" +
            """"clientExtensionResults":{"prf":{"results":{"first":"${Base64url.encode(prf)}"}}}}"""
        val out = WebAuthn.asserted(json)
        assertEquals("Y3JlZC0x", out.credentialID)
        assertContentEquals(prf, out.prfOutput)
        assertNull(WebAuthn.asserted("""{"rawId":"Y3JlZC0x","clientExtensionResults":{}}""").prfOutput)
    }

    /** Padding and the plain alphabet read; the id goes back canonical, as the vault keys its copies by it. */
    @Test
    fun aProviderThatPadsIsRead() {
        val id = byteArrayOf(-5, -1, 0x10)
        val padded = java.util.Base64.getEncoder().encodeToString(id + byteArrayOf(1))
        val first = java.util.Base64.getEncoder().encodeToString(prf)
        val out = WebAuthn.asserted("""{"rawId":"$padded","clientExtensionResults":{"prf":{"results":{"first":"$first"}}}}""")
        assertEquals(Base64url.encode(id + byteArrayOf(1)), out.credentialID)
        assertContentEquals(prf, out.prfOutput)
    }

    @Test
    fun anAnswerThatIsNoCredentialIsRefused() {
        for (json in listOf("", "[]", "{}", """{"rawId":""}""", """{"rawId":7}""", """{"id":"***"}""")) {
            assertFailsWith<WebAuthn.MalformedResponse>(json) { WebAuthn.asserted(json) }
        }
        // An output that is not PRF's 32 bytes is no output.
        val short = """{"rawId":"Y3JlZC0x","clientExtensionResults":{"prf":{"results":{"first":"AAEC"}}}}"""
        assertNull(WebAuthn.asserted(short).prfOutput)
        val notText = """{"rawId":"Y3JlZC0x","clientExtensionResults":{"prf":{"results":{"first":${JsonPrimitive(3)}}}}}"""
        assertNull(WebAuthn.asserted(notText).prfOutput)
    }

    /**
     * A provider that registers without PRF leaves the phone on its local
     * key, as the iPhone does; one that gives PRF wraps the device key
     * under the passkey.
     */
    @Test
    fun noPRFFallsBackToTheLocalKey() {
        class JsonPasskeys(val reply: String) : PasskeyAuthenticator {
            override val isAvailable = true

            override suspend fun register(label: String, userHandle: ByteArray, excludeCredentialIDs: List<String>) = WebAuthn.registered(reply)

            override suspend fun assert(credentialIDs: List<String>) = WebAuthn.asserted(reply)
        }
        val local = runNow { Vault(MemoryStore()).enrollWrappingKey(JsonPasskeys(registration(null))) }
        assertEquals(WrappingSource.LOCAL, local.source)
        val withPRF = runNow { Vault(MemoryStore()).enrollWrappingKey(JsonPasskeys(registration("""{"enabled":true,"results":{"first":"${Base64url.encode(prf)}"}}"""))) }
        assertEquals(WrappingSource.PRF, withPRF.source)
        assertEquals("Y3JlZC0x", withPRF.credentialID)
    }
}
