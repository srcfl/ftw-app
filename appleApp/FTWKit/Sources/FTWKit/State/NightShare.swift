import Foundation
import FTWShared
import Observation

/// Last night's summary (22:00–07:00 on the household clock) from
/// `GET /api/savings/night`, for Hem's "Inatt" card and sheet.
///
/// Reads once per completed night (or once per quarter hour while the night
/// is still under way before 07:00) while the document is visible, never on
/// a background timer.
@Observable
@MainActor
public final class NightShare {
    public private(set) var summary: NightSummary?

    private unowned let site: SiteModel
    private var ask: LiveAsk?
    private var active = false

    public init(site: SiteModel) {
        self.site = site
        ask = LiveAsk(site: site, want: { [weak self] in self?.wanted }, ask: { [weak self] in try await self?.load() })
    }

    public func activate() {
        active = true
        ask?.evaluate()
    }

    public func deactivate() {
        active = false
    }

    var wanted: String? {
        guard active, site.documentVisible, site.hasPassthrough else { return nil }
        let cal = Calendar.household(site.standing.box?.tz)
        let now = Date(timeIntervalSince1970: site.nowMs / 1000)
        let hour = cal.component(.hour, from: now)
        if hour >= 22 || hour < 7 {
            let nightDate = hour >= 22 ? now : (cal.date(byAdding: .day, value: -1, to: now) ?? now)
            let nightDay = GridTodayEntry.dayName(nightDate.timeIntervalSince1970 * 1000, calendar: cal)
            return "night \(nightDay) q\(Int(site.nowMs / 900_000))"
        }
        let day = GridTodayEntry.dayName(site.nowMs, calendar: cal)
        return "night \(day) done"
    }

    func load() async throws {
        let wire: JSON?
        do {
            wire = try await site.callBox(.get, "/api/savings/night")
        } catch let e as BoxAPIError where e.status == 404 || e.code == "E_UNKNOWN_OP" {
            // A box whose Core has no night yet: the card keeps its dash,
            // and this night is not asked again.
            summary = nil
            return
        }
        guard let wire else { return }
        summary = Self.parse(wire, nowMs: site.nowMs, tz: site.standing.box?.tz)
    }

