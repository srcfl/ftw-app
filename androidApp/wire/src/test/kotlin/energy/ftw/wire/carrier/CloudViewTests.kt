package energy.ftw.wire.carrier

import energy.ftw.shared.SourceState
import energy.ftw.shared.crypto.P256
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.encodeCbor
import energy.ftw.wire.support.bytesFromHex
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// The freshness cases from srcfl/ftw docs/protocol-cloud.md, as
// go/protocol/cloudwire/view_test.go runs them, against CloudView. Times are
// ms on one clock unless a case moves the box's. Rule N with 100 ms in
// transit unless stated. The box signs with the golden vectors' box key.
// The twin of CloudViewTests.swift; the view is immutable here, so each
// accepted message gives the next view.

private const val TRANSIT: Long = 100
private const val HOUR: Long = 3_600_000

/**
 * A box that signs what it sends. [start] is the phone time at which its
 * uptime was zero; [clockLead] moves its wall clock against the phone's.
 */
class FakeCloudBox(boot: Int) {
    val key: P256.SigningKey
    val home: String
    val pk: ByteArray
    var boot: ByteArray = ByteArray(CloudWire.BOOT_BYTES) { boot.toByte() }
    var seq: ULong = 0uL
    var start: Long = 1_000_000
    var clockLead: Long = 0
    var noClock: Boolean = false

    init {
        val v = CloudVectors.load()
        key = v.boxSigner()
        home = v.home
        pk = bytesFromHex(v.boxKey.pk)
    }

    fun header(at: Long): List<Pair<String, Cbor>> {
        seq += 1uL
        val h = mutableListOf("seq" to Cbor.Unsigned(seq), "boot" to Cbor.Bytes(boot), "uptimeMs" to Cbor.int(at - start))
        if (!noClock) h += "wallMs" to Cbor.int(at + clockLead)
        return h
    }

    fun seal(t: String, body: List<Pair<String, Cbor>>): CloudWire.Envelope {
        val b = encodeCbor(CloudWire.deterministic(Cbor.map(body)))
        return CloudWire.Envelope(t, b, cloudSign(key, home, t, b))
    }

    /** A full live with one source "m", S = 10 s, read [age] ms before [at]. */
    fun fullLive(at: Long, age: Long, state: String = "live", srcRev: ULong = 1uL): CloudWire.Envelope {
        val h = header(at)
        val m = Cbor.map("kind" to Cbor.Text("driver"), "state" to Cbor.Text(state), "lastOkMs" to Cbor.int(at - start - age), "staleAfterMs" to Cbor.int(10_000))
        return seal(
            CloudWire.MSG_LIVE,
            h + listOf(
                "fields" to Cbor.map("2" to Cbor.int(1000), "1" to Cbor.int(0)),
                "fieldSources" to Cbor.map("2" to Cbor.Array(listOf(Cbor.Text("m")))),
                "sources" to Cbor.map("m" to m),
                "srcRev" to Cbor.Unsigned(srcRev),
                "ages" to Cbor.map("m" to Cbor.int(age)),
                "dispatchBlockedBy" to Cbor.Array(emptyList()),
            ),
        )
    }

    fun hb(at: Long, age: Long, srcRev: ULong = 1uL, liveSeq: ULong, lpSeq: ULong = 0uL): CloudWire.Envelope {
        val h = header(at)
        return seal(
            CloudWire.MSG_HB,
            h + listOf(
                "clock" to Cbor.Text("ntp"), "srcRev" to Cbor.Unsigned(srcRev), "liveSeq" to Cbor.Unsigned(liveSeq),
                "lpSeq" to Cbor.Unsigned(lpSeq), "ages" to Cbor.map("m" to Cbor.int(age)),
            ),
        )
    }

    /** A message the service drops: it only uses up a seq. */
    fun dropped(at: Long) {
        header(at)
    }

    fun view(): CloudView = CloudView(home, pk)
}

private fun source(v: CloudView, at: Long): SourceState? = v.grade(at).sources["m"]

