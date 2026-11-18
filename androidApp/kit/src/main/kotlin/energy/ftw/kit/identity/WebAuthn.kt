package energy.ftw.kit.identity

import energy.ftw.wire.support.Base64url
import energy.ftw.wire.support.randomBytes
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * The passkey ceremony as Credential Manager speaks it: WebAuthn's JSON
 * in, WebAuthn's JSON out. Android's own; the iPhone hands the same values
 * to AuthenticationServices as objects (`FTW/Platform/Passkeys.swift`).
 *
 * The options are the web client's (`src/lib/identity/prf.ts` in
 * ftw-webapp): RP ID [Origin.RP_ID], PRF over [PRF.vaultSalt] as
 * `eval.first`, user verification required, a discoverable credential,
 * ES256 then RS256, no attestation. The same passkey and the same salt
 * give the same PRF output on the web, the iPhone and here.
 *
 * Pure functions, so `:app` only hands the text to Credential Manager and
 * back. Binary values travel as unpadded base64url, as WebAuthn's JSON
 * has them.
 */
public object WebAuthn {
    /** COSE algorithm ids: ES256, then RS256, as the web client lists them. */
    public val ALGORITHMS: List<Int> = listOf(-7, -257)

    /** PRF output is 32 bytes (WebAuthn level 3, the prf extension). */
    public const val PRF_BYTES: Int = 32

    /**
     * The challenge is random and nobody checks it: a challenge stops an
     * assertion being replayed against a verifier, and there is none. The
     * output wanted is the PRF secret, which comes only after the person
     * verifies.
     */
    public fun challenge(): ByteArray = randomBytes(32)

    /** `PublicKeyCredentialCreationOptionsJSON` for registering this phone's passkey. */
    public fun registration(label: String, userHandle: ByteArray, excludeCredentialIDs: List<String>, challenge: ByteArray = challenge()): String =
        buildJsonObject {
            put("challenge", Base64url.encode(challenge))
            putJsonObject("rp") {
                put("id", Origin.RP_ID)
                put("name", Origin.RP_NAME)
            }
            putJsonObject("user") {
                put("id", Base64url.encode(userHandle))
                put("name", label)
                put("displayName", label)
            }
            putJsonArray("pubKeyCredParams") {
                for (alg in ALGORITHMS) {
                    addJsonObject {
                        put("type", "public-key")
                        put("alg", alg)
                    }
                }
            }
            putJsonObject("authenticatorSelection") {
                put("residentKey", "required")
                put("requireResidentKey", true)
                put("userVerification", "required")
            }
            put("attestation", "none")
            putJsonArray("excludeCredentials") { descriptors(excludeCredentialIDs).forEach { add(it) } }
            prf()
        }.toString()

    /**
     * `PublicKeyCredentialRequestOptionsJSON` for an assertion. An empty
     * [credentialIDs] asks for any discoverable credential for the RP.
     */
    public fun assertion(credentialIDs: List<String>, challenge: ByteArray = challenge()): String = buildJsonObject {
        put("challenge", Base64url.encode(challenge))
        put("rpId", Origin.RP_ID)
        putJsonArray("allowCredentials") { descriptors(credentialIDs).forEach { add(it) } }
        put("userVerification", "required")
        prf()
    }.toString()

    /**
     * What a registration gave: the credential's id, its PRF output when
     * the provider evaluated one, and whether it says PRF is enabled.
     * Throws [MalformedResponse] when there is no credential id.
     */
    public fun registered(json: String): PasskeyOutcome {
        val o = parse(json)
        val prf = prfOf(o)
        return PasskeyOutcome(credentialID(o), output(prf), prfEnabled = (prf?.get("enabled") as? JsonPrimitive)?.content == "true")
    }

    /** What an assertion gave: the credential's id and its PRF output, if any. Throws [MalformedResponse]. */
    public fun asserted(json: String): PasskeyOutcome {
        val o = parse(json)
        return PasskeyOutcome(credentialID(o), output(prfOf(o)))
    }

    /** The provider's answer did not read as a credential. */
    public class MalformedResponse(message: String) : Exception(message)

    private fun kotlinx.serialization.json.JsonObjectBuilder.prf() {
        putJsonObject("extensions") {
            putJsonObject("prf") {
                putJsonObject("eval") { put("first", Base64url.encode(PRF.vaultSalt)) }
            }
        }
    }

    /** Ids that do not read as base64url are left out, as Swift's `try?` drops them. */
    private fun descriptors(ids: List<String>): List<JsonElement> = ids.mapNotNull { id ->
        val raw = runCatching { Base64url.decode(id) }.getOrNull() ?: return@mapNotNull null
        buildJsonObject {
            put("type", "public-key")
            put("id", Base64url.encode(raw))
        }
    }

    private fun parse(json: String): JsonObject =
        runCatching { Json.parseToJsonElement(json) }.getOrNull() as? JsonObject ?: throw MalformedResponse("not a JSON object")

    /** `rawId`, else `id`, written back as the canonical base64url the vault keys its copies by. */
    private fun credentialID(o: JsonObject): String {
        for (field in listOf("rawId", "id")) {
            val bytes = lenient(o[field])
            if (bytes != null && bytes.isNotEmpty()) return Base64url.encode(bytes)
        }
        throw MalformedResponse("no credential id")
    }

    private fun prfOf(o: JsonObject): JsonObject? = ((o["clientExtensionResults"] as? JsonObject)?.get("prf")) as? JsonObject

    /** `results.first`, when it is the 32 bytes PRF gives; anything else is no output. */
    private fun output(prf: JsonObject?): ByteArray? {
        val first = (prf?.get("results") as? JsonObject)?.get("first")
        return lenient(first)?.takeIf { it.size == PRF_BYTES }
    }

    /**
     * Base64url as providers write it: some pad, and a few use the plain
     * alphabet. Null for anything that is not a string or does not decode.
     */
    private fun lenient(e: JsonElement?): ByteArray? {
        val text = (e as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        val canonical = text.trimEnd('=').replace('+', '-').replace('/', '_')
        return runCatching { Base64url.decode(canonical) }.getOrNull()
    }
}