    /// Maps `GET /api/savings/night` JSON into `NightSummary`; returns nil when
    /// Core reports `available: false` or lacks data.
    public static func parse(_ json: JSON, nowMs: Double? = nil, tz: String? = nil) -> NightSummary? {
        guard json["available"]?.bool == true else { return nil }
        let sv = AppWords.language == .sv
        let settled: Bool
        if let s = json["settled"]?.bool ?? json["open"]?.bool.map({ !$0 }) {
            settled = s
        } else if let nowMs {
            let cal = Calendar.household(tz)
            let hour = cal.component(.hour, from: Date(timeIntervalSince1970: nowMs / 1000))
            settled = hour >= 7 && hour < 22
        } else {
            settled = true
        }
        let kind = json["kind"]?.string ?? "koper"
        let currency = json["currency"]?.string ?? "SEK"

        let importWh = json["import_wh"]?.number ?? 0
        let exportWh = json["export_wh"]?.number ?? 0
        let evWh = json["ev_wh"]?.number ?? 0
        let pvWh = json["pv_wh"]?.number ?? 0
        let batChargeWh = json["battery_charge_wh"]?.number ?? 0
        let actualCostOre = json["actual_cost_ore"]?.number ?? 0
        let savedOre = json["saved_ore"]?.number ?? 0
        let avgImportOre = json["avg_import_ore_kwh"]?.number ?? 0
        let avgExportOre = json["avg_export_ore_kwh"]?.number ?? 0

        let kr = wholeMoney(actualCostOre, currency: currency)
        let savedKr = wholeMoney(max(0, savedOre), currency: currency)
        let earnedKr = wholeMoney(abs(actualCostOre), currency: currency)
        let unitShort = currencyUnit(currency)
        let minorUnit = PriceUnits.unit(currency).label

        let big: String
        let sub: String
        let title: String
        let lead: String
        let tiles: [NightSummary.Tile]

        switch kind {
        case "saljer":
            let soldKwh = kwhText(exportWh)
            big = "+\(earnedKr)"
            sub = sv ? "sålde \(soldKwh)" : "sold \(soldKwh)"
            title = sv ? "Sålde el i toppen" : "Sold at peak prices"
            lead = settled
                ? (sv ? "Medan du sov sålde batteriet \(soldKwh) när priset var högt."
                      : "While you slept, the battery sold \(soldKwh) at peak prices.")
                : (sv ? "Hittills i natt har batteriet sålt \(soldKwh) när priset var högt."
                      : "So far tonight, the battery has sold \(soldKwh) at peak prices.")
            tiles = [
                NightSummary.Tile(value: "+\(earnedKr)", label: sv ? "tjänade" : "earned"),
                NightSummary.Tile(value: soldKwh, label: sv ? "sålt" : "sold"),
                NightSummary.Tile(value: "\(Int(avgExportOre.rounded())) \(minorUnit)", label: sv ? "snittpris såld" : "avg sold price"),
            ]
        case "sol":
            let pvKwh = kwhText(pvWh)
            let batKwh = kwhText(batChargeWh)
            big = pvKwh
            sub = sv ? "egen sol" : "own solar"
            title = sv ? "Sol från gryningen" : "Solar from dawn"
            lead = settled
                ? (sv ? "Medan du sov gick solen upp och gav \(pvKwh)."
                      : "While you slept, the sun rose and produced \(pvKwh).")
                : (sv ? "Hittills i natt har solen gett \(pvKwh)."
                      : "So far tonight, solar has produced \(pvKwh).")
            tiles = [
                NightSummary.Tile(value: kr, label: sv ? "kostnad" : "cost"),
                NightSummary.Tile(value: pvKwh, label: sv ? "solproduktion" : "solar"),
                NightSummary.Tile(value: batKwh, label: sv ? "till batteriet" : "to battery"),
            ]
        case "laddning":
            let evKwh = kwhText(evWh)
            big = evKwh
            sub = sv ? "bilen laddad" : "car charged"
            title = sv ? "Bilen laddades" : "Car charged"
            lead = settled
                ? (sv ? "Medan du sov laddades bilen med \(evKwh) under nattens billigare timmar."
                      : "While you slept, the car charged \(evKwh) during cheaper hours.")
                : (sv ? "Hittills i natt har bilen laddats med \(evKwh) under nattens billigare timmar."
                      : "So far tonight, the car has charged \(evKwh) during cheaper hours.")
            tiles = [
                NightSummary.Tile(value: evKwh, label: sv ? "laddat" : "charged"),
                NightSummary.Tile(value: "\(Int(avgImportOre.rounded())) \(minorUnit)", label: sv ? "snitt per kWh" : "avg per kWh"),
                NightSummary.Tile(value: kr, label: sv ? "kostnad" : "cost"),
            ]
        default:
            let batKwh = kwhText(batChargeWh)
            let impKwh = kwhText(importWh)
            big = kr
            sub = sv ? "sparat \(savedKr)" : "saved \(savedKr)"
            title = sv ? "Köpte billig el" : "Bought cheap power"
            lead = batChargeWh >= 100
                ? (settled
                    ? (sv ? "Medan du sov köptes billig el och batteriet laddade \(batKwh)."
                          : "While you slept, cheap power was bought and the battery charged \(batKwh).")
                    : (sv ? "Hittills i natt har billig el köpts och batteriet laddat \(batKwh)."
                          : "So far tonight, cheap power has been bought and the battery charged \(batKwh)."))
                : (settled
                    ? (sv ? "Medan du sov använde huset \(impKwh) till lägre nattpris."
                          : "While you slept, the home used \(impKwh) at lower night prices.")
                    : (sv ? "Hittills i natt har huset använt \(impKwh) till lägre nattpris."
                          : "So far tonight, the home has used \(impKwh) at lower night prices."))
            tiles = [
                NightSummary.Tile(value: kr, label: sv ? "kostnad" : "cost"),
                NightSummary.Tile(value: savedKr, label: sv ? "sparat" : "saved"),
                NightSummary.Tile(value: "\(Int(avgImportOre.rounded())) \(minorUnit)", label: sv ? "snittpris" : "avg price"),
            ]
        }

        let lanes = (json["lanes"]?.array ?? []).compactMap { item -> NightSummary.Lane? in
            guard let laneKind = item["kind"]?.string else { return nil }
            let runs = (item["runs"]?.array ?? []).compactMap { r -> NightSummary.Run? in
                guard let from = r["from"]?.number.map({ Int($0) }),
                      let to = r["to"]?.number.map({ Int($0) }),
                      let rk = r["kind"]?.string.flatMap(NightSummary.Kind.init(rawValue:)) else { return nil }
                return NightSummary.Run(from: from, to: to, kind: rk, strength: r["strength"]?.number ?? 1)
            }
            guard !runs.isEmpty else { return nil }
            return NightSummary.Lane(name: laneName(laneKind, sv: sv), runs: runs)
        }

        let events = (json["events"]?.array ?? []).compactMap { ev -> NightSummary.Event? in
            guard let min = ev["minute"]?.number.map({ Int($0) }),
                  let evKind = ev["kind"]?.string,
                  let action = ev["action"]?.string else { return nil }
            let time = HomeGlance.clock(22 * 60 + min)
            let powerW = ev["power_w"]?.number
            let energyWh = ev["energy_wh"]?.number
            return NightSummary.Event(time: time, text: eventText(kind: evKind, action: action, powerW: powerW, energyWh: energyWh, sv: sv))
        }

        _ = unitShort
        return NightSummary(
            big: big,
            sub: sub,
            title: title,
            lead: lead,
            lanes: lanes,
            tiles: tiles,
            events: events,
            settled: settled,
            batteryChargeWh: batChargeWh,
            avgImportOreKwh: avgImportOre,
            savedOre: savedOre,
            currency: currency,
            windowEndMs: json["to_ms"]?.number ?? 0,
            kind: kind
        )
    }

