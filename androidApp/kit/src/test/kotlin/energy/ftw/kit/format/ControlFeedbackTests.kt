package energy.ftw.kit.format

import energy.ftw.demo.DemoBatteryLimit
import energy.ftw.wire.protocol.ApiMethod
import energy.ftw.kit.state.ControlCheck
import energy.ftw.kit.state.DemoRig
import energy.ftw.kit.state.NodeWords
import energy.ftw.kit.state.StatusLine
import energy.ftw.kit.state.callBox
import energy.ftw.kit.task
import energy.ftw.shared.Words.Language
import energy.ftw.shared.parseJson
import energy.ftw.wire.support.array
import energy.ftw.wire.support.get
import energy.ftw.wire.support.string
import kotlinx.coroutines.test.runTest
import java.io.File
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private typealias StepState = ControlFeedback.StepState

/**
 * The control sheet says what the box's own page says. These follow the
 * box's web/control-feedback.test.mjs, case for case where they overlap.
 * FTWKitTests/ControlFeedbackTests.swift.
 */
class ControlFeedbackTests {
    companion object {
        val utc: ZoneId = ZoneId.of("UTC")

        /** Every reason the box's page has words for, so none shows as a code. */
        val reasons = listOf(
            "power_observed", "plan", "manual_hold", "pv_surplus", "idle", "solar_below_ceiling", "vehicle_complete",
            "vehicle_limit_completion", "vehicle_not_requesting", "waiting_response", "no_command", "not_connected",
            "no_plan_budget", "pv_surplus_pause", "wake_kick", "battery_full", "battery_nearly_full", "battery_nearly_empty",
            "core_limit", "fuse_limit", "fuse_cooldown", "charger_limit", "device_limit", "offered_current_lower",
            "power_below_target", "power_above_target", "power_wrong_direction", "no_power_response", "power_while_idle",
            "setpoint_changed", "device_fault", "telemetry_stale", "readings_lost", "command_failed", "command_unconfirmed",
            "default_failed", "response_unknown", "observe_only", "disabled", "device_control", "site_meter_stale",
            "site_phase_currents_stale", "import_limit", "load_balancer_limit", "charger_pilot_limit", "one_phase", "vehicle_declined",
            "battery_limit", "learned_limit", "device_standby",
        )

        /** 8 Nov 2026 02:00 UTC: when the box's test home first saw its night limit. */
        val nov8: Double = 1_794_103_200_000.0

        /** Why the site may not dispatch: the journal's dispatch line says it. */
        val dispatchReasons = listOf(
            "site_meter_stale", "site_phase_currents_stale", "setup_measurement_only", "setup_restart_required",
            "setup_meter_identity_unconfirmed", "setup_meter_identity_changed",
        )
    }

    /** The box's test row: a battery discharging 2.25 kW on the plan. */
    private fun row(change: (ControlRow) -> ControlRow = { it }): ControlRow = change(
        ControlRow(
            driver = "bat", kind = "battery", mode = "planner_arbitrage", status = "following", reason = "power_observed", severity = "info", evidence = "measured",
            readingsFresh = true, sentW = -2250.0, requestedW = -2250.0, actualW = -2249.0, readbackW = -2250.0, commandAtMs = 1.0, observedAtMs = 2.0,
            siteConfirmation = "device_response_unconfirmed",
        ),
    )

    @Test
    fun everyReasonHasATitleAndASentence() {
        val codes = Regex("_|undefined|NaN|null|%@")
        for (language in listOf(Language.EN, Language.SV)) {
            AppWords.withLanguage(language) {
                for (reason in reasons) {
                    val words = ControlFeedback.status(row { it.copy(reason = reason, status = "waiting") }, zone = utc)
                    assertTrue(!words.text.contains("cannot describe") && !words.text.contains("inte kan beskriva"), reason)
                    assertTrue(words.title.isNotEmpty() && words.title != ControlWords.text("Checking"), reason)
                    val shown = listOf(words.title, words.text, words.proof, words.next).joinToString(" ")
                    assertFalse(codes.containsMatchIn(shown), "$reason: $shown")
                }
                for (reason in dispatchReasons) {
                    val text = ControlFeedback.sentence(ControlRow(driver = "", kind = "dispatch", status = "blocked", reason = reason, severity = "warning"), utc)
                    assertTrue(!text.contains("cannot describe") && !text.contains("inte kan beskriva") && !text.contains("_"), reason)
                }
            }
        }
    }

