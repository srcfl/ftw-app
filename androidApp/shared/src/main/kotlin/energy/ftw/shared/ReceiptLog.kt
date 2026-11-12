package energy.ftw.shared

/**
 * How far the box has confirmed one command, as the receipt log
 * `SENT ▸ ACCEPTED ▸ MEASURED ▸ CONFIRMED`: four reserved slots, each lit
 * only on its own evidence.
 *
 * - SENT: this phone sent the command.
 * - ACCEPTED: the box has it (`cmd.ack`).
 * - MEASURED: once the box has it, lane 0 shows the car drawing more than
 *   [DRAWING_W].
 * - CONFIRMED: the box did it (`cmd.result`).
 *
 * The slots light in the order their evidence comes, not in the order they
 * are written: the box often confirms before the car draws. A refusal
 * takes the last slot, in alarm red, with the box's reason.
 */
public data class ReceiptLog(
    val sent: Boolean = true,
    val accepted: Boolean = false,
    val measured: Boolean = false,
    val confirmed: Boolean = false,
    /** The box's reason, ready to show. Set, it takes the last slot. */
    val refused: String? = null,
    /**
     * The slots this command has. A level is not measured on lane 0, so its
     * receipt has no MEASURED.
     */
    val slots: List<Slot> = Slot.entries,
) {
    /** One step of the log. */
    public enum class Slot { SENT, ACCEPTED, MEASURED, CONFIRMED }

    /** Whether [slot] has its evidence. */
    public fun lit(slot: Slot): Boolean = when (slot) {
        Slot.SENT -> sent
        Slot.ACCEPTED -> accepted
        Slot.MEASURED -> measured
        Slot.CONFIRMED -> confirmed && refused == null
    }

    /**
     * The slots as the line shows them, each with its word and whether it is
     * lit. The last slot is REFUSED once the box refused. Every word is
     * padded to the width its slot reserves, so a slot that lights or turns
     * to REFUSED never moves the others.
     */
    public val marks: List<Mark>
        get() = slots.map { slot ->
            if (slot == Slot.CONFIRMED && refused != null) {
                Mark(slot, reserved(Slot.CONFIRMED, ReceiptWord.REFUSED.text), Mark.State.REFUSED)
            } else {
                Mark(slot, reserved(slot, word(slot)), if (lit(slot)) Mark.State.LIT else Mark.State.WAITING)
            }
        }

    /** One slot as shown. */
    public data class Mark(val slot: Slot, val text: String, val state: State) {
        /** Whether the slot waits, is lit, or says REFUSED. */
        public enum class State { WAITING, LIT, REFUSED }
    }

    /** The whole line as plain text, for TalkBack and a test. */
    public val line: String
        get() = marks.joinToString(ARROW) { it.text.trim(' ') }

    public companion object {
        /** Above this the car draws power: the threshold Now uses for a beam. */
        public const val DRAWING_W: Double = 42.0

        /** The arrow between slots. */
        public const val ARROW: String = " ▸ "

        /** Whether lane 0's car power is evidence that the car draws. */
        public fun measures(evW: Double?, live: Boolean): Boolean {
            if (!live || evW == null) return false
            return evW > DRAWING_W
        }

        /** "SENT", "ACCEPTED", "MEASURED", "CONFIRMED", in the terminal's caps. */
        public fun word(slot: Slot): String = when (slot) {
            Slot.SENT -> ReceiptWord.SENT.text
            Slot.ACCEPTED -> ReceiptWord.ACCEPTED.text
            Slot.MEASURED -> ReceiptWord.MEASURED.text
            Slot.CONFIRMED -> ReceiptWord.CONFIRMED.text
        }

        /** "REFUSED", the word that takes the last slot. */
        public val refusedWord: String
            get() = ReceiptWord.REFUSED.text

        /**
         * A word padded with spaces to its slot's width. The last slot holds
         * either CONFIRMED or REFUSED, so it reserves the longer.
         */
        internal fun reserved(slot: Slot, text: String): String {
            val width = if (slot == Slot.CONFIRMED) {
                maxOf(ReceiptWord.CONFIRMED.text.length, ReceiptWord.REFUSED.text.length)
            } else {
                text.length
            }
            return text.padEnd(maxOf(width, text.length), ' ')
        }
    }
}

/** The receipt's words. The English is the key; the Swedish lives in [Words]. */
internal enum class ReceiptWord(val raw: String) {
    SENT("SENT"),
    ACCEPTED("ACCEPTED"),
    MEASURED("MEASURED"),
    CONFIRMED("CONFIRMED"),
    REFUSED("REFUSED"),
    ;

    val text: String get() = Words.text(raw)
}