/** The header of an hb the box signs at [at], as the phone decodes it. */
private fun header(box: FakeCloudBox, at: Long): CloudWire.Header {
    val h = box.header(at)
    return CloudWire.Header.from(box.seal(CloudWire.MSG_HB, h).b)
}

private fun refused(block: () -> Unit): CloudView.AcceptError = assertFailsWith<CloudView.AcceptError> { block() }

class CloudViewTests {
    // 1. A quiet live source stays live.
    @Test
    fun aQuietLiveSourceStaysLive() {
        val box = FakeCloudBox(1)
        var v = box.view()
        val t0 = 2_000_000L
        v = v.accept(box.fullLive(t0, age = 1_000), t0 + TRANSIT)
        for (at in (t0 + 5_000)..(t0 + 120_000) step 5_000) {
            v = v.accept(box.hb(at, age = 4_500, liveSeq = 1uL), at + TRANSIT)
            for (probe in (at + TRANSIT) until (at + 5_000 + TRANSIT) step 500) {
                val g = v.grade(probe)
                assertEquals(SourceState.LIVE, g.sources["m"], "at $probe")
                assertEquals(SourceState.LIVE, g.fields["2"], "at $probe")
                assertEquals(SourceState.LIVE, g.fields["1"], "at $probe")
            }
        }
    }

    // 2. A dead uplink ages on time.
    @Test
    fun aDeadUplinkAgesOnTime() {
        val box = FakeCloudBox(1)
        var v = box.view()
        val t0 = 2_000_000L
        v = v.accept(box.fullLive(t0, age = 1_000), t0 + TRANSIT)
        val last = t0 + 5_000
        v = v.accept(box.hb(last, age = 2_000, liveSeq = 1uL), last + TRANSIT)
        // The send time is the box's wallMs, so t counts from `last`.
        assertEquals(SourceState.LIVE, source(v, last + 8_000))
        assertEquals(SourceState.LAGGING, source(v, last + 8_001))
        assertEquals(SourceState.LAGGING, source(v, last + 18_000))
        assertEquals(SourceState.STALE, source(v, last + 18_001))
        assertEquals(SourceState.STALE, source(v, last + 58_000))
        assertEquals(SourceState.DOWN, source(v, last + 58_001))
    }

    // 3. A replay ages out, and a phone that holds newer drops it.
    @Test
    fun aReplayAgesOut() {
        val box = FakeCloudBox(1)
        val t0 = 2_000_000L
        val live = box.fullLive(t0, age = 1_000)
        val hb = box.hb(t0 + 5_000, age = 2_000, liveSeq = 1uL)

        var fresh = box.view()
        fresh = fresh.accept(live, t0 + HOUR)
        fresh = fresh.accept(hb, t0 + HOUR + 10)
        assertEquals(SourceState.DOWN, source(fresh, t0 + HOUR + 20))
        assertEquals(SourceState.DOWN, fresh.grade(t0 + HOUR + 20).fields["2"])

        var current = box.view()
        current = current.accept(live, t0 + TRANSIT)
        current = current.accept(hb, t0 + 5_000 + TRANSIT)
        val c = current
        assertEquals(CloudView.AcceptError.NotNewer, refused { c.accept(live, t0 + HOUR) })
        assertEquals(CloudView.AcceptError.NotNewer, refused { c.accept(hb, t0 + HOUR) })
    }

    // 4. A withheld table goes stale until it arrives.
    @Test
    fun aWithheldTableGoesStale() {
        val box = FakeCloudBox(1)
        var v = box.view()
        val t0 = 2_000_000L
        v = v.accept(box.fullLive(t0, age = 1_000), t0 + TRANSIT)
        box.fullLive(t0 + 3_000, age = 12_000, state = "lagging", srcRev = 2uL) // dropped by the service
        v = v.accept(box.hb(t0 + 5_000, age = 1_000, srcRev = 2uL, liveSeq = 2uL), t0 + 5_000 + TRANSIT)
        assertEquals(SourceState.STALE, source(v, t0 + 5_200))
        // The next full live brings revision 2, and the box's own grade.
        v = v.accept(box.fullLive(t0 + 6_000, age = 15_000, state = "lagging", srcRev = 2uL), t0 + 6_000 + TRANSIT)
        assertEquals(SourceState.LAGGING, source(v, t0 + 6_200))
        assertEquals(2uL, v.srcRev)
    }

