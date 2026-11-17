import Foundation

/// The words of a push, written on the phone from the event's kind and
/// arguments, in Swedish or English (Fredrik, 12 Oct 2026). The box sends
/// codes and the service sends none of its own, so a lock screen never
/// shows a sentence this file does not hold.
///
/// The English is the push catalogue's (`protocol/push-catalogue.yaml`,
/// the same file as in srcfl/ftw), and a test holds it to that file.
public enum PushText {
    public enum Language: String, Sendable, CaseIterable {
        case sv, en

        /// The person's first language: Swedish if it is Swedish, else
        /// English.
        public static func preferred(_ languages: [String] = Locale.preferredLanguages) -> Language {
            languages.first?.lowercased().hasPrefix("sv") == true ? .sv : .en
        }
    }

    public struct Content: Sendable, Equatable {
        public var title: String
        public var body: String

        public init(title: String, body: String) {
            self.title = title
            self.body = body
        }
    }

    /// One kind's sentence. `{name}` marks an argument; `without` is the
    /// body to show when an argument is missing or will not do. `named` is
    /// the phone's own body for a notice that names the client given
    /// access; without the name, `body` shows.
    struct Sentence {
        var title: String
        var body: String
        var without: String?
        var named: String?
    }

    /// The line for anything that did not check out: no signature, an old
    /// event, a home this phone does not hold. It says nothing the push
    /// claimed.
    public static func generic(_ language: Language) -> Content {
        switch language {
        case .sv: return Content(title: "Något hände hemma", body: "Öppna FTW för att se vad.")
        case .en: return Content(title: "Something happened at home", body: "Open FTW to see what.")
        }
    }

    /// The words for a checked alert. `sourceName` is the device's name from
    /// the box, for an event about a device.
    public static func content(_ alert: PushAlert, sourceName: String? = nil, language: Language, decimalSeparator: String = Locale.current.decimalSeparator ?? ".") -> Content {
        let kind: String
        switch alert.verdict {
        case .generic: return generic(language)
        case .unreachable: kind = PushKind.boxUnreachable
        case .event: kind = alert.kind
        }
        guard let s = sentences(language)[kind] else { return generic(language) }
        let values = arguments(alert.args, name: sourceName, decimalSeparator: decimalSeparator)
        if let named = s.named, let body = fill(named, values) { return Content(title: s.title, body: body) }
        guard let body = fill(s.body, values) else { return Content(title: s.title, body: s.without ?? s.body) }
        return Content(title: s.title, body: body)
    }

    static func sentences(_ language: Language) -> [String: Sentence] {
        language == .sv ? sv : en
    }