    /**
     * Reasons Core added since: the charger's load balancing and pilot
     * (srcfl/ftw#1537, #1905), the hourly import limit, one phase, and a
     * car that declined the offer (srcfl/ftw#1980). Each says what the
     * box reported and no cause it did not.
     */
    @Test
    fun newerReasonsSayWhatCoreReported() {
        AppWords.withLanguage(Language.EN) {
            val balanced = ControlFeedback.status(
                row {
                    it.copy(
                        kind = "ev", status = "limited", reason = "load_balancer_limit", make = "Easee",
                        limitA = 10.0, limitedBy = "load_balancer", requestedA = 16.0, actualW = 6900.0,
                    )
                },
            )
            assertEquals("Limited by the charger’s load balancing", balanced.title)
            assertEquals("Easee limits the charger to 10 A with its load balancing. FTW asked for 16 A; the car takes 6.9 kW.", balanced.text)
            assertTrue(balanced.next.contains("main fuse"))
            assertEquals(ControlFeedback.Tone.NEUTRAL, balanced.tone)
            val unnamed = ControlFeedback.status(row { it.copy(kind = "ev", reason = "load_balancer_limit", limitA = 10.0, requestedA = 16.0, actualW = 6900.0) })
            assertTrue(unnamed.text.startsWith("The charger’s load balancing limits it to 10 A."))

            val pilot = ControlFeedback.status(
                row { it.copy(kind = "ev", status = "limited", reason = "charger_pilot_limit", pilotA = 10.0, requestedA = 16.0, actualW = 6900.0) },
            )
            assertEquals("Limited by the charger", pilot.title)
            assertEquals("The charger signals 10 A to the car, below the 16 A FTW asked for, and the car takes 6.9 kW. The charger does not say why.", pilot.text)

            val lets = ControlFeedback.status(
                row {
                    it.copy(kind = "ev", status = "limited", reason = "offered_current_lower", severity = "warning", limitA = 10.0, offeredA = 16.0, requestedA = 16.0)
                },
            )
            assertEquals("The charger lets the car take 10 A, below the 16 A FTW asked for.", lets.text)
            val offers = ControlFeedback.status(row { it.copy(kind = "ev", reason = "offered_current_lower", limitA = 10.0, offeredA = 8.0, requestedA = 16.0) })
            assertEquals("The charger offers 8 A, below the 16 A FTW asked for.", offers.text)

            val hour = ControlFeedback.status(row { it.copy(kind = "ev", status = "limited", reason = "import_limit", sentW = 3700.0) })
            assertEquals("Limited by the hourly import limit", hour.title)
            assertEquals("FTW lowered the rate to 3.7 kW charge to keep this hour’s grid import within its limit.", hour.text)
            assertFalse(hour.text.contains("fuse"))
            val fuse = ControlFeedback.status(row { it.copy(kind = "ev", status = "limited", reason = "fuse_limit", sentW = 3700.0) })
            assertEquals("FTW lowered the rate to 3.7 kW charge to protect the main fuse.", fuse.text)

            val phase = ControlFeedback.status(
                row { it.copy(kind = "ev", status = "limited", reason = "one_phase", chargingPhase = "L2", chargingPhaseMaxW = 3680.0) },
            )
            assertEquals("The car charges on L2 only, at most 3.7 kW. FTW plans with what it takes.", phase.text)
            assertEquals(
                "The car charges on one phase only. FTW plans with what it takes.",
                ControlFeedback.status(row { it.copy(kind = "ev", reason = "one_phase") }).text,
            )

            val declined = ControlFeedback.status(
                row { it.copy(kind = "ev", status = "waiting", reason = "vehicle_declined", actualW = 0.0, requestedW = 10350.0) },
            )
            assertEquals("Car stopped charging", declined.title)
            assertTrue(declined.text.contains("finished or paused"))
            assertTrue(!declined.text.contains("is full") && !declined.text.contains("reached its own"))
            assertEquals("Check the car’s charge limit and schedule.", declined.next)
            assertEquals(ControlFeedback.Tone.NEUTRAL, declined.tone)
            // Core's own stop for a car that stopped asking keeps its words.
            val stopped = ControlFeedback.status(row { it.copy(kind = "ev", reason = "vehicle_not_requesting", actualW = 0.0, sentW = 0.0) })
            assertEquals("Car not taking power", stopped.title)
            assertEquals("", stopped.next)

            val numbers = ControlFeedback.numbers(
                row { it.copy(kind = "ev", pilotA = 10.0, dynamicLimitA = 16.0, offeredA = 16.0, limitA = 10.0, limitedBy = "load_balancer") },
            ).toMap()
            assertEquals("10 A", numbers["Actual pilot current"])
            assertEquals("16 A", numbers["Dynamic current setting"])
            assertNull(numbers["Reported current setting"])
            assertEquals("10 A", numbers["Load balancing allows"])
        }
        AppWords.withLanguage(Language.SV) {
            assertEquals("Bilen slutade ladda", ControlFeedback.status(row { it.copy(kind = "ev", reason = "vehicle_declined") }).title)
            assertEquals("Bilen laddar bara på en fas. FTW planerar med det den tar.", ControlFeedback.status(row { it.copy(kind = "ev", reason = "one_phase") }).text)
        }
    }

    /**
     * Core's verdict when a battery gives less than ordered because that
     * is what it can do now (srcfl/ftw#2068): a limit its driver reports,
     * a limit Core learned from its own record, or a battery on standby.
     * Case for case with the box's web/control-feedback-battery-limits.test.mjs,
     * in the app's one word pair for the battery: it charges or discharges.
     */
    private fun limited(change: (ControlRow) -> ControlRow): ControlRow = change(
        ControlRow(
            driver = "sungrow", kind = "battery", mode = "planner_arbitrage", status = "limited", reason = "learned_limit", severity = "info",
            evidence = "measured", readingsFresh = true, sentW = 5000.0, requestedW = 5000.0, actualW = 3600.0,
        ),
    )