    // 17. A late table still counts: a live without its table overtakes the
    // one that carries it, as a datagram over QUIC.
    @Test
    fun aLateTableStillCounts() {
        val box = FakeCloudBox(1)
        var v = box.view()
        val t0 = 2_000_000L
        v = v.accept(box.fullLive(t0, age = 1_000), t0 + TRANSIT)
        val withTable = box.fullLive(t0 + 3_000, age = 1_000, srcRev = 2uL)
        val h = box.header(t0 + 4_000)
        val overtaking = box.seal(
            CloudWire.MSG_LIVE,
            h + listOf(
                "fields" to Cbor.map("2" to Cbor.int(1200), "1" to Cbor.int(0)),
                "srcRev" to Cbor.Unsigned(2uL),
                "ages" to Cbor.map("m" to Cbor.int(1_000)),
            ),
        )
        v = v.accept(overtaking, t0 + 4_000 + TRANSIT)
        assertEquals(SourceState.STALE, source(v, t0 + 4_200))
        v = v.accept(withTable, t0 + 4_300)
        assertEquals(SourceState.LIVE, source(v, t0 + 4_400))
        assertEquals(1200L, v.live?.fields?.get("2"), "the late live moved the values back")
        val held = v
        assertEquals(CloudView.AcceptError.NotNewer, refused { held.accept(withTable, t0 + 4_500) })
    }

    // 5. No anchor, never live.
    @Test
    fun noAnchorIsNeverLive() {
        val box = FakeCloudBox(1)
        box.noClock = true
        var v = box.view()
        val t0 = 2_000_000L
        v = v.accept(box.fullLive(t0, age = 1_000), t0 + TRANSIT)
        v = v.accept(box.hb(t0 + 5_000, age = 500, liveSeq = 1uL), t0 + 5_000 + TRANSIT)
        val g = v.grade(t0 + 5_200)
        assertFalse(g.anchored)
        assertNull(g.ageMs)
        assertNull(v.anchorSentMs(t0 + 5_200))
        assertEquals(SourceState.STALE, g.sources["m"])
        assertEquals(mapOf("1" to SourceState.STALE, "2" to SourceState.STALE), g.fields)
    }

    // 6. A fast box clock loses rule N, for the rest of the boot.
    @Test
    fun aFastBoxClockLosesRuleN() {
        val box = FakeCloudBox(1)
        box.clockLead = 3_000
        var v = box.view()
        val t0 = 2_000_000L
        v = v.accept(box.fullLive(t0, age = 1_000), t0 + TRANSIT)
        val g = v.grade(t0 + 200)
        assertFalse(g.anchored)
        assertNotEquals(SourceState.LIVE, g.sources["m"])
        box.clockLead = 0
        v = v.accept(box.hb(t0 + 5_000, age = 500, liveSeq = 1uL), t0 + 5_000 + TRANSIT)
        assertFalse(v.grade(t0 + 5_200).anchored, "rule N came back within the boot")
    }

    // 7. A small clock lead gains nothing.
    @Test
    fun aSmallClockLeadGainsNothing() {
        val box = FakeCloudBox(1)
        box.clockLead = 1_500
        var v = box.view()
        val t0 = 2_000_000L
        v = v.accept(box.fullLive(t0, age = 2_000), t0 + TRANSIT)
        // The send time is the arrival, t0+100: age 2000 + t reaches S at
        // t0+8100, not 1.5 s later.
        assertEquals(t0 + TRANSIT, v.anchorSentMs(t0 + 200))
        assertEquals(SourceState.LIVE, source(v, t0 + 8_100))
        assertEquals(SourceState.LAGGING, source(v, t0 + 8_101))
    }

