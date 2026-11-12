package energy.ftw.kit.state

import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.EVText
import energy.ftw.kit.format.Loadpoint
import energy.ftw.kit.identity.StepUpOutcome
import energy.ftw.kit.protocol.SessionError
import energy.ftw.kit.protocol.SessionState
import energy.ftw.kit.support.ManualScheduler
import energy.ftw.kit.support.Scheduler
import energy.ftw.shared.CarrierKind
import energy.ftw.shared.Freshness
import energy.ftw.shared.SessionPhase
import energy.ftw.shared.SourceState
import energy.ftw.shared.Words.Language
import energy.ftw.wire.protocol.ApiRequest
import energy.ftw.wire.protocol.ApiResponse
import energy.ftw.wire.protocol.BootProgress
import energy.ftw.wire.protocol.Contract.FID
import energy.ftw.wire.protocol.Source
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * New on Android: NowFlow and StatusLine read through the stand-in models.
 * The iPhone proves the same rules against the demo box over the loopback
 * (`StatusLineSiteTests`, `HomeCacheTests`, `CarsTests`); those come back
 * with the site model and the demo box. These pin the reading of each
 * member, so the real models can take the stand-ins' place.
 */
class NowSiteTests {
    private data class FakeSite(
        override val session: SessionState,
        override val nowMs: Double = 1_791_799_200_000.0,
        override val isLive: Boolean = false,
        override val srcState: SourceState = SourceState.STALE,
        override val ageMs: Double? = null,
        override val readingAtMs: Double? = null,
        override val cachedAtMs: Double? = null,
        override val lastFrameAtMs: Double? = null,
        override val householdZone: ZoneId = ZoneId.of("UTC"),
        override val keptNodes: List<EnergyNode>? = null,
        val tone: Freshness.Tone = Freshness.Tone.REACHING,
        val live: NodeFreshness = NodeFreshness(CarrierKind.RELAY, SourceState.LIVE, 0.0, null),
    ) : SiteModel {
        override fun freshness(noCarrier: Boolean): Freshness.Band = Freshness.Band(tone, "", null, null)

        override fun freshness(fid: Int): NodeFreshness = live

        override val scheduler: Scheduler get() = ManualScheduler(nowMs)

        override fun observe(listener: () -> Unit): Int = 0

        override fun unobserve(token: Int) {}

        override suspend fun api(req: ApiRequest): ApiResponse = throw SessionError.NoCarrier()

        override val stepUp: (suspend () -> StepUpOutcome)? get() = null
    }

    private data class FakeLoadpoints(
        override val points: List<Loadpoint>,
        override val stale: Boolean = false,
        override val freshness: NodeFreshness = NodeFreshness(CarrierKind.RELAY, SourceState.STALE, 30_000.0, "easee"),
        override val carLevel: EVText.Level? = null,
    ) : LoadpointsModel

    private data class FakeMode(override val actual: String? = "planner_arbitrage", override val change: ModeModel.Change? = null) : ModeModel

    @Test
    fun theChargerFillsInTheCarWhereTheStreamLeavesItOut() {
        val site = FakeSite(SessionState(fields = mapOf(FID.GRID_W to 9_000.0, FID.LOAD_W to 1_600.0)), lastFrameAtMs = 1.0)
        val points = FakeLoadpoints(listOf(Loadpoint(powerW = 7_400.0)), carLevel = EVText.Level(55.0, EVText.Level.Origin.ASSUMED))
        val car = NowFlow.readings(site, points).first { it.node == EnergyNode.CAR }
        assertEquals(7_400.0, car.watts)
        assertEquals(55.0, car.levelPct)
        assertEquals(true, car.levelAssumed)
        // The charger's figure carries the charger's own freshness.
        assertEquals(points.freshness, car.freshness)
        assertEquals(1_600.0, NowFlow.readings(site, points).first { it.node == EnergyNode.HOME }.watts)
    }

