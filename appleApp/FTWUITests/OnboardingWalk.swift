import XCTest

/// The whole first setup, walked once with a picture of every state, the time
/// each came at and every tap counted, for reading the flow as its owner
/// sees it. Skipped unless `TEST_RUNNER_FTW_WALK_DIR` names a folder for the
/// pictures; each test writes there and to `walk.txt` in it.
///
/// `TEST_RUNNER_FTW_WALK_LINK=<a pairing link the box made>`: the pretend box
/// hands it over, so the phone pairs with the real box through FTW Cloud and
/// the devices are the real network's. A simulator has no Bluetooth, no iOS
/// card for a new box, no Wi-Fi to share and no Face ID: those system steps
/// are missing from the pictures.
final class OnboardingWalk: XCTestCase {
    private var dir = ""
    private var began = Date()
    private var shots = 0
    private var taps = 0
    private var prefix = ""

    override func setUpWithError() throws {
        let env = ProcessInfo.processInfo.environment
        dir = env["FTW_WALK_DIR"] ?? ""
        try XCTSkipIf(dir.isEmpty, "Set TEST_RUNNER_FTW_WALK_DIR to walk the first setup.")
        try FileManager.default.createDirectory(atPath: dir, withIntermediateDirectories: true)
        continueAfterFailure = true
    }

    // MARK: the whole way through

    @MainActor
    func testTheWholeFirstSetup() throws {
        let link = ProcessInfo.processInfo.environment["FTW_WALK_LINK"] ?? ""
        try XCTSkipIf(link.isEmpty, "Set TEST_RUNNER_FTW_WALK_LINK to a link the box made.")
        prefix = "a"
        let app = launch(["-FTWNearby", "offline", "-FTWNearbyLink", link, "-FTWPasskey", "pretend"])

        let discover = app.buttons["pair.discover"]
        XCTAssertTrue(discover.waitForExistence(timeout: 15))
        Thread.sleep(forTimeInterval: 1.5)
        shoot("start")
        tap(discover, "Discover FTW box")
        shoot("looking")

        let share = app.buttons["pair.shareWifi"]
        XCTAssertTrue(share.waitForExistence(timeout: 15))
        shoot("needs-wifi-as-it-comes")
        Thread.sleep(forTimeInterval: 2.5)
        shoot("needs-wifi")
        tap(share, "Share Wi-Fi")
        shoot("joining")
        wait(app, says: "Connected to Wi-Fi.", for: 15)
        shoot("wifi-connected")
        wait(app, says: "Connecting…", for: 10)
        shoot("connecting")

        // Paired through FTW Cloud, the app goes on to the devices.
        let looking = app.descendants(matching: .any)["devices.looking"].firstMatch
        let end = Date().addingTimeInterval(90)
        var between = 0
        while !looking.exists, Date() < end {
            Thread.sleep(forTimeInterval: 1.5)
            between += 1
            if between == 2 || between == 6 { shoot("pairing-\(between)") }
        }
        XCTAssertTrue(looking.exists, "no device step after pairing")
        shoot("devices-looking")

        let add = app.buttons["devices.add"]
        let done = app.buttons["devices.done"]
        let again = app.buttons["devices.again"]
        let deadline = Date().addingTimeInterval(240)
        var offered = 0
        while Date() < deadline {
            if done.exists || again.exists { break }
            if add.exists, add.isEnabled {
                offered += 1
                Thread.sleep(forTimeInterval: 1)
                shoot("device-\(offered)-offer")
                tap(add, "Add")
                shoot("device-\(offered)-trying")
                let reading = app.descendants(matching: .any)["devices.reading"].firstMatch
                if reading.waitForExistence(timeout: 30) { shoot("device-\(offered)-read") }
                Thread.sleep(forTimeInterval: 1.2)
                continue
            }
            Thread.sleep(forTimeInterval: 0.4)
        }
        XCTAssertTrue(done.waitForExistence(timeout: 10), "the devices never ended")
        Thread.sleep(forTimeInterval: 1)
        shoot("devices-done")
        tap(done, "To my home")
        Thread.sleep(forTimeInterval: 5)
        shoot("home")
        note("taps in the app: \(taps)")
    }

    // MARK: the devices, on a pretend box with three

    @MainActor
    func testTheDevicesOneAtATime() throws {
        prefix = "d"
        let app = launch(["-FTWDeviceSetup", "pretend"])
        let looking = app.descendants(matching: .any)["devices.looking"].firstMatch
        if looking.waitForExistence(timeout: 10) { shoot("looking") }
        let add = app.buttons["devices.add"]
        XCTAssertTrue(add.waitForExistence(timeout: 20))
        Thread.sleep(forTimeInterval: 1)
        shoot("offer-1")
        tap(add, "Add")
        shoot("trying-1")
        let reading = app.descendants(matching: .any)["devices.reading"].firstMatch
        if reading.waitForExistence(timeout: 15) { shoot("read-1") }
        Thread.sleep(forTimeInterval: 3)
        shoot("offer-2")
        let skip = app.buttons["devices.skip"]
        if skip.exists { tap(skip, "Skip") }
        Thread.sleep(forTimeInterval: 1.5)
        shoot("offer-3")
        if add.exists { tap(add, "Add") }
        let done = app.buttons["devices.done"]
        XCTAssertTrue(done.waitForExistence(timeout: 30))
        Thread.sleep(forTimeInterval: 1)
        shoot("done")
        note("taps in the app: \(taps)")
    }

