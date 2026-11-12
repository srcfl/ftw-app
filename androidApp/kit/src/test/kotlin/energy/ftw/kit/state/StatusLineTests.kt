package energy.ftw.kit.state

import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.ControlRow
import energy.ftw.kit.state.StatusLine.Control
import energy.ftw.kit.state.StatusLine.Dot
import energy.ftw.kit.state.StatusLine.Opens
import energy.ftw.kit.state.StatusLine.Part
import energy.ftw.kit.state.StatusLine.Reach
import energy.ftw.kit.state.StatusLine.Receipt
import energy.ftw.kit.state.StatusLine.Tone
import energy.ftw.kit.strideTo
import energy.ftw.shared.ReceiptLog
import energy.ftw.shared.ReceiptLog.Slot
import energy.ftw.shared.Words.Language
import energy.ftw.wire.protocol.Contract.FID
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The status line under Now's title: whether this is now, and who controls
 * the home, in a few mono words that never count seconds. Ported from
 * FTWKitTests/StatusLineTests.swift, `StatusLineTests`.
 */
class StatusLineTests {
    private val utc: ZoneId = ZoneId.of("UTC")

    /** 10:00 UTC. */
    private val t = 1_791_799_200_000.0

    private fun line(reach: Reach, control: Control = Control.Ftw, receipt: Receipt? = null, asOf: Double? = null): StatusLine =
        StatusLine.make(StatusLine.Facts(reach = reach, control = control, receipt = receipt, asOfMs = asOf, zone = utc))

    @Test
    fun liveIsALitDotAndWhoControlsTheHome() {
        AppWords.withLanguage(Language.EN) {
            val live = line(Reach.Live)
            assertEquals(Dot.LIT, live.dot)
            assertEquals("LIVE · FTW IN CONTROL", live.text)
            assertEquals(Opens.CONTROL, live.opens)
            assertEquals("LIVE · YOU'RE IN CONTROL", line(Reach.Live, Control.You).text)
            assertEquals("DEMO · SIMULATED HOME", line(Reach.Demo).text)
            assertEquals(Dot.LIT, line(Reach.Demo).dot)
        }
    }

    /**
     * New on Android: live with nobody known to control the home says LIVE
     * and nothing after it. NowSiteTests cannot reach this through the
     * site model, so this pins it.
     */
    @Test
    fun liveWithNothingKnownSaysLiveAlone() {
        AppWords.withLanguage(Language.EN) {
            val live = line(Reach.Live, Control.Unknown)
            assertEquals("LIVE", live.text)
            assertEquals(Dot.LIT, live.dot)
            assertEquals(Opens.CONTROL, live.opens)
        }
    }

    /** Anything not live is a hollow ring and the clock time of the oldest reading on screen. It holds still while the clock moves. */
    @Test
    fun notLiveIsAHollowRingAndAClockTime() {
        AppWords.withLanguage(Language.EN) {
            val cached = line(Reach.Connecting, asOf = t + 5 * 60_000 + 40_000)
            assertEquals(Dot.HOLLOW, cached.dot)
            assertEquals("NOT LIVE · AS OF 10:05 · FTW IN CONTROL", cached.text)
            assertEquals("NOT LIVE · AS OF 10:00 · FTW IN CONTROL", line(Reach.Settled, asOf = t).text)
            // Nothing on screen yet: connecting says only that.
            assertEquals("CONNECTING…", line(Reach.Connecting, asOf = null).text)
            assertEquals("CONNECTING…", line(Reach.Settled, asOf = null).text)
        }
    }

