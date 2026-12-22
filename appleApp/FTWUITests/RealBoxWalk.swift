import XCTest

/// The whole first setup on a real iPhone beside a real, new box, with nobody
/// at the phone: Discover, iOS's own card for the box, the phone's Wi-Fi
/// shared with it, the box paired through FTW Cloud, the home that asks for
/// its devices, the devices on its network added, and the home's power flow
/// with a reading in it. iOS's own
/// sheets are answered here as their owner would.
///
/// Skipped unless `TEST_RUNNER_FTW_REAL_BOX=1`. The box must be new, beside
/// the phone and without a network. A passkey takes a face, which no test
/// has: the app is started with its pretend passkeys (debug builds only).
///
/// Every state is kept as a picture in the result bundle, and each step is
/// printed on a line that starts with `WALK`, with the seconds since the app
/// opened.
final class RealBoxWalk: XCTestCase {
    private var began = Date()
    private var shots = 0
    private var seen: [String: String] = [:]
    private var lastWords = ""

    /// The processes iOS shows its own sheets in. One that this iOS does not
    /// have is simply never running.
    private let systems = [
        "com.apple.springboard", "com.apple.AccessorySetupUI", "com.apple.AccessorySetupKit.AccessorySetupUI",
        "com.apple.SharingViewService", "com.apple.ProximityControl", "com.apple.BluetoothUIService",
        "com.apple.WiFiKit.WiFiKitUIService", "com.apple.WiFiPickerUI", "com.apple.Preferences",
        "com.apple.CoreAuthUI", "com.apple.AuthenticationServicesUI", "com.apple.AuthKitUIService",
    ]
    /// What an owner answers iOS's sheets with, most wanted first. Never a
    /// "Cancel", a "Not Now", a "Don't Allow" or a "Don't Share". iOS asks
    /// once whether the box may be told of the phone's Wi-Fi networks:
    /// `TEST_RUNNER_FTW_WIFI_ANSWER` picks "Ask Every Time" over the default.
    private var yes: [String] {
        let wifi = ProcessInfo.processInfo.environment["FTW_WIFI_ANSWER"] ?? "Automatically Share"
        return ["Set Up", "Pair", "Connect", "Continue", wifi, "Share", "Share Wi-Fi", "Share Network", "Allow", "Allow Once", "OK", "Done"]
            // Only with somebody there to look at the phone.
            + (ProcessInfo.processInfo.environment["FTW_REAL_PASSKEY"] == "1" ? ["Add Passkey"] : [])
    }

    /// The other answers those sheets have: named in the log, never tapped.
    private let no = ["Close", "Cancel", "Not Now", "Don’t Allow", "Don’t Share", "Learn More", "Ask Every Time"]

    override func setUpWithError() throws {
        try XCTSkipIf(ProcessInfo.processInfo.environment["FTW_REAL_BOX"] != "1", "Set TEST_RUNNER_FTW_REAL_BOX=1 beside a new box.")
        continueAfterFailure = true
    }

