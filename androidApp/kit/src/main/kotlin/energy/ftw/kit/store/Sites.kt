package energy.ftw.kit.store

import energy.ftw.kit.support.JsonShape
import energy.ftw.kit.support.base64Encode
import energy.ftw.kit.support.data
import energy.ftw.kit.support.long
import energy.ftw.kit.support.optBool
import energy.ftw.kit.support.optData
import energy.ftw.kit.support.optString
import energy.ftw.kit.support.parseJson
import energy.ftw.kit.support.string
import energy.ftw.wire.crypto.Primitives
import energy.ftw.wire.support.hex
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * One paired home, as this phone remembers it. Byte fields are copied in
 * and out. Stored as the JSON Swift's `Codable` writes for it: the same
 * keys, bytes as padded base64, an absent value left out.
 */
public class StoredSite(
    public val siteId: String,
    public val label: String,
    boxStaticKey: ByteArray,
    rendezvousSecret: ByteArray?,
    pairingCode: ByteArray?,
    public val lanHint: String?,
    /** The home id at FTW Cloud, where the box session is reached without the relay. From a v3 QR, or from the box at its first hello. Null for a box that has not linked. */
    public val cloudHome: String? = null,
    public val addedAtMs: Long,
    public val lastSeenAtMs: Long,
    /** A local choice on this phone, kept across restarts. */
    public val cloudPaused: Boolean? = null,
) {
    private val box = boxStaticKey.copyOf()
    private val secret = rendezvousSecret?.copyOf()
    private val code = pairingCode?.copyOf()

    /** Pinned optically. What stops the relay impersonating a box. A copy. */
    public val boxStaticKey: ByteArray get() = box.copyOf()

    /**
     * Long-lived. The rotating relay handle is derived from it and only it.
     * Null for a home paired before the v2 payload, which cannot be reached.
     */
    public val rendezvousSecret: ByteArray? get() = secret?.copyOf()

    /** Single use, spent in the first handshake. Kept until then. */
    public val pairingCode: ByteArray? get() = code?.copyOf()

    public val id: String get() = siteId

    public fun copy(
        siteId: String = this.siteId,
        label: String = this.label,
        boxStaticKey: ByteArray = box,
        rendezvousSecret: ByteArray? = secret,
        pairingCode: ByteArray? = code,
        lanHint: String? = this.lanHint,
        cloudHome: String? = this.cloudHome,
        addedAtMs: Long = this.addedAtMs,
        lastSeenAtMs: Long = this.lastSeenAtMs,
        cloudPaused: Boolean? = this.cloudPaused,
    ): StoredSite = StoredSite(siteId, label, boxStaticKey, rendezvousSecret, pairingCode, lanHint, cloudHome, addedAtMs, lastSeenAtMs, cloudPaused)

    override fun equals(other: Any?): Boolean =
        other is StoredSite && siteId == other.siteId && label == other.label && box.contentEquals(other.box) &&
            bytesEqual(secret, other.secret) && bytesEqual(code, other.code) && lanHint == other.lanHint &&
            cloudPaused == other.cloudPaused && cloudHome == other.cloudHome && addedAtMs == other.addedAtMs &&
            lastSeenAtMs == other.lastSeenAtMs

    override fun hashCode(): Int = listOf(siteId, label, box.contentHashCode(), lanHint, cloudHome, addedAtMs, lastSeenAtMs).hashCode()

    /** Leaves the secrets out. */
    override fun toString(): String = "StoredSite(siteId=$siteId, label=$label, cloudHome=$cloudHome)"

    internal val json: JsonElement
        get() = buildJsonObject {
            put("siteId", siteId)
            put("label", label)
            put("boxStaticKey", base64Encode(box))
            secret?.let { put("rendezvousSecret", base64Encode(it)) }
            code?.let { put("pairingCode", base64Encode(it)) }
            lanHint?.let { put("lanHint", it) }
            cloudPaused?.let { put("cloudPaused", it) }
            cloudHome?.let { put("cloudHome", it) }
            put("addedAtMs", addedAtMs)
            put("lastSeenAtMs", lastSeenAtMs)
        }

    internal companion object {
        /** Throws [JsonShape] for a row JSONDecoder would refuse. */
        fun decode(e: JsonElement): StoredSite {
            val m = e as? JsonObject ?: throw JsonShape("a site is not an object")
            return StoredSite(
                siteId = m.string("siteId"),
                label = m.string("label"),
                boxStaticKey = m.data("boxStaticKey"),
                rendezvousSecret = m.optData("rendezvousSecret"),
                pairingCode = m.optData("pairingCode"),
                lanHint = m.optString("lanHint"),
                cloudHome = m.optString("cloudHome"),
                addedAtMs = m.long("addedAtMs"),
                lastSeenAtMs = m.long("lastSeenAtMs"),
                cloudPaused = m.optBool("cloudPaused"),
            )
        }

        /** The list, or null when any row is not one: Swift decodes the array whole or not at all. */
        fun decodeList(bytes: ByteArray?): List<StoredSite>? {
            val array = bytes?.let(::parseJson) as? JsonArray ?: return null
            return try {
                array.map(::decode)
            } catch (_: JsonShape) {
                null
            }
        }

        private fun bytesEqual(a: ByteArray?, b: ByteArray?): Boolean = if (a == null || b == null) a == b else a.contentEquals(b)
    }
}