    @Test
    fun aLearnedLimitSaysWhatHoldsTheBatteryAndSinceWhen() {
        val grid = limited {
            it.copy(limitSource = "learned", limitKind = "grid_import", limitW = 4316.0, limitRoomW = 3610.0, limitSeen = 14, limitSinceMs = nov8)
        }
        val current = limited {
            it.copy(
                sentW = -5000.0, requestedW = -5000.0, actualW = -4190.0, limitKind = "battery_current", limitA = 22.4, limitW = 4189.0,
                limitSeen = 5, limitSinceMs = nov8,
            )
        }
        AppWords.withLanguage(Language.EN) {
            val shown = ControlFeedback.status(grid, zone = utc)
            assertEquals("At its usual limit", shown.title)
            assertEquals(
                "The inverter takes at most 4.3 kW from the grid, which leaves 3.6 kW for the battery. FTW has seen this 14 times since 8 Nov.",
                shown.text,
            )
            assertEquals("", shown.next)
            assertEquals(ControlFeedback.Tone.NEUTRAL, shown.tone)
            // A learned limit that replaced another names both.
            val lower = ControlFeedback.status(
                limited { it.copy(limitKind = "grid_import", limitW = 3100.0, limitSeen = 3, limitSinceMs = 1_795_312_800_000.0, limitEarlierW = 4316.0) },
                zone = utc,
            )
            assertEquals("The inverter takes at most 3.1 kW from the grid. FTW has seen this 3 times since 22 Nov. Earlier it was 4.3 kW.", lower.text)
            assertEquals(
                "The inverter takes at most 4.3 kW from the grid. FTW has seen this 1 time since 8 Nov.",
                ControlFeedback.status(limited { it.copy(limitKind = "grid_import", limitW = 4316.0, limitSeen = 1, limitSinceMs = nov8) }, zone = utc).text,
            )
            // A current limit gives amps and the watts they make now.
            assertEquals("The battery discharges at most 22 A (4.2 kW now). FTW has seen this 5 times since 8 Nov.", ControlFeedback.status(current, zone = utc).text)
            assertEquals(
                "The battery discharges at most 22 A. FTW has seen this 5 times since 8 Nov.",
                ControlFeedback.status(current.copy(limitW = null), zone = utc).text,
            )
            assertEquals("The battery charges at most 4.2 kW.", ControlFeedback.status(limited { it.copy(limitKind = "battery_power", limitW = 4200.0) }).text)
            assertEquals(
                "The inverter sends at most 3.0 kW to the grid.",
                ControlFeedback.status(limited { it.copy(limitKind = "grid_export", limitW = 3000.0, sentW = -5000.0) }).text,
            )
            // A battery's current limit is the battery's, not a charger's.
            val numbers = ControlFeedback.numbers(current).toMap()
            assertTrue(numbers["Charger lets the car take"] == null && numbers["Load balancing allows"] == null)
            assertEquals("22 A", numbers["Battery current limit"])
        }
        AppWords.withLanguage(Language.SV) {
            val shown = ControlFeedback.status(grid.copy(limitEarlierW = 4900.0), zone = utc)
            assertEquals("Vid sin vanliga gräns", shown.title)
            assertEquals(
                "Växelriktaren tar högst 4,3 kW från nätet, vilket lämnar 3,6 kW åt batteriet. FTW har sett det här 14 gånger sedan 8 nov. Tidigare låg gränsen på 4,9 kW.",
                shown.text,
            )
            assertEquals("Batteriet laddar ur högst 22 A (4,2 kW nu). FTW har sett det här 5 gånger sedan 8 nov.", ControlFeedback.status(current, zone = utc).text)
            assertEquals(
                "Växelriktaren skickar högst 3,0 kW till nätet.",
                ControlFeedback.status(limited { it.copy(limitKind = "grid_export", limitW = 3000.0, sentW = -5000.0) }).text,
            )
        }
    }

    @Test
    fun aLimitTheBatteryReportsExplainsItself() {
        val reported = limited {
            it.copy(
                reason = "battery_limit", limitSource = "device", limitKind = "battery_reported", limitW = 3200.0,
                sentW = -5000.0, requestedW = -5000.0, actualW = -3150.0,
            )
        }
        AppWords.withLanguage(Language.EN) {
            val shown = ControlFeedback.status(reported)
            assertEquals("Limited by the battery", shown.title)
            assertEquals("The battery reports that it can discharge at most 3.2 kW now. FTW asked for 5.0 kW discharge.", shown.text)
            assertEquals("", shown.next)
            assertEquals(ControlFeedback.Tone.NEUTRAL, shown.tone)
            assertEquals(
                "The battery reports that it cannot charge now. FTW asked for 5.0 kW charge.",
                ControlFeedback.status(limited { it.copy(reason = "battery_limit", limitW = 0.0, actualW = 0.0) }).text,
            )
            assertEquals(
                "The battery reports that it can charge at most 3.2 kW now. FTW asked for 5.0 kW charge.",
                ControlFeedback.status(limited { it.copy(reason = "battery_limit", limitW = 3200.0) }).text,
            )
        }
        AppWords.withLanguage(Language.SV) {
            val shown = ControlFeedback.status(reported)
            assertEquals("Begränsad av batteriet", shown.title)
            assertEquals("Batteriet rapporterar att det kan ladda ur högst 3,2 kW nu. FTW bad om 5,0 kW urladdning.", shown.text)
            assertEquals(
                "Batteriet rapporterar att det inte kan ladda nu. FTW bad om 5,0 kW laddning.",
                ControlFeedback.status(limited { it.copy(reason = "battery_limit", limitW = 0.0) }).text,
            )
        }
    }

    @Test
    fun aBatteryOnStandbyStillAsksForALook() {
        val standby = limited { it.copy(status = "not_following", severity = "warning", reason = "device_standby", sentW = -5000.0, actualW = 0.0) }
        AppWords.withLanguage(Language.EN) {
            val shown = ControlFeedback.status(standby)
            assertEquals("On standby", shown.title)
            assertEquals("Asked for 5.0 kW discharge, but the battery reports that it is on standby or starting up.", shown.text)
            assertEquals("The battery usually starts again by itself. If it stays on standby, check its app or display.", shown.next)
            assertEquals(ControlFeedback.Tone.WARNING, shown.tone)
        }
        AppWords.withLanguage(Language.SV) {
            val shown = ControlFeedback.status(standby)
            assertEquals("I viloläge", shown.title)
            assertEquals("Bad om 5,0 kW urladdning, men batteriet rapporterar viloläge eller uppstart.", shown.text)
            assertEquals("Batteriet brukar starta igen på egen hand. Om viloläget håller i sig, titta i dess app eller display.", shown.next)
        }
    }

