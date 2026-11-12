package energy.ftw.kit.format

import energy.ftw.kit.protocol.CommandError
import energy.ftw.kit.protocol.SessionError
import energy.ftw.kit.state.InControl
import energy.ftw.kit.state.LoadpointsModel
import energy.ftw.shared.Words.Language
import energy.ftw.shared.parseJson
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.CmdResult
import energy.ftw.wire.protocol.Source
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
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
            assertEquals("FTW assumes 20 %. Nobody has told it the real level.", EVText.origin(a, zone = utc))
            assertEquals("FTW assumes", EVText.originShort(a, zone = utc))

            val estimated = lp("""{"id":"a","plugged_in":true,"current_soc":0.46,"soc_source":"inferred"}""")
            assertEquals(EVText.Level.Origin.ESTIMATED, EVText.level(estimated, answeredAtMs = t, nowMs = t)?.origin)

            // Set from this phone: said as such, and once the box has added
            // what charged since, both numbers are honest.
            val set = EVText.LevelSet(pct = 40.0, atMs = t - 600_000)
            val you = assertNotNull(EVText.level(estimated, answeredAtMs = t, nowMs = t, set = set))
            assertEquals(EVText.Level.Origin.YOU, you.origin)
            assertEquals(46.0, you.pct)
            assertEquals("You set 40 % at 09:50. FTW adds what has charged since.", EVText.origin(you, zone = utc))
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
            assertEquals("FTW antar 20 %. Ingen har angett den riktiga nivån.", EVText.origin(assumed, zone = utc))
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
            assertEquals("Nästa gång: i morgon 17:00 UTC. FTW:s klocka går på UTC.", EVText.nextGoal(car, nowMs = nowMs, zone = zone, phone = stockholm))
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
 * CarTests.swift's `CarFlowTests`: the car view against the simulated box.
 * One test needs no box and is here. The rest drive `AppModel` and
 * `SimulatedBox` and come with them: `plugInGiveALevelSetAGoalAndChargeNow`,
 * `unpluggedTakesNoLevelAndSaysWhy`, `chargeNowWalksTheReceiptOnItsEvidence`,
 * `aRefusedLevelSaysWhyInTheLastSlot`, `theDemoSaysFTWIsInControl`,
 * `theChargersAreReadOnEventsNotOnATimer`,
 * `aGoalSavesBothClocksAndEitherCoreKeepsTheTime` and `everyDemoCarOpens`.
 * `aColdStartPaintsTheCarFromTheCache` reads the widgets' car record
 * (`CacheReader`, `CarEntry`: A9). `LoopbackTests` comes with the demo box.
 */
class CarFlowTests {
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
}
