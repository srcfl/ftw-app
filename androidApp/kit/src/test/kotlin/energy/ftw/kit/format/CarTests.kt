package energy.ftw.kit.format

import energy.ftw.demo.DemoCar
import energy.ftw.demo.LoopbackCarrier
import energy.ftw.demo.SimulatedBox
import energy.ftw.demo.SimulatedHouse
import energy.ftw.kit.protocol.CommandError
import energy.ftw.kit.protocol.SessionError
import energy.ftw.kit.state.AppModel
import energy.ftw.kit.state.InControl
import energy.ftw.kit.state.LoadpointsModel
import energy.ftw.kit.state.noSockets
import energy.ftw.kit.store.MemoryStore
import energy.ftw.kit.support.ManualScheduler
import energy.ftw.kit.task
import energy.ftw.shared.ReceiptLog
import energy.ftw.shared.Words.Language
import energy.ftw.shared.parseJson
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.CmdResult
import energy.ftw.wire.protocol.Contract
import energy.ftw.wire.protocol.Source
import energy.ftw.wire.support.get
import energy.ftw.wire.support.number
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The car view's rules: where a level comes from and how old it is, the
 * receipt under every command, the ready time the box really uses, and
 * whether the car makes it. In English unless a test says otherwise.
 *
 * FTWKitTests/CarTests.swift's `CarTextTests` suite, whose subject is
 * EV.swift's `EVText`, with its test of `InControl` (NowModels.swift).
 */
class CarTextTests {
    companion object {
        val utc: ZoneId = ZoneId.of("UTC")
        val stockholm: ZoneId = ZoneId.of("Europe/Stockholm")

        /** 2026-10-12 10:00:00 UTC. */
        const val t: Double = 1_791_799_200_000.0

        fun noon(day: Int, month: Int = 10): Instant = ZonedDateTime.of(2026, month, day, 12, 0, 0, 0, stockholm).toInstant()

        fun utcDate(s: String): Instant = Instant.parse(s)
    }

    private fun lp(json: String): Loadpoint = Loadpoint.from(checkNotNull(parseJson(json)))

    private fun ms(at: Instant): Double = at.toEpochMilli().toDouble()

    // The level's origin and age

    @Test
    fun theLevelSaysWhoSaidIt() {
        AppWords.withLanguage(Language.EN) {
            val assumed = lp("""{"id":"a","plugged_in":true,"current_soc":0.2,"soc_source":"assumed"}""")
            val a = assertNotNull(EVText.level(assumed, answeredAtMs = t, nowMs = t))
            assertEquals(EVText.Level.Origin.ASSUMED, a.origin)
            assertEquals(20.0, a.pct)
            assertEquals("FTW assumes 20 %.", EVText.origin(a, zone = utc))
            assertEquals("FTW assumes", EVText.originShort(a, zone = utc))

            val estimated = lp("""{"id":"a","plugged_in":true,"current_soc":0.46,"soc_source":"inferred"}""")
            assertEquals(EVText.Level.Origin.ESTIMATED, EVText.level(estimated, answeredAtMs = t, nowMs = t)?.origin)

            // Set from this phone: said as such, and once the box has added
            // what charged since, both numbers are honest.
            val set = EVText.LevelSet(pct = 40.0, atMs = t - 600_000)
            val you = assertNotNull(EVText.level(estimated, answeredAtMs = t, nowMs = t, set = set))
            assertEquals(EVText.Level.Origin.YOU, you.origin)
            assertEquals(46.0, you.pct)
            assertEquals("Set to 40 % at 09:50, plus what has charged since.", EVText.origin(you, zone = utc))
            val same = assertNotNull(
                EVText.level(lp("""{"id":"a","plugged_in":true,"current_soc":0.4,"soc_source":"inferred"}"""), answeredAtMs = t, nowMs = t, set = set),
            )
            assertEquals("You set 40 % at 09:50", EVText.origin(same, zone = utc))

            val completed = lp("""{"id":"a","plugged_in":true,"current_soc":0.8,"soc_source":"completed"}""")
            assertEquals(EVText.Level.Origin.UNCONFIRMED, EVText.level(completed, answeredAtMs = t, nowMs = t)?.origin)

            // No car on the cable: no level, and none offered.
            assertNull(EVText.level(lp("""{"id":"a","plugged_in":false,"current_soc":0.6}"""), answeredAtMs = t, nowMs = t))
        }
    }

    /**
     * Core plans from a car's report for five minutes. Older than that the
     * view still shows it, dated "last reported HH:MM".
     */
    @Test
    fun aCarsLevelOlderThanFiveMinutesIsDated() {
        AppWords.withLanguage(Language.EN) {
            val fresh = lp("""{"id":"a","plugged_in":true,"current_soc":0.6,"soc_source":"vehicle","vehicle_driver":"vag","vehicle_soc":0.64,"vehicle_soc_age_s":300}""")
            val f = assertNotNull(EVText.level(fresh, answeredAtMs = t, nowMs = t))
            assertEquals(EVText.Level.Origin.CAR, f.origin)
            assertEquals(64.0, f.pct)
            assertEquals("From the car", EVText.origin(f, zone = utc))

            val old = lp("""{"id":"a","plugged_in":true,"current_soc":0.6,"soc_source":"inferred","vehicle_driver":"vag","vehicle_soc":0.64,"vehicle_soc_age_s":301}""")
            val o = assertNotNull(EVText.level(old, answeredAtMs = t, nowMs = t))
            assertEquals(EVText.Level.Origin.CAR_EARLIER, o.origin)
            assertEquals(t - 301_000, o.atMs)
            assertEquals("From the car, last reported 09:54", EVText.origin(o, zone = utc))
            assertEquals("reported 09:54", EVText.originShort(o, zone = utc))

            // The same answer ages on screen: two minutes later it is dated.
            assertEquals(EVText.Level.Origin.CAR_EARLIER, EVText.level(fresh, answeredAtMs = t, nowMs = t + 120_000)?.origin)

            // The box's own stale flag dates it whatever the age.
            val flagged = lp("""{"id":"a","plugged_in":true,"soc_source":"inferred","vehicle_driver":"vag","vehicle_soc":0.5,"vehicle_soc_age_s":10,"vehicle_stale":true}""")
            assertEquals(EVText.Level.Origin.CAR_EARLIER, EVText.level(flagged, answeredAtMs = t, nowMs = t)?.origin)

            // A box without vehicle_soc still dates a vehicle level by its age.
            val legacy = lp("""{"id":"a","plugged_in":true,"current_soc":0.6,"soc_source":"vehicle","vehicle_soc_age_s":900}""")
            assertEquals(EVText.Level.Origin.CAR_EARLIER, EVText.level(legacy, answeredAtMs = t, nowMs = t)?.origin)

            // A level set here after the car's last report wins.
            val later = EVText.LevelSet(pct = 70.0, atMs = t - 60_000)
            assertEquals(EVText.Level.Origin.YOU, EVText.level(old, answeredAtMs = t, nowMs = t, set = later)?.origin)
            val earlier = EVText.LevelSet(pct = 70.0, atMs = t - 900_000)
            assertEquals(EVText.Level.Origin.CAR_EARLIER, EVText.level(old, answeredAtMs = t, nowMs = t, set = earlier)?.origin)
        }
    }

