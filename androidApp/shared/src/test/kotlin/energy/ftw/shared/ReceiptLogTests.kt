package energy.ftw.shared

import energy.ftw.shared.ReceiptLog.Mark.State
import energy.ftw.shared.ReceiptLog.Slot
import energy.ftw.shared.Words.Language
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The receipt log under a command: four reserved slots, each lit only on
 * its own evidence, and a refusal in the last. Ported from
 * FTWSharedTests/ReceiptLogTests.swift.
 */
class ReceiptLogTests {
    /**
     * Each slot lights on its own evidence, in whatever order it comes: the
     * box often confirms before the car draws.
     */
    @Test
    fun eachSlotLightsOnItsOwnEvidence() {
        Words.withLanguage(Language.EN) {
            val sent = ReceiptLog()
            assertEquals(listOf(State.LIT, State.WAITING, State.WAITING, State.WAITING), sent.marks.map { it.state })
            val confirmedFirst = ReceiptLog(accepted = true, confirmed = true)
            assertEquals(listOf(State.LIT, State.LIT, State.WAITING, State.LIT), confirmedFirst.marks.map { it.state })
            val all = ReceiptLog(accepted = true, measured = true, confirmed = true)
            assertEquals(listOf(State.LIT, State.LIT, State.LIT, State.LIT), all.marks.map { it.state })
            assertEquals("SENT ▸ ACCEPTED ▸ MEASURED ▸ CONFIRMED", all.line)
        }
    }

    /** A refusal takes the last slot with the box's reason; a confirmation never shows beside it. */
    @Test
    fun aRefusalTakesTheLastSlot() {
        Words.withLanguage(Language.EN) {
            val refused = ReceiptLog(accepted = true, confirmed = true, refused = "Plug the car in first.")
            assertEquals(State.REFUSED, refused.marks.last().state)
            assertEquals("REFUSED", refused.marks.last().text.trim(' '))
            assertFalse(refused.lit(Slot.CONFIRMED))
            assertEquals("SENT ▸ ACCEPTED ▸ MEASURED ▸ REFUSED", refused.line)
        }
    }

    /** The last slot is as wide whether it says CONFIRMED or REFUSED, so the line never changes width. */
    @Test
    fun theLastSlotIsReserved() {
        for (language in Language.entries) {
            Words.withLanguage(language) {
                val a = ReceiptLog(confirmed = true).marks.last().text
                val b = ReceiptLog(refused = "no").marks.last().text
                assertEquals(a.length, b.length)
                assertEquals(
                    ReceiptLog().marks.joinToString("") { it.text }.length,
                    ReceiptLog(refused = "no").marks.joinToString("") { it.text }.length,
                )
            }
        }
    }

    /** A level has no MEASURED: lane 0 says nothing about a car's level. */
    @Test
    fun aLevelHasThreeSlots() {
        Words.withLanguage(Language.EN) {
            val level = ReceiptLog(accepted = true, confirmed = true, slots = listOf(Slot.SENT, Slot.ACCEPTED, Slot.CONFIRMED))
            assertEquals("SENT ▸ ACCEPTED ▸ CONFIRMED", level.line)
            assertEquals(listOf(State.LIT, State.LIT, State.LIT), level.marks.map { it.state })
            assertEquals(
                "SENT ▸ ACCEPTED ▸ REFUSED",
                ReceiptLog(refused = "Plug the car in first.", slots = listOf(Slot.SENT, Slot.ACCEPTED, Slot.CONFIRMED)).line,
            )
        }
    }

    /** Lane 0 is evidence only while live and above the beam threshold. */
    @Test
    fun measuredNeedsALiveReadingAboveTheThreshold() {
        assertEquals(42.0, ReceiptLog.DRAWING_W)
        assertTrue(ReceiptLog.measures(evW = 43.0, live = true))
        assertFalse(ReceiptLog.measures(evW = 42.0, live = true))
        assertFalse(ReceiptLog.measures(evW = 7_000.0, live = false))
        assertFalse(ReceiptLog.measures(evW = null, live = true))
    }

    @Test
    fun everyReceiptWordHasSwedish() {
        for (word in ReceiptWord.entries) {
            val sv = assertNotNull(Words.sv[word.raw], "no Swedish for \"${word.raw}\"")
            assertNotEquals(word.raw, sv)
            assertEquals(sv.uppercase(), sv)
        }
        // The watch's receipt says the same words.
        assertEquals("SKICKAT", Words.sv["SENT"])
        assertEquals("MOTTAGET", Words.sv["ACCEPTED"])
        assertEquals("BEKRÄFTAT", Words.sv["CONFIRMED"])
    }
}