    @Test
    fun outOfReachSaysSoAndOpensHelp() {
        AppWords.withLanguage(Language.EN) {
            // Where the second half says what is wrong, NOT LIVE would only
            // make the line longer.
            assertFalse(line(Reach.CantReach, asOf = t).text.contains("NOT LIVE"))
            assertFalse(line(Reach.Offline, asOf = t).text.contains("NOT LIVE"))
            assertFalse(line(Reach.Live).text.contains("NOT LIVE"))
            // A bar too narrow for the whole line drops NOT LIVE, which the
            // hollow dot and the clock time still say.
            assertEquals("AS OF 10:00 · FTW IN CONTROL", line(Reach.Settled, asOf = t).shorter?.text)
            assertNull(line(Reach.Live).shorter)
            assertNull(line(Reach.CantReach, asOf = t).shorter)
            val lost = line(Reach.CantReach, asOf = t)
            assertEquals("AS OF 10:00 · CAN'T REACH THE BOX ›", lost.text)
            assertEquals(Opens.HELP, lost.opens)
            assertEquals("CAN'T REACH THE BOX ›", line(Reach.CantReach).text)
            assertEquals("AS OF 10:00 · PHONE OFFLINE", line(Reach.Offline, asOf = t).text)
            assertEquals("AS OF 10:00 · FTW BUSY", line(Reach.Busy, asOf = t).text)
            assertEquals("BOX STARTING · 45 %", line(Reach.Starting(45)).text)
            assertEquals("ACCESS ENDED", line(Reach.Ended, receipt = Receipt.SENT).text)
        }
    }

    /** Dispatch blocked and devices gone quiet are said in alarm red; the rest of the line stays ink. */
    @Test
    fun aBlockOrAQuietDeviceIsAnAlarm() {
        AppWords.withLanguage(Language.EN) {
            val paused = line(Reach.Live, Control.Paused)
            assertEquals("LIVE · ▲ PAUSED · METER STALE", paused.text)
            assertEquals(listOf(Tone.INK, Tone.ALARM, Tone.ALARM), paused.parts.map { it.tone })
            assertEquals(Dot.LIT, paused.dot)
            assertEquals("LIVE · ▲ 1 DEVICE QUIET", line(Reach.Live, Control.Quiet(1)).text)
            assertEquals("AS OF 10:00 · ▲ 2 DEVICES QUIET", line(Reach.Settled, Control.Quiet(2), asOf = t).text)
            // ▲ says what is wrong; NOT LIVE before it only makes the line longer.
            assertTrue(line(Reach.Settled, Control.Paused, asOf = t).text.startsWith("AS OF 10:00 · ▲"))
        }
    }

    /**
     * xorath, 5 Nov 2026: the battery charged while FTW asked it to
     * discharge, the box's page said so, and the app said FTW was in
     * control. Core's warnings and alarms take the line in any mode.
     */
    @Test
    fun aDeviceThatDoesNotFollowTakesTheLine() {
        val battery = ControlRow(driver = "pixii", kind = "battery", status = "not_following", reason = "power_wrong_direction", severity = "warning")
        val charger = ControlRow(driver = "easee", kind = "ev", status = "no_contact", reason = "readings_lost", severity = "alarm")
        AppWords.withLanguage(Language.EN) {
            val one = line(Reach.Live, Control.Attention(listOf(battery)))
            assertEquals("LIVE · ▲ BATTERY · NOT FOLLOWING", one.text)
            assertEquals(listOf(Tone.INK, Tone.ALARM, Tone.ALARM), one.parts.map { it.tone })
            assertEquals(Opens.CONTROL, one.opens)
            assertEquals("LIVE · ▲ CHARGER · LOST CONTROL", line(Reach.Live, Control.Attention(listOf(charger))).text)
            assertEquals("LIVE · ▲ 2 DEVICES NEED A LOOK", line(Reach.Live, Control.Attention(listOf(battery, charger))).text)
            assertEquals("AS OF 10:00 · ▲ BATTERY · NOT FOLLOWING", line(Reach.Settled, Control.Attention(listOf(battery)), asOf = t).text)
            // What is wrong outranks saying the home is simulated.
            assertEquals("DEMO · ▲ BATTERY · NOT FOLLOWING", line(Reach.Demo, Control.Attention(listOf(battery))).text)
            assertEquals("DEMO · SIMULATED HOME", line(Reach.Demo).text)
        }
        AppWords.withLanguage(Language.SV) {
            assertEquals("LIVE · ▲ BATTERI · FÖLJER INTE", line(Reach.Live, Control.Attention(listOf(battery))).text)
            assertEquals("LIVE · ▲ 2 ENHETER BEHÖVER SES ÖVER", line(Reach.Live, Control.Attention(listOf(battery, charger))).text)
        }
    }