    @Test
    fun theLevelInSwedish() {
        AppWords.withLanguage(Language.SV) {
            val assumed = assertNotNull(
                EVText.level(lp("""{"id":"a","plugged_in":true,"current_soc":0.2,"soc_source":"assumed"}"""), answeredAtMs = t, nowMs = t),
            )
            assertEquals("FTW antar 20 %.", EVText.origin(assumed, zone = utc))
            val old = assertNotNull(
                EVText.level(
                    lp("""{"id":"a","plugged_in":true,"soc_source":"inferred","vehicle_driver":"vag","vehicle_soc":0.64,"vehicle_soc_age_s":2400}"""),
                    answeredAtMs = t,
                    nowMs = t,
                ),
            )
            assertEquals("Från bilen, senast rapporterad 11:20", EVText.origin(old, zone = stockholm))
            val you = EVText.Level(pct = 40.0, origin = EVText.Level.Origin.YOU, atMs = t, setPct = null)
            assertEquals("Du angav 40 % kl. 12:00", EVText.origin(you, zone = stockholm))
            assertEquals("Laddar med 7,2 kW", EVText.status(lp("""{"id":"a","plugged_in":true,"current_power_w":7200}""")))
        }
    }

    /** A finger along the battery sets the level by fives, and holds at its ends. */
    @Test
    fun aFingerSetsTheLevelByFives() {
        assertEquals(0.0, EVText.draggedLevel(at = -40.0, width = 200.0))
        assertEquals(60.0, EVText.draggedLevel(at = 121.0, width = 200.0))
        assertEquals(65.0, EVText.draggedLevel(at = 126.0, width = 200.0))
        assertEquals(100.0, EVText.draggedLevel(at = 900.0, width = 200.0))
        assertEquals(0.0, EVText.draggedLevel(at = 10.0, width = 0.0))
    }

    /** The question stands while the box guesses, then until the receipt of its answer has gone; a level corrected later opens none. */
    @Test
    fun theQuestionStandsUntilItsReceiptHasGone() {
        assertTrue(EVText.asksLevel(guessed = true, asked = false, answered = false))
        assertTrue(EVText.asksLevel(guessed = false, asked = true, answered = true))
        assertFalse(EVText.asksLevel(guessed = false, asked = true, answered = false))
        assertFalse(EVText.asksLevel(guessed = false, asked = false, answered = true))
    }

    @Test
    fun plusAndMinusMoveByFive() {
        assertEquals(45.0, EVText.stepped(41.0, up = true))
        assertEquals(40.0, EVText.stepped(41.0, up = false))
        assertEquals(45.0, EVText.stepped(40.0, up = true))
        assertEquals(35.0, EVText.stepped(40.0, up = false))
        assertEquals(100.0, EVText.stepped(100.0, up = true))
        assertEquals(0.0, EVText.stepped(0.0, up = false))
    }

    // The outcome row

    @Test
    fun theReceiptFollowsAckAndResult() {
        AppWords.withLanguage(Language.EN) {
            val sending = EVText.outcome(EVText.Step(ask = EVText.Step.Ask.Level(40.0)), null)
            assertTrue(sending.sent == EVText.Outcome.Mark.DONE && sending.received == EVText.Outcome.Mark.ACTIVE && sending.done == EVText.Outcome.Mark.WAITING)
            assertEquals(EVText.Outcome.Tone.WORKING, sending.tone)
            assertEquals("Sending 40 % to FTW…", sending.text)

            val received = EVText.outcome(EVText.Step(ask = EVText.Step.Ask.Level(40.0), acked = true), null)
            assertTrue(received.received == EVText.Outcome.Mark.DONE && received.done == EVText.Outcome.Mark.ACTIVE)
            assertEquals("FTW received 40 %.", received.text)

            val done = EVText.outcome(EVText.Step(ask = EVText.Step.Ask.Level(40.0), acked = true, result = EVText.Step.Result.Applied(observed = 0.4)), null)
            assertTrue(done.received == EVText.Outcome.Mark.DONE && done.done == EVText.Outcome.Mark.DONE && done.tone == EVText.Outcome.Tone.DONE)
            assertEquals("FTW now plans from 40 %.", done.text)

            val superseded = EVText.outcome(
                EVText.Step(ask = EVText.Step.Ask.Level(40.0), acked = true, result = EVText.Step.Result.Superseded(observed = 0.45)),
                null,
            )
            assertTrue(superseded.done == EVText.Outcome.Mark.FAILED && superseded.tone == EVText.Outcome.Tone.WARNING)
            assertEquals("FTW kept 45 %. A newer level came first.", superseded.text)

            val unconfirmed = EVText.outcome(
                EVText.Step(ask = EVText.Step.Ask.ChargeNow, acked = true, result = EVText.Step.Result.Unconfirmed(note = null)),
                null,
            )
            assertTrue(unconfirmed.done == EVText.Outcome.Mark.WAITING && unconfirmed.tone == EVText.Outcome.Tone.WARNING)
            assertEquals("FTW received it but has not confirmed the result yet.", unconfirmed.text)

            // Refused after the box took it, and never reaching it at all.
            val why = EVText.refusal(
                CmdResult(cmdId = "c", state = CmdResult.State.REJECTED, errorCode = "E_UNAVAILABLE", errorArgs = mapOf("reason" to Cbor.Text("unplugged"))),
            )
            assertEquals("Plug the car in first. FTW takes a level only while the car is plugged in.", why)
            val refused = EVText.outcome(EVText.Step(ask = EVText.Step.Ask.Level(40.0), acked = true, result = EVText.Step.Result.Refused(why)), null)
            assertTrue(refused.received == EVText.Outcome.Mark.DONE && refused.done == EVText.Outcome.Mark.FAILED && refused.tone == EVText.Outcome.Tone.FAILED)
            assertEquals(why, refused.text)
            val lost = EVText.outcome(
                EVText.Step(ask = EVText.Step.Ask.ChargeNow, result = EVText.Step.Result.Refused(EVText.failure(CommandError(code = "E_NO_ACK", help = "")))),
                null,
            )
            assertTrue(lost.received == EVText.Outcome.Mark.FAILED && lost.done == EVText.Outcome.Mark.FAILED)
            assertEquals("Did not reach FTW. Try again.", lost.text)
            assertEquals("Not connected to FTW right now. Try again when the connection is back.", EVText.failure(SessionError.NoCarrier()))

            // Done for Charge now means the box holds it; the charger's own
            // account says whether the car takes it.
            val started = EVText.Step(ask = EVText.Step.Ask.ChargeNow, acked = true, result = EVText.Step.Result.Applied(observed = 11_000.0))
            assertEquals("FTW started charging. Waiting for the car to draw power.", EVText.outcome(started, null).text)
            val drawing = lp("""{"id":"a","plugged_in":true,"manual_active":true,"manual_charge_w":11000,"current_power_w":11000,"manual":{"state":"charging"}}""")
            assertEquals("Charging at 11 kW. The plan waits until you go back to it.", EVText.outcome(started, drawing).text)
            val refusing = lp("""{"id":"a","plugged_in":true,"manual_active":true,"manual_charge_w":11000,"manual":{"state":"not_drawing"}}""")
            assertEquals("The car is not taking power. Check the car's charge limit.", EVText.outcome(started, refusing).text)
            assertEquals(
                "Back to the plan. FTW decides when to charge.",
                EVText.outcome(EVText.Step(ask = EVText.Step.Ask.Resume, acked = true, result = EVText.Step.Result.Applied(observed = 0.0)), null).text,
            )
        }
    }

