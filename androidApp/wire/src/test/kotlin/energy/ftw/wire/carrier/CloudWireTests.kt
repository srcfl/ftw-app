package energy.ftw.wire.carrier

import energy.ftw.shared.SourceState
import energy.ftw.wire.crypto.HandshakeState
import energy.ftw.wire.crypto.NoiseTransport
import energy.ftw.wire.crypto.Primitives
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.decodeCbor
import energy.ftw.wire.protocol.encodeCbor
import energy.ftw.wire.support.bytesFromHex
import energy.ftw.wire.support.hex
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The twin of CloudWireTests.swift, test for test. */
class CloudWireTests {
    private fun flip(b: ByteArray, i: Int): ByteArray = b.copyOf().also { it[i] = (it[i].toInt() xor 1).toByte() }

    @Test
    fun everyGoldenMessageDecodesVerifiesAndReencodes() {
        val v = CloudVectors.load()
        val boxPK = bytesFromHex(v.boxKey.pk)
        val servicePK = bytesFromHex(v.serviceKey.pk)
        assertEquals(32, v.messages.size)

        for (m in v.messages) {
            val frame = bytesFromHex(m.frame)
            val payload = CloudWire.decodeFrame(frame)
            assertEquals(m.envelope, payload.hex, m.name)
            assertContentEquals(frame, CloudWire.encodeFrame(payload), m.name)

            val env = CloudWire.Envelope.decode(payload)
            assertEquals(m.t, env.t, m.name)
            assertEquals(m.body, env.b.hex, m.name)
            assertEquals(m.sig, env.sig.hex, m.name)
            assertContentEquals(payload, env.encode(), m.name)
            assertEquals(m.signedInputSha256, Primitives.sha256(CloudWire.signedInput(v.home, m.t, env.b)).hex, m.name)

            if (m.signer.isEmpty()) {
                assertTrue(env.sig.isEmpty(), m.name)
                assertContentEquals(payload, CloudWire.encodeUnsigned(m.t, decodeCbor(env.b)), m.name)
                continue
            }
            val (key, other) = if (m.signer == "box") boxPK to servicePK else servicePK to boxPK
            assertTrue(CloudWire.verify(key, v.home, env), m.name)
            assertFalse(CloudWire.verify(other, v.home, env), "${m.name} verified with the wrong key")
            val changed = env.copy(b = flip(env.b, env.b.size / 2))
            assertFalse(CloudWire.verify(key, v.home, changed), "${m.name} verified with a flipped byte")
        }
    }

    @Test
    fun homeAndOpaqueIDsMatchGo() {
        val v = CloudVectors.load()
        val boxPK = bytesFromHex(v.boxKey.pk)
        assertEquals(v.home, CloudWire.homeId(boxPK))
        assertContentEquals(boxPK, v.boxSigner().publicKey)
        val service = energy.ftw.shared.crypto.P256.SigningKey(bytesFromHex(v.serviceKey.d))
        assertEquals(v.serviceKey.pk, service.publicKey.hex)

        val grantKey = bytesFromHex(v.grantKey)
        assertEquals(6, v.ids.size)
        for (id in v.ids) {
            val got = when (id.kind) {
                "src" -> CloudWire.sourceId(grantKey, id.name)
                "car" -> CloudWire.carId(grantKey, id.name)
                else -> CloudWire.loadpointId(grantKey, id.name)
            }
            assertEquals(id.id, got, "${id.kind} ${id.name}")
        }
        // A loadpoint and a source with one name do not share an id.
        assertNotEquals(CloudWire.sourceId(grantKey, "garage"), CloudWire.loadpointId(grantKey, "garage"))
    }

