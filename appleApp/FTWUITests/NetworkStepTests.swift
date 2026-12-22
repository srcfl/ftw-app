import XCTest

/// A new box with no network gets one before it pairs: the iPhone's Wi-Fi,
/// one typed, or a cable. iOS is asked to share at once, with no tap of the
/// app's before its own; the app's own step shows when that is turned down
/// or cannot be. The pretend box (`-FTWNearby offline`) has no network until
/// it is given one; it refuses the password `wrong password`. It hands over
/// no pairing link, so once online the next step stops at the box's answer,
/// which is where the passkey would follow.
final class NetworkStepTests: XCTestCase {
    @MainActor
    func testABoxWithNoNetworkGetsTheIPhonesWiFiWithoutATap() throws {
        let app = launch()
        try connect(app)

        // Found, then iOS shares the Wi-Fi by itself and the box joins:
        // each said under its own headline, with no button of the app's.
        wait(app, says: "Ansluter till Wi-Fi…")
        XCTAssertTrue(nearby(app).label.contains("Det tar några sekunder."), nearby(app).label)
        XCTAssertTrue(app.buttons["pair.stopWaiting"].exists)
        XCTAssertFalse(app.buttons["pair.shareWifi"].exists, "Share Wi-Fi offered though iOS was asked already")
        XCTAssertFalse(app.buttons["pair.back"].exists, "Back offered beside Cancel")
        shoot(app, "network-joining")
        wait(app, says: "Ansluten till Wi-Fi")
        XCTAssertFalse(app.buttons["pair.primary"].exists, "Connect offered while the screen says the box is online")
        shoot(app, "network-joined")
        wait(app, says: "Säkra din box")
        XCTAssertTrue(nearby(app).label.contains("En passkey släpper bara in den här iPhonen."), nearby(app).label)

        // The pretend box hands over no link: the reason, and Connect.
        XCTAssertTrue(app.staticTexts["Boxen svarade inte. Håll dig nära den och försök igen."].waitForExistence(timeout: 15))
        XCTAssertFalse(app.buttons["pair.shareWifi"].exists)
        XCTAssertTrue(app.buttons["pair.primary"].exists)
        XCTAssertFalse(nearby(app).label.contains("Redo att ansluta"), "ready to connect beside a reason why not")
    }