    @Test
    fun theReceiptInSwedish() {
        AppWords.withLanguage(Language.SV) {
            val r = EVText.outcome(EVText.Step(ask = EVText.Step.Ask.ChargeNow, acked = true), null)
            assertEquals("FTW har tagit emot det.", r.text)
            assertEquals(
                "Pausad. Bilen laddar inte förrän du väljer.",
                EVText.outcome(EVText.Step(ask = EVText.Step.Ask.Pause, acked = true, result = EVText.Step.Result.Applied(observed = 0.0)), null).text,
            )
            assertEquals("Skickat", AppWords.text("Sent"))
            assertEquals("Mottaget", AppWords.text("Received"))
            assertEquals("Utfört", AppWords.text("Done"))
        }
    }

    // The ready time over 25 October 2026

    /**
     * Summer time ends on 25 October 2026. 07:00 is 05:00 UTC before and
     * 06:00 UTC after; the box keeps 07:00 and answers with today's minute.
     */
    @Test
    fun theReadyTimeIsTheHouseholdClockAcrossOctober25() {
        val z = stockholm
        assertEquals(300, EVText.minuteUTC(clock = 420, at = noon(24), zone = z))
        assertEquals(360, EVText.minuteUTC(clock = 420, at = noon(25), zone = z))
        assertEquals(360, EVText.minuteUTC(clock = 420, at = noon(26), zone = z))
        assertEquals(420, EVText.clockFromUTC(300, at = noon(24), zone = z))
        assertEquals(420, EVText.clockFromUTC(360, at = noon(25), zone = z))
        assertEquals(420, EVText.clockFromUTC(360, at = noon(26), zone = z))
        // A box that kept the UTC minute really charges by 06:00 after the
        // change, and the view says 06:00 rather than the 07:00 once asked.
        assertEquals(360, EVText.clockFromUTC(300, at = noon(26), zone = z))

        // The hour that happens twice counts its first pass; the hour that
        // never happens (29 March) gives the end of the gap. Core does both.
        assertEquals(30, EVText.minuteUTC(clock = 150, at = noon(25), zone = z))
        assertEquals(60, EVText.minuteUTC(clock = 150, at = noon(29, 3), zone = z))
    }

    @Test
    fun theGoalShowsTheWallTimeTheBoxUses() {
        AppWords.withLanguage(Language.EN) {
            val z = stockholm
            val before = lp("""{"id":"a","plugged_in":true,"schedule":{"soc":0.8,"time_of_day_min_utc":300,"recurring":true,"days":31}}""")
            val after = lp("""{"id":"a","plugged_in":true,"schedule":{"soc":0.8,"time_of_day_min_utc":360,"recurring":true,"days":31}}""")
            val clocked = lp("""{"id":"a","plugged_in":true,"schedule":{"soc":0.8,"time_of_day_min_utc":300,"time_of_day_min":420,"recurring":true,"days":31}}""")
            assertEquals("80 % by 07:00 on weekdays", EVText.goal(assertNotNull(before.schedule), at = noon(24), zone = z))
            assertEquals("80 % by 07:00 on weekdays", EVText.goal(assertNotNull(after.schedule), at = noon(26), zone = z))
            // A box that sends the household clock is read as it says.
            assertEquals("80 % by 07:00 on weekdays", EVText.goal(assertNotNull(clocked.schedule), at = noon(26), zone = z))

            // From Saturday noon the next weekday 07:00 is Monday, in winter time.
            val next = EVText.nextDeadlineMs(assertNotNull(before.schedule), nowMs = ms(noon(24)), zone = z)
            assertEquals(ms(utcDate("2026-10-26T06:00:00Z")), next)
            val daily = assertNotNull(before.schedule).copy(days = 0)
            val sunday = EVText.nextDeadlineMs(daily, nowMs = ms(noon(24)), zone = z)
            assertEquals(ms(utcDate("2026-10-25T06:00:00Z")), sunday)
        }
        AppWords.withLanguage(Language.SV) {
            val s = Loadpoint.Schedule(
                socPct = 80.0, timeOfDayMinUTC = 300, clockMin = null, surplusUnlockPct = 0.0, recurring = true, days = 0b0011111, finishAtVehicleLimit = false,
            )
            assertEquals("80 % till 07:00 vardagar", EVText.goal(s, at = noon(24), zone = stockholm))
        }
    }