    @Test
    fun goldenBodiesDecodeToTheirFields() {
        val v = CloudVectors.load()
        val grantKey = bytesFromHex(v.grantKey)
        val meter = CloudWire.sourceId(grantKey, "p1meter")
        val inverter = CloudWire.sourceId(grantKey, "sungrow")
        val charger = CloudWire.sourceId(grantKey, "easee")
        val garage = CloudWire.loadpointId(grantKey, "garage")
        val wall = 1_791_820_800_000L
        val boot = ByteArray(CloudWire.BOOT_BYTES) { 0xb0.toByte() }

        val full = CloudWire.Live.from(v.envelope("live full").b)
        assertEquals(CloudWire.Header(3uL, boot, 60_020, wall + 20), full.header)
        assertEquals(mapOf("1" to 0L, "2" to 1840L, "3" to -2310L, "4" to 950L, "5" to 612L, "6" to 1100L, "10" to 2100L), full.fields)
        assertEquals(listOf(charger, inverter, meter), full.fieldSources?.get("6"))
        assertEquals(CloudWire.Source("driver", SourceState.LAGGING, 1_000, 30_000), full.sources?.get(charger))
        assertEquals(3, full.sources?.size)
        assertEquals(1uL, full.srcRev)
        assertEquals(mapOf(meter to 920L, inverter to 2620L, charger to 59_020L), full.ages)
        assertTrue(full.dispatchBlockedBy.isEmpty())

        // A delta carries no table, which is not the same as an empty one.
        val delta = CloudWire.Live.from(v.envelope("live delta").b)
        assertNull(delta.sources)
        assertNull(delta.fieldSources)
        assertEquals(1795L, delta.fields["2"])

        val lp = CloudWire.LP.from(v.envelope("lp").b)
        assertEquals(5uL, lp.header.seq)
        assertEquals(812uL, lp.controlRev)
        val car = assertNotNull(lp.loadpoints.firstOrNull())
        assertEquals(1, lp.loadpoints.size)
        assertTrue(car.id == garage && car.src == charger && car.plugged)
        assertTrue(car.socPermille == 430L && car.socSource == "inferred" && car.socAgeS == 1800L)
        assertTrue(car.targetPermille == 800L && car.readyByMs == 1_791_867_600_000L && car.recurring)
        assertTrue(car.powerW == 2100L && car.sessionWh == 3400L && car.session == "s1")
        assertNull(car.manual)
        assertTrue(car.commandedW == 2070L && car.commandedReason == "plan")
        assertTrue(!car.surplusOnly && !car.gridDeferred && !car.planPending && !car.boost)
        assertTrue(car.nextStartMs == 1_791_850_000_000L && car.nextEndMs == 1_791_857_200_000L && car.nextWh == 7400L)
        assertEquals(
            listOf(CloudWire.Feedback("ev", charger, "following", "plan", "ok", "measured", true, 2100, 900)),
            lp.feedback,
        )

        // Cars (srcfl/ftw docs/cars.md): the class by opaque id, and a
        // tapped charger that names its car.
        val tesla = CloudWire.carId(grantKey, "5f0c1e2d3a4b5c6d7e8f90a1b2c3d4e5")
        val volvo = CloudWire.carId(grantKey, "0123456789abcdef0123456789abcdef")
        val cars = CloudWire.Cars.from(v.envelope("car").b)
        assertEquals(16uL, cars.header.seq)
        assertEquals(
            listOf(
                CloudWire.Car(
                    tesla, 140, "vehicle", 540, 0, false, 800,
                    CloudWire.CarGoal(800, 420, 0x7f, false), false,
                ),
                CloudWire.Car(volvo, 620, "vehicle", 30_600, 0, true, null, null, true),
            ),
            cars.cars,
        )
        val asking = assertNotNull(CloudWire.LP.from(v.envelope("lp car asking").b).loadpoints.firstOrNull())
        assertTrue(asking.carId.isEmpty() && asking.carIdentifiedBy == "asking" && asking.choose == listOf(tesla, volvo))
        val tapped = assertNotNull(CloudWire.LP.from(v.envelope("lp car tapped").b).loadpoints.firstOrNull())
        assertTrue(tapped.carId == tesla && tapped.carIdentifiedBy == "tap" && !tapped.carCorrected && tapped.carCorrectedFrom.isEmpty())
        assertEquals(tapped.socPermille, cars.car(tapped.carId)?.socPermille)
        assertTrue(car.carId.isEmpty() && car.choose.isEmpty())

        val prices = CloudWire.Prices.from(v.envelope("prices").b)
        assertTrue(prices.zone == "SE3" && prices.currency == "SEK")
        assertTrue(prices.t0Ms == 1_791_820_800_000L && prices.slotMs == 900_000L)
        assertEquals(listOf(42L, 40L, null, -3L), prices.spotMinor)
        assertEquals(listOf(118L, 115L, null, 71L), prices.totalMinor)

        val hb = CloudWire.HB.from(v.envelope("hb").b)
        assertEquals(CloudWire.Header(7uL, boot, 69_020, wall + 9_020), hb.header)
        assertTrue(hb.clock == "ntp" && hb.srcRev == 1uL && hb.liveSeq == 4uL && hb.lpSeq == 5uL)
        assertEquals(mapOf(meter to 1_400L, inverter to 3_100L), hb.ages)
    }

