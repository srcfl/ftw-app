package energy.ftw.wire.carrier

import energy.ftw.shared.crypto.P256
import energy.ftw.wire.VectorFiles
import energy.ftw.wire.support.bytesFromHex
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

// The FTW Cloud vector files, read in place under appleApp/ through
// `ftw.repoRoot`, never copied. The twins of CloudVectors, CloudAppVectors
// and CloudTileVectors in the Swift tests.

private fun JsonObject.s(key: String): String = getValue(key).jsonPrimitive.content

private fun JsonObject.o(key: String): JsonObject = getValue(key).jsonObject

private fun JsonObject.strings(key: String): List<String> = getValue(key).jsonArray.map { it.jsonPrimitive.content }

private fun parse(name: String): JsonObject = Json.parseToJsonElement(VectorFiles.text(name)).jsonObject

/**
 * srcfl/ftw `go/protocol/cloudwire/testdata/cloud-vectors.json`, copied
 * unchanged: fixed keys, every message type and the exact bytes Go makes.
 * ECDSA signatures are randomised, so the stored ones are checked by
 * verifying them.
 */
class CloudVectors private constructor(json: JsonObject) {
    class Key(val d: String, val pk: String, val home: String?)

    class OpaqueId(val kind: String, val name: String, val id: String)

    class Message(
        val name: String,
        /** "box", "service", or empty for unsigned. */
        val signer: String,
        val t: String,
        val body: String,
        val signedInputSha256: String,
        val sig: String,
        val envelope: String,
        val frame: String,
    )

    val boxKey: Key = key(json.o("boxKey"))
    val serviceKey: Key = key(json.o("serviceKey"))
    val grantKey: String = json.s("grantKey")
    val ids: List<OpaqueId> = json.getValue("ids").jsonArray.map { it.jsonObject.let { o -> OpaqueId(o.s("kind"), o.s("name"), o.s("id")) } }
    val messages: List<Message> = json.getValue("messages").jsonArray.map {
        val o = it.jsonObject
        Message(o.s("name"), o.s("signer"), o.s("t"), o.s("body"), o.s("signedInputSha256"), o.s("sig"), o.s("envelope"), o.s("frame"))
    }

    val home: String get() = boxKey.home ?: ""

    fun message(name: String): Message = messages.firstOrNull { it.name == name } ?: error("no vector $name")

    fun envelope(name: String): CloudWire.Envelope = CloudWire.Envelope.decode(bytesFromHex(message(name).envelope))

    /** The box's signing key, for tests that need the box to say more. */
    fun boxSigner(): P256.SigningKey = P256.SigningKey(bytesFromHex(boxKey.d))

    companion object {
        val loaded: CloudVectors by lazy { CloudVectors(parse("cloud-vectors.json")) }

        fun load(): CloudVectors = loaded

        internal fun key(o: JsonObject): Key = Key(o.s("d"), o.s("pk"), o["home"]?.jsonPrimitive?.content)
    }
}

/**
 * srcfl/ftw `go/protocol/cloudwire/testdata/cloud-app-vectors.json`: one app
 * session frozen byte for byte, which the phone replays as the initiator.
 */
class CloudAppVectors private constructor(json: JsonObject) {
    class Step(val from: String, val name: String, val frame: String, val message: String)

    /**
     * A new phone's proof: the code it scanned, the hash the roster lists
     * and `now.pair` carries, message 1 with and without the box session's
     * message 1 riding along, and the device id the service names it by.
     */
    class Pairing(val code: String, val hash: String, val msg1Now: String, val msg1NowTun: String, val deviceId: String)