    static let en: [String: Sentence] = [
        PushKind.chargingConnected: Sentence(title: "Car plugged in", body: "Open to see charging status, check the battery level and set a ready time."),
        PushKind.chargingSessionComplete: Sentence(title: "Car charged", body: "{kwh} kWh delivered — ready to go.", without: "Ready to go."),
        PushKind.chargingGoalAtRisk: Sentence(title: "The car may not be ready", body: "It will not reach {target} % by {by} at this pace.", without: "It will not reach its goal in time at this pace."),
        PushKind.chargingInterrupted: Sentence(title: "Charging stopped early", body: "The car stopped charging before it was done."),
        PushKind.updateAvailable: Sentence(title: "A newer FTW is ready", body: "{version} is ready for your box. Open FTW to see what is new and update.",
                                           without: "A newer version is ready for your box. Open FTW to see what is new and update."),
        PushKind.updateInstalled: Sentence(title: "FTW is updated", body: "Your box now runs {version}. Everything came back after the restart.", without: "Everything came back after the restart."),
        PushKind.driverOffline: Sentence(title: "A device went quiet", body: "{name} stopped answering.", without: "A device stopped answering."),
        PushKind.fuseOverLimit: Sentence(title: "The house is drawing too much", body: "{phase} is over the fuse rating.", without: "One phase is over the fuse rating."),
        PushKind.controlNotFollowing: Sentence(title: "A device is not following FTW", body: "{name} does not do what FTW asks. Open FTW to see why.",
                                               without: "A device does not do what FTW asks. Open FTW to see why."),
        PushKind.boxUnreachable: Sentence(title: "Your box is out of reach", body: "It stopped answering. Power cut, or the internet at home is down."),
        PushKind.cloudGranted: Sentence(title: "FTW Cloud is on", body: "Your box now shares a copy of its readings with FTW Cloud. You can turn it off in the app or on the box."),
        PushKind.cloudRevoked: Sentence(title: "FTW Cloud is off", body: "Your box stopped sharing with FTW Cloud and asked it to delete its copy."),
        PushKind.agentAdded: Sentence(title: "New access to your box", body: "An assistant or Sourceful was given access to your box. See who has access in the app.",
                                      named: "{client} was given access to your box. See who has access in the app."),
        PushKind.agentRequest: Sentence(title: "Waiting for your answer", body: "An assistant asks to change a setting. Open FTW to confirm or decline."),
        PushKind.agentExpiring: Sentence(title: "Access ends tomorrow", body: "An assistant's or Sourceful's access to your box runs out in a day. Renew it in the app if it should go on."),
        PushKind.approvalKeySet: Sentence(title: "A phone can now approve access", body: "A phone set up the key it uses to approve access to your box. If that was not you, remove the phone in the app."),
        PushKind.ownerAdded: Sentence(title: "A new owner", body: "A phone was paired as an owner of your box. If that was not you, remove it in the app."),
        PushKind.carWhich: Sentence(title: "Which car is plugged in?", body: "Tap the car so the box plans for its level and goal."),
    ]

    static let sv: [String: Sentence] = [
        PushKind.chargingConnected: Sentence(title: "Bilen är inkopplad", body: "Öppna för att se laddningen, kolla bilens nivå och välja klartid."),
        PushKind.chargingSessionComplete: Sentence(title: "Bilen är laddad", body: "{kwh} kWh laddat – redo att åka.", without: "Redo att åka."),
        PushKind.chargingGoalAtRisk: Sentence(title: "Bilen kanske inte blir klar", body: "Den når inte {target} % till {by} i den här takten.", without: "Den når inte målet i tid i den här takten."),
        PushKind.chargingInterrupted: Sentence(title: "Laddningen avbröts", body: "Bilen slutade ladda innan den var klar."),
        PushKind.updateAvailable: Sentence(title: "En nyare FTW finns", body: "{version} finns för din box. Öppna FTW för att se vad som är nytt och uppdatera.",
                                           without: "En nyare version finns för din box. Öppna FTW för att se vad som är nytt och uppdatera."),
        PushKind.updateInstalled: Sentence(title: "FTW är uppdaterad", body: "Din box kör nu {version}. Allt kom igång igen efter omstarten.", without: "Allt kom igång igen efter omstarten."),
        PushKind.driverOffline: Sentence(title: "En enhet har tystnat", body: "{name} har slutat svara.", without: "En enhet har slutat svara."),
        PushKind.fuseOverLimit: Sentence(title: "Huset drar för mycket ström", body: "{phase} drar mer än huvudsäkringen klarar.", without: "En fas drar mer än huvudsäkringen klarar."),
        PushKind.controlNotFollowing: Sentence(title: "En enhet följer inte FTW", body: "{name} gör inte som FTW ber. Öppna FTW för att se varför.",
                                               without: "En enhet gör inte som FTW ber. Öppna FTW för att se varför."),
        PushKind.boxUnreachable: Sentence(title: "Din box går inte att nå", body: "Den har slutat svara. Strömavbrott, eller så är internet hemma nere."),
        PushKind.cloudGranted: Sentence(title: "FTW Cloud är på", body: "Din box delar nu en kopia av sina mätvärden med FTW Cloud. Du kan stänga av det i appen eller på boxen."),
        PushKind.cloudRevoked: Sentence(title: "FTW Cloud är av", body: "Din box har slutat dela med FTW Cloud och bett den radera sin kopia."),
        PushKind.agentAdded: Sentence(title: "Ny åtkomst till din box", body: "En assistent eller Sourceful har fått åtkomst till din box. Se vem som har åtkomst i appen.",
                                      named: "{client} har fått åtkomst till din box. Se vem som har åtkomst i appen."),
        PushKind.agentRequest: Sentence(title: "Väntar på ditt svar", body: "En assistent vill ändra en inställning. Öppna FTW för att godkänna eller avböja."),
        PushKind.agentExpiring: Sentence(title: "Åtkomsten upphör i morgon", body: "En assistents eller Sourcefuls åtkomst till din box går ut om ett dygn. Förnya den i appen om den ska fortsätta."),
        PushKind.approvalKeySet: Sentence(title: "En telefon kan nu godkänna åtkomst", body: "En telefon har satt upp nyckeln den använder för att godkänna åtkomst till din box. Var det inte du, ta bort telefonen i appen."),
        PushKind.ownerAdded: Sentence(title: "En ny ägare", body: "En telefon har parats som ägare av din box. Var det inte du, ta bort den i appen."),
        PushKind.carWhich: Sentence(title: "Vilken bil är inkopplad?", body: "Tryck på bilen så planerar boxen efter dess nivå och mål."),
    ]