    @Test
    fun unsignedEnvelopesPutTheirBodyInDeterministicOrder() {
        val v = CloudVectors.load()
        // Keys given out of order come out as Go's core deterministic
        // encoder writes them: shorter first, then by bytes.
        val challenge = Cbor.map("nonce" to Cbor.Bytes(ByteArray(32) { 0x11 }), "v" to Cbor.int(1))
        assertEquals(v.message("challenge").envelope, CloudWire.encodeUnsigned("challenge", challenge).hex)
        assertEquals(v.message("watch").envelope, CloudWire.encodeUnsigned(CloudWire.MSG_WATCH, Cbor.map("hz" to Cbor.int(1))).hex)
        assertEquals(v.message("resync").envelope, CloudWire.encodeUnsigned("resync", Cbor.map("what" to Cbor.Array(listOf(Cbor.Text("full"))))).hex)
        val nested = Cbor.map(
            "zz" to Cbor.map("bb" to Cbor.int(1), "a" to Cbor.int(2)),
            "y" to Cbor.Array(listOf(Cbor.map("cc" to Cbor.int(3), "d" to Cbor.int(4)))),
        )
        // {"y": [{"d": 4, "cc": 3}], "zz": {"a": 2, "bb": 1}}
        assertEquals("a2617981a261640462636303627a7aa261610262626201", encodeCbor(CloudWire.deterministic(nested)).hex)
    }

    @Test
    fun appSessionReplaysAsTheInitiator() {
        val v = CloudAppVectors.load()
        val signed = CloudVectors.load()
        val boxPK = bytesFromHex(signed.boxKey.pk)

        val phone = Primitives.keyPairFromSecret(bytesFromHex(v.phoneStatic))
        assertEquals(v.phonePublic, phone.publicKey.hex)
        assertEquals(v.servicePublic, Primitives.keyPairFromSecret(bytesFromHex(v.serviceStatic)).publicKey.hex)
        assertEquals(signed.home, v.home)
        val prologue = CloudWire.appPrologue(v.home)
        assertEquals(v.prologue, prologue.hex)

        val msg1Payload = CloudWire.encodeUnsigned(CloudWire.MSG_NOW, Cbor.map("hz" to Cbor.int(CloudWire.HZ_LOOKING)))
        assertEquals(v.msg1Payload, msg1Payload.hex)
        val handshake = HandshakeState.initiator(
            staticKey = phone,
            remoteStatic = bytesFromHex(v.servicePublic),
            prologue = prologue,
            ephemeral = Primitives.keyPairFromSecret(bytesFromHex(v.phoneEphemeral)),
        )
        assertEquals(v.msg1, handshake.writeMessage(msg1Payload).hex)
        val msg2Payload = handshake.readMessage(bytesFromHex(v.msg2))
        assertEquals(v.msg2Payload, msg2Payload.hex)

        val snapshot = CloudWire.parseSnapshot(msg2Payload)
        assertTrue(snapshot.online)
        assertEquals(0L, snapshot.more)
        assertEquals(1_791_820_869_000L, snapshot.lastSeenMs)
        assertEquals(v.snapshot.size, snapshot.envelopes.size)
        for ((entry, name) in snapshot.envelopes.zip(v.snapshot)) {
            assertEquals(signed.envelope(name), entry, name)
            assertEquals(signed.message(name).envelope, entry.encode().hex, name)
            assertTrue(CloudWire.verify(boxPK, v.home, entry), name)
        }

        val transport = NoiseTransport(handshake.split())
        assertEquals(v.handshakeHash, transport.handshakeHash.hex)
        assertEquals(7, v.transport.size)
        for (step in v.transport) {
            val frame = bytesFromHex(step.frame)
            if (step.from == "service" && step.name.startsWith("tun")) {
                // The box session riding along: unsigned, opaque here.
                assertContentEquals(frame, transport.decrypt(bytesFromHex(step.message)), step.name)
                val env = CloudWire.Envelope.decode(CloudWire.decodeFrame(frame))
                assertTrue(env.t == CloudWire.MSG_TUN && env.sig.isEmpty(), step.name)
                val tun = CloudWire.Tun.from(env.b)
                assertEquals(7u, tun.sid, step.name)
                assertContentEquals(if (step.name == "tun end") ByteArray(0) else ByteArray(112) { 0x99.toByte() }, tun.d, step.name)
                assertEquals(step.name == "tun end", tun.ended, step.name)
            } else if (step.from == "service") {
                assertContentEquals(frame, transport.decrypt(bytesFromHex(step.message)), step.name)
                val env = CloudWire.Envelope.decode(CloudWire.decodeFrame(frame))
                assertEquals(signed.envelope(step.name), env, step.name)
                assertTrue(CloudWire.verify(boxPK, v.home, env), step.name)
            } else {
                assertEquals(step.message, transport.encrypt(frame).hex, step.name)
            }
        }
        // The phone's own frames are what encodeUnsigned writes.
        val away = CloudWire.encodeFrame(CloudWire.encodeUnsigned(CloudWire.MSG_WATCH, Cbor.map("hz" to Cbor.int(CloudWire.HZ_AWAY))))
        val suspend = CloudWire.encodeFrame(CloudWire.encodeUnsigned(CloudWire.MSG_SUSPEND, Cbor.map("deviceId" to Cbor.Text("Zf09xQ2a"))))
        val tun = CloudWire.encodeFrame(CloudWire.encodeUnsigned(CloudWire.MSG_TUN, CloudWire.Tun(7u, ByteArray(48) { 0x9a.toByte() }).body))
        assertEquals(listOf(away.hex, suspend.hex, tun.hex), v.transport.filter { it.from == "phone" }.map { it.frame })
    }

