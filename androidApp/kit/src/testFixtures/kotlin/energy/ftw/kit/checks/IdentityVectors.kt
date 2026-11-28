package energy.ftw.kit.checks

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/**
 * identity-vectors.json, produced by running the web app's own identity
 * code (src/lib/identity in srcfl/ftw-webapp). The file also holds the
 * retired relay's handles and escrow's vectors; this app reads only what it
 * uses, as the Swift test does.
 */
public data class IdentityVectors(
    val prf: Prf,
    val vaultCopy: VaultCopy,
    val enrollment: EnrollmentVector,
) {
    public data class Prf(val output: String, val credentialId: String)

    public data class VaultCopy(val publicKey: String, val iv: String, val ct: String, val scalar: String)

    public data class EnrollmentVector(
        val url: String,
        val boxStaticPublic: String,
        val pairingCode: String,
        val lanHint: String,
        val rendezvousSecret: String,
        val siteId: String,
        val fingerprint: String,
        val deviceIdOnBox: String,
    )

    public companion object {
        /** The file's name, the same under appleApp/ and as a device test asset. */
        public const val FILE: String = "identity-vectors.json"

        /** Reads the file's text; a missing field throws, as Swift's Decodable does. */
        public fun parse(json: String): IdentityVectors {
            val root = Json.parseToJsonElement(json).jsonObject
            val p = root.getValue("prf").jsonObject
            val v = root.getValue("vaultCopy").jsonObject
            val e = root.getValue("enrollment").jsonObject
            return IdentityVectors(
                prf = Prf(p.text("output"), p.text("credentialId")),
                vaultCopy = VaultCopy(v.text("publicKey"), v.text("iv"), v.text("ct"), v.text("scalar")),
                enrollment = EnrollmentVector(
                    url = e.text("url"),
                    boxStaticPublic = e.text("boxStaticPublic"),
                    pairingCode = e.text("pairingCode"),
                    lanHint = e.text("lanHint"),
                    rendezvousSecret = e.text("rendezvousSecret"),
                    siteId = e.text("siteId"),
                    fingerprint = e.text("fingerprint"),
                    deviceIdOnBox = e.text("deviceIdOnBox"),
                ),
            )
        }

        private fun JsonObject.text(key: String): String = getValue(key).jsonPrimitive.content
    }
}

/**
 * approval-vectors.json, srcfl/ftw `go/protocol/testdata/approval-vectors.json`
 * copied byte for byte. The box made these with the code it checks
 * approvals with.
 */
public data class ApprovalVectors(
    val pubHex: String,
    val boxKeyHex: String,
    val deviceId: String,
    val cases: List<Case>,
    val offer: Offer,
) {
    public data class Case(
        val what: String,
        val bodyHex: String,
        val contextHex: String?,
        val signedHex: String,
        val sha256Hex: String,
        val sigHex: String,
    )

    public data class Offer(
        val kid: String,
        val pubHex: String,
        val nowMs: Long,
        val signedOfferHex: String,
        val oHex: String,
        val signedBytesHex: String,
    )

    public companion object {
        public const val FILE: String = "approval-vectors.json"

        public fun parse(json: String): ApprovalVectors {
            val root = Json.parseToJsonElement(json).jsonObject
            val o = root.getValue("offer").jsonObject
            return ApprovalVectors(
                pubHex = root.text("pubHex"),
                boxKeyHex = root.text("boxKeyHex"),
                deviceId = root.text("deviceId"),
                cases = root.getValue("cases").jsonArray.map {
                    val c = it.jsonObject
                    Case(
                        what = c.text("what"),
                        bodyHex = c.text("bodyHex"),
                        contextHex = c["contextHex"]?.takeUnless { e -> e is kotlinx.serialization.json.JsonNull }?.jsonPrimitive?.content,
                        signedHex = c.text("signedHex"),
                        sha256Hex = c.text("sha256Hex"),
                        sigHex = c.text("sigHex"),
                    )
                },
                offer = Offer(
                    kid = o.text("kid"),
                    pubHex = o.text("pubHex"),
                    nowMs = o.getValue("nowMs").jsonPrimitive.long,
                    signedOfferHex = o.text("signedOfferHex"),
                    oHex = o.text("oHex"),
                    signedBytesHex = o.text("signedBytesHex"),
                ),
            )
        }

        private fun JsonObject.text(key: String): String = getValue(key).jsonPrimitive.content
    }
}