    // 8. A changed byte is dropped.
    @Test
    fun aChangedByteIsDropped() {
        val box = FakeCloudBox(1)
        val v = box.view()
        val env = box.fullLive(2_000_000, age = 1_000)
        val b = env.b.also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        val changed = env.copy(b = b)
        assertEquals(CloudView.AcceptError.Signature, refused { v.accept(changed, 2_000_100) })
        // Kept from the Swift test, but it cannot fail here: the view is
        // immutable, and a refused accept hands back no view to hold. That
        // the view is unchanged is structural now, not tested.
        assertTrue(v.live == null && v.boot == null)
    }

    // 9 and 10. A dropped live or a held-back lp goes stale.
    @Test
    fun aDroppedLiveAndAHeldBackLPGoStale() {
        val box = FakeCloudBox(1)
        var v = box.view()
        val t0 = 2_000_000L
        v = v.accept(box.fullLive(t0, age = 1_000), t0 + TRANSIT)
        val h = box.header(t0 + 10)
        val car = Cbor.map("id" to Cbor.Text("lp1"), "src" to Cbor.Text("m"), "plugged" to Cbor.Bool(true), "socPermille" to Cbor.int(430))
        v = v.accept(box.seal(CloudWire.MSG_LP, h + listOf("loadpoints" to Cbor.Array(listOf(car)))), t0 + 10 + TRANSIT)
        assertEquals(SourceState.LIVE, v.grade(t0 + 200).loadpoints["lp1"])
        val heldLive = box.seq - 1uL
        val heldLP = box.seq
        box.dropped(t0 + 3_000) // live
        box.dropped(t0 + 3_100) // lp
        v = v.accept(box.hb(t0 + 5_000, age = 1_000, liveSeq = heldLive + 2uL, lpSeq = heldLP + 2uL), t0 + 5_000 + TRANSIT)
        val g = v.grade(t0 + 5_200)
        assertEquals(SourceState.LIVE, g.sources["m"])
        assertEquals(mapOf("1" to SourceState.STALE, "2" to SourceState.STALE), g.fields)
        assertEquals(mapOf("lp1" to SourceState.STALE), g.loadpoints)
    }

    // 11. The byte budget runs out: the box stops sending live and hb, and
    //     the data ages as in case 2.
    @Test
    fun aSpentByteBudgetAgesLikeADeadUplink() {
        val box = FakeCloudBox(1)
        var v = box.view()
        val t0 = 2_000_000L
        v = v.accept(box.fullLive(t0, age = 1_000), t0 + TRANSIT)
        val last = t0 + 30_000
        for (at in (t0 + 5_000)..last step 5_000) {
            v = v.accept(box.hb(at, age = 4_500, liveSeq = 1uL), at + TRANSIT)
        }
        assertEquals(SourceState.LIVE, source(v, last + 5_500))
        assertEquals(SourceState.LAGGING, source(v, last + 5_501))
        assertEquals(SourceState.STALE, source(v, last + 15_501))
        assertEquals(SourceState.DOWN, source(v, last + 55_501))
        // The mode has no source and goes stale after 2H = 10 s.
        assertEquals(SourceState.LIVE, v.grade(last + 10_000).fields["1"])
        assertEquals(SourceState.STALE, v.grade(last + 10_001).fields["1"])
    }