    @Test
    fun theHouseholdZoneIsTheBoxsWhenItNamesOne() {
        val phone = ZoneId.of("America/New_York")
        assertEquals(stockholm, EVText.householdZone(boxTZ = "Europe/Stockholm", phone = phone))
        assertEquals(phone, EVText.householdZone(boxTZ = "Local", phone = phone))
        assertEquals(ZoneId.of("UTC"), EVText.householdZone(boxTZ = "UTC", phone = phone))
        assertEquals(ZoneId.of("Etc/UTC"), EVText.householdZone(boxTZ = "Etc/UTC", phone = phone))
        assertEquals(phone, EVText.householdZone(boxTZ = "", phone = phone))
        assertEquals(phone, EVText.householdZone(boxTZ = "Not/AZone", phone = phone))
        AppWords.withLanguage(Language.EN) {
            val away = lp("""{"id":"a","plugged_in":true,"schedule":{"soc":0.8,"time_of_day_min_utc":300,"recurring":true,"days":0}}""")
            val now = ms(noon(24))
            assertEquals("Next: tomorrow 07:00, home time", EVText.nextGoal(away, nowMs = now, zone = stockholm, phone = phone))
            assertEquals("Next: tomorrow 07:00", EVText.nextGoal(away, nowMs = now, zone = stockholm, phone = stockholm))
        }
    }

    /**
     * Android's own: a zone's name reads as on iPhone. Each expectation is
     * what `TimeZone(identifier:)` gave on macOS 27 on 12 Nov 2026, as the
     * offset at 15 June 2025, or nil, which leaves the phone's zone.
     */
    @Test
    fun aZoneNameReadsAsOnIPhone() {
        val phone = ZoneId.of("Pacific/Chatham")
        val at = Instant.ofEpochSecond(1_750_000_000)
        val cases = listOf(
            "Europe/Stockholm" to 7_200, "UTC" to 0, "GMT" to 0, "GMT0" to 0, "Etc/GMT+1" to -3_600, "US/Pacific" to -25_200,
            "PST" to -25_200, "EST" to -18_000, "MST" to -25_200, "HST" to -36_000, "BST" to 21_600, "ECT" to 7_200, "IST" to 19_800,
            "JST" to 32_400, "EST5EDT" to -14_400,
            "GMT+1" to 3_600, "GMT+01" to 3_600, "GMT+01:00" to 3_600, "GMT+0100" to 3_600, "GMT+1:30" to 5_400, "GMT+0130" to 5_400,
            "GMT+0:30" to 1_800, "GMT+1:59" to 7_140, "GMT+18" to 64_800, "GMT+18:00" to 64_800, "GMT-5" to -18_000, "GMT-0" to 0,
            "UTC+1" to 3_600, "UTC+1:30" to 5_400, "UTC+0130" to 5_400, "UTC-0:45" to -2_700, "UTC-12" to -43_200, "UTC-00:00" to 0,
            "UT" to null, "Z" to null, "utc" to null, "europe/stockholm" to null, "CEST" to null, "+01:00" to null, "+0100" to null,
            "-05:00" to null, "UT+1" to null, "UT+01:00" to null, "GMT+130" to null, "GMT+013" to null, "GMT+1:3" to null,
            "GMT+1:60" to null, "GMT+18:01" to null, "GMT-18:30" to null, "GMT+19" to null, "GMT+01:00:00" to null, "GMT+" to null,
            "GMT+1h" to null, "UTC0" to null, " Europe/Stockholm" to null, "Not/AZone" to null,
        )
        for ((name, offset) in cases) {
            val zone = EVText.householdZone(boxTZ = name, phone = phone)
            if (offset == null) {
                assertEquals(phone, zone, name)
            } else {
                assertEquals(offset, zone.rules.getOffset(at).totalSeconds, name)
            }
        }
    }

    /**
     * Android's own: `onUTC` asks java.time for the next change of offset
     * where Swift asks for the next daylight saving change. Over every zone
     * on both platforms, every third day of 2026 and 2027, the two gave the
     * same answer (12 Nov 2026); these cases pin the kinds there are.
     */
    @Test
    fun onUTCAgreesWithIPhoneOnEveryKindOfZone() {
        fun at(s: Long) = Instant.ofEpochSecond(s)
        val jan = at(1_767_225_600) // 1 January 2026
        assertTrue(EVText.onUTC(ZoneId.of("UTC"), stockholm, jan))
        assertTrue(EVText.onUTC(ZoneId.of("GMT"), stockholm, jan))
        assertTrue(EVText.onUTC(ZoneId.of("Africa/Abidjan"), stockholm, jan))
        assertTrue(EVText.onUTC(ZoneId.of("America/Danmarkshavn"), stockholm, jan))
        // At 0 now, with a change ahead: not a box on UTC.
        assertTrue(!EVText.onUTC(ZoneId.of("Europe/London"), stockholm, jan))
        assertTrue(!EVText.onUTC(ZoneId.of("Antarctica/Troll"), stockholm, jan))
        // Ramadan, when Morocco's clock stands at 0 until 22 March 2026.
        assertTrue(!EVText.onUTC(ZoneId.of("Africa/Casablanca"), stockholm, at(1_771_372_800)))
        // The phone on UTC too: nothing to say.
        assertTrue(!EVText.onUTC(ZoneId.of("UTC"), ZoneId.of("Etc/UTC"), jan))
    }

    /**
     * A box whose host names no zone runs its clock on UTC: a goal of
     * 17:00 is 17:00 UTC, 18:00 in Stockholm in winter. The goal and the
     * next deadline say the same hour, and say it is UTC.
     */
    @Test
    fun aBoxOnUTCSaysItsGoalIsInUTC() {
        val zone = EVText.householdZone(boxTZ = "Etc/UTC", phone = stockholm)
        val car = lp(
            """{"id":"a","plugged_in":true,"target_time":"2026-11-01T17:00:00Z","schedule":{"soc":1,"time_of_day_min_utc":1020,"time_of_day_min":1020,"recurring":true,"days":64}}""",
        )
        val now = utcDate("2026-10-31T11:00:00Z")
        val nowMs = ms(now)
        val goal = assertNotNull(car.schedule)
        AppWords.withLanguage(Language.EN) {
            assertEquals("100 % by 17:00 UTC on Sun", EVText.goal(goal, at = now, zone = zone, phone = stockholm))
            assertEquals("Next: tomorrow 17:00 UTC. FTW's clock is set to UTC.", EVText.nextGoal(car, nowMs = nowMs, zone = zone, phone = stockholm))
            // Without a box zone, or with a phone on UTC, nothing is said.
            assertEquals("Next: tomorrow 17:00", EVText.nextGoal(car, nowMs = nowMs, zone = zone, phone = zone))
        }
        AppWords.withLanguage(Language.SV) {
            assertEquals("Nästa gång: imorgon 17:00 UTC. FTW:s klocka går på UTC.", EVText.nextGoal(car, nowMs = nowMs, zone = zone, phone = stockholm))
        }
    }