    /** A missing number stays out of the sentence: never a code, a zero or "unknown". */
    @Test
    fun limitWordsNeverShowCodesOrInventNumbers() {
        AppWords.withLanguage(Language.EN) {
            assertEquals("The battery is at a limit it has shown before.", ControlFeedback.status(limited { it.copy(limitKind = "grid_import") }).text)
            assertEquals(
                "The battery is at a limit it has shown before.",
                ControlFeedback.status(limited { it.copy(limitKind = "battery_current", limitW = 4200.0, limitSeen = 4) }).text,
            )
            assertEquals(
                "The battery reports a limit below the 5.0 kW charge FTW asked for.",
                ControlFeedback.status(limited { it.copy(reason = "battery_limit") }).text,
            )
            // Seen, but not since when: the count alone says nothing.
            assertEquals(
                "The battery charges at most 4.2 kW.",
                ControlFeedback.status(limited { it.copy(limitKind = "battery_power", limitW = 4200.0, limitSeen = 4) }).text,
            )
        }
        AppWords.withLanguage(Language.SV) {
            assertEquals("Batteriet är vid en gräns det har visat förut.", ControlFeedback.status(limited { it }).text)
            assertEquals("Batteriet rapporterar en gräns under det FTW bad om: 5,0 kW laddning.", ControlFeedback.status(limited { it.copy(reason = "battery_limit") }).text)
        }
        val codes = Regex("""_|undefined|NaN|null|%@|cannot describe|inte kan beskriva|unknown|okänt|\b0 W|\bthe the\b""")
        val rows = listOf(
            limited { it }, limited { it.copy(limitKind = "grid_import") }, limited { it.copy(reason = "battery_limit") },
            limited { it.copy(limitKind = "battery_current", limitSeen = 4) }, limited { it.copy(limitKind = "grid_export", limitRoomW = 1200.0) },
            limited { it.copy(reason = "device_standby", status = "not_following", severity = "warning", sentW = null) },
            limited { it.copy(reason = "battery_limit", limitKind = "inverter_import") },
            limited { it.copy(reason = "battery_limit", limitKind = "inverter_export", sentW = null) },
            limited { it.copy(reason = "battery_limit", sentW = null, requestedW = null) },
        )
        for (language in listOf(Language.EN, Language.SV)) {
            AppWords.withLanguage(language) {
                for (row in rows) {
                    val shown = ControlFeedback.status(row, zone = utc)
                    val text = listOf(shown.title, shown.text, shown.next).joinToString(" ")
                    assertFalse(codes.containsMatchIn(text), "$row: $text")
                }
            }
        }
    }

    /**
     * The inverter's grid headroom (srcfl/ftw#2070): a battery_limit whose
     * limit_kind is inverter_import or inverter_export, with limit_w the
     * headroom the inverter reports it has left. The box's
     * web/control-feedback-battery-limits.test.mjs, case for case.
     */
    @Test
    fun anInverterWithNoGridHeadroomLeftNamesTheInverter() {
        val discharge = { w: Double? ->
            limited {
                it.copy(
                    reason = "battery_limit", limitSource = "device", limitKind = "inverter_export", limitW = w,
                    sentW = -5000.0, requestedW = -5000.0, actualW = -3150.0,
                )
            }
        }
        AppWords.withLanguage(Language.EN) {
            val shown = ControlFeedback.status(limited { it.copy(reason = "battery_limit", limitSource = "device", limitKind = "inverter_import", limitW = 0.0) })
            assertEquals("Limited by the inverter", shown.title)
            assertEquals("The inverter reports that it can take no more from the grid now. FTW asked for 5.0 kW charge.", shown.text)
            assertEquals("", shown.next)
            assertEquals(ControlFeedback.Tone.NEUTRAL, shown.tone)
            assertEquals(
                "The inverter reports that it can take only 600 W more from the grid now. FTW asked for 5.0 kW charge.",
                ControlFeedback.status(limited { it.copy(reason = "battery_limit", limitKind = "inverter_import", limitW = 600.0) }).text,
            )
            assertEquals("The inverter reports that it can send no more to the grid now. FTW asked for 5.0 kW discharge.", ControlFeedback.status(discharge(0.0)).text)
            assertEquals("The inverter reports that it can send no more to the grid now. FTW asked for 5.0 kW discharge.", ControlFeedback.status(discharge(null)).text)
            assertEquals(
                "The inverter reports that it can send only 60 W more to the grid now. FTW asked for 5.0 kW discharge.",
                ControlFeedback.status(discharge(60.0)).text,
            )
            // The battery's own report keeps the battery's words.
            assertEquals(
                "Limited by the battery",
                ControlFeedback.status(limited { it.copy(reason = "battery_limit", limitKind = "battery_reported", limitW = 3600.0) }).title,
            )
            // An inverter kind on another reason is that reason's.
            assertEquals("At its usual limit", ControlFeedback.status(limited { it.copy(limitKind = "inverter_import", limitW = 0.0) }).title)
        }
        AppWords.withLanguage(Language.SV) {
            val shown = ControlFeedback.status(limited { it.copy(reason = "battery_limit", limitKind = "inverter_import", limitW = 600.0) })
            assertEquals("Begränsad av växelriktaren", shown.title)
            assertEquals("Växelriktaren rapporterar att den bara kan ta 600 W mer från nätet nu. FTW bad om 5,0 kW laddning.", shown.text)
            assertEquals("Växelriktaren rapporterar att den inte kan skicka mer till nätet nu. FTW bad om 5,0 kW urladdning.", ControlFeedback.status(discharge(0.0)).text)
        }
    }

