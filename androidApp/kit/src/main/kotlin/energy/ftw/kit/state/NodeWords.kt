package energy.ftw.kit.state

import energy.ftw.kit.format.AppWords
import energy.ftw.shared.Words
import energy.ftw.wire.protocol.ModeInfo

/**
 * The words of Now's nodes and its status line, in English or Swedish as
 * the phone prefers. Keyed by the English, so a missing entry shows
 * English rather than nothing. It follows [AppWords.language], so the app
 * speaks one language, and falls back to [AppWords] for the sentences the
 * rest of the app shares.
 *
 * A slice of the iPhone's `FTWKit/State/NodeWords.swift`: the table holds
 * the words Now's nodes, its status line, pairing with a code, the mode
 * model and the price model use, copied exactly but for the one sentence
 * about the iPhone's settings. The node views, history and the plan bring
 * the rest of it.
 */
public object NodeWords {
    /** The word for [en] in the current language. */
    public fun text(en: String): String =
        if (AppWords.language == Words.Language.SV) sv[en] ?: AppWords.text(en) else en

    /** [en]'s words with `%@` in order, or `%1$@` by position, replaced with ready text. */
    public fun format(en: String, vararg args: String): String = AppWords.fill(text(en), args)

    internal val sv: Map<String, String> = mapOf(
        // Settings, the fourth tab
        "Homes" to "Hem",
        "Settings" to "Inställningar",
        "About FTW" to "Om FTW",
        "Appearance" to "Utseende",
        "Dark" to "Mörkt",
        "Light" to "Ljust",
        // The pairing screen's demo offer, which Android shows to a phone
        // with no home until that screen is ported
        "Interactive demo" to "Interaktiv demo",
        "See a home running" to "Se ett hem i drift",
        "Simulated data. Nothing is saved." to "Simulerad data. Inget sparas.",
        "Try the live demo" to "Prova demon",
        "Connect your own box" to "Anslut din egen box",
        // Android's own: the iPhone's "Match iPhone" ("Som iPhone"), and
        // the bar's way back and a page's share button, which iOS names itself.
        "Match the phone" to "Som telefonen",
        "Back" to "Tillbaka",
        "Share" to "Dela",
        // The nodes
        "Solar" to "Sol",
        "Battery" to "Batteri",
        "Usage" to "Förbrukning",
        "Grid" to "Elnät",
        "Car" to "Bil",
        "SOLAR" to "SOL",
        "BATTERY" to "BATTERI",
        "USAGE" to "FÖRBRUKNING",
        "GRID" to "ELNÄT",
        "CAR" to "BIL",
        "resting" to "vilar",
        "producing" to "producerar",
        "charging" to "laddar",
        "discharging" to "laddar ur",
        "using" to "använder",
        "no reading" to "ingen mätning",
        "balanced" to "i balans",
        "buying" to "köper",
        "selling" to "säljer",
        // The status line
        "AS OF %@" to "PER %@",
        "NOT LIVE" to "INTE LIVE",
        "LIVE" to "LIVE",
        "DEMO" to "DEMO",
        "CONNECTING…" to "ANSLUTER…",
        "CAN'T REACH THE BOX" to "NÅR INTE BOXEN",
        "PHONE OFFLINE" to "TELEFONEN OFFLINE",
        "FTW BUSY" to "FTW UPPTAGET",
        "BOX STARTING" to "BOXEN STARTAR",
        "ACCESS ENDED" to "ÅTKOMSTEN SLUT",
        "SIMULATED HOME" to "SIMULERAT HEM",
        "FTW IN CONTROL" to "FTW STYR",
        "YOU'RE IN CONTROL" to "DU STYR",
        "▲ PAUSED" to "▲ PAUSAD",
        "METER STALE" to "MÄTAREN TYST",
        "▲ 1 DEVICE QUIET" to "▲ 1 ENHET TYST",
        "▲ %@ DEVICES QUIET" to "▲ %@ ENHETER TYSTA",
        "▲ %@ DEVICES NEED A LOOK" to "▲ %@ ENHETER BEHÖVER SES ÖVER",
        "SENDING…" to "SKICKAR…",
        "▲ NOT CONFIRMED" to "▲ EJ BEKRÄFTAT",
        // Modes, by the registry's keys
        "Plan" to "Plan",
        "Plan, selling too" to "Plan, säljer också",
        "Plan for own use" to "Plan för egen förbrukning",
        "Plan for cheap hours" to "Plan för billiga timmar",
        "Own use" to "Egen förbrukning",
        "Peak shaving" to "Kapa toppar",
        "Charge the battery" to "Ladda batteriet",
        "Stop batteries" to "Stoppa batterierna",
        "Charges when cheap, covers the home when dear, and never sells from the battery." to
            "Laddar när det är billigt, täcker hemmet när det är dyrt och säljer aldrig från batteriet.",
        "Like Plan, and also sells from the battery when the price is high enough." to
            "Som Plan, och säljer också från batteriet när priset är tillräckligt högt.",
        "The battery takes spare solar and covers the home as it happens." to
            "Batteriet tar överskott från solen och täcker hemmet allt eftersom.",
        "The battery holds what the home buys under the peak limit." to
            "Batteriet håller köpet från elnätet under effekttaket.",
        "Charges the battery full whatever the price." to "Laddar batteriet fullt oavsett pris.",
        "Every battery holds at 0 W. Fuse protection and car charging carry on." to
            "Alla batterier står still på 0 W. Säkringsskyddet och billaddningen fortsätter.",
        // Planning styles
        "Very careful" to "Mycket försiktig",
        "Careful" to "Försiktig",
        "Balanced" to "Balanserad",
        "Bold" to "Djärv",
        "Very bold" to "Mycket djärv",
        "Plans for a poor day: much less sun and more use than forecast. Keeps the most in the battery." to
            "Planerar för en dålig dag: mycket mindre sol och mer förbrukning än prognosen. Sparar mest i batteriet.",
        "Plans for less sun and more use than forecast." to "Planerar för mindre sol och mer förbrukning än prognosen.",
        "Plans for a little less sun and a little more use than forecast. A good start for most homes." to
            "Planerar för lite mindre sol och lite mer förbrukning än prognosen. En bra start för de flesta hem.",
        "Plans close to the forecast." to "Planerar nära prognosen.",
        "Plans for a poor day." to "Planerar för en dålig dag.",
        "Plans for less sun." to "Planerar för mindre sol.",
        "Plans with a little margin." to "Planerar med lite marginal.",
        "Plans on the forecast as it is." to "Planerar efter prognosen som den är.",
        "Plans on the forecast as it is. Earns the most when it is right and costs more when it is wrong." to
            "Planerar efter prognosen som den är. Tjänar mest när den stämmer och kostar mer när den slår fel.",
        "Your box has it. Planning again…" to "Boxen har tagit emot det. Planerar om …",
        "Sending to your box…" to "Skickar till boxen …",
        "The planning style is now %@." to "Planeringsstilen är nu %@.",
        "The battery may now sell when it pays." to "Batteriet får nu sälja när det lönar sig.",
        "The battery no longer sells to the grid." to "Batteriet säljer inte längre till elnätet.",
        // Mode: what a change says on its way and once the box answered
        "Sending %@ to your box…" to "Skickar %@ till boxen …",
        "Your box has it. Switching to %@…" to "Boxen har tagit emot det. Byter till %@ …",
        "Your box now runs %@." to "Boxen kör nu %@.",
        "Something else changed the mode first. Have a look and try again." to "Något annat bytte läge först. Titta efter och försök igen.",
        "Your box took it but has not confirmed it yet." to "Boxen tog emot det men har inte bekräftat än.",
        "That took too long to reach your box. Try again." to "Det tog för lång tid att nå boxen. Försök igen.",
        "Something changed at home while this was sending. Try again." to "Något ändrades hemma medan det skickades. Försök igen.",
        "Only the home's owner can change how it runs." to "Bara hemmets ägare kan ändra hur det styrs.",
        "Your box is starting. Give it a minute." to "Boxen startar. Vänta en minut.",
        "Your box cannot do this yet. It may need an update." to "Boxen kan inte det här än. Den kan behöva en uppdatering.",
        "Your box did not change the mode. Nothing else changed." to "Boxen bytte inte läge. Inget annat ändrades.",
        "That did not reach your box. Try again." to "Det nådde inte boxen. Försök igen.",
        "Not connected to your box right now. Try again when the connection is back." to
            "Inte ansluten till boxen just nu. Försök igen när anslutningen är tillbaka.",
        "That did not go through. Try again." to "Det gick inte igenom. Försök igen.",
        "Waiting for the connection…" to "Väntar på anslutningen …",
        "Asked for %@. Your box has not confirmed it." to "Bad om %@. Boxen har inte bekräftat det.",
        "selling to the grid" to "försäljning till nätet",
        "not selling to the grid" to "ingen försäljning till nätet",
        // Pairing with a short code (LocalPairingError). The iPhone's
        // unreachable sentence names its Local Network setting; Android has
        // none, so its sentence is its own.
        "Enter the box address shown beside the pairing code, for example ftw.local:8080." to
            "Ange boxens adress som står vid parkoden, till exempel ftw.local:8080.",
        "That code has expired, was used or is incorrect. Make a new pairing code in Settings → FTW app." to
            "Koden har gått ut, har använts eller stämmer inte. Skapa en ny parkod under Settings → FTW app.",
        "Enter the house password you use in the box's dashboard." to
            "Ange det huslösenord du använder i boxens webbgränssnitt.",
        "Could not reach the box. Stay on your home Wi-Fi, check its address and pause any VPN on this phone." to
            "Kunde inte nå boxen. Anslut till hemmets wifi, kontrollera adressen och pausa eventuell VPN i telefonen.",
        "Could not pair with a code. Update the box, make a new code and try again, or use a picture of its QR." to
            "Kunde inte parkoppla med kod. Uppdatera boxen, skapa en ny kod och försök igen, eller använd en bild av QR-koden.",
        // PairModel. The iPhone's assistant sentence names the iPhone
        // Camera; on Android it names the phone's camera.
        "That link is not an FTW pairing code." to "Länken är ingen FTW-kod för parkoppling.",
        "That didn't work. Try scanning again." to "Det gick inte. Försök skanna igen.",
        "There is no FTW pairing code in that picture. Try a closer screenshot of the QR." to
            "Bilden har ingen FTW-kod för parkoppling. Prova en närmare skärmbild av QR-koden.",
        "That is an assistant's QR code. Connect your box first, then scan it with the phone's camera." to
            "Det är en assistents QR-kod. Anslut boxen först och skanna den sedan med telefonens kamera.",
        "The assistant's request opens once your home does." to "Assistentens begäran öppnas när ditt hem öppnas.",
        // The price model's days behind
        "Your box can't send its prices right now. Still trying." to "Boxen kan inte skicka sina priser just nu. Försöker igen.",
        "No prices yet. Your box is out of reach." to "Inga priser än. Boxen är inte nåbar.",
    )
}