    // MARK: what goes wrong

    @MainActor
    func testWhatGoesWrong() throws {
        // The owner turns the share down.
        prefix = "f1"
        var app = launch(["-FTWNearby", "offline", "-FTWNearbyShare", "declined"])
        discover(app)
        var share = app.buttons["pair.shareWifi"]
        XCTAssertTrue(share.waitForExistence(timeout: 15))
        Thread.sleep(forTimeInterval: 2)
        tap(share, "Share Wi-Fi")
        Thread.sleep(forTimeInterval: 2)
        shoot("share-declined")

        // This iPhone cannot share: the form.
        prefix = "f2"
        app = launch(["-FTWNearby", "offline", "-FTWNearbyShare", "unavailable"])
        discover(app)
        share = app.buttons["pair.shareWifi"]
        XCTAssertTrue(share.waitForExistence(timeout: 15))
        Thread.sleep(forTimeInterval: 2)
        tap(share, "Share Wi-Fi")
        XCTAssertTrue(app.textFields["pair.wifiName"].waitForExistence(timeout: 10))
        Thread.sleep(forTimeInterval: 1)
        shoot("cannot-share")

        // A typed network, and a wrong password.
        prefix = "f3"
        app = launch(["-FTWNearby", "offline"])
        discover(app)
        let type = app.buttons["pair.typeWifi"]
        XCTAssertTrue(type.waitForExistence(timeout: 15))
        Thread.sleep(forTimeInterval: 2)
        tap(type, "Choose a network")
        let name = app.textFields["pair.wifiName"]
        XCTAssertTrue(name.waitForExistence(timeout: 5))
        name.typeText("Orion")
        let password = app.textFields["pair.wifiPassword"]
        password.tap()
        password.typeText("wrong password")
        shoot("typed-network")
        tap(app.buttons["pair.joinWifi"], "Join this network")
        shoot("typed-joining")
        Thread.sleep(forTimeInterval: 7)
        shoot("wrong-password")

        // A cable instead.
        prefix = "f4"
        app = launch(["-FTWNearby", "offline"])
        discover(app)
        let cable = app.buttons["pair.cable"]
        XCTAssertTrue(cable.waitForExistence(timeout: 15))
        Thread.sleep(forTimeInterval: 2)
        tap(cable, "Use a cable")
        Thread.sleep(forTimeInterval: 1.5)
        shoot("cable-waiting")

        // No box near: the look ends where it began.
        prefix = "f5"
        app = launch(["-FTWNearby", "none"])
        discover(app)
        Thread.sleep(forTimeInterval: 3)
        shoot("no-box-looking")
        XCTAssertTrue(app.buttons["pair.discover"].waitForExistence(timeout: 15))
        Thread.sleep(forTimeInterval: 1)
        shoot("no-box-start-again")

        // A box that hands over no link: it did not answer.
        prefix = "f6"
        app = launch(["-FTWNearby", "found"])
        discover(app)
        Thread.sleep(forTimeInterval: 0.6)
        shoot("found-connecting")
        XCTAssertTrue(app.buttons["pair.primary"].waitForExistence(timeout: 15))
        Thread.sleep(forTimeInterval: 1)
        shoot("did-not-answer")
    }

    // MARK: -

    @MainActor
    private func launch(_ arguments: [String]) -> XCUIApplication {
        let app = XCUIApplication()
        app.terminate()
        app.launchArguments = arguments + ["-FTWStartOver", "YES", "-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        began = Date()
        shots = 0
        taps = 0
        return app
    }

    @MainActor
    private func discover(_ app: XCUIApplication) {
        let discover = app.buttons["pair.discover"]
        XCTAssertTrue(discover.waitForExistence(timeout: 15))
        Thread.sleep(forTimeInterval: 1)
        tap(discover, "Discover FTW box")
    }

    @MainActor
    private func tap(_ element: XCUIElement, _ what: String) {
        taps += 1
        note("tap \(taps): \(what)")
        element.tap()
    }

    /// Waits until the box's words on the pairing screen hold `words`.
    @MainActor
    private func wait(_ app: XCUIApplication, says words: String, for seconds: TimeInterval) {
        let box = app.descendants(matching: .any)["pair.nearby"].firstMatch
        let end = Date().addingTimeInterval(seconds)
        while Date() < end {
            if box.exists, box.label.contains(words) { return }
            Thread.sleep(forTimeInterval: 0.05)
        }
        note("never said: \(words)")
    }

    @MainActor
    private func shoot(_ name: String) {
        shots += 1
        let file = String(format: "%@%02d-%@.png", prefix, shots, name)
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: dir).appendingPathComponent(file))
        note("shot \(file)")
    }

    private func note(_ words: String) {
        let line = String(format: "%@ %6.1f s  %@\n", prefix, Date().timeIntervalSince(began), words)
        let url = URL(fileURLWithPath: dir).appendingPathComponent("walk.txt")
        if let handle = try? FileHandle(forWritingTo: url) {
            defer { try? handle.close() }
            _ = try? handle.seekToEnd()
            try? handle.write(contentsOf: Data(line.utf8))
        } else {
            try? Data(line.utf8).write(to: url)
        }
    }
}