    /// The arguments that will do, ready to show. The box signed them, and
    /// they still pass a check: a lock screen is no place for a stray line
    /// break or a paragraph.
    static func arguments(_ args: [String: String], name: String?, decimalSeparator: String) -> [String: String] {
        var out = [String: String]()
        // Energy is kWh with the reader's decimal mark, never a percentage.
        if let kwh = args["kwh"], kwh.wholeMatch(of: /[0-9]{1,5}(\.[0-9]{1,3})?/) != nil {
            out["kwh"] = kwh.replacingOccurrences(of: ".", with: decimalSeparator)
        }
        if let target = args["target"], target.wholeMatch(of: /[0-9]{1,3}/) != nil, let pct = Int(target), pct <= 100 {
            out["target"] = String(pct)
        }
        if let by = args["by"], let m = by.wholeMatch(of: /([0-9]{2}):([0-9]{2})/), let h = Int(m.1), let min = Int(m.2), h < 24, min < 60 {
            out["by"] = by
        }
        for key in ["version", "phase"] {
            if let v = args[key].flatMap({ plain($0) }) { out[key] = v }
        }
        // A client's name as the consent page cut it: up to 64 characters
        // and "…".
        if let c = args["client"].flatMap({ plain($0, upTo: PushAlert.noticeClientMaxRunes) }) { out["client"] = c }
        if let name = name.flatMap({ plain($0) }) { out["name"] = name }
        return out
    }

    /// A short line of text, or nil.
    static func plain(_ s: String, upTo most: Int = 40) -> String? {
        let t = s.trimmingCharacters(in: .whitespacesAndNewlines)
        guard (1...most).contains(t.count), t.unicodeScalars.allSatisfy({ $0.properties.generalCategory != .format }), t.unicodeScalars.allSatisfy({ !CharacterSet.controlCharacters.contains($0) && !CharacterSet.newlines.contains($0) }) else { return nil }
        return t
    }

    /// The template with every `{name}` filled, or nil if one has no value.
    static func fill(_ template: String, _ values: [String: String]) -> String? {
        var out = ""
        var rest = template[...]
        while let open = rest.firstIndex(of: "{") {
            guard let close = rest[open...].firstIndex(of: "}"), let value = values[String(rest[rest.index(after: open)..<close])] else { return nil }
            out += rest[..<open] + value
            rest = rest[rest.index(after: close)...]
        }
        return out + rest
    }
}