    // 12. A reboot clears the old table.
    @Test
    fun aRebootClearsTheOldTable() {
        val x = FakeCloudBox(1)
        var v = x.view()
        val t0 = 2_000_000L
        v = v.accept(x.fullLive(t0, age = 1_000, srcRev = 9uL), t0 + TRANSIT)

        val y = FakeCloudBox(2)
        y.start = t0 + 30_000
        y.fullLive(t0 + 60_000, age = 1_000, srcRev = 3uL) // dropped
        v = v.accept(y.hb(t0 + 61_000, age = 1_000, srcRev = 3uL, liveSeq = 1uL), t0 + 61_000 + TRANSIT)
        val g = v.grade(t0 + 61_200)
        assertTrue(g.anchored)
        assertTrue(g.sources.isEmpty() && g.fields.isEmpty())
        assertContentEquals(y.boot, v.boot)
        assertTrue(v.live == null && v.srcRev == 0uL)
        // An older message from boot X can no longer take the view back.
        val held = v
        assertEquals(CloudView.AcceptError.NotNewer, refused { held.accept(x.hb(t0 + 1_000, age = 1_000, srcRev = 9uL, liveSeq = 1uL), t0 + 61_300) })
        assertContentEquals(y.boot, v.boot)
    }

    // 13. Rule U drift counts against freshness, and the anchor lapses.
    @Test
    fun ruleUDriftCountsAgainstFreshness() {
        val box = FakeCloudBox(1)
        box.noClock = true
        var v = box.view()
        val learned = 2_000_000L
        v = v.learnOffset(box.boot, phoneMs = learned, uptimeMs = learned - box.start)

        val at = learned + 10 * HOUR
        v = v.accept(box.fullLive(at, age = 0), at + TRANSIT)
        // The margin is 3.6 s: a reading sent with age 0 reaches S 3.6 s early.
        assertEquals(SourceState.LIVE, source(v, at + 6_400))
        assertEquals(SourceState.LAGGING, source(v, at + 6_401))
        assertEquals(10_000L, v.grade(at + 6_400).ageMs)
        assertFalse(v.grade(learned + CloudView.RULE_U_LIFETIME_MS + 1).anchored, "rule U outlived its 24 hours")
    }

    // 14. A snapshot with mixed seq.
    @Test
    fun aSnapshotWithMixedSeq() {
        val box = FakeCloudBox(1)
        var v = box.view()
        val t0 = 2_000_000L
        box.seq = 4uL
        val h = box.header(t0)
        val prices = box.seal(CloudWire.MSG_PRICES, h + listOf("zone" to Cbor.Text("SE3"), "spotMinor" to Cbor.Array(listOf(Cbor.int(42), Cbor.Null))))
        box.seq = 2989uL
        v = v.accept(box.fullLive(t0 + 10, age = 1_000), t0 + 20)
        box.seq = 2999uL
        v = v.accept(box.fullLive(t0 + 20, age = 1_000), t0 + 30)
        v = v.accept(prices, t0 + 40)
        assertEquals(3000uL, v.live?.header?.seq)
        assertEquals(5uL, v.prices?.header?.seq)
        assertEquals(listOf(42L, null), v.prices?.spotMinor)
    }

    // 15. An event replayed two hours late is anchored two hours old, past
    //     the ten minutes an alert may be for its own text and buttons, and a
    //     second copy of it is dropped.
    @Test
    fun anOldAlertIsTwoHoursOld() {
        val box = FakeCloudBox(1)
        var v = box.view()
        val sent = 2_000_000L
        val h = box.header(sent)
        val event = box.seal(CloudWire.MSG_EVENT, h + listOf("eventId" to Cbor.Text("e1"), "kind" to Cbor.Text("driver.offline"), "src" to Cbor.Text("m")))
        val arrival = sent + 2 * HOUR
        val trusted = assertNotNull(v.sentMs(CloudWire.Header.from(event.b), arrival))
        assertEquals(2 * HOUR, arrival - trusted)
        assertTrue(arrival - trusted > 10 * 60_000)
        v = v.accept(event, arrival)
        val held = v
        assertEquals(CloudView.AcceptError.NotNewer, refused { held.accept(event, arrival + 1) })

        box.noClock = true
        val unanchored = box.header(sent)
        assertNull(v.sentMs(CloudWire.Header.from(box.seal(CloudWire.MSG_EVENT, unanchored).b), arrival))
    }

    // 16. The box's state wins.
    @Test
    fun theBoxStateWins() {
        val box = FakeCloudBox(1)
        var v = box.view()
        val t0 = 2_000_000L
        v = v.accept(box.fullLive(t0, age = 0, state = "down"), t0 + TRANSIT)
        assertEquals(SourceState.DOWN, source(v, t0 + 1_000))
    }