    /**
     * A new phone proves the code it scanned without showing it, and its
     * box session's message 1 rides message 1: Go's bytes, exactly.
     */
    @Test
    fun aNewPhonesMessage1MatchesGo() {
        val v = CloudAppVectors.load()
        val code = bytesFromHex(v.pairing.code)
        val hash = CloudWire.pairingHash(v.home, code)
        assertEquals(v.pairing.hash, hash.hex)
        assertEquals(v.pairing.msg1Now, CloudWire.now(CloudWire.HZ_LOOKING, pair = hash).hex)
        val tun = CloudWire.Tun(1u, ByteArray(112) { 0x9b.toByte() })
        assertEquals(v.pairing.msg1NowTun, CloudWire.now(CloudWire.HZ_LOOKING, pair = hash, tun = tun).hex)
        assertEquals(v.msg1Payload, CloudWire.now(CloudWire.HZ_LOOKING).hex)
        assertEquals(v.pairing.deviceId, CloudWire.deviceId(bytesFromHex(v.phonePublic)))
    }

    /**
     * The uplink's tun carries a device id the phone never sends; a phone
     * reading one ignores it, as Go ignores unknown keys.
     */
    @Test
    fun tunBodiesReadAsGoWritesThem() {
        val signed = CloudVectors.load()
        for (name in listOf("tun down", "tun up", "tun end")) {
            val tun = CloudWire.Tun.from(signed.envelope(name).b)
            assertEquals(name == "tun end", tun.ended, name)
            assertNotEquals(0u, tun.sid, name)
        }
        assertFailsWith<CloudWire.WireError> {
            CloudWire.Tun.from(encodeCbor(Cbor.map("sid" to Cbor.Text("7"), "d" to Cbor.Bytes(byteArrayOf(1)))))
        }
        assertFailsWith<CloudWire.WireError> {
            CloudWire.Tun.from(encodeCbor(Cbor.map("sid" to Cbor.Unsigned(1uL shl 32), "d" to Cbor.Bytes(byteArrayOf(1)))))
        }
        assertTrue(CloudWire.validHome(signed.home))
        for (bad in listOf("", signed.home.dropLast(1), signed.home.uppercase(), signed.home.dropLast(1) + "1", signed.home + "a")) {
            assertFalse(CloudWire.validHome(bad), bad)
        }
    }