    /** Core names each inverter limit it sets; each one has the inverter's words. */
    @Test
    fun everyInverterLimitCoreSetsHasWords() {
        for (language in listOf(Language.EN, Language.SV)) {
            AppWords.withLanguage(language) {
                for (kind in listOf("inverter_import", "inverter_export")) {
                    val shown = ControlFeedback.status(limited { it.copy(reason = "battery_limit", limitKind = kind, limitW = 0.0) })
                    assertEquals(ControlWords.text("Limited by the inverter"), shown.title, kind)
                    assertTrue(shown.text.startsWith(ControlWords.text("the inverter").replaceFirstChar { it.uppercase() }), "$kind: ${shown.text}")
                }
            }
        }
    }

    /** srcfl/ftw-webapp#144 found "the the new target": without a target the sentence says what FTW asked for once. */
    @Test
    fun aReportedLimitWithoutATargetSaysWhatFTWAskedForOnce() {
        AppWords.withLanguage(Language.EN) {
            assertEquals(
                "The battery reports a limit below what FTW asked for.",
                ControlFeedback.status(limited { it.copy(reason = "battery_limit", sentW = null, requestedW = null) }).text,
            )
            assertEquals("The battery reports a limit below the 5.0 kW charge FTW asked for.", ControlFeedback.status(limited { it.copy(reason = "battery_limit") }).text)
        }
        AppWords.withLanguage(Language.SV) {
            assertEquals(
                "Batteriet rapporterar en gräns under det FTW bad om.",
                ControlFeedback.status(limited { it.copy(reason = "battery_limit", sentW = null, requestedW = null) }).text,
            )
        }
    }

    /** limit_a is a charger's limit, or a battery's learned current limit. */
    @Test
    fun aBatteryCurrentLimitIsTheBatterysNotAChargers() {
        AppWords.withLanguage(Language.EN) {
            val numbers = ControlFeedback.numbers(limited { it.copy(limitKind = "battery_current", limitA = 22.4, sentW = -5000.0) })
            assertEquals("22 A", numbers.toMap()["Battery current limit"])
            assertFalse(numbers.any { (label, _) -> label.contains("Charger") || label.contains("car") }, numbers.toString())
            val charger = ControlFeedback.numbers(ControlRow(driver = "easee", kind = "ev", status = "limited", reason = "offered_current_lower", limitA = 10.0))
            assertEquals("10 A", charger.toMap()["Charger lets the car take"])
        }
        AppWords.withLanguage(Language.SV) {
            val numbers = ControlFeedback.numbers(limited { it.copy(limitKind = "battery_current", limitA = 22.4) }).toMap()
            assertEquals("22 A", numbers["Batteriets strömgräns"])
        }
    }

    /** The fields Core added for a battery's limit; a null stays null, never 0. */
    @Test
    fun readsTheBatteryLimitFields() {
        val json = checkNotNull(
            parseJson(
                """{"driver": "sungrow", "kind": "battery", "status": "limited", "reason": "learned_limit", "severity": "info", "limit_w": 4316, "limit_room_w": 3610, "limit_a": 22.4, "limit_kind": "grid_import", "limit_source": "learned", "limit_seen": 14, "limit_since_ms": 1794103200000, "limit_earlier_w": 5000}""",
            ),
        )
        val r = assertNotNull(ControlRow.from(json))
        assertTrue(r.limitW == 4316.0 && r.limitRoomW == 3610.0 && r.limitA == 22.4 && r.limitEarlierW == 5000.0)
        assertTrue(r.limitKind == "grid_import" && r.limitSource == "learned" && r.limitSeen == 14 && r.limitSinceMs == nov8)
        val bare = assertNotNull(ControlRow.from(checkNotNull(parseJson("""{"driver": "sungrow", "kind": "battery", "status": "limited", "reason": "battery_limit"}"""))))
        assertTrue(
            listOf(bare.limitW, bare.limitRoomW, bare.limitA, bare.limitEarlierW, bare.limitSinceMs, bare.limitSeen, bare.limitKind, bare.limitSource).all { it == null },
        )
    }

    /**
     * A battery at its limit is in control: the status line and the
     * summary stay calm. One on standby takes the line with its own title,
     * never "not following".
     */
    @Test
    fun onlyStandbyTakesTheStatusLine() {
        val learned = limited { it.copy(limitKind = "grid_import", limitW = 4316.0) }
        val reported = limited { it.copy(reason = "battery_limit", limitW = 3200.0) }
        val standby = limited { it.copy(status = "not_following", severity = "warning", reason = "device_standby", actualW = 0.0) }
        fun line(rows: List<ControlRow>): String =
            StatusLine.make(StatusLine.Facts(reach = StatusLine.Reach.Live, control = StatusLine.Control.Attention(rows), zone = utc)).text
        AppWords.withLanguage(Language.EN) {
            assertEquals("Yes, FTW is in control", ControlFeedback.summary(listOf(learned, reported)).title)
            assertEquals(ControlFeedback.Tone.OK, ControlFeedback.summary(listOf(learned, reported)).tone)
            assertEquals("1 device needs a look", ControlFeedback.summary(listOf(learned, standby)).title)
            assertEquals("LIVE · ▲ BATTERY · ON STANDBY", line(listOf(standby)))
        }
        AppWords.withLanguage(Language.SV) {
            assertEquals("LIVE · ▲ BATTERI · I VILOLÄGE", line(listOf(standby)))
        }
    }