    /** A mode change takes the second half of the line until the box has answered; confirmed is lime, refused is alarm red. */
    @Test
    fun aModeChangeShowsTheBoxsReceipt() {
        AppWords.withLanguage(Language.EN) {
            assertEquals("LIVE · SENDING…", line(Reach.Live, receipt = Receipt.WAITING).text)
            assertEquals("LIVE · SENT ▸", line(Reach.Live, receipt = Receipt.SENT).text)
            assertEquals("LIVE · SENT ▸ ACCEPTED ▸", line(Reach.Live, receipt = Receipt.ACCEPTED).text)
            val done = line(Reach.Live, receipt = Receipt.CONFIRMED)
            assertEquals("LIVE · SENT ▸ CONFIRMED", done.text)
            assertEquals(Tone.LIVE, done.parts.last().tone)
            assertEquals(Part("▲ REFUSED", Tone.ALARM), line(Reach.Live, receipt = Receipt.REFUSED).parts.last())
            assertEquals("DEMO · ▲ NOT CONFIRMED", line(Reach.Demo, receipt = Receipt.UNCONFIRMED).text)
        }
    }

    /**
     * The parts that stay through a receipt are the same parts, so a screen
     * keeps them in place and fades in only the new step. The receipt's
     * words are the receipt log's, the car's too.
     */
    @Test
    fun aReceiptKeepsItsPartsAndTheReceiptLogsWords() {
        AppWords.withLanguage(Language.EN) {
            val steps = listOf(Receipt.SENT, Receipt.ACCEPTED, Receipt.CONFIRMED)
            val lines = steps.map { line(Reach.Demo, receipt = it) }
            assertEquals(listOf("DEMO · SENT ▸", "DEMO · SENT ▸ ACCEPTED ▸", "DEMO · SENT ▸ CONFIRMED"), lines.map { it.text })
            // DEMO and SENT ▸ hold from step to step, word and colour.
            for (l in lines) assertEquals(lines[0].parts.take(2), l.parts.take(2))
            assertTrue(lines.all { it.dot == Dot.LIT })
            val sent = lines[0].parts[1]
            assertEquals("${ReceiptLog.word(Slot.SENT)} ▸", sent.text)
            assertEquals("${ReceiptLog.word(Slot.ACCEPTED)} ▸", lines[1].parts[2].text)
            assertEquals(Part(ReceiptLog.word(Slot.CONFIRMED), Tone.LIVE, joiner = " "), lines[2].parts[2])
            assertEquals("▲ ${ReceiptLog.refusedWord}", line(Reach.Live, receipt = Receipt.REFUSED).parts.last().text)
            // The line without the receipt keeps DEMO too.
            assertEquals(lines[0].parts.first(), line(Reach.Demo).parts.first())
        }
    }

    /** The demo's stream gone quiet: a hollow ring and the clock time, as a real home says it, never a lit dot. */
    @Test
    fun aQuietDemoSaysAsOfWithAHollowRing() {
        AppWords.withLanguage(Language.EN) {
            val quiet = line(Reach.DemoQuiet, asOf = t + 5 * 60_000)
            assertEquals(Dot.HOLLOW, quiet.dot)
            assertEquals("DEMO · NOT LIVE · AS OF 10:05", quiet.text)
            assertEquals("DEMO · NOT LIVE · AS OF 10:00 · SENT ▸", line(Reach.DemoQuiet, receipt = Receipt.SENT, asOf = t).text)
        }
    }

    @Test
    fun inSwedish() {
        AppWords.withLanguage(Language.SV) {
            assertEquals("LIVE · FTW STYR", line(Reach.Live).text)
            assertEquals("INTE LIVE · PER 10:00 · FTW STYR", line(Reach.Settled, asOf = t).text)
            assertEquals("LIVE · ▲ PAUSAD · MÄTAREN TYST", line(Reach.Live, Control.Paused).text)
            // The receipt in the receipt log's words, which follow the
            // phone's language: SKICKAT ▸ BEKRÄFTAT on a Swedish phone.
            assertEquals(
                "LIVE · ${ReceiptLog.word(Slot.SENT)} ▸ ${ReceiptLog.word(Slot.CONFIRMED)}",
                line(Reach.Live, receipt = Receipt.CONFIRMED).text,
            )
            assertEquals("DEMO · INTE LIVE · PER 10:00", line(Reach.DemoQuiet, asOf = t).text)
            assertEquals("NÅR INTE BOXEN ›", line(Reach.CantReach).text)
            assertEquals("DEMO · SIMULERAT HEM", line(Reach.Demo).text)
        }
    }

