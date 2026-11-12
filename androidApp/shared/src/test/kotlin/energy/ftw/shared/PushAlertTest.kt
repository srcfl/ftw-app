package energy.ftw.shared

import energy.ftw.shared.checks.TestCbor
import energy.ftw.shared.checks.hex
import energy.ftw.shared.checks.hexBytes
import energy.ftw.shared.crypto.P256
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.security.MessageDigest
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The twin of PushAlertTests.swift, test for test. The push check against
 * srcfl/ftw's own vectors: every case in push-vectors.json, as the Go
 * reference reads it, and every message in cloud-vectors.json for the
 * envelope and the bytes a signature covers. Then the edges the vectors do
 * not reach, signed here with the vector box key.
 */
class PushAlertTest {
    /** cloud-vectors.json, FTWSharedTests' copy: the keys and the messages. */
    private class CloudFile(val boxD: String, val boxPk: String, val home: String, val servicePk: String, val messages: List<Message>) {
        class Message(val name: String, val signer: String, val t: String, val body: String, val signedInputSha256: String, val sig: String, val envelope: String)

        companion object {
            val file: CloudFile by lazy {
                val root = Json.parseToJsonElement(VectorFiles.text("cloud-vectors.json")).jsonObject
                fun JsonObject.s(k: String) = (getValue(k) as JsonPrimitive).content
                val box = root.getValue("boxKey").jsonObject
                CloudFile(
                    box.s("d"), box.s("pk"), box.s("home"), root.getValue("serviceKey").jsonObject.s("pk"),
                    root.getValue("messages").jsonArray.map {
                        val m = it.jsonObject
                        Message(m.s("name"), m.s("signer"), m.s("t"), m.s("body"), m.s("signedInputSha256"), m.s("sig"), m.s("envelope"))
                    },
                )
            }
        }
    }

    // The Go side's vectors

    @Test
    fun everyPushVectorReadsAsTheGoReferenceReadsIt() {
        val file = VectorFiles.push
        assertEquals(28, file.cases.size)
        for (c in file.cases) {
            val fromJson = file.read(c)
            // The platform may hand over the ftw part already parsed: both roads agree.
            val ftw = (Json.parseToJsonElement(c.payload) as JsonObject)[PushAlert.KEY]
            val fromParsed = PushAlert.read(ftw, { file.keys[it] }, file.offset(c), c.nowMs)
            assertEquals(fromJson, fromParsed, c.name)
            file.check(c, fromJson)
        }
    }

    /**
     * Every envelope parses, its body is the bytes carried, the signed input
     * hashes as Go's does, and each signature verifies with its signer's key
     * and with no other.
     */
    @Test
    fun everyCloudMessageVerifiesOverTheBytesItCarries() {
        val file = CloudFile.file
        val keys = mapOf("box" to hexBytes(file.boxPk), "service" to hexBytes(file.servicePk))
        assertEquals(27, file.messages.size)
        for (m in file.messages) {
            val env = assertNotNull(PushAlert.Envelope.parse(hexBytes(m.envelope)), m.name)
            assertEquals(m.t, env.t, m.name)
            assertEquals(m.body, env.b.hex, m.name)
            assertEquals(m.sig, env.sig.hex, m.name)
            val input = PushCbor.signedInput(file.home, env.t, env.b)
            assertEquals(m.signedInputSha256, MessageDigest.getInstance("SHA-256").digest(input).hex, m.name)
            for ((signer, pk) in keys) {
                assertEquals(signer == m.signer, PushAlert.verify(pk, file.home, env), "${m.name} with the $signer key")
            }
            // Signed for another home, never valid.
            keys[m.signer]?.let { assertFalse(PushAlert.verify(it, "aaaaaaaaaaaaaaaaaaaaaaaaaa", env), m.name) }
            // The strict reader takes every body the box sends.
            PushCbor.decode(env.b)
        }
    }

    /**
     * The three events of the shared vectors, delivered fresh, read as
     * events, and session complete carries its energy. Swift also checks
     * PushText's words for it here; they come with the port of PushText.
     */
    @Test
    fun theSharedEventsReadAsEvents() {
        val file = CloudFile.file
        val pk = hexBytes(file.boxPk)
        for (m in file.messages.filter { it.t == "event" }) {
            val env = assertNotNull(PushAlert.Envelope.parse(hexBytes(m.envelope)))
            val ev = assertNotNull(PushAlert.Event.parse(env.b))
            val now = assertNotNull(ev.wallMs) + 1_200
            val a = PushAlert.read(payload(file.home, hexBytes(m.envelope)), { if (it == file.home) pk else null }, nowMs = now)
            assertEquals(PushAlert.Verdict.EVENT, a.verdict, m.name)
            assertEquals(ev.kind, a.kind)
            assertEquals("j3HZORNCWHs", a.lp)
            assertEquals("DUYWWQmn-Xg", a.src)
            assertContentEquals(ByteArray(16) { 0xb0.toByte() }, a.boot)
            if (ev.kind == PushKind.CHARGING_SESSION_COMPLETE) {
                assertEquals(mapOf("kwh" to "18.4"), a.args)
            }
        }
    }