    @Test
    fun beforeTheFirstFrameTheLastLaunchsNodesKeepTheirPlaces() {
        val cold = FakeSite(SessionState(), keptNodes = listOf(EnergyNode.SOLAR, EnergyNode.BATTERY))
        val nodes = NowFlow.readings(cold, FakeLoadpoints(emptyList())).map { it.node }
        assertEquals(listOf(EnergyNode.SOLAR, EnergyNode.BATTERY, EnergyNode.HOME, EnergyNode.GRID), nodes)
    }

    @Test
    fun theFactsFollowTheSite() {
        AppWords.withLanguage(Language.EN) {
            val live = FakeSite(SessionState(phase = SessionPhase.STREAMING, fields = mapOf(FID.GRID_W to 1.0)), isLive = true)
            assertEquals("LIVE · FTW IN CONTROL", line(live))
            // A manual mode is the household's own choice.
            assertEquals("LIVE · YOU'RE IN CONTROL", line(live, FakeMode(actual = "idle")))
            // A cache: the oldest reading's clock time.
            val cached = FakeSite(SessionState(fields = mapOf(FID.GRID_W to 1.0)), ageMs = 60_000.0, tone = Freshness.Tone.REACHING)
            assertEquals("NOT LIVE · AS OF 09:59 · FTW IN CONTROL", line(cached))
            // Out of reach, with and without a network.
            val lost = cached.copy(tone = Freshness.Tone.LOST)
            assertEquals("AS OF 09:59 · CAN'T REACH THE BOX ›", line(lost))
            assertEquals("AS OF 09:59 · PHONE OFFLINE", line(lost, online = false))
            // A quiet device and a blocked dispatch.
            val quiet = live.copy(
                session = live.session.copy(sources = mapOf("inv" to Source("inverter", "sungrow", 0.0, 10_000.0, SourceState.DOWN))),
            )
            assertEquals("LIVE · ▲ 1 DEVICE QUIET", line(quiet))
            assertEquals("LIVE · ▲ PAUSED · METER STALE", line(live.copy(session = live.session.copy(dispatchBlockedBy = listOf("meter")))))
            // Nothing heard: the line says only that it is live.
            assertEquals("LIVE", line(live.copy(session = SessionState(phase = SessionPhase.STREAMING))))
            assertEquals("BOX STARTING · 40 %", line(FakeSite(SessionState(phase = SessionPhase.BOOTING, boot = BootProgress("vacuum", 40, null)))))
        }
    }

    @Test
    fun aReceiptHoldsTheLineForFourSecondsAfterTheAnswer() {
        val now = 10_000.0
        fun receipt(change: ModeModel.Change?) = StatusLine.receipt(FakeMode(change = change), nowMs = now)
        assertNull(receipt(null))
        assertEquals(StatusLine.Receipt.WAITING, receipt(ModeModel.Change(waiting = true)))
        assertEquals(StatusLine.Receipt.SENT, receipt(ModeModel.Change()))
        assertEquals(StatusLine.Receipt.ACCEPTED, receipt(ModeModel.Change(acked = true)))
        val applied = ModeModel.Change(acked = true, result = ModeModel.Change.Result.Applied, settledAtMs = now - 3_999)
        assertEquals(StatusLine.Receipt.CONFIRMED, receipt(applied))
        assertNull(receipt(applied.copy(settledAtMs = now - StatusLine.RECEIPT_SHOWN_MS)))
        assertEquals(StatusLine.Receipt.REFUSED, receipt(ModeModel.Change(result = ModeModel.Change.Result.Refused("no"))))
        assertEquals(StatusLine.Receipt.UNCONFIRMED, receipt(ModeModel.Change(result = ModeModel.Change.Result.Unconfirmed)))
        assertNull(receipt(ModeModel.Change(result = ModeModel.Change.Result.Superseded)))
    }

    private fun line(site: SiteModel, mode: ModeModel = FakeMode(), online: Boolean = true): String =
        StatusLine.make(StatusLine.facts(site, mode, demo = false, online = online, noCarrier = false, receipt = null)).text
}
