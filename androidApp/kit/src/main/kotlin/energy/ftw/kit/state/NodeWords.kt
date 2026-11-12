package energy.ftw.kit.state

import energy.ftw.kit.format.AppWords
import energy.ftw.shared.Words

/**
 * The words of Now's nodes and its status line, in English or Swedish as
 * the phone prefers. Keyed by the English, so a missing entry shows
 * English rather than nothing. It follows [AppWords.language], so the app
 * speaks one language, and falls back to [AppWords] for the sentences the
 * rest of the app shares.
 *
 * A slice of the iPhone's `FTWKit/State/NodeWords.swift`: the table holds
 * the words Now's nodes, its status line and pairing with a code use,
 * copied exactly but for the one sentence about the iPhone's settings. The
 * node views, history and the plan bring the rest of it.
 */
public object NodeWords {
    /** The word for [en] in the current language. */
    public fun text(en: String): String =
        if (AppWords.language == Words.Language.SV) sv[en] ?: AppWords.text(en) else en

    /** [en]'s words with `%@` in order, or `%1$@` by position, replaced with ready text. */
    public fun format(en: String, vararg args: String): String = AppWords.fill(text(en), args)

    internal val sv: Map<String, String> = mapOf(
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
        "making" to "producerar",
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
    )
}

/**
 * A mode in words. A slice of `ModeWords` in the iPhone's NodeWords.swift:
 * only the rule the status line reads. The names and help come with the
 * mode sheet.
 */
public object ModeWords {
    /** A mode the planner drives, rather than a manual fallback. */
    public fun isPlan(key: String?): Boolean = key?.startsWith("planner_") ?: false
}