    /**
     * Fredrik's rule: no ticking seconds. No state, in either language,
     * writes an age in seconds or minutes, and a clock time moves only by
     * the minute.
     */
    @Test
    fun theLineNeverCountsSeconds() {
        val reaches = listOf(
            Reach.Live, Reach.Settled, Reach.Connecting, Reach.CantReach, Reach.Offline, Reach.Busy,
            Reach.Starting(12), Reach.Starting(null), Reach.Ended, Reach.Demo, Reach.DemoQuiet,
        )
        val controls = listOf(Control.Ftw, Control.You, Control.Paused, Control.Quiet(1), Control.Quiet(3), Control.Unknown)
        val receipts = listOf(
            null, Receipt.WAITING, Receipt.SENT, Receipt.ACCEPTED, Receipt.CONFIRMED, Receipt.UNCONFIRMED, Receipt.REFUSED,
        )
        val seconds = Regex("""\d+\s?(s|sek|min)\b""")
        for (language in listOf(Language.EN, Language.SV)) {
            AppWords.withLanguage(language) {
                val seen = HashSet<String>()
                for (r in reaches) {
                    for (c in controls) {
                        for (p in receipts) {
                            for (second in strideTo(0.0, 60_000.0, 7_000.0)) {
                                val text = line(r, c, receipt = p, asOf = t + second).text
                                seen += text
                                assertNull(seconds.find(text), text)
                                assertFalse(text.lowercase().contains("ago"), text)
                                assertFalse(text.contains("sedan"), text)
                            }
                        }
                    }
                }
                // Within one minute, the seconds never change the words.
                assertEquals(line(Reach.Settled, asOf = t).text, line(Reach.Settled, asOf = t + 59_000).text)
                assertTrue(seen.size >= 40)
            }
        }
    }
}

/**
 * From `StatusLineSiteTests`: the one test that needs no home. The others
 * run the line against the demo box (`aLiveHomeSaysLiveAndFTWInControl`,
 * `aModeChangeHoldsTheLineUntilTheBoxAnswersThenLetsGo`, `aQuietDemoGoesHollow`,
 * `aQuietStreamSaysAsOfAndHoldsStill`, `aBatteryThatDoesNotFollowIsAskedForAndShown`,
 * `aManualModeSaysYoureInControl`) and come with `:demo`. NowSiteTests and
 * ControlCheckSiteTests hold their rules against a scripted box until then.
 */
class StatusLineSiteTests {
    @Test
    fun movedPowerAndAWaitingDeviceAskAgain() {
        val bat = FID.BATTERY_W
        val ev = FID.EV_W
        assertFalse(ControlCheck.moved(mapOf(bat to 2_300.0), mapOf(bat to 2_000.0)))
        assertTrue(ControlCheck.moved(mapOf(bat to 2_300.0), mapOf(bat to -800.0)))
        assertTrue(ControlCheck.moved(mapOf(bat to 0.0), mapOf(bat to 600.0)))
        assertFalse(ControlCheck.moved(mapOf(bat to 0.0, ev to 0.0), mapOf(bat to 300.0, ev to 400.0)))
        assertTrue(ControlCheck.moved(mapOf(ev to 11_000.0), mapOf(ev to 6_000.0)))
        val waiting = ControlRow(driver = "pixii", kind = "battery", status = "waiting", reason = "waiting_response")
        val car = ControlRow(driver = "easee", kind = "ev", status = "waiting", reason = "waiting_response")
        val idle = ControlRow(driver = "pixii", kind = "battery", status = "following", reason = "idle")
        assertNull(ControlCheck.followUpMs(listOf(idle)))
        assertEquals(ControlCheck.RESPONDS_MS, ControlCheck.followUpMs(listOf(idle, waiting)))
        assertEquals(ControlCheck.CAR_RESPONDS_MS, ControlCheck.followUpMs(listOf(waiting, car)))
    }
}