    // Will the car be ready?

    @Test
    fun readinessComesFromThePlansShortfall() {
        AppWords.withLanguage(Language.EN) {
            val z = stockholm
            val now = ms(noon(24))
            val json =
                """{"id":"a","plugged_in":true,"current_soc":0.35,"soc_source":"inferred","vehicle_capacity_wh":64000,"target_time":"2026-10-25T06:00:00Z","schedule":{"soc":0.8,"time_of_day_min_utc":360,"recurring":true,"days":0}}"""
            val car = lp(json)
            val level = EVText.level(car, answeredAtMs = now, nowMs = now)
            val by = ms(utcDate("2026-10-25T06:00:00Z"))
            assertEquals(EVText.Readiness.OnTrack(targetPct = 80.0, byMs = by), EVText.readiness(car, level = level, shortfallWh = 0.0, nowMs = now, zone = z))
            val short = assertNotNull(EVText.readiness(car, level = level, shortfallWh = 18_200.0, nowMs = now, zone = z))
            assertEquals(EVText.Readiness.Short(reachPct = 51.0, targetPct = 80.0, byMs = by), short)
            assertEquals("Will not make it: about 51 % by tomorrow 07:00, not 80 %.", EVText.readiness(short, level = level, nowMs = now, zone = z))
            assertEquals(
                "On track: 80 % by today 13:00.",
                EVText.readiness(EVText.Readiness.OnTrack(targetPct = 80.0, byMs = now + 3_600_000), level = level, nowMs = now, zone = z),
            )

            // From a guess, it says so.
            val guessed = EVText.Level(pct = 20.0, origin = EVText.Level.Origin.ASSUMED, atMs = null, setPct = null)
            assertTrue(
                EVText.readiness(EVText.Readiness.OnTrack(targetPct = 80.0, byMs = now + 3_600_000), level = guessed, nowMs = now, zone = z)
                    .endsWith("Counted from FTW's guess of 20 %."),
            )

            // Nothing claimed without the box's word.
            assertNull(EVText.readiness(car, level = level, shortfallWh = null, nowMs = now, zone = z))
            val pending = lp(json.replace("\"id\":\"a\",", "\"id\":\"a\",\"plan_pending\":true,"))
            assertNull(EVText.readiness(pending, level = level, shortfallWh = 0.0, nowMs = now, zone = z))
            val holding = lp(json.replace("\"id\":\"a\",", "\"id\":\"a\",\"manual_active\":true,"))
            assertNull(EVText.readiness(holding, level = level, shortfallWh = 0.0, nowMs = now, zone = z))
            val done = lp(json.replace("\"id\":\"a\",", "\"id\":\"a\",\"goal_complete\":true,"))
            assertEquals(EVText.Readiness.Reached, EVText.readiness(done, level = level, shortfallWh = null, nowMs = now, zone = z))
        }
    }

    // Is FTW in control?

    private fun source(kind: String, name: String, state: String): Source = checkNotNull(
        Source.from(
            Cbor.map(
                "kind" to Cbor.Text(kind), "name" to Cbor.Text(name), "lastOkMs" to Cbor.int(0),
                "staleAfterMs" to Cbor.int(10_000), "state" to Cbor.Text(state),
            ),
        ),
    )

    @Test
    fun inControlComesFromTheStreamAndIsNeverGreenFromACache() {
        AppWords.withLanguage(Language.EN) {
            val live = mapOf("meter" to source("meter", "sdm630", "live"), "inverter" to source("inverter", "sungrow", "live"))
            val ok = InControl.answer(streaming = true, lastKnownMs = null, dispatchBlockedBy = emptyList(), sources = live)
            assertEquals(InControl.Tone.OK, ok.tone)
            assertEquals("Yes, FTW is in control", ok.title)

            // The same facts from a cache, or from a stream gone quiet, are not a yes.
            val cached = InControl.answer(streaming = false, lastKnownMs = t, dispatchBlockedBy = emptyList(), sources = live, zone = utc)
            assertEquals(InControl.Tone.STALE, cached.tone)
            assertEquals("Not live right now", cached.title)
            assertEquals("Last known 10:00.", cached.detail)

            assertEquals(InControl.Tone.WARNING, InControl.answer(streaming = true, lastKnownMs = null, dispatchBlockedBy = listOf("meter"), sources = live).tone)

            val quiet = live.toMutableMap()
            quiet["inverter"] = source("inverter", "sungrow", "down")
            val one = InControl.answer(streaming = true, lastKnownMs = null, dispatchBlockedBy = emptyList(), sources = quiet)
            assertEquals(InControl.Tone.WARNING, one.tone)
            assertEquals("The inverter is not reporting", one.title)
            assertEquals("sungrow", one.detail)
            quiet["meter"] = source("meter", "sdm630", "stale")
            assertEquals("2 devices are not reporting", InControl.answer(streaming = true, lastKnownMs = null, dispatchBlockedBy = emptyList(), sources = quiet).title)
        }
        AppWords.withLanguage(Language.SV) {
            assertEquals("Ja, FTW styr", InControl.answer(streaming = true, lastKnownMs = null, dispatchBlockedBy = emptyList(), sources = emptyMap()).title)
            assertEquals("Styr FTW?", AppWords.text("Is FTW in control?"))
        }
    }
}

/**
 * CarTests.swift's `CarFlowTests`: the car view against the simulated box:
 * plug in, give a level, set a goal, Charge now and back to the plan, and
 * every receipt on the way. Left out: `aColdStartPaintsTheCarFromTheCache`,
 * which reads the widgets' car record (`CacheReader`, `CarEntry`: A9).
 * `LoopbackTests` is in `:demo`'s tests.
 */