    @Test
    fun theHeartbeatIsClamped() {
        fun table(stale: List<Long>): Map<String, CloudWire.Source> =
            stale.withIndex().associate { (i, s) -> "s$i" to CloudWire.Source("driver", SourceState.LIVE, 0, s) }
        assertEquals(15_000L, CloudView.heartbeat(emptyMap()))
        assertEquals(5_000L, CloudView.heartbeat(table(listOf(10_000))))
        assertEquals(2_000L, CloudView.heartbeat(table(listOf(1_000))))
        assertEquals(15_000L, CloudView.heartbeat(table(listOf(120_000, 0))))
    }

    @Test
    fun theGoldenSnapshotGradesThroughTheView() {
        val vectors = CloudVectors.load()
        val grantKey = bytesFromHex(vectors.grantKey)
        val meter = CloudWire.sourceId(grantKey, "p1meter")
        val inverter = CloudWire.sourceId(grantKey, "sungrow")
        val charger = CloudWire.sourceId(grantKey, "easee")
        val garage = CloudWire.loadpointId(grantKey, "garage")
        val wall = 1_791_820_800_000L

        var v = CloudView(vectors.home, bytesFromHex(vectors.boxKey.pk))
        for (name in listOf("live full", "live delta", "lp", "prices", "hb")) {
            val env = vectors.envelope(name)
            val wallMs = assertNotNull(CloudWire.Header.from(env.b).wallMs)
            v = v.accept(env, wallMs + TRANSIT)
        }
        val hbSent = wall + 9_020
        assertEquals(hbSent, v.anchorSentMs(hbSent + TRANSIT))
        val g = v.grade(hbSent + TRANSIT)
        assertTrue(g.anchored && g.ageMs == TRANSIT)
        // The charger has no age in hb, so it keeps the box's lagging.
        assertEquals(mapOf(meter to SourceState.LIVE, inverter to SourceState.LIVE, charger to SourceState.LAGGING), g.sources)
        assertEquals(
            mapOf(
                "1" to SourceState.LIVE, "2" to SourceState.LIVE, "3" to SourceState.LIVE, "4" to SourceState.LIVE,
                "5" to SourceState.LIVE, "6" to SourceState.LAGGING, "10" to SourceState.LAGGING,
            ),
            g.fields,
        )
        assertEquals(mapOf(garage to SourceState.LAGGING), g.loadpoints)
        // The delta carried no table, so the full live's still holds.
        assertTrue(v.live?.header?.seq == 4uL && v.live?.fields?.get("2") == 1795L)
        assertTrue(v.srcRev == 1uL && v.fieldSources["6"] == listOf(charger, inverter, meter))
        assertTrue(v.prices?.zone == "SE3" && v.hb?.lpSeq == 5uL && v.lp?.controlRev == 812uL)
        // The meter's 1.4 s reading reaches its 10 s at hb + 8.6 s.
        assertEquals(SourceState.LIVE, v.grade(hbSent + 8_600).sources[meter])
        assertEquals(SourceState.LAGGING, v.grade(hbSent + 8_601).sources[meter])
    }

    @Test
    fun whatThePhoneNeverReadsIsRefused() {
        val vectors = CloudVectors.load()
        val v = CloudView(vectors.home, bytesFromHex(vectors.boxKey.pk))
        for (name in listOf("hello", "roster", "bye")) {
            val env = vectors.envelope(name)
            assertEquals(CloudView.AcceptError.NotAClass(env.t), refused { v.accept(env, 0) })
        }
        // Signed for this home by another key, or for another home by this
        // key: the signature fails either way.
        val other = CloudView("aaaaaaaaaaaaaaaaaaaaaaaaaa", bytesFromHex(vectors.boxKey.pk))
        assertEquals(CloudView.AcceptError.Signature, refused { other.accept(vectors.envelope("hb"), 0) })
        val service = CloudView(vectors.home, bytesFromHex(vectors.serviceKey.pk))
        assertEquals(CloudView.AcceptError.Signature, refused { service.accept(vectors.envelope("hb"), 0) })
    }