    /// Estimates today's peak-shaving saving (in minor units) from discharging
    /// the battery's night-charged energy across planned discharge slots after
    /// the night window.
    public static func plannedPeakSavingOre(
        night: NightSummary,
        planSlots: [PlanSlot],
        nowMs: Double,
        calendar: Calendar
    ) -> Double {
        guard night.batteryChargeWh >= 100 else { return 0 }
        let todayStart = calendar.startOfDay(for: Date(timeIntervalSince1970: nowMs / 1000))
        let sevenAM = calendar.date(bySettingHour: 7, minute: 0, second: 0, of: todayStart)?.timeIntervalSince1970 ?? 0
        let endOfDay = (calendar.date(byAdding: .day, value: 1, to: todayStart)?.timeIntervalSince1970 ?? 0) * 1000
        let fromMs = max(sevenAM * 1000, night.windowEndMs)
        let discharge = planSlots
            .filter { $0.batteryW < -50 && $0.startMs >= fromMs && $0.startMs < endOfDay }
            .sorted { $0.startMs < $1.startMs }
        var remainingKwh = night.batteryChargeWh / 1000
        var totalSavedOre = 0.0
        for slot in discharge {
            guard remainingKwh > 0, let price = slot.priceMinor else { continue }
            let hours = slot.durationMs / 3_600_000
            let slotKwh = min(remainingKwh, (-slot.batteryW / 1000) * hours)
            let diff = price - night.avgImportOreKwh
            if diff > 0 {
                totalSavedOre += slotKwh * diff
            }
            remainingKwh -= slotKwh
        }
        return totalSavedOre
    }

    /// Enriches a night summary with today's estimated battery peak-shaving
    /// saving when night-charged energy is planned to discharge during dearer
    /// daytime hours.
    public static func withPlannedSaving(
        _ night: NightSummary,
        planSlots: [PlanSlot],
        nowMs: Double,
        calendar: Calendar
    ) -> NightSummary {
        let extraOre = plannedPeakSavingOre(night: night, planSlots: planSlots, nowMs: nowMs, calendar: calendar)
        guard Int((extraOre / 100).rounded()) >= 1 else { return night }
        var out = night
        let sv = AppWords.language == .sv
        let extraKr = wholeMoney(extraOre, currency: night.currency)
        let totalSavedKr = wholeMoney(max(0, night.savedOre) + extraOre, currency: night.currency)
        out.lead += sv
            ? " Batteriets el används under pristoppar idag och beräknas spara \(extraKr)."
            : " The battery's power will be used during today's price peaks and is estimated to save \(extraKr)."
        let savedLabel = sv ? "sparat" : "saved"
        for i in out.tiles.indices where out.tiles[i].label == savedLabel {
            out.tiles[i].value = totalSavedKr
        }
        if out.kind == "koper" {
            out.sub = sv ? "sparat \(totalSavedKr)" : "saved \(totalSavedKr)"
        }
        return out
    }

    private static func laneName(_ kind: String, sv: Bool) -> String {
        switch kind {
        case "car": return sv ? "BIL" : "CAR"
        case "battery": return sv ? "BATTERI" : "BATTERY"
        case "solar": return sv ? "SOL" : "SOLAR"
        case "heat": return sv ? "VÄRME" : "HEAT"
        default: return kind.uppercased()
        }
    }

    private static func eventText(kind: String, action: String, powerW: Double?, energyWh: Double?, sv: Bool) -> String {
        let power = powerW.map { " · \(PowerFormat.text($0))" } ?? ""
        let energy = energyWh.map { " · \(kwhText($0))" } ?? ""
        switch (kind, action) {
        case ("car", "start"): return (sv ? "Bilen började ladda" : "Car started charging") + power
        case ("car", "stop"): return (sv ? "Bilen slutade ladda" : "Car stopped charging") + energy
        case ("battery", "start"): return (sv ? "Batteriet började ladda" : "Battery started charging") + power
        case ("battery", "stop"): return (sv ? "Batteriet slutade ladda" : "Battery finished charging") + energy
        case ("gives", "start"): return (sv ? "Batteriet började ladda ur" : "Battery started discharging") + power
        case ("gives", "stop"): return (sv ? "Batteriet slutade ladda ur" : "Battery stopped discharging") + energy
        case ("solar", "start"): return (sv ? "Solen gick upp" : "Solar generation started") + power
        case ("solar", "stop"): return (sv ? "Solproduktionen slutade" : "Solar generation stopped") + energy
        default: return "\(kind) \(action)"
        }
    }

    private static func kwhText(_ wh: Double) -> String {
        let kwh = wh / 1000
        return AppWords.decimal(String(format: "%.1f kWh", kwh))
    }

    private static func currencyUnit(_ currency: String) -> String {
        switch currency.uppercased() {
        case "SEK", "NOK", "DKK": return "kr"
        case "EUR": return "€"
        default: return currency
        }
    }

    private static func wholeMoney(_ minor: Double, currency: String) -> String {
        let major = Int((minor / 100).rounded())
        let unit = currencyUnit(currency)
        return unit == "€" ? "€\(major)" : "\(major) \(unit)"
    }
}