    @Test
    fun framesRefuseWhatThisProtocolNeverSends() {
        fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
        val good = b(1, 1, 0, 0, 0, 2, 0xa0, 0xa0)
        val cases = mapOf(
            "short" to b(1, 1, 0),
            "version" to b(2, 1, 0, 0, 0, 2, 0xa0, 0xa0),
            "lane 0" to b(1, 0, 0, 0, 0, 2, 0xa0, 0xa0),
            "flag" to b(1, 1, 2, 0, 0, 2, 0xa0, 0xa0),
            "reserved" to b(1, 1, 0, 1, 0, 2, 0xa0, 0xa0),
            "padding" to good + 0,
            "overrun" to b(1, 1, 0, 0, 0, 9, 0xa0),
            "short length" to b(1, 1, 0, 0, 0, 1, 0xa0, 0xa0),
        )
        for ((name, msg) in cases) {
            assertFailsWith<CloudWire.WireError>(name) { CloudWire.decodeFrame(msg) }
        }
        assertContentEquals(b(0xa0, 0xa0), CloudWire.decodeFrame(good))
        assertContentEquals(b(1, 1, 0, 0, 0, 4, 0xa3, 1, 2, 3), CloudWire.encodeFrame(b(0xa3, 1, 2, 3)))
        assertFailsWith<CloudWire.WireError> { CloudWire.encodeFrame(ByteArray(CloudWire.MAX_PAYLOAD + 1)) }
    }

    @Test
    fun anEmptySignatureIsAnEmptyByteString() {
        val body = byteArrayOf(0xa1.toByte(), 0x62, 0x68, 0x7a, 1)
        val raw = CloudWire.Envelope(CloudWire.MSG_WATCH, body).encode()
        // {"b": h'a162687a01', "t": "watch", "sig": h''}
        assertEquals("a3616245a162687a0161746577617463686373696740", raw.hex)
        val back = CloudWire.Envelope.decode(raw)
        assertTrue(back.t == CloudWire.MSG_WATCH && back.sig.isEmpty() && back.b.contentEquals(body))
    }

    @Test
    fun envelopesRefuseTheWrongShapes() {
        fun mk(vararg pairs: Pair<String, Cbor>): ByteArray = encodeCbor(Cbor.map(*pairs))
        val one = Cbor.Bytes(byteArrayOf(1))
        val none = Cbor.Bytes(ByteArray(0))
        val cases = mapOf(
            "not a map" to encodeCbor(Cbor.Array(listOf(Cbor.int(1)))),
            "no type" to mk("b" to one, "sig" to none),
            "no body" to mk("t" to Cbor.Text("hb"), "sig" to none),
            "no sig" to mk("t" to Cbor.Text("hb"), "b" to one),
            "text body" to mk("t" to Cbor.Text("hb"), "b" to Cbor.Text("a0"), "sig" to none),
            "bytes type" to mk("t" to Cbor.Bytes("hb".encodeToByteArray()), "b" to one, "sig" to none),
            "empty type" to mk("t" to Cbor.Text(""), "b" to one, "sig" to none),
            "text sig" to mk("t" to Cbor.Text("hb"), "b" to one, "sig" to Cbor.Text("")),
            "null sig" to mk("t" to Cbor.Text("hb"), "b" to one, "sig" to Cbor.Null),
            "integer body" to mk("t" to Cbor.Text("hb"), "b" to Cbor.int(5), "sig" to none),
            "integer key" to encodeCbor(
                Cbor.Map(
                    listOf(
                        Cbor.Entry(Cbor.int(1), Cbor.int(1)), Cbor.Entry(Cbor.Text("t"), Cbor.Text("hb")),
                        Cbor.Entry(Cbor.Text("b"), one), Cbor.Entry(Cbor.Text("sig"), none),
                    ),
                ),
            ),
            "garbage" to byteArrayOf(0xff.toByte(), 0x00),
            "duplicate t" to intArrayOf(0xa4, 0x61, 0x62, 0x41, 0, 0x61, 0x74, 0x61, 0x78, 0x61, 0x74, 0x61, 0x79, 0x63, 0x73, 0x69, 0x67, 0x40)
                .map { it.toByte() }.toByteArray(),
            "truncated" to byteArrayOf(0xa3.toByte(), 0x61, 0x62),
            "trailing" to mk("t" to Cbor.Text("hb"), "b" to one, "sig" to none) + 0,
        )
        for ((name, raw) in cases) {
            assertFailsWith<CloudWire.WireError>(name) { CloudWire.Envelope.decode(raw) }
        }
        // Unknown keys are ignored.
        val extra = mk("b" to one, "t" to Cbor.Text("hb"), "sig" to none, "zz" to Cbor.int(9))
        assertEquals(CloudWire.Envelope("hb", byteArrayOf(1)), runCatching { CloudWire.Envelope.decode(extra) }.getOrNull())
    }