class CarFlowTests {
    /** The demo home with a charger that ramps over four seconds. */
    class Rig(val test: TestScope, nowMs: Double = CarTextTests.t) {
        val scheduler = ManualScheduler(nowMs)
        var box: SimulatedBox? = null
            private set
        val app: AppModel = AppModel(
            MemoryStore(), files = null, passkeys = null, scope = test.backgroundScope, scheduler = scheduler,
            build = "test", ua = "test", makeSocket = noSockets,
            demo = { s ->
                val box = SimulatedBox(s, SimulatedHouse(timeZone = CarTextTests.stockholm))
                box.resultDelayMs = 900.0
                box.house.chargerRampMs = 4_000.0
                this.box = box
                LoopbackCarrier(box, s)
            },
        )

        fun run(ms: Double, step: Double = 50.0) {
            var left = ms
            while (left > 0) {
                test.runCurrent()
                scheduler.advance(min(step, left))
                left -= step
            }
            test.runCurrent()
        }
    }

    @Test
    fun plugInGiveALevelSetAGoalAndChargeNow() = runTest {
        AppWords.withLanguage(Language.EN) {
            val rig = Rig(this)
            rig.app.startDemo()
            val home = assertNotNull(rig.app.home)
            val box = assertNotNull(rig.box)
            home.loadpoints.activate()
            rig.run(1_500.0)
            val car = assertNotNull(home.loadpoints.points.firstOrNull())
            assertTrue(car.pluggedIn)
            assertEquals(CarTextTests.stockholm, home.loadpoints.zone)
            assertEquals(EVText.Level.Origin.ASSUMED, home.loadpoints.level(car)?.origin)
            assertEquals(20.0, home.loadpoints.level(car)?.pct)

            // The level: sent, received, done, and then "you set".
            val level = task { home.loadpoints.setLevel(car, pct = 40.0) }
            rig.run(100.0)
            assertEquals(EVText.Step(EVText.Step.Ask.Level(40.0)), home.loadpoints.levelStep[car.id])
            // The tap shows as the chosen chip, never as the level: only the
            // box's answer moves the number.
            assertEquals(40.0, home.loadpoints.chosenLevel(car))
            assertEquals(20.0, home.loadpoints.level(car)?.pct)
            assertEquals(EVText.Level.Origin.ASSUMED, home.loadpoints.level(car)?.origin)
            rig.run(300.0)
            assertEquals(true, home.loadpoints.levelStep[car.id]?.acked)
            assertNull(home.loadpoints.levelStep[car.id]?.result)
            rig.run(1_500.0)
            level.value
            assertEquals(EVText.Step.Result.Applied(0.4), home.loadpoints.levelStep[car.id]?.result)
            assertEquals(Contract.OP_LOADPOINT_SOC_SET, box.receivedCommands.last())
            val after = assertNotNull(home.loadpoints.points.firstOrNull())
            assertEquals(EVText.Level.Origin.YOU, home.loadpoints.level(after)?.origin)
            assertEquals(40.0, home.loadpoints.level(after)?.pct)

            // Three quick taps send the last one, not three.
            val sent = box.receivedCommands.size
            val a = task { home.loadpoints.setLevel(after, pct = 45.0) }
            val b = task { home.loadpoints.setLevel(after, pct = 50.0) }
            val c = task { home.loadpoints.setLevel(after, pct = 55.0) }
            rig.run(5_000.0)
            a.value
            b.value
            c.value
            assertEquals(2, box.receivedCommands.size - sent)
            assertEquals(0.55, box.house.carSocFraction)

            // The goal, saved as the household clock, read back on it.
            home.loadpoints.saveGoalAndWait(car, rig, socPct = 90.0, clock = 6 * 60 + 30, recurring = true, days = 0b0011111)
            assertEquals(390, box.house.schedule?.clockMin)
            assertEquals(LoadpointsModel.GoalSave.Saved, home.loadpoints.goalSave[car.id])
            val goal = assertNotNull(home.loadpoints.points.firstOrNull()?.schedule)
            assertEquals("90\u00A0% by 06:30 on weekdays", EVText.goal(goal, at = Instant.ofEpochMilli(CarTextTests.t.toLong()), zone = home.loadpoints.zone))

            // Whether it makes it comes from the plan's shortfall.
            home.loadpoints.watchPlan()
            rig.run(6_000.0, step = 100.0)
            assertNotNull(home.loadpoints.shortfallWh[car.id])
            val withGoal = assertNotNull(home.loadpoints.points.firstOrNull())
            assertNotNull(home.loadpoints.readiness(withGoal))
            home.loadpoints.unwatchPlan()

            // Charge now: no time limit, the charger's full current.
            val charge = task { home.loadpoints.chargeNow(withGoal) }
            rig.run(400.0)
            assertEquals(true, home.loadpoints.holdStep[car.id]?.acked)
            assertTrue(home.loadpoints.holdSending(withGoal))
            rig.run(1_500.0)
            charge.value
            assertEquals(EVText.Step.Result.Applied(11_000.0), home.loadpoints.holdStep[car.id]?.result)
            assertEquals(11_000.0, box.house.manualHoldW)
            rig.run(5_000.0, step = 100.0)
            home.loadpoints.reread()
            rig.run(500.0)
            val charging = assertNotNull(home.loadpoints.points.firstOrNull())
            assertTrue(charging.manualActive)
            assertEquals(11_000.0, charging.powerW)
            assertEquals("Charging at 11\u00A0kW. The plan waits until you go back to it.", home.loadpoints.holdOutcome(charging)?.text)
            // A plan set aside says nothing about the goal.
            assertNull(home.loadpoints.readiness(charging))

            val back = task { home.loadpoints.backToPlan(charging) }
            rig.run(2_000.0)
            back.value
            assertEquals("Back to the plan. FTW decides when to charge.", home.loadpoints.holdOutcome(charging)?.text)
            assertEquals(false, home.loadpoints.points.firstOrNull()?.manualActive)
            // A success fades once its effect is on screen.
            rig.run(LoadpointsModel.DONE_SHOWN_MS + 1_000, step = 500.0)
            assertNull(home.loadpoints.holdStep[car.id])
        }
    }