/**
 * A mode in words. The registry's keys get this app's own wording, short
 * enough for a label on Now; a mode this app has never heard of keeps the
 * box's own label, because the box is the authority on what exists.
 */
public object ModeWords {
    internal val names: Map<String, String> = mapOf(
        "planner_passive_arbitrage" to "Plan",
        "planner_arbitrage" to "Plan, selling too",
        "planner_self" to "Plan for own use",
        "planner_cheap" to "Plan for cheap hours",
        "self_consumption" to "Own use",
        "peak_shaving" to "Peak shaving",
        "charge" to "Charge the battery",
        "idle" to "Stop batteries",
    )

    internal val helps: Map<String, String> = mapOf(
        "planner_passive_arbitrage" to "Charges when cheap, covers the home when dear, and never sells from the battery.",
        "planner_arbitrage" to "Like Plan, and also sells from the battery when the price is high enough.",
        "self_consumption" to "The battery takes spare solar and covers the home as it happens.",
        "peak_shaving" to "The battery holds what the home buys under the peak limit.",
        "charge" to "Charges the battery full whatever the price.",
        "idle" to "Every battery holds at 0 W. Fuse protection and car charging carry on.",
    )

    public fun name(mode: ModeInfo?): String {
        if (mode == null) return "—"
        return names[mode.key]?.let(NodeWords::text) ?: mode.label
    }

    public fun help(mode: ModeInfo?): String {
        if (mode == null) return ""
        return helps[mode.key]?.let(NodeWords::text) ?: mode.tooltip
    }

    /** A mode the planner drives, rather than a manual fallback. */
    public fun isPlan(key: String?): Boolean = key?.startsWith("planner_") ?: false
}