    @Test
    fun aBodyThatDoesNotDecodeChangesNothing() {
        val x = FakeCloudBox(1)
        var v = x.view()
        val t0 = 2_000_000L
        v = v.accept(x.fullLive(t0, age = 1_000), t0 + TRANSIT)
        val before = v.grade(t0 + 200)

        // Signed by the box, from a later boot, with a field that is text.
        val y = FakeCloudBox(2)
        val h = y.header(t0 + 1_000)
        val bad = y.seal(CloudWire.MSG_LIVE, h + listOf("fields" to Cbor.map("2" to Cbor.Text("1000"))))
        val held = v
        assertIs<CloudView.AcceptError.Undecodable>(refused { held.accept(bad, t0 + 1_000 + TRANSIT) })
        // Kept from the Swift test, but these cannot fail here: the view is
        // immutable, and a refused accept hands back no view to hold. That
        // nothing changed is structural now, not tested.
        assertContentEquals(x.boot, v.boot)
        assertEquals(before, v.grade(t0 + 200))
    }

    /** ReviewFixTests.swift: the cloud's next grade change is when a reading's age passes S. */
    @Test
    fun theCloudSaysWhenItsGradeNextChanges() {
        val box = FakeCloudBox(1)
        val at = 2_000_000L
        val view = box.view().accept(box.fullLive(at, age = 1_000), at + 100)
        // Rule N: sent at `at`. S = 10 s, age 1 s: live until at + 9 s.
        assertEquals(at + 9_001, view.nextGradeChange(at + 100))
        assertEquals(SourceState.LAGGING, view.grade(at + 9_001).sources["m"])
        assertEquals(SourceState.LIVE, view.grade(at + 9_000).sources["m"])
    }

    /**
     * Not in Swift's tests, which reach it through SiteModel: the anchor's
     * uptime and ages are the newest anchored message's, and nothing
     * before one.
     */
    @Test
    fun theAnchorReadingsAreTheNewestAnchoredMessages() {
        val box = FakeCloudBox(1)
        val at = 2_000_000L
        val empty = box.view()
        assertNull(empty.anchorReadings)
        assertNull(empty.nextGradeChange(at))
        val live = empty.accept(box.fullLive(at, age = 1_000), at + TRANSIT)
        assertEquals(CloudView.AnchorReadings(at - box.start, mapOf("m" to 1_000L)), live.anchorReadings)
        val hb = live.accept(box.hb(at + 5_000, age = 4_500, liveSeq = 1uL), at + 5_000 + TRANSIT)
        assertEquals(CloudView.AnchorReadings(at + 5_000 - box.start, mapOf("m" to 4_500L)), hb.anchorReadings)
        // The hb's 4.5 s reading reaches its 10 s at hb + 5.5 s.
        assertEquals(at + 5_000 + 5_501, hb.nextGradeChange(at + 5_000 + TRANSIT))
    }

    @Test
    fun aStateThisBuildDoesNotKnowRanksAsNever() {
        val box = FakeCloudBox(1)
        var v = box.view()
        val t0 = 2_000_000L
        v = v.accept(box.fullLive(t0, age = 0, state = "melting"), t0 + TRANSIT)
        val g = v.grade(t0 + 200)
        assertEquals(SourceState.NEVER, g.sources["m"])
        assertEquals(SourceState.NEVER, g.fields["2"])
    }