    /**
     * The demo box answers with each verdict on its battery: the two
     * limits leave the line alone, standby takes it.
     */
    @Test
    fun theDemoBoxShowsEachBatteryVerdict() = runTest {
        for (limit in DemoBatteryLimit.entries) {
            val rig = DemoRig(this)
            rig.app.startDemo()
            val home = assertNotNull(rig.app.home)
            val box = assertNotNull(rig.box)
            box.batteryLimit = limit
            rig.run(1_500.0)
            home.control.activate()
            rig.run(1_500.0)
            val battery = assertNotNull(home.control.rows.firstOrNull { it.kind == "battery" })
            val line = AppWords.withLanguage(Language.SV) {
                val control = StatusLine.control(home.site, home.nodes.mode, attention = home.control.attention)
                StatusLine.make(StatusLine.Facts(reach = StatusLine.Reach.Live, control = control)).text
            }
            val words = AppWords.withLanguage(Language.EN) { ControlFeedback.status(battery, zone = home.site.householdZone) }
            when (limit) {
                DemoBatteryLimit.LEARNED -> {
                    assertTrue(battery.status == "limited" && battery.reason == "learned_limit")
                    assertTrue(
                        words.text.startsWith("The inverter takes at most 4.3 kW from the grid, which leaves 3.6 kW for the battery. FTW has seen this 14 times since "),
                        words.text,
                    )
                    assertEquals("LIVE · FTW STYR", line)
                }
                DemoBatteryLimit.REPORTED -> {
                    assertTrue(battery.status == "limited" && battery.reason == "battery_limit")
                    assertEquals("The battery reports that it can discharge at most 3.2 kW now. FTW asked for 5.0 kW discharge.", words.text)
                    assertEquals("LIVE · FTW STYR", line)
                }
                DemoBatteryLimit.STANDBY -> {
                    assertTrue(battery.status == "not_following" && battery.reason == "device_standby")
                    assertEquals("On standby", words.title)
                    assertEquals("LIVE · ▲ BATTERI · I VILOLÄGE", line)
                }
            }
            home.control.deactivate()
        }
    }

    /**
     * The demo box keeps the night before the morning: two stretches at the
     * battery's usual limit with six minutes on standby between, each row
     * in Core's shape and the live rows' words.
     */
    @Test
    fun theDemoJournalKeepsTheNightsBatteryVerdicts() = runTest {
        val rig = DemoRig(this)
        rig.app.startDemo()
        val home = assertNotNull(rig.app.home)
        rig.run(3_000.0)
        val read = task { home.site.callBox(ApiMethod.GET, "/api/control/journal") }
        rig.run(1_000.0)
        val spans = read.value?.get("spans")?.array.orEmpty()
        val night = spans.filter { it["reason"]?.string in setOf("learned_limit", "device_standby") }
        assertEquals(listOf("learned_limit", "device_standby", "learned_limit"), night.map { it["reason"]?.string })
        assertEquals(listOf("info", "warning", "info"), night.map { it["severity"]?.string })
        AppWords.withLanguage(Language.EN) {
            val rows = night.map { assertNotNull(it["last"]?.let { r -> ControlRow.from(r) }) }
            assertTrue(rows[0].limitKind == "grid_import" && rows[0].limitSeen == 14)
            assertEquals("At its usual limit", ControlFeedback.status(rows[0], zone = home.site.householdZone).title)
            assertEquals("Asked for 5.0 kW charge, but the battery reports that it is on standby or starting up.", ControlFeedback.status(rows[1]).text)
        }
    }
    /** The box's row carries the charger's newer fields. */
    @Test
    fun readsTheChargersNewerFields() {
        val json = checkNotNull(
            parseJson(
                """{"driver": "easee", "kind": "ev", "status": "limited", "reason": "load_balancer_limit", "pilot_a": 10, "dynamic_limit_a": 16, "limit_a": 10, "limited_by": "load_balancer", "make": "Easee", "charging_phase": "L1", "charging_phase_max_w": 3680}""",
            ),
        )
        val r = assertNotNull(ControlRow.from(json))
        assertTrue(r.pilotA == 10.0 && r.dynamicLimitA == 16.0 && r.limitA == 10.0)
        assertTrue(r.limitedBy == "load_balancer" && r.make == "Easee")
        assertTrue(r.chargingPhase == "L1" && r.chargingPhaseMaxW == 3680.0)
    }

    @Test
    fun theAnswerFollowsCore() {
        AppWords.withLanguage(Language.EN) {
            val following = ControlFeedback.status(row { it.copy(onPlan = true) }, zone = utc)
            assertEquals("Following FTW", following.title)
            assertEquals("Discharging 2.2 kW as planned.", following.text)
            assertEquals("Based on the battery’s own readings.", following.proof)
            assertEquals(ControlFeedback.Tone.OK, following.tone)

            val ignored = ControlFeedback.status(
                row { it.copy(status = "not_following", reason = "no_power_response", severity = "warning", sentW = 3000.0, actualW = 0.0) },
                zone = utc,
            )
            assertEquals("Not following", ignored.title)
            assertEquals("Asked for 3.0 kW charge, but it delivers no power.", ignored.text)
            assertTrue(ignored.next.contains("has not said why"))
            assertEquals(ControlFeedback.Tone.WARNING, ignored.tone)

            val lost = ControlFeedback.status(row { it.copy(status = "no_contact", reason = "readings_lost", severity = "alarm", evidence = "accepted") }, zone = utc)
            assertEquals("Lost control", lost.title)
            assertEquals(ControlFeedback.Tone.ALARM, lost.tone)
            assertEquals(ControlFeedback.Tone.STALE, ControlFeedback.status(row(), live = false).tone)
        }
    }

