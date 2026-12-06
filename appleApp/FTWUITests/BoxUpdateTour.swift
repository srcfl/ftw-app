import XCTest

/// Settings › FTW on your box: the demo box offers a newer version, one tap
/// updates it, the box restarts and the page says what runs when it is
/// back. Photographs each step when asked:
///
///     TEST_RUNNER_FTW_SHOTS=1 xcodebuild test … \
///       -only-testing:FTWUITests/BoxUpdateTour -resultBundlePath update.xcresult
///     xcrun xcresulttool export attachments --path update.xcresult --output-path update
///
/// `FTW_LANG=sv` for Swedish. `FTW_UPDATE` picks the box's state, as the
/// demo's `-FTWDemoUpdate`: `fails` (the new version does not start, then a
/// retry), `docker`, `homeAssistant`, `askFirst`, `storedData`, `current`.
final class BoxUpdateTour: XCTestCase {
    override func setUp() {
        continueAfterFailure = false
    }

    @MainActor
    func testOneTapUpdatesTheBox() throws {
        let env = ProcessInfo.processInfo.environment
        let lang = env["FTW_LANG"] ?? "en"
        let sv = lang == "sv"
        let state = env["FTW_UPDATE"] ?? ""
        let app = XCUIApplication()
        app.launchArguments = [
            "-FTWDemo", "YES", "-FTWTab", "home", "-appearance", "system",
            "-AppleLanguages", "(\(lang))", "-AppleLocale", sv ? "sv_SE" : "en_US",
            "-UIPreferredContentSizeCategoryName", env["FTW_TEXT"] ?? "UICTContentSizeCategoryL",
        ] + (state.isEmpty ? [] : ["-FTWDemoUpdate", state])
        app.launch()

        let row = app.buttons["settings.version"]
        XCTAssertTrue(row.waitForExistence(timeout: 20), "no version row in Settings")
        // The row is one button; its label carries the newer version.
        let ready = sv ? "v0.165.0\u{2011}beta.1 finns" : "v0.165.0\u{2011}beta.1 is ready"
        if state.isEmpty || state == "fails" {
            let offered = expectation(for: NSPredicate(format: "label CONTAINS %@", ready), evaluatedWith: row)
            wait(for: [offered], timeout: 15)
        } else {
            Thread.sleep(forTimeInterval: 3)
        }
        shoot(app, "\(prefix(state, lang))settings")
        row.tap()

        let update = app.buttons["version.update"]
        guard state.isEmpty || state == "fails" else {
            Thread.sleep(forTimeInterval: 3)
            shoot(app, "\(prefix(state, lang))page")
            if state == "askFirst" {
                XCTAssertTrue(reveal(app.buttons["version.check"], in: app, timeout: 10, up: true), "no button to check with Face ID")
            } else {
                XCTAssertFalse(update.exists, "a box that does not take the update shows the button")
            }
            return
        }
        XCTAssertTrue(reveal(update, in: app, timeout: 20, up: true), "no Update FTW button")
        Thread.sleep(forTimeInterval: 1)
        shoot(app, "\(prefix(state, lang))page")
        app.swipeUp()
        Thread.sleep(forTimeInterval: 1)
        shoot(app, "\(prefix(state, lang))notes")
        XCTAssertTrue(reveal(update, in: app, timeout: 10, up: false), "the Update FTW button went away")
        update.tap()

        Thread.sleep(forTimeInterval: 3.5)
        shoot(app, "\(prefix(state, lang))downloading")
        // Which one depends on whether the phone read "restarting" before
        // the box went: it says no more than the box said.
        let gone = sv
            ? ["Boxen startar om. Telefonen ansluter igen av sig själv.", "Väntar på boxen. Telefonen ansluter igen av sig själv."]
            : ["Your box is restarting. This phone reconnects by itself.", "Waiting for your box. This phone reconnects by itself."]
        let away = app.staticTexts.matching(NSPredicate(format: "label IN %@", gone)).firstMatch
        XCTAssertTrue(reveal(away, in: app, timeout: 30, up: false), "the page never said the box is away")
        shoot(app, "\(prefix(state, lang))restarting")

        if state == "fails" {
            // Versions in a sentence carry a non-breaking hyphen.
            let back = app.staticTexts[sv ? "v0.165.0\u{2011}beta.1 startade inte, så boxen gick tillbaka till v0.164.0\u{2011}beta.1."
                                          : "v0.165.0\u{2011}beta.1 did not start, so your box went back to v0.164.0\u{2011}beta.1."]
            XCTAssertTrue(reveal(back, in: app, timeout: 40, up: false), "the page never said the box went back")
            Thread.sleep(forTimeInterval: 2)
            shoot(app, "\(prefix(state, lang))failed")
            XCTAssertTrue(reveal(update, in: app, timeout: 15, up: true), "no button to try the version again")
            update.tap()
        }
        let done = app.staticTexts[sv ? "v0.165.0\u{2011}beta.1 körs på boxen." : "v0.165.0\u{2011}beta.1 runs on your box."]
        XCTAssertTrue(reveal(done, in: app, timeout: 60, up: false), "the page never said the new version runs")
        Thread.sleep(forTimeInterval: 2)
        shoot(app, "\(prefix(state, lang))done")
        XCTAssertFalse(update.exists, "the button stays after the update")
    }

    /// What a tap on "A newer FTW is ready" does: the app opens on
    /// Settings › Version, with the newer version and its button.
    /// `-FTWOpenVersion YES` sets the same flag the tap sets.
    @MainActor
    func testTheNoticeOpensTheVersion() throws {
        let env = ProcessInfo.processInfo.environment
        let lang = env["FTW_LANG"] ?? "en"
        let sv = lang == "sv"
        let app = XCUIApplication()
        app.launchArguments = [
            "-FTWDemo", "YES", "-FTWOpenVersion", "YES", "-appearance", "system",
            "-AppleLanguages", "(\(lang))", "-AppleLocale", sv ? "sv_SE" : "en_US",
        ]
        app.launch()

        let update = app.buttons["version.update"]
        XCTAssertTrue(reveal(update, in: app, timeout: 20, up: true), "the notice did not open the version page")
        // Settings is the last tab: Charging stands before it in a home with a charger.
        let tabs = app.tabBars.buttons
        XCTAssertTrue(tabs.element(boundBy: tabs.count - 1).isSelected, "the notice did not open Settings")
        Thread.sleep(forTimeInterval: 1)
        shoot(app, "\(lang)-from-notice")
    }

    /// Wait for an element, scrolling now and then: a list builds only the
    /// rows on screen, and at the largest text size most are not.
    @MainActor
    private func reveal(_ element: XCUIElement, in app: XCUIApplication, timeout: TimeInterval, up: Bool) -> Bool {
        let end = Date().addingTimeInterval(timeout)
        var tries = 0
        while Date() < end {
            if element.exists, element.isHittable { return true }
            tries += 1
            if tries % 2 == 0 { up ? app.swipeUp() : app.swipeDown() }
            Thread.sleep(forTimeInterval: 1)
        }
        return element.exists
    }

    private func prefix(_ state: String, _ lang: String) -> String {
        (state.isEmpty ? "" : "\(state)-") + (lang == "en" ? "" : "\(lang)-")
            + (ProcessInfo.processInfo.environment["FTW_TEXT"].map { _ in "large-" } ?? "")
    }

    @MainActor
    private func shoot(_ app: XCUIApplication, _ name: String) {
        guard ProcessInfo.processInfo.environment["FTW_SHOTS"] == "1" else { return }
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }
}