    @Test
    fun theSignatureCoversHomeTypeAndEveryBodyByte() {
        val v = CloudVectors.load()
        val boxPK = bytesFromHex(v.boxKey.pk)
        val env = v.envelope("hb")
        assertTrue(CloudWire.verify(boxPK, v.home, env))
        for (i in env.b.indices) {
            assertFalse(CloudWire.verify(boxPK, v.home, env.copy(b = flip(env.b, i))), "byte $i")
        }
        assertFalse(CloudWire.verify(boxPK, v.home, env.copy(t = CloudWire.MSG_LIVE)))
        assertFalse(CloudWire.verify(boxPK, "aaaaaaaaaaaaaaaaaaaaaaaaaa", env))
        assertFalse(CloudWire.verify(boxPK, v.home, env.copy(sig = env.sig.copyOf(env.sig.size - 1))))
        assertFalse(CloudWire.verify(boxPK.copyOf(boxPK.size - 1), v.home, env))
        assertFalse(CloudWire.verify(flip(boxPK, 64), v.home, env))
        // A signature this file makes verifies as Go's do.
        val mine = CloudWire.Envelope(env.t, env.b, cloudSign(v.boxSigner(), v.home, env.t, env.b))
        assertTrue(CloudWire.verify(boxPK, v.home, mine))
    }

    @Test
    fun aHomeIDIsTwentySixLowercaseCharacters() {
        val home = CloudWire.homeId(bytesFromHex(CloudVectors.load().boxKey.pk))
        assertEquals(26, home.length)
        assertTrue(home.all { it in 'a'..'z' || it in '2'..'7' })
        assertEquals("ftw.cloud.v1:fjzyr67buzpyncqmjliwgezvde", CloudWire.appPrologue("fjzyr67buzpyncqmjliwgezvde").decodeToString())
    }

    @Test
    fun aSnapshotIsTheOnlyMessageTwo() {
        val now = CloudWire.encodeUnsigned(CloudWire.MSG_NOW, Cbor.map("hz" to Cbor.int(1)))
        assertFailsWith<CloudWire.WireError> { CloudWire.parseSnapshot(now) }
        val notEnvelopes = CloudWire.encodeUnsigned(CloudWire.MSG_SNAPSHOT, Cbor.map("envelopes" to Cbor.Array(listOf(Cbor.EMPTY_MAP))))
        assertFailsWith<CloudWire.WireError> { CloudWire.parseSnapshot(notEnvelopes) }
    }

    @Test
    fun bodiesIgnoreUnknownKeysAndRefuseTheWrongTypes() {
        fun body(vararg pairs: Pair<String, Cbor>): ByteArray = encodeCbor(Cbor.map(*pairs))
        val hb = CloudWire.HB.from(body("seq" to Cbor.int(4), "future" to Cbor.Text("x"), "wallMs" to Cbor.Null, "liveSeq" to Cbor.int(3)))
        assertTrue(hb.header.seq == 4uL && hb.header.wallMs == null && hb.liveSeq == 3uL && hb.ages.isEmpty() && hb.clock.isEmpty())

        val refused = mapOf(
            "empty" to ByteArray(0),
            "not a map" to encodeCbor(Cbor.Array(emptyList())),
            "negative seq" to body("seq" to Cbor.int(-1)),
            "text seq" to body("seq" to Cbor.Text("1")),
            "float uptime" to body("seq" to Cbor.int(1), "uptimeMs" to Cbor.Double(1.5)),
            "text boot" to body("seq" to Cbor.int(1), "boot" to Cbor.Text("b")),
            "too large" to body("seq" to Cbor.int(1), "uptimeMs" to Cbor.Unsigned(Long.MAX_VALUE.toULong() + 1uL)),
        )
        for ((name, raw) in refused) {
            assertFailsWith<CloudWire.WireError>(name) { CloudWire.Header.from(raw) }
        }
        assertFailsWith<CloudWire.WireError> { CloudWire.Live.from(body("fields" to Cbor.map("2" to Cbor.Text("1")))) }
        assertFailsWith<CloudWire.WireError> { CloudWire.Live.from(body("sources" to Cbor.Array(emptyList()))) }
        assertFailsWith<CloudWire.WireError> {
            CloudWire.LP.from(body("loadpoints" to Cbor.Array(listOf(Cbor.map("plugged" to Cbor.int(1))))))
        }

        // A state this build does not know ranks as never.
        val live = CloudWire.Live.from(body("sources" to Cbor.map("m" to Cbor.map("state" to Cbor.Text("melting")))))
        assertEquals(SourceState.NEVER, live.sources?.get("m")?.state)
    }
}