    @Test
    fun ruleUKeepsTheSmallestOffsetAndTheEarlierRuleWins() {
        val box = FakeCloudBox(1)
        val v0 = box.view()
        var v = v0
        // Offsets of 1 000 000 and then 1 001 000: the smaller stays, and the
        // second call renews its lifetime.
        v = v.learnOffset(box.boot, phoneMs = 2_000_000, uptimeMs = 1_000_000)
        v = v.learnOffset(box.boot, phoneMs = 2_500_000, uptimeMs = 1_499_000)
        box.noClock = true
        val h = header(box, at = 3_000_000)
        assertEquals(3_000_000L, v.sentMs(h, 3_000_100))
        assertEquals(3_000_000L, v.sentMs(h, 2_500_000 + CloudView.RULE_U_LIFETIME_MS))
        assertNull(v.sentMs(h, 2_500_001 + CloudView.RULE_U_LIFETIME_MS))
        assertNull(v0.sentMs(h, 3_000_100))

        // With both rules, the earlier send time: here the box's wall clock
        // is 500 ms behind, so rule N gives the earlier time.
        box.noClock = false
        box.clockLead = -500
        val both = header(box, at = 3_000_000)
        assertEquals(2_999_500L, v.sentMs(both, 3_000_100))
        box.clockLead = 500
        val ahead = header(box, at = 3_000_000)
        assertEquals(3_000_000L, v.sentMs(ahead, 3_000_100))
    }
}

/**
 * The car class (srcfl/ftw docs/cars.md): the view holds it like the other
 * classes, and a charger's level and goal read from its session's car, the
 * car winning where the two disagree.
 */
class CloudViewCarTests {
    @Test
    fun aChargerReadsItsCarAndTheCarWins() {
        val vectors = CloudVectors.load()
        var v = CloudView(vectors.home, bytesFromHex(vectors.boxKey.pk))
        val arrival = 1_791_820_900_000L
        for (name in listOf("lp car asking", "car", "lp car tapped")) {
            v = v.accept(vectors.envelope(name), arrival)
        }
        val cars = assertNotNull(v.cars)
        assertEquals(2, cars.cars.size)
        val tapped = assertNotNull(v.lp?.loadpoints?.firstOrNull())
        val tesla = assertNotNull(cars.car(tapped.carId))
        // The box filled the charger from the car: joined, nothing moves
        // but the age, which each class counts to its own send.
        val same = tapped.copy(socAgeS = tesla.socAgeS)
        assertEquals(same, v.joined(tapped))
        assertEquals(tapped.socPermille, tesla.socPermille)
        // Dated from the car class's own send, not from the lp that came
        // later, nor from now.
        val carSent = assertNotNull(v.sentMs(cars.header, arrival))
        assertEquals(carSent - 540_000, v.socReadAtMs(tapped))

        // A newer car class says otherwise: the car wins.
        val box = FakeCloudBox(0xb0)
        box.seq = 20uL
        val at = arrival - 1_000
        val car = Cbor.map(
            "id" to Cbor.Text(tesla.id), "socPermille" to Cbor.int(300), "socSource" to Cbor.Text("manual"), "socAgeS" to Cbor.int(5),
            "energySinceWh" to Cbor.int(0), "socEstimate" to Cbor.Bool(false), "surplusOnly" to Cbor.Bool(true),
            "goal" to Cbor.map("targetPermille" to Cbor.int(600), "readyByMin" to Cbor.int(390), "days" to Cbor.int(0), "finishAtLimit" to Cbor.Bool(false)),
        )
        v = v.accept(box.seal(CloudWire.MSG_CAR, box.header(at) + listOf("cars" to Cbor.Array(listOf(car)))), arrival)
        val joined = v.joined(tapped)
        assertTrue(joined.socPermille == 300L && joined.socSource == "inferred" && joined.socAgeS == null)
        assertEquals(at - 5_000, v.socReadAtMs(tapped))
        assertTrue(joined.targetPermille == 600L && !joined.recurring && joined.surplusOnly)
        assertTrue(joined.powerW == tapped.powerW && joined.carId == tapped.carId)

        // A charger with no car, or a car the class does not hold, is as
        // sent.
        var visitor = tapped.copy(carId = "")
        assertEquals(visitor, v.joined(visitor))
        visitor = visitor.copy(carId = "unknown-car")
        assertEquals(visitor, v.joined(visitor))
    }
}