    @Test
    fun expectedLimitsStayCalmAndExplainThemselves() {
        AppWords.withLanguage(Language.EN) {
            val taper = ControlFeedback.status(row { it.copy(status = "limited", reason = "battery_nearly_full", sentW = 3000.0, actualW = 900.0, batterySoc = 0.98) })
            assertEquals("Battery nearly full", taper.title)
            assertEquals("Taking 900 W of 3.0 kW at 98 %. A battery charges slower when it is nearly full.", taper.text)
            assertEquals(ControlFeedback.Tone.NEUTRAL, taper.tone)
            val full = ControlFeedback.status(
                row { it.copy(status = "limited", reason = "battery_full", sentW = 0.0, actualW = 0.0, batterySoc = 1.0, chargeResumeSoc = 0.99) },
            )
            assertTrue(full.text.contains("paused charging at 100 %. Charging resumes at 99 % or lower"))
            assertEquals("Car is full", ControlFeedback.status(row { it.copy(kind = "ev", reason = "vehicle_complete", mode = "plan") }).title)
            val limit = ControlFeedback.status(
                row { it.copy(kind = "ev", status = "limited", reason = "device_limit", severity = "warning", deviceLimitA = 8.0, requestedA = 16.0) },
            )
            assertEquals("The charger’s own limit is 8 A, below the 16 A FTW asked for.", limit.text)
        }
    }

    /**
     * How FTW knows: sent, accepted, measured, confirmed, each with its
     * value and state, and a confirmed change says what the meter saw.
     */
    @Test
    fun theReceiptWalksSentAcceptedMeasuredConfirmed() {
        AppWords.withLanguage(Language.EN) {
            val measured = ControlFeedback.receipt(row(), zone = utc)
            assertEquals(listOf("Sent", "Accepted", "Measured", "Confirmed"), measured.map { it.step })
            assertEquals(listOf(StepState.DONE, StepState.DONE, StepState.DONE, StepState.WAIT), measured.map { it.state })
            assertEquals("The battery reports target 2.3 kW discharge", measured[1].value)
            assertEquals("Waits for the device’s measured response", measured[3].value)

            val comparison = ControlRow.Comparison(deviceChangeW = -1800.0)
            val confirmed = ControlFeedback.receipt(
                row { it.copy(evidence = "confirmed", confirmedAtMs = CarTextTests.t, siteEvidence = comparison) },
                zone = utc,
            )
            assertEquals(StepState.DONE, confirmed.last().state)
            assertEquals("The grid meter matched a 1.8 kW change · 10:00", confirmed.last().value)

            val failed = ControlFeedback.receipt(row { it.copy(reason = "command_failed", evidence = "") })
            assertEquals(StepState.FAIL, failed[1].state)
            assertEquals("Commands failing", failed[1].value)

            // Asked differs from sent: the plan's wish shows first.
            val asked = ControlFeedback.receipt(row { it.copy(requestedW = -4000.0) })
            assertEquals("Asked", asked.first().step)
            assertEquals("4.0 kW discharge · plan", asked.first().value)

            val old = ControlFeedback.receipt(row(), live = false)
            assertEquals("Not current", old[2].value)
            assertEquals(StepState.NONE, old[2].state)
        }
    }


    @Test
    fun theSummaryCountsWhatNeedsAttention() {
        AppWords.withLanguage(Language.EN) {
            assertEquals("Yes, FTW is in control", ControlFeedback.summary(listOf(row())).title)
            assertEquals("1 device needs a look", ControlFeedback.summary(listOf(row { it.copy(severity = "warning") }, row())).title)
            assertEquals(ControlFeedback.Tone.ALARM, ControlFeedback.summary(listOf(row { it.copy(severity = "alarm") }, row { it.copy(severity = "alarm") })).tone)
            assertEquals("FTW controls no device right now", ControlFeedback.summary(listOf(row { it.copy(status = "not_controlled") })).title)
            assertEquals(ControlFeedback.Tone.STALE, ControlFeedback.summary(listOf(row()), live = false).tone)
        }
    }

    /**
     * A box that only measures never says FTW is in control, even when a
     * device row reads as following (Viktor's box, 19 December 2026).
     */
    @Test
    fun aMeasuringBoxIsNotInControl() {
        AppWords.withLanguage(Language.EN) {
            val measuring = listOf(row(), row { it.copy(status = "not_controlled", reason = "setup_measurement_only") })
            assertEquals("FTW only measures", ControlFeedback.summary(measuring).title)
            assertEquals(ControlFeedback.Tone.NEUTRAL, ControlFeedback.summary(measuring).tone)
            assertEquals("FTW is not in control", ControlFeedback.summary(listOf(row(), row { it.copy(reason = "setup_restart_required") })).title)
            assertEquals(ControlFeedback.Tone.ALARM, ControlFeedback.summary(listOf(row { it.copy(severity = "alarm") }, row { it.copy(reason = "setup_measurement_only") })).tone)
        }
        AppWords.withLanguage(Language.SV) {
            assertEquals("FTW mäter bara", ControlFeedback.summary(listOf(row { it.copy(reason = "setup_measurement_only") })).title)
        }
    }