    @Test
    fun unpluggedTakesNoLevelAndSaysWhy() = runTest {
        AppWords.withLanguage(Language.EN) {
            val rig = Rig(this)
            rig.app.startDemo()
            val home = assertNotNull(rig.app.home)
            val box = assertNotNull(rig.box)
            home.loadpoints.activate()
            rig.run(1_500.0)
            val car = assertNotNull(home.loadpoints.points.firstOrNull())
            val set = task { home.loadpoints.setLevel(car, pct = 60.0) }
            rig.run(2_000.0)
            set.value
            assertNotNull(home.loadpoints.levelSet[car.id])

            box.setCarPluggedIn(false)
            home.loadpoints.reread()
            rig.run(1_000.0)
            val out = assertNotNull(home.loadpoints.points.firstOrNull())
            assertFalse(out.pluggedIn)
            assertNull(home.loadpoints.level(out))
            assertNull(home.loadpoints.levelSet[car.id])

            // The view offers no level now; if one is sent anyway, the box's
            // refusal reads as what to do.
            val refused = task { home.loadpoints.setLevel(out, pct = 60.0) }
            rig.run(2_000.0)
            refused.value
            assertEquals("Plug the car in first. FTW takes a level only while the car is plugged in.", home.loadpoints.levelOutcome(out)?.text)
            assertEquals(EVText.Outcome.Tone.FAILED, home.loadpoints.levelOutcome(out)?.tone)

            // Plugging in again starts over: FTW assumes 20 %.
            box.setCarPluggedIn(true)
            home.loadpoints.reread()
            rig.run(1_000.0)
            val back = assertNotNull(home.loadpoints.points.firstOrNull())
            assertEquals(EVText.Level.Origin.ASSUMED, home.loadpoints.level(back)?.origin)
            assertEquals(20.0, home.loadpoints.level(back)?.pct)
        }
    }

    /**
     * Charge now walks the receipt log in the order its evidence comes:
     * SENT at the tap, ACCEPTED on the box's ack, CONFIRMED on its result,
     * and MEASURED only once lane 0 shows the car drawing, here four
     * seconds later as the charger ramps. It fades 20 s after its last
     * slot lit.
     */
    @Test
    fun chargeNowWalksTheReceiptOnItsEvidence() = runTest {
        AppWords.withLanguage(Language.EN) {
            val rig = Rig(this)
            rig.app.startDemo()
            val home = assertNotNull(rig.app.home)
            val box = assertNotNull(rig.box)
            box.setCarPluggedIn(true)
            home.loadpoints.activate()
            rig.run(1_500.0)
            val car = assertNotNull(home.loadpoints.points.firstOrNull())
            assertTrue(car.pluggedIn)
            assertEquals(0.0, box.house.evWatts)
            fun marks(): List<ReceiptLog.Mark.State>? = home.loadpoints.holdReceipt(car)?.marks?.map { it.state }
            val (lit, waiting) = ReceiptLog.Mark.State.LIT to ReceiptLog.Mark.State.WAITING

            val charge = task { home.loadpoints.chargeNow(car) }
            runCurrent()
            assertEquals(listOf(lit, waiting, waiting, waiting), marks())
            rig.run(400.0)
            assertEquals(listOf(lit, lit, waiting, waiting), marks())
            rig.run(1_500.0)
            charge.value
            assertEquals(listOf(lit, lit, waiting, lit), marks())
            rig.run(5_000.0, step = 100.0)
            assertEquals(listOf(lit, lit, lit, lit), marks())
            assertEquals("SENT ▸ ACCEPTED ▸ MEASURED ▸ CONFIRMED", home.loadpoints.holdReceipt(car)?.line)
            rig.run(LoadpointsModel.DONE_SHOWN_MS + 1_500, step = 500.0)
            assertNull(home.loadpoints.holdStep[car.id])
        }
    }

    /** The box's refusal takes the last slot with its reason, and a level's receipt has no MEASURED. */
    @Test
    fun aRefusedLevelSaysWhyInTheLastSlot() = runTest {
        AppWords.withLanguage(Language.EN) {
            val rig = Rig(this)
            rig.app.startDemo()
            val home = assertNotNull(rig.app.home)
            val box = assertNotNull(rig.box)
            box.setCarPluggedIn(false)
            home.loadpoints.activate()
            rig.run(1_500.0)
            val out = assertNotNull(home.loadpoints.points.firstOrNull())
            val refused = task { home.loadpoints.setLevel(out, pct = 60.0) }
            rig.run(2_000.0)
            refused.value
            val receipt = assertNotNull(home.loadpoints.levelReceipt(out))
            assertEquals("SENT ▸ ACCEPTED ▸ REFUSED", receipt.line)
            assertEquals("Plug the car in first. FTW takes a level only while the car is plugged in.", receipt.refused)
            assertEquals(ReceiptLog.Mark.State.REFUSED, receipt.marks.lastOrNull()?.state)
        }
    }

    /**
     * MEASURED means lane 0 shows what was asked: drawing for Charge now,
     * still for Pause, the plan's own for Back to the plan; never a level.
     */
    @Test
    fun measuredMeansWhatWasAsked() {
        AppWords.withLanguage(Language.EN) {
            assertTrue(LoadpointsModel.measures(EVText.Step.Ask.ChargeNow, evW = 7_400.0, planCharges = false))
            assertFalse(LoadpointsModel.measures(EVText.Step.Ask.ChargeNow, evW = 42.0, planCharges = false))
            assertTrue(LoadpointsModel.measures(EVText.Step.Ask.Pause, evW = 0.0, planCharges = true))
            assertFalse(LoadpointsModel.measures(EVText.Step.Ask.Pause, evW = 7_400.0, planCharges = false))
            assertTrue(LoadpointsModel.measures(EVText.Step.Ask.Resume, evW = 0.0, planCharges = false))
            assertTrue(LoadpointsModel.measures(EVText.Step.Ask.Resume, evW = 11_000.0, planCharges = true))
            assertFalse(LoadpointsModel.measures(EVText.Step.Ask.Resume, evW = 0.0, planCharges = true))
            assertFalse(LoadpointsModel.measures(EVText.Step.Ask.Level(60.0), evW = 7_400.0, planCharges = true))
            val step = EVText.Step(EVText.Step.Ask.ChargeNow, acked = true, result = EVText.Step.Result.Superseded(null))
            assertEquals("Something else changed charging first. Try again.", EVText.receipt(step, null).refused)
        }
    }