    // Edges, signed here with the vector box

    private companion object {
        val boxKey: P256.SigningKey by lazy { P256.SigningKey(hexBytes(CloudFile.file.boxD)) }
        const val HOME = "fjzyr67buzpyncqmjliwgezvde"
        val pk: ByteArray get() = boxKey.publicKey
        const val WALL: Long = 1_791_820_800_000

        fun body(extra: List<Pair<String, TestCbor>> = emptyList(), drop: Set<String> = emptySet(), kind: String = PushKind.CHARGING_CONNECTED): ByteArray {
            val fields = mutableListOf(
                "seq" to TestCbor.U(9u), "boot" to TestCbor.B(ByteArray(16) { 0xb0.toByte() }), "uptimeMs" to TestCbor.U(71_000u),
                "wallMs" to TestCbor.U(WALL.toULong()), "eventId" to TestCbor.T("Q2ZrMjR0dzVh"), "kind" to TestCbor.T(kind),
                "severity" to TestCbor.T("info"), "args" to TestCbor.M(emptyList()), "lp" to TestCbor.T("j3HZORNCWHs"),
            )
            fields.removeAll { it.first in drop || extra.any { e -> e.first == it.first } }
            return TestCbor.M(fields + extra).encoded
        }

        fun envelope(body: ByteArray, t: String = "event", home: String = HOME): ByteArray {
            val sig = boxKey.sign(PushCbor.signedInput(home, t, body))
            return TestCbor.M(listOf("b" to TestCbor.B(body), "t" to TestCbor.T(t), "sig" to TestCbor.B(sig))).encoded
        }

        fun payload(home: String = HOME, event: ByteArray? = null, kind: String? = null): ByteArray {
            val ftw = buildString {
                append("""{"v":1,"home":"$home"""")
                if (event != null) append(""","event":"${Base64.getEncoder().encodeToString(event)}"""")
                if (kind != null) append(""","kind":"$kind"""")
                append("}")
            }
            val aps = """{"alert":{"title-loc-key":"push.title","loc-key":"push.generic"},"mutable-content":1,"sound":"default"}"""
            return """{"aps":$aps,"ftw":$ftw}""".encodeToByteArray()
        }

        fun read(env: ByteArray, nowMs: Long = WALL + 1_200, kind: String? = null): PushAlert =
            PushAlert.read(payload(event = env, kind = kind), { if (it == HOME) pk else null }, nowMs = nowMs)
    }

    @Test
    fun aFreshSignedEventReads() {
        val a = read(envelope(body()))
        assertEquals(PushAlert.Verdict.EVENT, a.verdict)
        assertEquals(WALL, a.atMs)
        assertEquals(9uL, a.seq)
        assertNull(a.src)
    }

    /** Access news is for owners only. A box sends it as a `notice`; as an `event` it also reaches viewers, so it reads as generic. */
    @Test
    fun accessNewsAsAnEventIsGeneric() {
        for (kind in PushKind.notices) {
            assertEquals(PushAlert.Verdict.GENERIC, read(envelope(body(kind = kind))).verdict, kind)
        }
    }

    /** Unknown keys are a newer box, not a fault. */
    @Test
    fun unknownKeysAreIgnored() {
        assertEquals(PushAlert.Verdict.EVENT, read(envelope(body(listOf("later" to TestCbor.M(listOf("x" to TestCbor.U(1u))))))).verdict)
    }

    /** A field of the wrong type is not the event that was meant. */
    @Test
    fun aFieldOfTheWrongTypeIsGeneric() {
        for (extra in listOf(
            "seq" to TestCbor.T("9"), "wallMs" to TestCbor.T("now"), "kind" to TestCbor.B(byteArrayOf(1)),
            "args" to TestCbor.M(listOf("kwh" to TestCbor.U(18u))), "lp" to TestCbor.U(1u), "ts" to TestCbor.Neg(ULong.MAX_VALUE),
        )) {
            assertEquals(PushAlert.Verdict.GENERIC, read(envelope(body(listOf(extra)))).verdict, extra.first)
        }
    }

    /** The box clock anchors the event; the phone's bounds it. */
    @Test
    fun theClockRules() {
        val b = body()
        assertEquals(PushAlert.Verdict.EVENT, read(envelope(b), nowMs = WALL - 2_000).verdict)
        assertEquals(PushAlert.Verdict.GENERIC, read(envelope(b), nowMs = WALL - 2_001).verdict)
        assertEquals(WALL - 2_000, read(envelope(b), nowMs = WALL - 2_000).atMs)
        assertEquals(PushAlert.Verdict.EVENT, read(envelope(b), nowMs = WALL + 600_000).verdict)
        assertEquals(PushAlert.Verdict.GENERIC, read(envelope(b), nowMs = WALL + 600_001).verdict)
        // The event's own time, when earlier, is when it happened.
        val held = body(listOf("ts" to TestCbor.U((WALL - 30_000).toULong())))
        assertEquals(WALL - 30_000, read(envelope(held)).atMs)
        assertEquals(PushAlert.Verdict.GENERIC, read(envelope(held), nowMs = WALL + 570_001).verdict)
        // No wall clock, no anchor.
        assertEquals(PushAlert.Verdict.GENERIC, read(envelope(body(drop = setOf("wallMs")))).verdict)
    }

    /** The service's kind beside an event, or the box signing the one kind only the service may send, is generic. */
    @Test
    fun onlyTheServiceSaysUnreachableAndOnlyAlone() {
        assertEquals(PushAlert.Verdict.GENERIC, read(envelope(body()), kind = PushKind.BOX_UNREACHABLE).verdict)
        assertEquals(PushAlert.Verdict.GENERIC, read(envelope(body(kind = PushKind.BOX_UNREACHABLE))).verdict)
        val alone = PushAlert.read(payload(kind = PushKind.BOX_UNREACHABLE), { null }, nowMs = WALL)
        assertEquals(PushAlert.Verdict.UNREACHABLE, alone.verdict)
        assertTrue(alone.kind.isEmpty() && alone.args.isEmpty())
    }

    /** Another type of message, signed by the same box, is not an event. */
    @Test
    fun onlyAnEventIsAnEvent() {
        assertEquals(PushAlert.Verdict.GENERIC, read(envelope(body(), t = "hb")).verdict)
    }

    @Test
    fun aPayloadThatIsNotOursIsGenericWithoutAHome() {
        for (json in listOf(
            """{"aps":{}}""", """{"ftw":{"v":2,"home":"x"}}""", """{"ftw":{"v":true,"home":"x"}}""", """{"ftw":{"v":1,"home":7}}""",
            """{"ftw":{"v":1,"home":"x","event":"not base64!"}}""", """{"ftw":null}""", "[]", "nonsense",
        )) {
            val a = PushAlert.read(json.encodeToByteArray(), { pk }, nowMs = WALL)
            assertEquals(PushAlert(PushAlert.Verdict.GENERIC, home = ""), a, json)
        }
    }

    /** The envelope's shape is checked byte by byte. */
    @Test
    fun theEnvelopeIsStrict() {
        val b = body()
        val sig = boxKey.sign(PushCbor.signedInput(HOME, "event", b))
        val good = TestCbor.M(listOf("b" to TestCbor.B(b), "t" to TestCbor.T("event"), "sig" to TestCbor.B(sig))).encoded
        assertNotNull(PushAlert.Envelope.parse(good))
        // t as bytes, b as text, no sig, an empty t.
        assertNull(PushAlert.Envelope.parse(TestCbor.M(listOf("b" to TestCbor.B(b), "t" to TestCbor.B("event".encodeToByteArray()), "sig" to TestCbor.B(sig))).encoded))
        assertNull(PushAlert.Envelope.parse(TestCbor.M(listOf("b" to TestCbor.T("x"), "t" to TestCbor.T("event"), "sig" to TestCbor.B(sig))).encoded))
        assertNull(PushAlert.Envelope.parse(TestCbor.M(listOf("b" to TestCbor.B(b), "t" to TestCbor.T("event"))).encoded))
        assertNull(PushAlert.Envelope.parse(TestCbor.M(listOf("b" to TestCbor.B(b), "t" to TestCbor.T(""), "sig" to TestCbor.B(sig))).encoded))
        // A byte after the value, a key twice, an indefinite length.
        assertNull(PushAlert.Envelope.parse(good + 0))
        assertNull(PushAlert.Envelope.parse(TestCbor.M(listOf("b" to TestCbor.B(b), "t" to TestCbor.T("event"), "t" to TestCbor.T("event"), "sig" to TestCbor.B(sig))).encoded))
        val indefinite = good.copyOf().also { it[0] = 0xbf.toByte() }
        assertNull(PushAlert.Envelope.parse(indefinite + 0xff.toByte()))
        // Truncated anywhere.
        for (n in 0 until good.size) {
            assertNull(PushAlert.Envelope.parse(good.copyOf(n)))
        }
    }

    @Test
    fun aKeyThatIsNotAPointIsGeneric() {
        val env = envelope(body())
        for (key in listOf(ByteArray(0), pk.copyOfRange(1, 65), byteArrayOf(2) + pk.copyOfRange(1, 33), ByteArray(65) { 4 })) {
            val a = PushAlert.read(payload(event = env), { key }, nowMs = WALL + 1_200)
            assertEquals(PushAlert.Verdict.GENERIC, a.verdict)
        }
    }
}