    /** Numbers say direction in words, never with a bare sign. */
    @Test
    fun theNumbersHaveNoMinusSign() {
        AppWords.withLanguage(Language.EN) {
            val e = ControlRow.Comparison(gridBeforeW = -1200.0, gridAfterW = 600.0, deviceChangeW = -1800.0, gridChangeW = 1800.0, samples = 8.0, windowS = 12.0)
            val numbers = ControlFeedback.numbers(row { it.copy(batterySoc = 0.62, toleranceW = 150.0, siteEvidence = e) })
            val shown = numbers.toMap()
            assertEquals("62 %", shown["Battery charge"])
            assertEquals("1.2 kW export", shown["Grid before"])
            assertEquals("1.8 kW toward discharge", shown["Device change"])
            assertEquals("8 readings over 12 s", shown["Compared"])
            assertFalse(numbers.any { it.second.contains("-") })
        }
    }

    @Test
    fun inSwedish() {
        AppWords.withLanguage(Language.SV) {
            val following = ControlFeedback.status(row { it.copy(onPlan = true) })
            assertEquals("Följer FTW", following.title)
            assertEquals("Laddar ur 2,2 kW enligt planen.", following.text)
            assertEquals("Bygger på batteriets egna mätvärden.", following.proof)
            assertEquals("Kontrollera anslutningen till batteriet.", ControlFeedback.status(row { it.copy(reason = "telemetry_stale") }).next)
            assertEquals(listOf("Skickat", "Mottaget", "Mätt", "Bekräftat"), ControlFeedback.receipt(row()).map { it.step })
        }
    }

    /**
     * Every word the sheet hands to `ControlWords` has Swedish. Read from
     * the source, so a new sentence without Swedish fails here. The iPhone
     * reads its control journal, the journal's model and the control sheet
     * too; their Kotlin twins join this list when they are ported.
     */
    @Test
    fun everyWordHasSwedish() {
        val root = checkNotNull(System.getProperty("ftw.repoRoot")) { "run the tests through Gradle, which sets ftw.repoRoot" }
        val source = listOf(
            "androidApp/kit/src/main/kotlin/energy/ftw/kit/format/ControlFeedback.kt",
            "androidApp/kit/src/main/kotlin/energy/ftw/kit/format/ControlJournal.kt",
            "androidApp/kit/src/main/kotlin/energy/ftw/kit/state/ControlJournalModel.kt",
            "androidApp/app/src/main/kotlin/energy/ftw/app/ControlSheet.kt",
        ).joinToString("") { File(root, it).takeIf(File::exists)?.readText() ?: error("$it is missing") }
        val call = Regex("""(?:ControlWords|\bw)\.(?:text|format)\("((?:[^"\\]|\\.)*)"""")
        val english = call.findAll(source).map { it.groupValues[1] }.toMutableSet()
        english += ControlFeedback.statusTitles.values
        english += ControlFeedback.reasonTitles.values
        english += ControlFeedback.confirmation.values.map { it.first }
        // Words picked by a condition inside a call: the call only sees the first.
        english += listOf(
            "%@ discharge", "%@ less solar", "%@ more charging", "%@ toward charge", "%@ import", "%@ toward import", "%@ more drawn",
            "%@ device needs attention now", "%@ devices need attention now", "%@ device needs a look", "%@ devices need a look",
            "producing", "idle", "charging", "discharging", "two minutes", "15 seconds", "no charging", "%@ export",
            "%@ more solar", "%@ less charging", "%@ toward discharge", "%@ toward export", "%@ less drawn", "%@ charge",
            "car charger", "meter", "battery", "solar", "charger", "device",
            "Load balancing allows", "Charger lets the car take",
            // The journal's lines.
            "FTW is not in control", "FTW was not in control", "%@ is not reporting.", "%@ was not reporting.",
            "Battery behind the plan", "Battery went the other way", "inverter", "car",
        )
        assertTrue(english.size > 120, "${english.size} words")
        for (en in english.sorted()) {
            if (en.isEmpty()) continue
            assertTrue(ControlWords.sv[en] != null || NodeWords.sv[en] != null || AppWords.sv[en] != null, "no Swedish for \"$en\"")
        }
        for ((en, sv) in ControlWords.sv) {
            assertTrue(sv.isNotEmpty())
            assertEquals(en.split("%@").size, sv.split("%@").size, en)
        }
    }

    /** The demo box answers with rows of the same shape as a real box. */
    @Test
    fun theDemoBoxAnswersWithControlRows() = runTest {
        val rig = DemoRig(this)
        rig.app.startDemo()
        val home = assertNotNull(rig.app.home)
        rig.run(3_000.0)
        val check = ControlCheck(home.site, backgroundScope)
        assertTrue(check.canRead)
        val read = task { check.read() }
        rig.run(1_000.0)
        read.value
        assertEquals(listOf("sungrow:battery", "easee:ev"), check.rows.map { it.id })
        assertTrue(check.live)
        AppWords.withLanguage(Language.EN) {
            assertEquals("Yes, FTW is in control", ControlFeedback.summary(check.rows).title)
            assertTrue(ControlFeedback.status(check.rows[0]).text.isNotEmpty())
        }
        // A new key only when something about control changed.
        val key = check.key
        rig.run(5_000.0)
        assertEquals(key, check.key)
    }
}