    @MainActor
    func testATypedNetworkWithAWrongPasswordSaysSoThenJoins() throws {
        // The owner said no to sharing: the step is the app's own, with
        // nothing said in an error's voice.
        let app = launch(share: "declined")
        try connect(app)
        let share = app.buttons["pair.shareWifi"]
        XCTAssertTrue(share.waitForExistence(timeout: 10))
        XCTAssertEqual(share.label, "Dela Wi-Fi")
        XCTAssertTrue(nearby(app).label.contains("Anslut boxen till Wi-Fi"), nearby(app).label)
        XCTAssertTrue(nearby(app).label.contains("Dela iPhonens Wi-Fi med den."), nearby(app).label)
        XCTAssertFalse(app.staticTexts["Wi-Fi delades inte. Dela det, eller välj ett nätverk och skriv in lösenordet."].exists)
        XCTAssertEqual(app.buttons["pair.cable"].label, "Använd kabel")
        shoot(app, "network-share")
        let type = app.buttons["pair.typeWifi"]
        XCTAssertEqual(type.label, "Skriv ett nätverk")
        type.tap()

        let name = app.textFields["pair.wifiName"]
        XCTAssertTrue(name.waitForExistence(timeout: 5))
        let join = app.buttons["pair.joinWifi"]
        XCTAssertEqual(join.label, "Anslut till nätverket")
        XCTAssertFalse(join.isEnabled, "a network with no name can be joined")
        XCTAssertEqual(app.buttons["pair.shareInstead"].label, "Dela iPhonens Wi-Fi")
        name.typeText("Fjord")
        let password = app.textFields["pair.wifiPassword"]
        password.tap()
        password.typeText("wrong password")
        shoot(app, "network-typed")
        join.tap()

        let refused = app.staticTexts["Nätverket godtog inte lösenordet. Kontrollera det och försök igen."]
        XCTAssertTrue(refused.waitForExistence(timeout: 10))
        // The form stays, with the name kept, for another try, and iOS does
        // not take the network's password for a login to save.
        XCTAssertTrue(app.textFields["pair.wifiName"].exists)
        XCTAssertEqual(app.textFields["pair.wifiName"].value as? String, "Fjord")
        XCTAssertFalse(app.staticTexts["Save Password?"].exists)
        XCTAssertFalse(app.staticTexts["Spara lösenord?"].exists)
        // The cursor is in the password, which is the thing to mend, and
        // the action is still in reach above the keyboard.
        XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 5), "no keyboard for the password to mend")
        XCTAssertTrue(app.buttons["pair.joinWifi"].isHittable, "Join is under the keyboard")
        XCTAssertTrue(refused.isHittable, "the reason is off the screen")
        shoot(app, "network-wrong-password")

        XCTAssertEqual(password.value as? String, "wrong password")
        password.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 20) + "correct horse")
        app.buttons["pair.joinWifi"].tap()
        XCTAssertTrue(app.staticTexts["Boxen svarade inte. Håll dig nära den och försök igen."].waitForExistence(timeout: 15))
        XCTAssertFalse(app.textFields["pair.wifiName"].exists)
    }

    /// iOS that cannot share (as here, a simulator, or outside the EU)
    /// leaves the form, by itself and with no reason to read.
    @MainActor
    func testAnIPhoneThatCannotShareOffersTheForm() throws {
        let app = launch(share: "unavailable")
        try connect(app)
        XCTAssertTrue(app.textFields["pair.wifiName"].waitForExistence(timeout: 10))
        XCTAssertTrue(nearby(app).label.contains("Skriv nätverkets namn och lösenord."), nearby(app).label)
        XCTAssertFalse(app.staticTexts["Den här iPhonen kan inte dela sitt Wi-Fi här. Välj ett nätverk och skriv in lösenordet."].exists)
        XCTAssertFalse(app.buttons["pair.shareInstead"].exists, "offers a share that cannot work")
        XCTAssertTrue(app.buttons["pair.joinWifi"].exists)
    }

    /// A cable is waited for; the owner can stop waiting and choose again.
    @MainActor
    func testWaitingForACableCanBeStopped() throws {
        let app = launch(share: "declined")
        try connect(app)
        let cable = app.buttons["pair.cable"]
        XCTAssertTrue(cable.waitForExistence(timeout: 10))
        cable.tap()
        let stop = app.buttons["pair.stopWaiting"]
        XCTAssertTrue(stop.waitForExistence(timeout: 5))
        XCTAssertTrue(nearby(app).label.contains("Sätt i en nätverkskabel"), nearby(app).label)
        XCTAssertTrue(nearby(app).label.contains("Boxen ansluter av sig själv."), nearby(app).label)
        shoot(app, "network-cable")
        stop.tap()
        XCTAssertTrue(app.buttons["pair.shareWifi"].waitForExistence(timeout: 5))
    }

    /// Back leads from the typed network to the choices, with what was typed
    /// kept, and from the choices to the start, where Discover looks again.
    @MainActor
    func testBackLeadsToTheChoicesAndThenToTheStart() throws {
        let app = launch(share: "declined")
        try connect(app)
        let share = app.buttons["pair.shareWifi"]
        XCTAssertTrue(share.waitForExistence(timeout: 10))
        let back = app.buttons["pair.back"]
        XCTAssertTrue(back.waitForExistence(timeout: 5))
        XCTAssertEqual(back.label, "Tillbaka")
        // At the top's leading edge, where iOS has it.
        XCTAssertLessThan(back.frame.midX, app.windows.firstMatch.frame.width / 4)
        XCTAssertLessThan(back.frame.midY, app.windows.firstMatch.frame.height / 5)
        shoot(app, "back-choices")

        let fields = form(app)
        fields.name.typeText("Fjord")
        XCTAssertTrue(back.isHittable, "Back is under the keyboard or the form")
        shoot(app, "back-form")
        back.tap()
        XCTAssertTrue(share.waitForExistence(timeout: 5))
        XCTAssertFalse(fields.name.exists, "the form stayed after Back")
        // What was typed is there when the form opens again.
        app.buttons["pair.typeWifi"].tap()
        XCTAssertTrue(fields.name.waitForExistence(timeout: 5))
        XCTAssertEqual(fields.name.value as? String, "Fjord")
        back.tap()
        XCTAssertTrue(share.waitForExistence(timeout: 5))

        back.tap()
        let discover = app.buttons["pair.discover"]
        XCTAssertTrue(discover.waitForExistence(timeout: 5))
        XCTAssertFalse(back.exists, "Back on the start screen")
        XCTAssertFalse(nearby(app).exists)
        shoot(app, "back-start")
        // Discover looks again, the box goes on, and nothing typed is left.
        discover.tap()
        XCTAssertTrue(share.waitForExistence(timeout: 20))
        app.buttons["pair.typeWifi"].tap()
        XCTAssertTrue(fields.name.waitForExistence(timeout: 5))
        XCTAssertEqual(fields.name.value as? String, "Nätverkets namn", "the name typed before Back is still there")
    }

    /// What is typed is what the box gets: the name without the spaces
    /// around it, and a password with quotes and hyphens as it was typed,
    /// whatever iOS's keyboard makes of them. The pretend box joins only
    /// the network "Fjord's" with the password it's--"ok" 1.
    @MainActor
    func testATypedNetworkGoesAsItWasTyped() throws {
        // Percent-encoded here: a launch argument loses its quotes on the way.
        let app = launch(share: "declined", ["-FTWNearbyNetwork", "Fjord%27s", "-FTWNearbyPassword", "it%27s--%22ok%22%201"])
        try connect(app)
        let fields = form(app)
        fields.name.typeText(" Fjord's ")
        fields.password.tap()
        fields.password.typeText("it's--\"ok\" 1")
        // What iOS made of it, for the record.
        let shown = XCTAttachment(string: "name: [\(fields.name.value as? String ?? "")] password: [\(fields.password.value as? String ?? "")]")
        shown.name = "typed-as-shown"
        shown.lifetime = .keepAlways
        add(shown)
        shoot(app, "typed-quotes")
        fields.join.tap()
        wait(app, says: "Ansluten till Wi-Fi", for: 30)
        XCTAssertFalse(app.staticTexts["Nätverket godtog inte lösenordet. Kontrollera det och försök igen."].exists)
    }

    /// A password Wi-Fi cannot have is said so before anything is sent, and
    /// a network with no password is joined with none.
    @MainActor
    func testAShortPasswordIsSaidSoAndAnOpenNetworkJoinsWithNone() throws {
        let app = launch(share: "declined")
        try connect(app)
        let fields = form(app)
        // Only spaces is no name.
        fields.name.typeText("  ")
        XCTAssertFalse(fields.join.isEnabled, "a name of spaces can be joined")
        fields.name.typeText("Fjord")
        XCTAssertTrue(fields.join.isEnabled)
        fields.password.tap()
        fields.password.typeText("kort")
        fields.join.tap()
        XCTAssertTrue(app.staticTexts["Ett Wi-Fi-lösenord är 8 till 63 tecken."].waitForExistence(timeout: 5))
        XCTAssertTrue(fields.name.exists, "the form went away")
        XCTAssertEqual(fields.name.value as? String, "Fjord")
        shoot(app, "typed-short-password")
        // The cursor is in the password: typing mends it.
        fields.password.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 6))
        XCTAssertEqual(fields.password.value as? String, "Wi-Fi-lösenord")
        fields.join.tap()
        wait(app, says: "Ansluten till Wi-Fi", for: 20)
    }

    /// A network the box cannot see may be one that does not say its name:
    /// the screen offers to try it as one, and it joins.
    @MainActor
    func testANetworkTheBoxCannotSeeCanBeTriedAsAHiddenOne() throws {
        let app = launch(share: "declined", ["-FTWNearbyHidden", "YES"])
        try connect(app)
        let fields = form(app)
        fields.name.typeText("Fjord")
        fields.password.tap()
        fields.password.typeText("correct horse")
        fields.join.tap()
        XCTAssertTrue(app.staticTexts["Boxen ser inte det nätverket. Flytta den närmare routern eller välj ett annat nätverk."]
            .waitForExistence(timeout: 15))
        let hidden = app.buttons["pair.hidden"]
        XCTAssertTrue(hidden.waitForExistence(timeout: 5))
        XCTAssertEqual(hidden.label, "Prova som dolt nätverk")
        XCTAssertEqual(fields.name.value as? String, "Fjord")
        XCTAssertEqual(fields.password.value as? String, "correct horse")
        XCTAssertTrue(fields.join.isHittable, "Join is under the keyboard")
        shoot(app, "typed-not-found")
        hidden.tap()
        wait(app, says: "Ansluter till Wi-Fi…")
        wait(app, says: "Ansluten till Wi-Fi", for: 20)
    }

    /// A box that is online and cannot reach FTW Cloud is waited for, said
    /// so in no error's voice, and the wait can be stopped. Then the box
    /// can be given another network, as a box with none.
    @MainActor
    func testABoxThatCannotReachFTWCloudCanBeGivenAnotherNetwork() throws {
        let app = launch(nearby: "nocloud")
        try connect(app)
        wait(app, says: "Säkra din box")
        XCTAssertFalse(app.buttons["pair.stopSecuring"].exists, "Cancel at once, before the wait is long")
        wait(app, says: "Väntar på att boxen når FTW Cloud…", for: 30)
        let stop = app.buttons["pair.stopSecuring"]
        XCTAssertTrue(stop.waitForExistence(timeout: 5))
        XCTAssertEqual(stop.label, "Avbryt")
        XCTAssertFalse(app.buttons["pair.back"].exists)
        XCTAssertFalse(app.staticTexts["Boxen når inte FTW Cloud. Kontrollera att den är online och försök igen."].exists)
        shoot(app, "cloud-waiting")
        stop.tap()

        let other = app.buttons["pair.otherNetwork"]
        XCTAssertTrue(other.waitForExistence(timeout: 5))
        XCTAssertEqual(other.label, "Välj ett annat nätverk")
        XCTAssertTrue(app.buttons["pair.primary"].exists)
        XCTAssertTrue(app.buttons["pair.back"].exists)
        XCTAssertTrue(nearby(app).label.contains("Redo att ansluta."), nearby(app).label)
        shoot(app, "cloud-stopped")
        other.tap()

        // The network step, as for a box with none; the box joins the one
        // the iPhone shares and is asked for its link again.
        let share = app.buttons["pair.shareWifi"]
        XCTAssertTrue(share.waitForExistence(timeout: 5))
        XCTAssertTrue(nearby(app).label.contains("Anslut boxen till Wi-Fi"), nearby(app).label)
        share.tap()
        wait(app, says: "Ansluter till Wi-Fi…")
        wait(app, says: "Ansluten till Wi-Fi", for: 20)
        wait(app, says: "Säkra din box")
    }

    // MARK: -

    /// Discover starts the look; the box iOS's card hands over goes on by
    /// itself, to the network step: no Connect to tap.
    @MainActor
    private func connect(_ app: XCUIApplication) throws {
        let discover = app.buttons["pair.discover"]
        guard discover.waitForExistence(timeout: 10) else { throw XCTSkip("This simulator already holds a paired home.") }
        discover.tap()
        XCTAssertTrue(nearby(app).waitForExistence(timeout: 10))
        // The words come as the mark has drawn itself.
        wait(app, says: "FTW-box hittad")
        XCTAssertFalse(app.buttons["pair.primary"].exists, "Connect offered for a box that goes on by itself")
    }

    /// Waits until the words under the mark hold `words`.
    @MainActor
    private func wait(_ app: XCUIApplication, says words: String, for seconds: TimeInterval = 15,
                      file: StaticString = #filePath, line: UInt = #line) {
        let box = nearby(app)
        let end = Date().addingTimeInterval(seconds)
        while Date() < end {
            if box.exists, box.label.contains(words) { return }
            Thread.sleep(forTimeInterval: 0.05)
        }
        XCTFail("never said \(words): \(box.exists ? box.label : "no box")", file: file, line: line)
    }

    @MainActor
    private func nearby(_ app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)["pair.nearby"].firstMatch
    }

    @MainActor
    private func launch(share: String = "shared", nearby: String = "offline", _ more: [String] = []) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = ["-FTWNearby", nearby, "-FTWNearbyShare", share,
                               "-AppleLanguages", "(sv)", "-AppleLocale", "sv_SE", "-appearance", "dark"] + more
        app.launch()
        return app
    }

    /// The typed network's form, from the choices.
    @MainActor
    private func form(_ app: XCUIApplication) -> (name: XCUIElement, password: XCUIElement, join: XCUIElement) {
        let type = app.buttons["pair.typeWifi"]
        XCTAssertTrue(type.waitForExistence(timeout: 10))
        type.tap()
        let name = app.textFields["pair.wifiName"]
        XCTAssertTrue(name.waitForExistence(timeout: 5))
        return (name, app.textFields["pair.wifiPassword"], app.buttons["pair.joinWifi"])
    }

    @MainActor
    private func shoot(_ app: XCUIApplication, _ name: String) {
        let picture = app.screenshot()
        Shots.keep(picture, as: name)
        let shot = XCTAttachment(screenshot: picture)
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }
}
