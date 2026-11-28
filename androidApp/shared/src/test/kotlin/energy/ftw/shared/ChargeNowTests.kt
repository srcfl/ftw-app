package energy.ftw.shared

import energy.ftw.shared.ChargeNowActivity.Action
import energy.ftw.shared.ChargeNowActivity.Event
import energy.ftw.shared.ChargeNowActivity.Face
import energy.ftw.shared.ChargeNowActivity.State
import energy.ftw.shared.ChargeNowActivity.State.Phase
import energy.ftw.shared.Words.Language
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Charge now outside the app: the card's state from the box's answers.
 * In English, the development language. Ported from
 * FTWSharedTests/ChargeNowTests.swift.
 *
 * Left out, with the surfaces and the commands they send (A9, and the
 * command port): `anOlderCardReadsBackAsOn` and the JSON line of
 * `measuredLightsOnceAndStays` (the card's JSON, ActivityKit's content
 * state); the Control's reading of the car record in
 * `theControlShowsOnlyWhatTheBoxConfirmed` (`ChargeNowControlState.from`
 * reads `CarEntry`), whose label and `isOn` lines are here;
 * `everyCommandNeedsTheUnlockedPhone`, `eachIntentAsksForItsCommand` and
 * `theAnswerComesFromTheApp` (App Intents and `CommandHost`, out of
 * `:shared`'s scope).
 */
class ChargeNowTests {
    // The Live Activity's rules, as Android's Live Update will read them.

    /**
     * This phone's own command starts it, from the moment it is sent; a
     * read never does, because a read cannot say when Charge now began.
     */
    @Test
    fun onlyThisPhonesCommandStartsIt() {
        assertEquals(Action.Start(State(phase = Phase.SENT, startedAtMs = T, confirmedAtMs = T)), ChargeNowActivity.next(null, Event.Sent(atMs = T)))
        assertEquals(Action.Start(State(startedAtMs = T, confirmedAtMs = T)), ChargeNowActivity.next(null, Event.Started(atMs = T)))
        assertEquals(Action.None, ChargeNowActivity.next(null, Event.Seen(holding = true, atMs = T)))
        assertEquals(Action.None, ChargeNowActivity.next(null, Event.Seen(holding = false, atMs = T)))
        assertEquals(Action.None, ChargeNowActivity.next(null, Event.Received(atMs = T)))
        assertEquals(Action.None, ChargeNowActivity.next(null, Event.Refused))
        assertEquals(Action.None, ChargeNowActivity.next(null, Event.Stopped))
    }

    /**
     * Sent, received, on: each step only once it has happened, and on
     * counts from the box's confirmation, not from the tap.
     */
    @Test
    fun theStepsFollowTheReceipt() {
        val sent = State(phase = Phase.SENT, startedAtMs = T, confirmedAtMs = T)
        val received = State(phase = Phase.RECEIVED, startedAtMs = T, confirmedAtMs = T + 300)
        assertEquals(Action.Update(received), ChargeNowActivity.next(sent, Event.Received(atMs = T + 300)))
        assertEquals(Action.Update(State(phase = Phase.ON, startedAtMs = T + 1_200, confirmedAtMs = T + 1_200)), ChargeNowActivity.next(received, Event.Started(atMs = T + 1_200)))
        // A read while it is on its way decides nothing; the answer does.
        assertEquals(Action.None, ChargeNowActivity.next(received, Event.Seen(holding = false, atMs = T + 500)))
        assertEquals(Action.End, ChargeNowActivity.next(sent, Event.Refused))
        assertEquals(Action.End, ChargeNowActivity.next(received, Event.Refused))
        // A second press while it is on leaves the card as it is.
        val on = State(startedAtMs = T, confirmedAtMs = T)
        assertEquals(Action.None, ChargeNowActivity.next(on, Event.Sent(atMs = T + 60_000)))
        assertEquals(Action.None, ChargeNowActivity.next(on, Event.Received(atMs = T + 60_000)))
        assertEquals(Action.None, ChargeNowActivity.next(on, Event.Refused))
    }

    /**
     * A read that finds it still on moves the confirmation and keeps the
     * start; a second Charge now does the same.
     */
    @Test
    fun aReadKeepsTheStartAndMovesTheConfirmation() {
        val on = State(startedAtMs = T, confirmedAtMs = T)
        assertEquals(Action.Update(State(startedAtMs = T, confirmedAtMs = T + 600_000)), ChargeNowActivity.next(on, Event.Seen(holding = true, atMs = T + 600_000)))
        assertEquals(Action.Update(State(startedAtMs = T, confirmedAtMs = T + 60_000)), ChargeNowActivity.next(on, Event.Started(atMs = T + 60_000)))
        // A read older than the confirmation does not move it back.
        assertEquals(
            Action.Update(State(startedAtMs = T, confirmedAtMs = T + 60_000)),
            ChargeNowActivity.next(State(startedAtMs = T, confirmedAtMs = T + 60_000), Event.Seen(holding = true, atMs = T)),
        )
    }

    /** Back to the plan, Pause, an unplug or a read without the hold end it. */
    @Test
    fun backToThePlanEndsIt() {
        val on = State(startedAtMs = T, confirmedAtMs = T)
        assertEquals(Action.End, ChargeNowActivity.next(on, Event.Stopped))
        assertEquals(Action.End, ChargeNowActivity.next(on, Event.Seen(holding = false, atMs = T + 1)))
    }

    /**
     * The card is current for two minutes after the box last confirmed it;
     * every read confirms it again. The Control trusts its record for
     * fifteen.
     */
    @Test
    fun itGoesStaleTwoMinutesAfterTheLastConfirmation() {
        val s = State(startedAtMs = T, confirmedAtMs = T + 600_000)
        assertEquals(2 * 60_000.0, ChargeNowActivity.STALE_MS)
        assertEquals(15 * 60_000.0, ChargeNowActivity.VOUCH_MS)
        assertEquals(T + 600_000 + 120_000, s.staleAtMs)
        assertFalse(s.isStale(nowMs = T + 600_000 + 119_999))
        assertTrue(s.isStale(nowMs = T + 600_000 + 120_000))
        assertEquals(T, s.startedAtMs)
    }

    /**
     * MEASURED lights from the first reading that shows the car drawing
     * after the box has the command, once, and stays through every later
     * step; a new Charge now clears it. A reading alone never starts a
     * card.
     */
    @Test
    fun measuredLightsOnceAndStays() {
        val received = State(phase = Phase.RECEIVED, startedAtMs = T, confirmedAtMs = T + 300)
        val measured = State(phase = Phase.RECEIVED, startedAtMs = T, confirmedAtMs = T + 300, measuredAtMs = T + 900)
        assertEquals(Action.None, ChargeNowActivity.next(null, Event.Measured(atMs = T)))
        // Not before the box has the command.
        assertEquals(Action.None, ChargeNowActivity.next(State(phase = Phase.SENT, startedAtMs = T, confirmedAtMs = T), Event.Measured(atMs = T + 100)))
        assertEquals(Action.Update(measured), ChargeNowActivity.next(received, Event.Measured(atMs = T + 900)))
        assertEquals(Action.None, ChargeNowActivity.next(measured, Event.Measured(atMs = T + 2_000)))
        assertEquals(
            Action.Update(State(phase = Phase.ON, startedAtMs = T + 1_200, confirmedAtMs = T + 1_200, measuredAtMs = T + 900)),
            ChargeNowActivity.next(measured, Event.Started(atMs = T + 1_200)),
        )
        val on = State(startedAtMs = T, confirmedAtMs = T, measuredAtMs = T + 900)
        assertEquals(Action.Update(State(startedAtMs = T, confirmedAtMs = T + 60_000, measuredAtMs = T + 900)), ChargeNowActivity.next(on, Event.Seen(holding = true, atMs = T + 60_000)))
        val again = State(phase = Phase.SENT, startedAtMs = T, confirmedAtMs = T, measuredAtMs = T + 900)
        assertEquals(Action.Update(State(phase = Phase.SENT, startedAtMs = T + 5_000, confirmedAtMs = T + 5_000)), ChargeNowActivity.next(again, Event.Sent(atMs = T + 5_000)))
    }

    /** It names the state, not power, on the household's clock. */
    @Test
    fun theWordsNameTheStateNotThePower() = Words.withLanguage(Language.EN) {
        val s = State(startedAtMs = T, confirmedAtMs = T + 1_800_000)
        assertEquals("Charge now on since 14:02", ChargeNowActivity.since(s, zone = STOCKHOLM))
        assertEquals("Last confirmed 14:32 · open FTW", ChargeNowActivity.confirmed(s, zone = STOCKHOLM))
        assertEquals("Charge now on since 12:02", ChargeNowActivity.since(s, zone = ZoneId.of("UTC")))
        assertEquals("Charge now", ChargeNowActivity.title)
        assertEquals("Back to the plan", ChargeNowActivity.backToPlan)
        for (word in ChargeNowWord.entries) {
            assertFalse(word.raw.contains("kW"))
        }
    }

    @Test
    fun everyChargeNowWordHasSwedish() {
        val table = StringsTables.sv("Localizable")
        for (word in ChargeNowWord.entries) {
            val sv = assertNotNull(table[word.raw], "no Swedish for \"${word.raw}\"")
            assertEquals(word.raw.split("%@").size, sv.split("%@").size)
            assertNotEquals(word.raw, sv)
            // The app speaks the file.
            assertEquals(sv, Words.withLanguage(Language.SV) { word.text })
        }
        assertEquals("Ladda nu på sedan %@", table["Charge now on since %@"])
        assertEquals("Tillbaka till planen", table["Back to the plan"])
    }

    /**
     * Current, it says since when and counts. Stale, it never says "since"
     * and never counts: it says when the box last confirmed it, stops the
     * timer there and dims.
     */
    @Test
    fun aStaleCardNeverSaysSinceAndNeverCounts() = Words.withLanguage(Language.EN) {
        val s = State(startedAtMs = T, confirmedAtMs = T + 1_800_000)
        val live = ChargeNowActivity.face(s, stale = false, zone = STOCKHOLM)
        assertEquals("Charge now on since 14:02", live.headline)
        assertEquals("No time limit", live.subtitle)
        assertEquals(Face.Timer.Running(fromMs = s.startedAtMs), live.timer)
        assertFalse(live.dimmed)

        val stale = ChargeNowActivity.face(s, stale = true, zone = STOCKHOLM)
        assertEquals("Last confirmed 14:32 · open FTW", stale.headline)
        assertFalse(stale.headline.contains("since"))
        assertEquals("It may have changed since.", stale.subtitle)
        assertEquals(Face.Timer.Stopped(fromMs = s.startedAtMs, atMs = s.confirmedAtMs), stale.timer)
        assertTrue(stale.dimmed)
    }

    /**
     * While the command is on its way the card says so, with no time yet,
     * and gives up after a minute with no answer.
     */
    @Test
    fun theCardSaysWhatIsHappeningNow() = Words.withLanguage(Language.EN) {
        val sent = State(phase = Phase.SENT, startedAtMs = T, confirmedAtMs = T)
        val a = ChargeNowActivity.face(sent, stale = false, zone = STOCKHOLM)
        assertEquals("Sending Charge now…", a.headline)
        assertEquals("Waiting for FTW", a.subtitle)
        assertEquals(Face.Timer.Waiting, a.timer)
        assertEquals(ReceiptLog(sent = true), a.receipt)
        val b = ChargeNowActivity.face(State(phase = Phase.RECEIVED, startedAtMs = T, confirmedAtMs = T), stale = false, zone = STOCKHOLM)
        assertEquals("FTW received Charge now", b.headline)
        assertEquals("Waiting for the charger", b.subtitle)
        assertEquals(ReceiptLog(sent = true, accepted = true), b.receipt)
        val c = ChargeNowActivity.face(State(startedAtMs = T, confirmedAtMs = T), stale = false, zone = STOCKHOLM)
        assertEquals(ReceiptLog(sent = true, accepted = true, confirmed = true), c.receipt)
        assertEquals("SENT ▸ ACCEPTED ▸ MEASURED ▸ CONFIRMED", c.receipt.line)
        assertEquals(
            listOf(ReceiptLog.Mark.State.LIT, ReceiptLog.Mark.State.LIT, ReceiptLog.Mark.State.WAITING, ReceiptLog.Mark.State.LIT),
            c.receipt.marks.map { it.state },
        )
        val d = ChargeNowActivity.face(State(startedAtMs = T, confirmedAtMs = T, measuredAtMs = T), stale = true, zone = STOCKHOLM)
        assertTrue(d.receipt.marks.all { it.state == ReceiptLog.Mark.State.LIT })
        assertTrue(d.dimmed)
        assertEquals(T + ChargeNowActivity.ANSWER_MS, sent.staleAtMs)
        val lost = ChargeNowActivity.face(sent, stale = true, zone = STOCKHOLM)
        assertEquals("No answer from FTW · open FTW", lost.headline)
        assertEquals("Charge now may not have started.", lost.subtitle)
        assertEquals(Face.Timer.Waiting, lost.timer)
        assertTrue(lost.dimmed)
    }

    // The Control

    /**
     * The tile shows what the box last confirmed, and nothing once that is
     * too old to vouch for. Its reading of the car record waits for
     * `CarEntry` (A9); its own words are here.
     */
    @Test
    fun theControlShowsOnlyWhatTheBoxConfirmed() = Words.withLanguage(Language.EN) {
        assertTrue(ChargeNowControlState(known = ChargeNowControlState.Known.ON).isOn)
        assertFalse(ChargeNowControlState(known = ChargeNowControlState.Known.UNKNOWN).isOn)
        assertEquals("On", ChargeNowControlState(known = ChargeNowControlState.Known.ON).label)
        assertEquals("No car plugged in", ChargeNowControlState(known = ChargeNowControlState.Known.NO_CAR).label)
        assertEquals("Open FTW to check", ChargeNowControlState(known = ChargeNowControlState.Known.UNKNOWN).label)
    }

    companion object {
        /** 2026-10-12 12:02:00 UTC, 14:02 in Stockholm. */
        const val T: Double = 1_791_806_520_000.0
        val STOCKHOLM: ZoneId = ZoneId.of("Europe/Stockholm")
    }
}