    @MainActor
    func testFromANewBoxToThePowerFlow() throws {
        let app = XCUIApplication()
        app.terminate()
        // A running test keeps the phone from locking: it may start while
        // the box is still being made new.
        if let hold = ProcessInfo.processInfo.environment["FTW_HOLD_SECONDS"].flatMap(Double.init) { Thread.sleep(forTimeInterval: hold) }
        // `TEST_RUNNER_FTW_REAL_PASSKEY=1` asks for a real passkey: somebody
        // has to be there with the face for it.
        let passkey = ProcessInfo.processInfo.environment["FTW_REAL_PASSKEY"] == "1" ? [] : ["-FTWPasskey", "pretend"]
        app.launchArguments = ["-FTWStartOver", "YES"] + passkey + ["-AppleLanguages", "(en)", "-AppleLocale", "en_SE"]
        app.launch()
        began = Date()
        say("the app is open")

        let discover = app.buttons["pair.discover"]
        XCTAssertTrue(discover.waitForExistence(timeout: 20), "no start screen")
        shoot("start")
        discover.tap()
        say("tap: Discover FTW box")

        // iOS's card: the box is found, chosen and paired there.
        let share = app.descendants(matching: .any)["pair.shareWifi"].firstMatch
        let primary = app.descendants(matching: .any)["pair.primary"].firstMatch
        // Paired, the home opens and asks for its devices.
        let asks = app.buttons["start.add"]
        let devices = app.descendants(matching: .any)["devices.looking"].firstMatch
        let add = app.buttons["devices.add"]
        var tapped = Date()
        var retaps = 0
        var reached = until(240) {
            answerSystem()
            // A question of iOS's own that came up under the finger (to send
            // notifications, say) takes the tap: the start screen is still
            // there afterwards, and Discover is tapped again.
            if discover.exists, discover.isHittable, Date().timeIntervalSince(tapped) > 4, retaps < 3 {
                retaps += 1
                tapped = Date()
                discover.tap()
                say("tap: Discover FTW box, again (the start screen was still there)")
            }
            // The card is gone once the app's own words are the network's, or later ones.
            return asks.exists || devices.exists || add.exists || primary.exists || (share.exists && share.isHittable)
        }
        shoot("after-the-card")
        guard reached else { return fail("iOS's card never handed the box over", app) }
        say("iOS's card is done: \(words(app))")

        // The network: iOS shares the phone's Wi-Fi with the box.
        if share.exists {
            var tries = 0
            reached = until(240) {
                if asks.exists || devices.exists || add.exists { return true }
                answerSystem()
                if share.exists, share.isHittable, tries < 3, !words(app).contains("Joining") {
                    if tries > 0 { say("the box did not get the network (\(trouble(app))); sharing again") }
                    tries += 1
                    share.tap()
                    say("tap: Share Wi-Fi (try \(tries))")
                    Thread.sleep(forTimeInterval: 2)
                    shoot("share-\(tries)")
                    // A try gets its time before the next.
                    _ = until(75) { answerSystem(); return asks.exists || devices.exists || add.exists || primary.exists || !trouble(app).isEmpty }
                }
                if primary.exists, primary.isHittable { let words = primary.label; primary.tap(); say("tap: \(words)"); Thread.sleep(forTimeInterval: 1) }
                return false
            }
        } else if primary.exists {
            // A box that is online already, as on a cable.
            let words = primary.label
            primary.tap()
            say("tap: \(words)")
            reached = until(120) { answerSystem(); return asks.exists || devices.exists || add.exists }
        }
        shoot("after-the-network")
        guard reached else { return fail("the box never got online and paired (\(trouble(app)))", app) }
        say("the box is online and paired through FTW Cloud")

        // The home, with no device yet: it asks for them, and the box looks.
        if asks.waitForExistence(timeout: 30) {
            shoot("home-asks-for-devices")
            asks.tap()
            say("tap: Add a device")
        } else if !devices.exists && !add.exists {
            return fail("the home did not ask for its devices", app)
        }

        // The devices on the box's network.
        let done = app.buttons["devices.done"]
        let again = app.buttons["devices.again"]
        let turnOn = app.buttons["plan.turnOn"]
        var offered = 0
        _ = until(300) {
            if done.exists || again.exists || turnOn.exists { return true }
            // Read once: the button goes when its device is added, and to
            // ask a button that is gone whether it is enabled fails the test.
            if let button = try? add.snapshot(), button.isEnabled, add.isHittable {
                offered += 1
                shoot("device-\(offered)")
                let offer = app.descendants(matching: .any)["devices.offer"].firstMatch
                say("device \(offered): \(offer.exists ? offer.label : app.staticTexts.allElementsBoundByIndex.prefix(6).map { $0.label }.joined(separator: " / "))")
                add.tap()
                say("tap: Add")
                Thread.sleep(forTimeInterval: 2)
            }
            return false
        }
        shoot("devices-end")
        guard done.exists || turnOn.exists, offered > 0 else { return fail("no device was found and added (offered \(offered))", app) }
        say("devices added: \(offered)")
        if turnOn.exists {
            // A battery FTW can control: the setup ends with its plan.
            for (row, answer) in [("plan.area", "SE3 · Stockholm"), ("plan.fuse", "20 A, 3 phases")] {
                app.buttons[row].tap()
                guard app.buttons[answer].waitForExistence(timeout: 5) else { return fail("\(answer) is not offered", app) }
                app.buttons[answer].tap()
            }
            app.textFields["plan.size"].tap()
            app.textFields["plan.size"].typeText("9.6")
            say("three answers given")
            shoot("plan-answered")
            turnOn.tap()
            say("tap: Turn on the plan")
            guard turnOn.waitForNonExistence(timeout: 200) else { return fail("the plan did not turn on (\(trouble(app)))", app) }
            say("the plan is on")
        } else {
            // The button is gone once tapped: its words are read first.
            let toHome = done.label
            done.tap()
            say("tap: \(toHome)")
        }

        // The home: its power flow, with a reading from the device. The
        // question about notifications comes now that the setup is over,
        // and is answered as the others are.
        let grid = app.descendants(matching: .any)["now.node.grid"].firstMatch
        _ = until(60) { answerSystem(); return grid.exists }
        guard grid.exists else { return fail("no power flow on the home screen", app) }
        // Live is what counts: a home that has just opened can say 0 W with
        // no reading behind it. What it says until then is logged.
        var reading = "", first = true
        let read = until(90) {
            answerSystem()
            // A node's name is its label; its reading is the text in it.
            let nodes = app.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH 'now.node.'")).allElementsBoundByIndex
            let now = nodes.compactMap { try? $0.snapshot() }.map { "\($0.identifier.replacingOccurrences(of: "now.node.", with: "")): \($0.value as? String ?? "")" }
            let said = now.joined(separator: " | ")
            if said != reading {
                reading = said
                say("the home says: \(said)")
                if first { first = false; shoot("home-opens") }
            }
            return now.contains { $0.contains(#/[1-9]/#) && $0.hasSuffix("live") }
        }
        Thread.sleep(forTimeInterval: 1)
        shoot("power-flow")
        say("power flow: \(reading)")
        say("status: \(app.descendants(matching: .any)["status.line"].firstMatch.label)")
        guard read else { return fail("the power flow never went live", app) }
        if app.descendants(matching: .any)["now.nothingYet"].firstMatch.exists { return fail("the home says it has nothing yet", app) }
        say("PASSED: from a new box to the power flow")
    }

    /// The same new box, then its devices both ways, for somebody to watch
    /// or for a run with nobody there: the home asks, Add a device, the box
    /// looks and its find is added, the plan is left for later; then Add a
    /// device from Settings, by hand at once beside the look, a device named
    /// and added by its address, and the plan turned on. In Swedish.
    ///
    /// `TEST_RUNNER_FTW_HAND_DRIVER` and `TEST_RUNNER_FTW_HAND_ADDRESS` name
    /// the device to add by hand (a catalog id and an address on the home's
    /// network); without them the test is skipped. It must be one the look
    /// cannot find, or the look adds it first: `TEST_RUNNER_FTW_HAND_PORT`
    /// gives it a port the look does not try. `TEST_RUNNER_FTW_PAUSE` holds
    /// each screen for that many seconds.
    @MainActor
    func testANewBoxThenItsDevicesBothWays() throws {
        let env = ProcessInfo.processInfo.environment
        let driver = env["FTW_HAND_DRIVER"] ?? "", address = env["FTW_HAND_ADDRESS"] ?? "", port = env["FTW_HAND_PORT"] ?? ""
        try XCTSkipIf(driver.isEmpty || address.isEmpty, "Set TEST_RUNNER_FTW_HAND_DRIVER and TEST_RUNNER_FTW_HAND_ADDRESS.")
        let hold = env["FTW_PAUSE"].flatMap(Double.init) ?? 0
        func pause(_ times: Double = 1) { if hold > 0 { Thread.sleep(forTimeInterval: hold * times) } }

        let app = XCUIApplication()
        app.terminate()
        app.launchArguments = ["-FTWStartOver", "YES", "-FTWPasskey", "pretend", "-AppleLanguages", "(sv)", "-AppleLocale", "sv_SE"]
        app.launch()
        began = Date()
        say("the app is open")

        // First setup: Bluetooth, Wi-Fi, pairing, and the home.
        let discover = app.buttons["pair.discover"]
        XCTAssertTrue(discover.waitForExistence(timeout: 20), "no start screen")
        pause()
        discover.tap()
        say("tap: Discover FTW box")
        let share = app.descendants(matching: .any)["pair.shareWifi"].firstMatch
        let primary = app.descendants(matching: .any)["pair.primary"].firstMatch
        let asks = app.buttons["start.add"]
        var shared = 0
        let paired = until(300) {
            if asks.exists { return true }
            answerSystem()
            if shared < 3, !words(app).contains("Wi-Fi…"), let button = try? share.snapshot(), button.isEnabled, !button.frame.isEmpty {
                shared += 1
                app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: button.frame.midX, dy: button.frame.midY)).tap()
                say("tap: Share Wi-Fi (try \(shared))")
                _ = until(75) { answerSystem(); return asks.exists || primary.exists || !trouble(app).isEmpty }
            }
            // The button goes the moment the home opens: it is read once,
            // and tapped where it stood, so a button that has just gone
            // costs nothing.
            if let button = try? primary.snapshot(), button.isEnabled, !button.frame.isEmpty {
                app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: button.frame.midX, dy: button.frame.midY)).tap()
                say("tap: \(button.label)")
                Thread.sleep(forTimeInterval: 1)
            }
            return false
        }
        guard paired else { return fail("the home did not open and ask for its devices", app) }
        say("the home is open and asks for its devices: setup is over")
        shoot("home-asks-for-devices")
        pause(2)

        // The box looks: what it finds is added, and the plan is left for later.
        asks.tap()
        say("tap: Add a device (on the home)")
        let looking = app.descendants(matching: .any)["devices.looking"].firstMatch
        let byHand = app.buttons["devices.addByHand"]
        guard looking.waitForExistence(timeout: 30) else { return fail("the box did not start to look", app) }
        XCTAssertTrue(byHand.waitForExistence(timeout: 5), "by hand is not offered while the box looks")
        shoot("looking")
        let add = app.buttons["devices.add"], done = app.buttons["devices.done"], again = app.buttons["devices.again"]
        let turnOn = app.buttons["plan.turnOn"], later = app.buttons["plan.later"]
        var found = 0
        _ = until(300) {
            if done.exists || again.exists || turnOn.exists { return true }
            if let button = try? add.snapshot(), button.isEnabled, add.isHittable {
                found += 1
                shoot("found-\(found)")
                say("the look found device \(found)")
                pause(1.5)
                add.tap()
                say("tap: Add")
                Thread.sleep(forTimeInterval: 2)
            }
            return false
        }
        guard found > 0, done.exists || turnOn.exists else { return fail("the look found and added nothing (found \(found))", app) }
        if later.waitForExistence(timeout: 5) {
            shoot("plan-offered")
            pause()
            later.tap()
            say("tap: Later (the plan waits)")
        } else {
            done.tap()
        }
        let grid = app.descendants(matching: .any)["now.node.grid"].firstMatch
        let live = { (grid.value as? String).map { $0.contains("live") && !$0.contains("inte live") } ?? false }
        guard until(120, { answerSystem(); return grid.exists && live() }) else { return fail("the home did not go live with the device the look found", app) }
        say("the home is live: \(grid.value as? String ?? "")")
        shoot("home-live")
        pause(2)

        // Settings: Add a device again, and this time by hand, at once.
        app.buttons["Inställningar"].tap()
        let row = app.buttons["settings.devices"]
        guard row.waitForExistence(timeout: 10) else { return fail("Settings has no Add a device", app) }
        shoot("settings")
        pause()
        row.tap()
        say("tap: Add a device (in Settings)")
        guard looking.waitForExistence(timeout: 30), byHand.waitForExistence(timeout: 5) else { return fail("by hand is not there beside the look", app) }
        shoot("by-hand-beside-the-look")
        pause()
        byHand.tap()
        say("tap: Add a device by hand, while the box looks")
        let choice = app.buttons["devices.driver.\(driver)"]
        guard choice.waitForExistence(timeout: 60) else { return fail("no \(driver) in the list by hand", app) }
        shoot("list")
        pause()
        choice.tap()
        let field = app.textFields["devices.address"]
        guard field.waitForExistence(timeout: 10) else { return fail("no address field", app) }
        field.tap()
        field.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 20) + address)
        if !port.isEmpty {
            let other = app.buttons["devices.otherPort"], number = app.textFields["devices.port"]
            if !number.exists, other.exists { other.tap() }
            guard number.waitForExistence(timeout: 5) else { return fail("no port field", app) }
            number.tap()
            number.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 6) + port)
        }
        shoot("form")
        say("the device is named: \(driver) at \(address)\(port.isEmpty ? "" : ":\(port)")")
        pause()
        add.tap()
        say("tap: Add")
        // Tried, then added: the plan's step now has every battery, or the look's end comes.
        guard until(120, { turnOn.exists || done.exists }) else { return fail("the device named by hand was not added (\(app.staticTexts["devices.problem"].exists ? app.staticTexts["devices.problem"].label : ""))", app) }
        say("the device named by hand is added")
        if turnOn.exists {
            for (name, answer) in [("plan.area", "SE3 · Stockholm"), ("plan.fuse", "20 A, 3 faser")] {
                app.buttons[name].tap()
                guard app.buttons[answer].waitForExistence(timeout: 5) else { return fail("\(answer) is not offered", app) }
                app.buttons[answer].tap()
            }
            // One size for each battery the plan may use.
            let sizes = app.textFields.matching(identifier: "plan.size")
            for index in 0..<sizes.count {
                let size = sizes.element(boundBy: index)
                size.tap()
                size.typeText("9.6")
            }
            shoot("plan-answered")
            say("the plan's answers are given, for \(sizes.count) batteries")
            pause()
            turnOn.tap()
            say("tap: Turn on the plan")
            guard turnOn.waitForNonExistence(timeout: 240) else { return fail("the plan did not turn on (\(trouble(app)))", app) }
            say("the plan is on")
        } else {
            done.tap()
        }
        app.buttons["Hem"].tap()
        guard until(150, { answerSystem(); return grid.exists && live() }) else { return fail("the home did not come back live", app) }
        Thread.sleep(forTimeInterval: 1)
        shoot("home-with-both")
        say("the home is live with both devices: \(grid.value as? String ?? "")")
        say("PASSED: a new box, then its devices both ways")
    }

    // MARK: helpers

    /// Answers whichever of iOS's own sheets is up, once, and says what it saw.
    @MainActor
    private func answerSystem() {
        for id in systems {
            let system = XCUIApplication(bundleIdentifier: id)
            guard system.state == .runningForeground || id == "com.apple.springboard" else { continue }
            // The phone is somebody's: a banner with a private message can be
            // up beside iOS's sheet. Only the sheets' own words are kept.
            let buttons = system.buttons.allElementsBoundByIndex.prefix(24).filter { $0.exists }.map { $0.label }.filter { yes.contains($0) || no.contains($0) }
            // The Home Screen's own buttons are not a sheet.
            if id == "com.apple.springboard", !system.alerts.firstMatch.exists, !buttons.contains(where: { yes.contains($0) }) { continue }
            let texts = system.staticTexts.allElementsBoundByIndex.prefix(12).filter { $0.exists }.map { $0.label }
                .filter { text in ["FTW", "Accessor", "Wi-Fi", "Unable to connect", "Notifications", "passkey"].contains { text.contains($0) } }
            let sight = "\(texts.joined(separator: " / ")) [\(buttons.joined(separator: ", "))]"
            if seen[id] != sight {
                seen[id] = sight
                say("iOS (\(id.replacingOccurrences(of: "com.apple.", with: ""))): \(sight.prefix(300))")
                shoot("ios-sheet")
            }
            for want in yes {
                let button = system.buttons[want].firstMatch
                if button.exists, button.isHittable {
                    button.tap()
                    say("tap in iOS's sheet: \(want)")
                    follow(for: want.contains("Share") || want == "Ask Every Time" ? 14 : 1.5)
                    return
                }
            }
        }
    }

    /// Watches the app's own words for a while, and keeps each change of
    /// them with its time and a picture: what stands on the screen between
    /// two steps is read here.
    @MainActor
    private func follow(for seconds: TimeInterval) {
        let app = XCUIApplication()
        let end = Date().addingTimeInterval(seconds)
        repeat {
            let now = words(app)
            if !now.isEmpty, now != lastWords {
                lastWords = now
                say("the app says: \(now)")
                if seconds > 2 { shoot("says") }
            }
            if seconds > 2, now.contains("Secure your box") { return }
            Thread.sleep(forTimeInterval: 0.1)
        } while Date() < end
    }

    @MainActor
    private func words(_ app: XCUIApplication) -> String {
        // Read in one go: the words go the moment the home opens, and to ask
        // an element that has just gone for its label fails the test.
        (try? app.descendants(matching: .any)["pair.nearby"].firstMatch.snapshot())?.label ?? ""
    }

    @MainActor
    private func trouble(_ app: XCUIApplication) -> String {
        ["pair.trouble", "plan.problem"].lazy.compactMap { try? app.descendants(matching: .any)[$0].firstMatch.snapshot() }.first?.label ?? ""
    }

    @MainActor
    private func until(_ seconds: TimeInterval, _ there: () -> Bool) -> Bool {
        let end = Date().addingTimeInterval(seconds)
        while Date() < end {
            if there() { return true }
            Thread.sleep(forTimeInterval: 0.5)
        }
        return there()
    }

    @MainActor
    private func fail(_ why: String, _ app: XCUIApplication) {
        say("FAILED: \(why); the app says: \(words(app)) \(trouble(app))")
        shoot("failed")
        XCTFail(why)
    }

    @MainActor
    private func shoot(_ name: String) {
        shots += 1
        let picture = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        picture.name = String(format: "%02d-%@", shots, name)
        picture.lifetime = .keepAlways
        add(picture)
    }

    private func say(_ words: String) {
        print(String(format: "WALK %6.1f s  %@", Date().timeIntervalSince(began), words))
    }
}