/**
 * The homes this phone is paired to, and which one it opens.
 *
 * Storing a home is a fact; making it the one the app shows is a decision,
 * so the two are separate calls. Use it from one thread.
 */
public class SiteList(private val store: SecureStore) {
    public fun all(): List<StoredSite> = StoredSite.decodeList(store.get(SITES_KEY)) ?: emptyList()

    public fun get(siteId: String): StoredSite? = all().firstOrNull { it.siteId == siteId }

    /**
     * Adds or replaces one home. Throws [SecureStoreUnavailable] when the
     * store cannot say which homes it holds, and then writes nothing (a list
     * written then would drop the others), or when it did not keep the
     * list. A home that returns from here is stored.
     */
    @Throws(SecureStoreUnavailable::class)
    public fun put(site: StoredSite) {
        val rows = held().filter { it.siteId != site.siteId } + site
        store.writeJson(SITES_KEY, JsonArray(rows.map { it.json }))
    }

    /**
     * Changes one home, if it is here. Swift's closure changes the row in
     * place; here it returns the new row. Throws as [put], so a store that
     * cannot answer never passes for a home that is not here (iPhone pull
     * request 190).
     */
    @Throws(SecureStoreUnavailable::class)
    public fun update(siteId: String, change: (StoredSite) -> StoredSite) {
        val row = held().firstOrNull { it.siteId == siteId } ?: return
        put(change(row))
    }

    /** The homes as the store holds them; [SecureStoreUnavailable] when it cannot answer. */
    private fun held(): List<StoredSite> = StoredSite.decodeList(store.read(SITES_KEY)) ?: emptyList()

    /**
     * The home the app opens: the pointer, else the first row. A pointer
     * left behind after its row is gone is ignored rather than trusted.
     */
    public fun current(): StoredSite? {
        val rows = all()
        val id = store.get(CURRENT_KEY)?.decodeToString()
        if (id != null) rows.firstOrNull { it.siteId == id }?.let { return it }
        return rows.firstOrNull()
    }

    public fun setCurrent(siteId: String) {
        store.put(CURRENT_KEY, siteId.encodeToByteArray())
    }

    public fun clear() {
        store.remove(SITES_KEY)
        store.remove(CURRENT_KEY)
    }

    public companion object {
        internal const val SITES_KEY = "sites"
        internal const val CURRENT_KEY = "current-site"

        /**
         * Six hex characters of the box key's digest, so two boxes look
         * different. The same name the web app shows for the same box.
         */
        public fun fingerprint(boxStaticKey: ByteArray): String = Primitives.sha256(boxStaticKey).copyOf(3).hex.uppercase()

        /** A local id for a box, never sent anywhere. */
        public fun siteID(boxStaticKey: ByteArray): String = Primitives.sha256(boxStaticKey).copyOf(8).hex
    }
}