    val serviceStatic: String = json.s("serviceStatic")
    val servicePublic: String = json.s("servicePublic")
    val serviceEphemeral: String = json.s("serviceEphemeral")
    val phoneStatic: String = json.s("phoneStatic")
    val phonePublic: String = json.s("phonePublic")
    val phoneEphemeral: String = json.s("phoneEphemeral")
    val home: String = json.s("home")
    val prologue: String = json.s("prologue")
    val msg1Payload: String = json.s("msg1Payload")
    val msg1: String = json.s("msg1")
    val msg2Payload: String = json.s("msg2Payload")
    val msg2: String = json.s("msg2")
    val handshakeHash: String = json.s("handshakeHash")
    val snapshot: List<String> = json.strings("snapshot")
    val transport: List<Step> = json.getValue("transport").jsonArray.map {
        val o = it.jsonObject
        Step(o.s("from"), o.s("name"), o.s("frame"), o.s("message"))
    }
    val pairing: Pairing = json.o("pairing").let { Pairing(it.s("code"), it.s("hash"), it.s("msg1Now"), it.s("msg1NowTun"), it.s("deviceId")) }

    companion object {
        fun load(): CloudAppVectors = CloudAppVectors(parse("cloud-app-vectors.json"))
    }
}

/**
 * srcfl/ftw `go/protocol/cloudwire/testdata/cloud-tile-vectors.json`,
 * copied unchanged: one tile of each shape signed by the vectors' box key,
 * a forged one, how pieces lay back together, and the bodies of
 * `tiles.get` and `tiles.end`.
 */
class CloudTileVectors private constructor(json: JsonObject) {
    class Tile(
        val name: String,
        val tileId: String,
        val etag: String,
        val startMs: Long,
        val points: Int,
        val partial: Boolean,
        val seq: ULong,
        val body: String,
        val sig: String,
        val envelope: String,
        val frame: String,
    )

    class Laid(val of: List<String>, val tileId: String, val etag: String, val startMs: Long, val partial: Boolean, val data: String)

    class Exchange(val body: String, val envelope: String)

    val boxKey: CloudVectors.Key = CloudVectors.key(json.o("boxKey"))
    val series: List<String> = json.strings("series")
    val tiles: List<Tile> = json.getValue("tiles").jsonArray.map { tile(it.jsonObject) }
    val forged: Tile = tile(json.o("forged"))
    val laid: List<Laid> = json.getValue("laid").jsonArray.map {
        val o = it.jsonObject
        Laid(o.strings("of"), o.s("tileId"), o.s("etag"), o.getValue("startMs").jsonPrimitive.long, o.getValue("partial").jsonPrimitive.boolean, o.s("data"))
    }
    val tilesGet: Exchange = json.o("tilesGet").let { Exchange(it.s("body"), it.s("envelope")) }
    val tilesEnd: Exchange = json.o("tilesEnd").let { Exchange(it.s("body"), it.s("envelope")) }
    val have: Map<String, List<String>> = json.o("have").mapValues { (_, v) -> v.jsonArray.map { it.jsonPrimitive.content } }

    fun envelope(t: Tile): CloudWire.Envelope = CloudWire.Envelope.decode(bytesFromHex(t.envelope))

    fun body(name: String): CloudTiles.Tiles {
        val t = tiles.firstOrNull { it.name == name } ?: error("no tile $name")
        return CloudTiles.Tiles.from(bytesFromHex(t.body))
    }

    private fun tile(o: JsonObject): Tile = Tile(
        o.s("name"), o.s("tileId"), o.s("etag"), o.getValue("startMs").jsonPrimitive.long, o.getValue("points").jsonPrimitive.int,
        o.getValue("partial").jsonPrimitive.boolean, o.getValue("seq").jsonPrimitive.content.toULong(), o.s("body"), o.s("sig"),
        o.s("envelope"), o.s("frame"),
    )

    companion object {
        fun load(): CloudTileVectors = CloudTileVectors(parse("cloud-tile-vectors.json"))
    }
}

/** ES256 over the signed input, as the box signs. The phone never signs; only tests do. */
fun cloudSign(key: P256.SigningKey, home: String, t: String, b: ByteArray): ByteArray = key.sign(CloudWire.signedInput(home, t, b))
