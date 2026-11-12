package energy.ftw.kit.format

import energy.ftw.kit.state.NodeWords
import energy.ftw.shared.Words

/**
 * One device function in Core's answer to "Are we in control?", from
 * `control_feedback` in GET /api/status. Core owns every verdict.
 *
 * Stand-in for the iPhone's `ControlRow` (FTWKit/Format/ControlFeedback.swift):
 * the fields that name a row and its verdict. The figures, times and
 * evidence, and reading a row from the box's JSON, come with the control
 * sheet's port.
 */
public data class ControlRow(
    val driver: String,
    val kind: String,
    val mode: String = "",
    val status: String,
    val reason: String,
    val severity: String = "info",
    val evidence: String = "",
) {
    public val id: String get() = "$driver:$kind"
}

/**
 * Core's control feedback in words: the box's web/control-feedback.js, so
 * the phone says what the box's own page says. It only picks words; it
 * never decides a status of its own.
 *
 * A slice of the iPhone's `ControlFeedback`: the device's kind and its
 * status title, which the status line writes. The sentences, the proof and
 * the receipt come with the control sheet's port.
 */
public object ControlFeedback {
    /** What the device is in a list: "battery", "charger". */
    public fun kind(row: ControlRow): String = when (row.kind) {
        "battery" -> ControlWords.text("battery")
        "ev", "v2x_charger" -> ControlWords.text("charger")
        "pv" -> ControlWords.text("solar")
        else -> ControlWords.text("device")
    }

    /**
     * The row's title while the box reports, as on iPhone
     * `status(row).title`: the reason's title where the status word alone
     * says too little.
     */
    public fun statusTitle(row: ControlRow): String =
        ControlWords.text(reasonTitles[row.reason] ?: statusTitles[row.status] ?: "Checking")

    internal val statusTitles: Map<String, String> = mapOf(
        "following" to "Following FTW", "waiting" to "Waiting", "limited" to "Limited", "not_following" to "Not following",
        "no_contact" to "No contact", "not_controlled" to "Not controlled by FTW",
    )

    internal val reasonTitles: Map<String, String> = mapOf(
        "waiting_response" to "Adjusting", "no_command" to "No command yet", "not_connected" to "No car connected",
        "no_plan_budget" to "Waiting for the plan", "pv_surplus_pause" to "Waiting for spare solar", "wake_kick" to "Starting the charger",
        "vehicle_complete" to "Car is full", "vehicle_limit_completion" to "Car reached its limit",
        "vehicle_not_requesting" to "Car not taking power", "vehicle_declined" to "Car stopped charging",
        "battery_full" to "Battery full", "battery_nearly_full" to "Battery nearly full", "battery_nearly_empty" to "Battery nearly empty",
        "core_limit" to "Limited by FTW", "fuse_limit" to "Limited by the main fuse", "fuse_cooldown" to "Waiting after a site power limit",
        "import_limit" to "Limited by the hourly import limit",
        "charger_limit" to "Limited by FTW’s charger setting", "device_limit" to "Charger limit",
        "offered_current_lower" to "Charger offers less current",
        "load_balancer_limit" to "Limited by the charger’s load balancing", "charger_pilot_limit" to "Limited by the charger",
        "one_phase" to "Charging on one phase",
        "device_fault" to "Device fault", "telemetry_stale" to "No fresh readings", "readings_lost" to "Lost control",
        "command_failed" to "Commands failing", "command_unconfirmed" to "Command not confirmed", "default_failed" to "Cannot hand back control",
        "response_unknown" to "No power reading", "observe_only" to "Monitoring only", "disabled" to "Disabled", "device_control" to "Own control",
        "site_meter_stale" to "Paused for safety", "site_phase_currents_stale" to "Paused for safety",
    )
}

/**
 * The control sheet's words in English or Swedish, falling back to
 * [NodeWords]. A slice of the iPhone's `ControlWords`: the kinds and the
 * titles.
 */
public object ControlWords {
    /** The word for [en] in the current language. */
    public fun text(en: String): String = if (AppWords.language == Words.Language.SV) sv[en] ?: NodeWords.text(en) else en

    internal val sv: Map<String, String> = mapOf(
        // Devices
        "battery" to "batteri", "charger" to "laddare", "solar" to "sol", "device" to "enhet",
        // Status titles
        "Following FTW" to "Följer FTW", "Waiting" to "Väntar", "Limited" to "Begränsad", "Not following" to "Följer inte",
        "No contact" to "Ingen kontakt", "Not controlled by FTW" to "Styrs inte av FTW", "Checking" to "Kontrollerar",
        "Adjusting" to "Ställer om", "No command yet" to "Inget kommando än", "No car connected" to "Ingen bil ansluten",
        "Waiting for the plan" to "Väntar på planen", "Waiting for spare solar" to "Väntar på solöverskott",
        "Starting the charger" to "Startar laddaren",
        "Car is full" to "Bilen är full", "Car reached its limit" to "Bilen nådde sin gräns",
        "Car not taking power" to "Bilen tar inte emot ström",
        "Car stopped charging" to "Bilen slutade ladda",
        "Battery full" to "Batteriet är fullt", "Battery nearly full" to "Batteriet nästan fullt",
        "Battery nearly empty" to "Batteriet nästan tomt",
        "Limited by FTW" to "Begränsad av FTW", "Limited by the main fuse" to "Begränsad av huvudsäkringen",
        "Waiting after a site power limit" to "Väntar efter en effektgräns",
        "Limited by the hourly import limit" to "Begränsad av timgränsen för import",
        "Limited by FTW’s charger setting" to "Begränsad av FTW:s laddarinställning", "Charger limit" to "Laddarens gräns",
        "Charger offers less current" to "Laddaren erbjuder mindre ström",
        "Limited by the charger’s load balancing" to "Begränsad av laddarens lastbalansering",
        "Limited by the charger" to "Begränsad av laddaren",
        "Charging on one phase" to "Laddar på en fas",
        "Device fault" to "Fel i enheten", "No fresh readings" to "Inga färska mätvärden", "Lost control" to "Tappade kontrollen",
        "Commands failing" to "Kommandon misslyckas", "Command not confirmed" to "Kommandot ej bekräftat",
        "Cannot hand back control" to "Kan inte lämna tillbaka styrningen",
        "No power reading" to "Ingen effektmätning", "Monitoring only" to "Bara övervakning", "Disabled" to "Avstängd",
        "Own control" to "Egen styrning",
        "Paused for safety" to "Pausad för säkerheten",
    )
}