    /** The demo answers "Is FTW in control?" from the stream alone. */
    @Test
    fun theDemoSaysFTWIsInControl() = runTest {
        val rig = Rig(this)
        rig.app.startDemo()
        val home = assertNotNull(rig.app.home)
        rig.run(3_000.0)
        val site = home.site
        val answer = InControl.answer(
            streaming = site.isLive, lastKnownMs = site.lastFrameAtMs, dispatchBlockedBy = site.session.dispatchBlockedBy, sources = site.session.sources,
        )
        assertEquals(InControl.Tone.OK, answer.tone)
        // No request was needed for it.
        assertTrue(assertNotNull(rig.box).receivedRequests.isEmpty())
    }

    /**
     * No timer reads the chargers, and no screen appearing while the
     * last read stands. A command does, and the stream saying the car
     * started drawing does.
     */
    @Test
    fun theChargersAreReadOnEventsNotOnATimer() = runTest {
        val rig = Rig(this)
        rig.app.startDemo()
        val home = assertNotNull(rig.app.home)
        val box = assertNotNull(rig.box)
        fun reads(): Int = box.receivedRequests.count { it == "GET /api/loadpoints" }
        home.loadpoints.activate()
        rig.run(1_000.0)
        assertEquals(1, reads())
        rig.run(60_000.0, step = 500.0)
        assertEquals(1, reads())

        // A second screen appearing is no reason to look again: what the
        // first one shows is the box's answer.
        home.loadpoints.activate()
        rig.run(1_000.0)
        assertEquals(1, reads())
        home.loadpoints.deactivate()

        // Charge now: one read after the box's answer, one when the stream
        // shows the car drawing power.
        val car = assertNotNull(home.loadpoints.points.firstOrNull())
        val charge = task { home.loadpoints.chargeNow(car) }
        rig.run(2_000.0)
        charge.value
        assertEquals(2, reads())
        assertEquals(0.0, home.loadpoints.points.firstOrNull()?.powerW)
        rig.run(5_000.0, step = 250.0)
        assertEquals(3, reads())
        assertEquals(11_000.0, home.loadpoints.points.firstOrNull()?.powerW)
        rig.run(60_000.0, step = 500.0)
        assertEquals(3, reads())

        // The plan's shortfall: read when the car view opens and when the
        // car's plan changes, not once a minute.
        val back = task { home.loadpoints.backToPlan(car) }
        rig.run(3_000.0)
        back.value
        fun plans(): Int = box.receivedRequests.count { it == "GET /api/mpc/plan" }
        home.loadpoints.watchPlan()
        rig.run(1_000.0)
        assertEquals(1, plans())
        rig.run(180_000.0, step = 1_000.0)
        assertEquals(1, plans())
    }

    /**
     * A save sends the household clock and today's UTC minute, built from
     * nothing read. A Core with srcfl/ftw#1586 takes the clock; an older
     * one reads the minute on today's date. Either way 07:00 is kept.
     */
    @Test
    fun aGoalSavesBothClocksAndEitherCoreKeepsTheTime() = runTest {
        for ((day, utc) in listOf(24 to 300, 26 to 360)) {
            for (household in listOf(true, false)) {
                val rig = Rig(this, nowMs = CarTextTests.noon(day).toEpochMilli().toDouble())
                rig.app.startDemo()
                val home = assertNotNull(rig.app.home)
                val box = assertNotNull(rig.box)
                box.readsHouseholdClock = household
                home.loadpoints.activate()
                rig.run(1_500.0)
                val car = assertNotNull(home.loadpoints.points.firstOrNull())
                home.loadpoints.saveGoalAndWait(car, rig, socPct = 80.0, clock = 7 * 60, recurring = true, days = 0b0011111)
                val body = assertNotNull(box.lastScheduleBody)
                assertEquals(420.0, body["time_of_day_min"]?.number)
                assertEquals(utc.toDouble(), body["time_of_day_min_utc"]?.number)
                assertEquals(420, box.house.schedule?.clockMin)
                // Read back: the clock when the box sends it, the minute otherwise.
                val back = assertNotNull(home.loadpoints.points.firstOrNull()?.schedule)
                assertEquals(if (household) 420 else null, back.clockMin)
                assertEquals(utc, back.timeOfDayMinUTC)
                assertEquals(420, EVText.goalClock(back, at = CarTextTests.noon(day), zone = home.loadpoints.zone))
            }
        }
    }

    /** Every demo situation opens, so each screen can be shown without a box. */
    @Test
    fun everyDemoCarOpens() = runTest {
        for (situation in DemoCar.entries) {
            val rig = Rig(this)
            rig.app.startDemo()
            val home = assertNotNull(rig.app.home)
            situation.apply(assertNotNull(rig.box).house, nowMs = rig.scheduler.nowMs)
            home.loadpoints.activate()
            rig.run(1_500.0)
            val car = assertNotNull(home.loadpoints.points.firstOrNull())
            when (situation) {
                DemoCar.UNPLUGGED -> assertFalse(car.pluggedIn)
                DemoCar.CAR -> assertEquals(EVText.Level.Origin.CAR, home.loadpoints.level(car)?.origin)
                DemoCar.CAR_OLD -> assertEquals(EVText.Level.Origin.CAR_EARLIER, home.loadpoints.level(car)?.origin)
                DemoCar.ASSUMED -> assertEquals(EVText.Level.Origin.ASSUMED, home.loadpoints.level(car)?.origin)
                DemoCar.ESTIMATED, DemoCar.LATE -> assertEquals(EVText.Level.Origin.ESTIMATED, home.loadpoints.level(car)?.origin)
                DemoCar.NO_GOAL -> assertNull(car.schedule)
                DemoCar.CHARGING -> assertTrue(car.manualActive)
                DemoCar.STEPS -> {
                    // A quarter now, then the night, toward one goal.
                    assertEquals(EVText.Level.Origin.ESTIMATED, home.loadpoints.level(car)?.origin)
                    assertTrue(car.planWindows.size == 2 && car.targetSocPct == 100.0)
                }
            }
        }
    }
}

/** Save a goal and let the box answer, as the car view's sheet does. */
fun LoadpointsModel.saveGoalAndWait(lp: Loadpoint, rig: CarFlowTests.Rig, socPct: Double, clock: Int, recurring: Boolean, days: Int) {
    val task = rig.test.task { saveGoal(lp, socPct = socPct, clock = clock, recurring = recurring, days = days, zone = zone) }
    rig.run(1_500.0)
    task.value
}
