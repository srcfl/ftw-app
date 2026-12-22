import XCTest

/// Hem fits one screen (Fredrik, 8 Dec 2026): on the smallest and the
/// largest iPhone that runs iOS 26, at the standard text size and the
/// largest one that is not an accessibility size, the nodes, the status
/// line and the cards under them take a tap where they stand, with no
/// scroll. Nothing on it moves while readings arrive, and every node opens
/// its view. The status line opens the control sheet.
///
///     xcodebuild test -project FTW.xcodeproj -scheme FTW \
///       -destination 'platform=iOS Simulator,name=iPhone SE (3rd generation)' \
///       -only-testing:FTWUITests/NowFitsTests
final class NowFitsTests: XCTestCase {
    override func setUp() {
        continueAfterFailure = false
    }

    /// The standard text size, whatever the simulator was left at.
    static let standard = "UICTContentSizeCategoryL"
    /// The largest size that is not an accessibility size.
    static let largest = "UICTContentSizeCategoryXXXL"

    @MainActor
    private func launchDemo(text: String = NowFitsTests.standard, more: [String] = []) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-FTWDemo", "YES",
            "-AppleLanguages", "(en)", "-AppleLocale", "en_US",
            "-UIPreferredContentSizeCategoryName", text,
        ] + more
        app.launch()
        if more.isEmpty {
            XCTAssertTrue(app.buttons["now.node.home"].waitForExistence(timeout: 15), "Now never drew the home")
        }
        return app
    }

    /// The car's view opens with Plan, Charge now and Pause on screen, at
    /// the standard size and the largest; a tap moves no button, and the
    /// box's answer moves the choice, not the buttons.
    @MainActor
    func testChargeNowIsOnTheCarsFirstScreenAndHoldsItsPlace() throws {
        for text in [Self.standard, "UICTContentSizeCategoryAccessibilityXXXL"] {
            let app = launchDemo(text: text, more: ["-FTWTab", "car"])
            let charge = app.buttons["car.control.chargeNow"]
            XCTAssertTrue(charge.waitForExistence(timeout: 15), "no Charge now at \(text)")
            Thread.sleep(forTimeInterval: 2)
            let window = app.windows.firstMatch.frame
            for c in ["plan", "chargeNow", "pause"] {
                let b = app.buttons["car.control.\(c)"]
                XCTAssertTrue(b.isHittable, "\(c) cannot be tapped at \(text)")
                XCTAssertTrue(window.contains(b.frame), "\(c) is off screen at \(text)")
            }
            guard text == Self.standard else {
                shoot(app, "car-ax5")
                app.terminate()
                continue
            }
            shoot(app, "car-before")
            let frames = ["plan", "chargeNow", "pause"].map { app.buttons["car.control.\($0)"].frame }
            XCTAssertTrue(app.buttons["car.control.plan"].isSelected)
            // Charge now opens its sheet; Start there sends it.
            charge.tap()
            let start = app.buttons["charge.start"]
            XCTAssertTrue(start.waitForExistence(timeout: 5), "no Start in Charge now's sheet")
            XCTAssertTrue(start.isHittable, "Start is off screen")
            start.tap()
            Thread.sleep(forTimeInterval: 0.3)
            shoot(app, "car-sending")
            let chargedChosen = NSPredicate(format: "isSelected == true")
            expectation(for: chargedChosen, evaluatedWith: charge)
            waitForExpectations(timeout: 10)
            shoot(app, "car-after")
            XCTAssertEqual(["plan", "chargeNow", "pause"].map { app.buttons["car.control.\($0)"].frame }, frames, "a button moved")
            // Back as it was, for the next test.
            app.buttons["car.control.plan"].tap()
            Thread.sleep(forTimeInterval: 3)
            app.terminate()
        }
    }

    @MainActor
    func testHemOpensOnItsFlowAndItsCardsAreInReach() throws {
        let app = launchDemo()
        assertNowFits(app, at: "the standard text size")
        // The mode and the planning style are changed in Plan alone.
        XCTAssertFalse(app.buttons["now.mode"].exists)
        XCTAssertTrue(app.buttons["status.line"].isHittable)
        // About, Privacy and the build live on the Settings tab.
        XCTAssertFalse(app.buttons["About FTW"].exists)
        app.buttons["tab.home"].tap()
        XCTAssertTrue(app.buttons["settings.cars"].waitForExistence(timeout: 5))
        shoot(app, "home-tab")
        XCTAssertFalse(app.buttons["home.mode"].exists)
        // Settings runs past the screen: the homes sit under help (#262),
        // and About and the build at its foot, under the cars, assistants,
        // notifications, homes, the price and the look.
        let pair = app.buttons["Pair a home"]
        scroll(app) { pair.exists }
        XCTAssertTrue(pair.exists, "no Pair a home in Settings")
        let about = app.buttons["About FTW"]
        // "FTW 1.2 (1)": the app's version and build, whatever they are.
        let build = app.descendants(matching: .any).matching(NSPredicate(format: "label MATCHES %@", #"FTW [0-9.]+ \([0-9]+\)"#)).firstMatch
        scroll(app) { build.exists && about.exists && about.isHittable }
        XCTAssertTrue(about.isHittable, "About is out of reach at the foot of Settings")
        XCTAssertTrue(app.buttons["Privacy"].exists || app.links["Privacy"].exists)
        XCTAssertTrue(app.buttons["Exit demo"].exists)
        XCTAssertTrue(build.exists, "no build in Settings")
        shoot(app, "settings-foot")
        about.tap()
        // Named About FTW since the app's code closed (#172).
        XCTAssertTrue(app.navigationBars["About FTW"].waitForExistence(timeout: 5))
    }

    /// What the home saved opens from the home's own view and from
    /// History. It fits the screen at the standard size and the
    /// largest, its periods are in reach, and changing one moves nothing
    /// above the chart.
    @MainActor
    func testSavingsOpensFromTheHomeAndHistoryAndFits() throws {
        for text in [Self.standard, Self.largest] {
            let app = launchDemo(text: text)
            app.buttons["now.node.home"].tap()
            let row = app.buttons["node.savings.open"]
            XCTAssertTrue(row.waitForExistence(timeout: 5))
            XCTAssertTrue(row.isHittable)
            row.tap()
            XCTAssertTrue(app.navigationBars["Savings"].waitForExistence(timeout: 5))
            let hero = app.descendants(matching: .any)["savings.hero"]
            XCTAssertTrue(hero.waitForExistence(timeout: 5))
            let periods = app.segmentedControls["savings.period"]
            let footer = app.staticTexts["savings.footer"]
            XCTAssertTrue(footer.waitForExistence(timeout: 5))
            if text == Self.standard { assertPagesFit(app, at: text) }
            let top = hero.frame.minY
            for name in ["Day", "Week", "Month"] {
                let b = periods.buttons[name]
                XCTAssertTrue(b.isHittable, "\(name) is out of reach at \(text)")
                b.tap()
                XCTAssertEqual(hero.frame.minY, top, accuracy: 0.5, "the hero moved on \(name)")
                // The largest text may bring the scroll back: on an SE a
                // day with its rings runs past the screen, from its top.
                if text == Self.standard {
                    XCTAssertTrue(app.windows.firstMatch.frame.contains(footer.frame), "the footer left the screen on \(name)")
                }
            }
            shoot(app, "savings-\(text)")
            app.terminate()
        }
        let app = launchDemo()
        let history = app.buttons["tab.history"]
        XCTAssertTrue(history.waitForExistence(timeout: 10))
        history.tap()
        let savings = app.buttons["history.savings"]
        XCTAssertTrue(savings.waitForExistence(timeout: 5))
        savings.tap()
        XCTAssertTrue(app.navigationBars["Savings"].waitForExistence(timeout: 5))
    }

    /// The largest standard size keeps the flow on the first screen.
    @MainActor
    func testAtTheLargestStandardTextSizeHemOpensOnItsFlow() throws {
        let app = launchDemo(text: Self.largest)
        assertNowFits(app, at: "the largest standard text size")
        shoot(app, "now-xxxl")
    }

    /// Nothing on Now moves or changes size while it runs: every node and
    /// the plan keep their frames from the first live seconds on,
    /// whatever the readings say.
    @MainActor
    func testNowHoldsItsShapeWhileReadingsArrive() throws {
        let app = launchDemo()
        let ids = ["now.node.solar", "now.node.battery", "now.node.home", "now.node.grid", "now.node.car", "now.price", "now.plan", "status.line", "now.title"]
        func frame(_ id: String) -> CGRect { app.descendants(matching: .any)[id].firstMatch.frame }
        let before = ids.map(frame)
        Thread.sleep(forTimeInterval: 6)
        let after = ids.map(frame)
        for (id, (a, b)) in zip(ids, zip(before, after)) {
            XCTAssertEqual(a.minX, b.minX, accuracy: 0.5, "\(id) moved")
            XCTAssertEqual(a.minY, b.minY, accuracy: 0.5, "\(id) moved")
            XCTAssertEqual(a.height, b.height, accuracy: 0.5, "\(id) changed height")
        }
    }

    /// The bar holds still from the first frame: the title and the status
    /// line keep one leading edge whatever the line says.
    @MainActor
    func testTheBarHoldsStillFromTheFirstFrame() throws {
        let app = XCUIApplication()
        app.launchArguments = [
            "-FTWDemo", "YES",
            "-AppleLanguages", "(en)", "-AppleLocale", "en_US",
            "-UIPreferredContentSizeCategoryName", Self.standard,
        ]
        app.launch()
        let title = app.staticTexts["now.title"]
        let line = app.buttons["status.line"]
        XCTAssertTrue(title.waitForExistence(timeout: 15))
        let x = title.frame.minX
        let lineX = line.frame.minX
        var lines = Set<String>()
        let end = Date().addingTimeInterval(4)
        while Date() < end {
            XCTAssertEqual(title.frame.minX, x, accuracy: 0.5, "the title moved")
            XCTAssertEqual(line.frame.minX, lineX, accuracy: 0.5, "the status line moved")
            lines.insert(line.value as? String ?? "")
        }
        XCTAssertEqual(lineX, x, accuracy: 0.5, "the title and the line have two edges")
        XCTAssertTrue(lines.contains("DEMO · SIMULATED HOME"), "\(lines)")
    }

    /// The price card opens the price; the pass in brief under it opens
    /// the plan (HannesB's design, Fredrik 5 Dec 2026; in brief since
    /// 8 Dec 2026, so the page fits).
    @MainActor
    func testThePriceCardOpensThePriceAndThePassCardThePlan() throws {
        let app = launchDemo()
        let price = app.buttons["now.price"]
        XCTAssertTrue(price.waitForExistence(timeout: 10))
        XCTAssertTrue(price.isHittable)
        // The price over the chart; a run in the band chooses that run.
        price.coordinate(withNormalizedOffset: CGVector(dx: 0.3, dy: 0.12)).tap()
        let priceBar = app.navigationBars["Electricity price"]
        XCTAssertTrue(priceBar.waitForExistence(timeout: 5), "the price card did not open the price")
        shoot(app, "price-from-now")
        priceBar.buttons.element(boundBy: 0).tap()
        let plan = app.buttons["now.plan"]
        XCTAssertTrue(plan.waitForExistence(timeout: 5))
        Thread.sleep(forTimeInterval: 1)
        // Its left and its right.
        for spot in [CGVector(dx: 0.1, dy: 0.5), CGVector(dx: 0.9, dy: 0.5)] {
            plan.coordinate(withNormalizedOffset: spot).tap()
            let planBar = app.navigationBars["Plan"]
            XCTAssertTrue(planBar.waitForExistence(timeout: 5), "\(spot) did not open the plan")
            planBar.buttons.element(boundBy: 0).tap()
            XCTAssertTrue(plan.waitForExistence(timeout: 5))
            Thread.sleep(forTimeInterval: 1)
        }
    }

    /// The one-time research ask stands in the bar and takes no room from
    /// the page: it opens in a sheet, and "Not now" takes it from the bar,
    /// with the page as it was.
    @MainActor
    func testTheResearchAskOpensFromTheBar() throws {
        let app = launchDemo()
        let ask = app.buttons["research.ask"]
        XCTAssertTrue(ask.waitForExistence(timeout: 10), "no research ask in the bar")
        assertNowFits(app, at: "the standard text size, with the ask")
        let price = app.buttons["now.price"].frame
        ask.tap()
        let notNow = app.buttons["research.notNow"]
        XCTAssertTrue(notNow.waitForExistence(timeout: 5), "the ask did not open")
        XCTAssertTrue(app.buttons["research.share"].isHittable)
        shoot(app, "research-sheet")
        notNow.tap()
        XCTAssertTrue(ask.waitForNonExistence(timeout: 5), "the ask stayed in the bar")
        XCTAssertFalse(notNow.exists)
        assertNowFits(app, at: "the standard text size, without the ask")
        XCTAssertEqual(app.buttons["now.price"].frame.minY, price.minY, accuracy: 0.5, "the page moved when the ask went")
    }

    /// The status line says live, opens the box's own answer to "Are we in
    /// control?" with a section per device, and closes again.
    @MainActor
    func testTheStatusLineOpensTheControlSheet() throws {
        let app = launchDemo()
        let line = app.buttons["status.line"]
        XCTAssertTrue(line.waitForExistence(timeout: 10))
        let live = NSPredicate(format: "value == 'DEMO · SIMULATED HOME'")
        expectation(for: live, evaluatedWith: line)
        waitForExpectations(timeout: 10)
        line.tap()
        XCTAssertTrue(app.navigationBars["Are we in control?"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.descendants(matching: .any)["control.summary"].waitForExistence(timeout: 5))
        Thread.sleep(forTimeInterval: 1)
        shoot(app, "control-sheet")
        // Full height: the bar drawn up to the top. A swipe on the bar is
        // as short as the bar is high, and a drag on the list at half
        // height pulls the sheet and springs back without scrolling.
        let bar = app.navigationBars["Are we in control?"]
        bar.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
            .press(forDuration: 0.1, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.05)), withVelocity: .default, thenHoldForDuration: 0.2)
        Thread.sleep(forTimeInterval: 0.8)
        XCTAssertLessThan(bar.frame.minY, app.windows.firstMatch.frame.height * 0.25, "the sheet did not open to full height")
        // A device that follows FTW comes after what needs a look, the plan
        // now, what happened and the legend, so the list scrolls to the
        // battery's answer, then to its receipt.
        let battery = app.staticTexts["Following FTW"]
        let receipt = app.buttons["How FTW knows"].firstMatch
        scroll(app) { battery.waitForExistence(timeout: 1) && receipt.exists && receipt.isHittable }
        XCTAssertTrue(battery.exists, "the box's answer for the battery never came")
        XCTAssertTrue(receipt.isHittable, "the battery's receipt is out of reach")
        receipt.tap()
        let sent = app.staticTexts["SENT"]
        scroll(app) { sent.waitForExistence(timeout: 1) }
        XCTAssertTrue(sent.exists)
        shoot(app, "control-sheet-receipt")
        app.buttons["control.close"].tap()
        XCTAssertTrue(app.navigationBars["Are we in control?"].waitForNonExistence(timeout: 5))
    }

    /// A mode from Plan's mode row: its sheet closes once the box applied
    /// it, the row names it, the status line walks the box's receipt, and
    /// then returns.
    @MainActor
    func testPlansModeRowChangesTheModeAndTheLineFollowsTheBox() throws {
        let app = launchDemo()
        let button = planMode(app)
        let line = app.buttons["status.line"]
        button.tap()
        let own = app.buttons["mode.choice.self_consumption"]
        XCTAssertTrue(own.waitForExistence(timeout: 5))
        shoot(app, "mode-menu")
        reveal(own, in: app)
        own.tap()
        let confirmed = NSPredicate(format: "value CONTAINS 'CONFIRMED'")
        expectation(for: confirmed, evaluatedWith: line)
        waitForExpectations(timeout: 10)
        XCTAssertTrue(own.waitForNonExistence(timeout: 5), "the sheet stayed open after the box applied the mode")
        shoot(app, "mode-confirmed")
        XCTAssertTrue(button.label.contains("Own use"), button.label)
        let back = NSPredicate(format: "value == 'DEMO · SIMULATED HOME'")
        expectation(for: back, evaluatedWith: line)
        waitForExpectations(timeout: 10)
        // Back to the plan, for the next test.
        button.tap()
        let plan = app.buttons["mode.choice.plan"]
        XCTAssertTrue(plan.waitForExistence(timeout: 5))
        plan.tap()
        XCTAssertTrue(plan.waitForNonExistence(timeout: 10))
    }

    /// The planning style from Plan's mode sheet: a finger drags the scale
    /// two stops and lets go, one command goes, the box confirms it, the
    /// sheet stays and says what the new plan moved. A second drag goes back.
    @MainActor
    func testTheStyleScaleSendsOnceWhenTheFingerLetsGo() throws {
        let app = launchDemo()
        let button = planMode(app)
        let line = app.buttons["status.line"]
        button.tap()
        let scale = app.descendants(matching: .any).matching(identifier: "style.scale").firstMatch
        XCTAssertTrue(scale.waitForExistence(timeout: 5))
        XCTAssertTrue((scale.value as? String ?? "").hasPrefix("Balanced."), "\(String(describing: scale.value))")
        shoot(app, "style-open")
        // The track sits under the ends' line; its stops are spread across
        // the width inside the thumb's half.
        let f = scale.frame
        let y = f.minY + 14 + 8 + 16
        func stop(_ i: Int) -> XCUICoordinate {
            let x = f.minX + 16 + (f.width - 32) * CGFloat(i) / 4
            return app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: x, dy: y))
        }
        stop(2).press(forDuration: 0.2, thenDragTo: stop(4), withVelocity: 300, thenHoldForDuration: 0.3)
        let confirmed = NSPredicate(format: "value CONTAINS 'CONFIRMED'")
        expectation(for: confirmed, evaluatedWith: line)
        waitForExpectations(timeout: 10)
        XCTAssertTrue((scale.value as? String ?? "").hasPrefix("Very bold."), "\(String(describing: scale.value))")
        // The sheet stays for the other settings, and says what moved.
        XCTAssertTrue(scale.exists)
        XCTAssertTrue(app.staticTexts["style.moved"].waitForExistence(timeout: 5), "no line says what the new plan moved")
        shoot(app, "style-moved")
        // VoiceOver reads it as one element with the style's name and help.
        XCTAssertEqual(scale.label, "Planning style")
        // Back to where it was, for the next test.
        Thread.sleep(forTimeInterval: 1)
        stop(4).press(forDuration: 0.2, thenDragTo: stop(2), withVelocity: 300, thenHoldForDuration: 0.3)
        expectation(for: NSPredicate(format: "value BEGINSWITH 'Balanced.'"), evaluatedWith: scale)
        waitForExpectations(timeout: 10)
        app.buttons["mode.close"].tap()
        XCTAssertTrue(app.buttons["mode.close"].waitForNonExistence(timeout: 5), "the sheet stayed open")
        // The plan's page names the style in its mode tile; the scale is
        // the sheet's alone, so the page fits one screen.
        expectation(for: NSPredicate(format: "label CONTAINS 'Balanced'"), evaluatedWith: app.buttons["plan.mode"])
        waitForExpectations(timeout: 10)
    }

    /// At the largest accessibility size the drawing gives way to a row
    /// per node; the page may scroll, and every row still opens its node.
    @MainActor
    func testAtTheLargestAccessibilitySizeEveryNodeIsARow() throws {
        let app = launchDemo(text: "UICTContentSizeCategoryAccessibilityXXXL")
        for node in ["home", "solar", "battery", "grid", "car"] {
            XCTAssertTrue(app.buttons["now.node.\(node)"].exists, "no row for \(node)")
        }
        shoot(app, "now-ax5")
        let battery = app.buttons["now.node.battery"]
        // The row wholly above the tab menu, which floats over the list
        // and would take a tap on a row under it. Slow, and settled before
        // the tap, so the list does not carry another row under the finger.
        let menu = app.buttons["tab.home"]
        for _ in 0..<4 where battery.frame.maxY > menu.frame.minY {
            app.swipeUp(velocity: .slow)
            Thread.sleep(forTimeInterval: 1)
        }
        battery.tap()
        XCTAssertTrue(app.navigationBars["Battery"].waitForExistence(timeout: 5))
        Thread.sleep(forTimeInterval: 2)
        shoot(app, "battery-ax5")
    }

    /// At the largest accessibility size the mode sheet still shows its
    /// choices: the bar at its foot stops growing before they do.
    @MainActor
    func testAtTheLargestAccessibilitySizeTheModeSheetShowsItsChoices() throws {
        let app = launchDemo(text: "UICTContentSizeCategoryAccessibilityXXXL")
        openSettings(app)
        let plan = app.buttons["mode.choice.plan"]
        XCTAssertTrue(plan.waitForExistence(timeout: 5))
        Thread.sleep(forTimeInterval: 1.5)
        shoot(app, "mode-ax5")
        XCTAssertTrue(plan.isHittable, "the plan's row is hidden")
        let window = app.windows.firstMatch.frame
        let bar = app.descendants(matching: .any)["mode.receipt"].firstMatch
        XCTAssertTrue(bar.exists)
        XCTAssertLessThan(bar.frame.height, window.height * 0.25, "the receipt bar takes \(bar.frame.height) of \(window.height)")
    }

    @MainActor
    func testANodeOpensItsLiveHistoryAndPlan() throws {
        let app = launchDemo()
        app.buttons["now.node.battery"].tap()
        XCTAssertTrue(app.navigationBars["Battery"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.descendants(matching: .any)["node.timeline.chart"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.segmentedControls["node.period"].exists)
        // The mode is changed in Plan alone.
        XCTAssertFalse(app.buttons["node.mode.change"].exists)
        // Today and History at the top; the page scrolls to its footer
        // (HannesB's design, Fredrik 5 Dec 2026).
        XCTAssertTrue(app.descendants(matching: .any)["node.side"].firstMatch.isHittable)
        XCTAssertTrue(app.staticTexts["node.footer"].waitForExistence(timeout: 5))
    }

    /// Every node's view opens on Today at the standard size and the
    /// largest, with Today and History in reach at the top and its footer
    /// on the page, which scrolls (HannesB's design, Fredrik 5 Dec 2026);
    /// one status line speaks for the screen, and a zoom moves nothing.
    @MainActor
    func testEveryNodeViewOpensOnTodayAndHoldsStill() throws {
        for text in [Self.standard, Self.largest] {
            for node in ["solar", "battery", "home", "grid", "car"] {
                let app = launchDemo(text: text, more: ["-FTWNode", node, "-FTWTimelineHours", "24"])
                let picker = app.descendants(matching: .any)["node.timeline.chart"].firstMatch
                XCTAssertTrue(picker.waitForExistence(timeout: 15), "\(node) never opened at \(text)")
                let footer = app.staticTexts["node.footer"]
                XCTAssertTrue(footer.waitForExistence(timeout: 5))
                Thread.sleep(forTimeInterval: 1.5)
                XCTAssertTrue(app.descendants(matching: .any)["node.side"].firstMatch.isHittable, "\(node) has no Today and History at \(text)")
                XCTAssertFalse(app.staticTexts["node.status"].exists, "\(node) has a second status line")
                // A pan or zoom changes time, not the surrounding layout.
                let top = picker.frame.minY
                picker.pinch(withScale: 0.8, velocity: -1)
                XCTAssertEqual(picker.frame.minY, top, accuracy: 0.5)
                if node == "battery" { shoot(app, "battery-\(text)") }
                app.terminate()
            }
        }
    }

    /// The chart opens on the whole screen from the button in its corner,
    /// and closes as a sheet does.
    @MainActor
    func testTheNodeChartEnlargesAndCloses() throws {
        let app = launchDemo(more: ["-FTWNode", "battery", "-FTWTimelineHours", "24"])
        let enlarge = app.buttons["node.chart.enlarge"]
        XCTAssertTrue(enlarge.waitForExistence(timeout: 15))
        XCTAssertTrue(enlarge.isHittable)
        enlarge.tap()
        let close = app.buttons["node.chart.close"]
        XCTAssertTrue(close.waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts["node.footer"].exists)
        shoot(app, "chart-enlarged")
        close.tap()
        XCTAssertTrue(close.waitForNonExistence(timeout: 5))
        XCTAssertTrue(enlarge.isHittable)
    }

    /// The mode sheet opens tall enough for its choices, keeps the box's
    /// mode ticked while a new one waits in its own row, moves nothing under
    /// the finger, and closes once the box applied the mode.
    @MainActor
    func testTheModeSheetFitsWaitsInPlaceAndClosesOnceApplied() throws {
        // The box answers after 2.5 s, so the look while it waits comes well
        // before: XCTest's wait for the app to settle after a tap can take a
        // second, and the turning mark keeps it busy that long.
        let app = launchDemo(more: ["-FTWDemoResultDelayMs", "2500"])
        XCTAssertTrue(app.buttons["now.node.home"].waitForExistence(timeout: 15), "Now never drew the home")
        // The choices rest until the stream is up.
        openSettings(app)
        let button = app.buttons["plan.mode"]
        let plan = app.buttons["mode.choice.plan"]
        XCTAssertTrue(plan.waitForExistence(timeout: 5))
        Thread.sleep(forTimeInterval: 1.5)
        shoot(app, "mode-open")
        XCTAssertTrue(plan.isSelected, "the box's mode is not ticked")
        let idle = app.buttons["mode.choice.idle"]
        XCTAssertTrue(idle.exists)
        // Every choice the sheet opened with is on screen: the sheet fits
        // its content, or is full height and scrolls.
        let window = app.windows.firstMatch.frame
        reveal(idle, in: app)
        XCTAssertTrue(window.contains(idle.frame), "\(idle.frame) is outside \(window)")
        let top = idle.frame.minY
        idle.tap()
        // Look well before the box answers.
        Thread.sleep(forTimeInterval: 0.15)
        XCTAssertTrue(plan.isSelected, "the box's mode lost its tick before the box answered")
        XCTAssertEqual(idle.frame.minY, top, accuracy: 1, "the row moved under the finger")
        shoot(app, "mode-sending")
        // Applied: the sheet goes, and Plan's row names the box's new mode.
        XCTAssertTrue(plan.waitForNonExistence(timeout: 10), "the sheet stayed open after the box applied the mode")
        XCTAssertTrue(button.label.contains("Stop batteries"), button.label)
        shoot(app, "mode-applied")
    }

    /// The first screen: the search for a box and, once one is found, one
    /// prominent action in reach without scrolling, in Swedish on a Swedish
    /// phone. A pretend box stands in for Bluetooth.
    @MainActor
    func testPairingHasOneActionInReachInSwedish() throws {
        let app = XCUIApplication()
        app.launchArguments = [
            "-FTWNearby", "found",
            "-AppleLanguages", "(sv)", "-AppleLocale", "sv_SE",
            "-UIPreferredContentSizeCategoryName", Self.standard,
        ]
        app.launch()
        let discover = app.buttons["pair.discover"]
        guard discover.waitForExistence(timeout: 10) else {
            // A phone that holds a home opens it instead; nothing to see here.
            throw XCTSkip("this simulator holds a paired home")
        }
        shoot(app, "pair")
        XCTAssertEqual(discover.label, "Hitta FTW-box")
        XCTAssertTrue(discover.isHittable)
        XCTAssertTrue(app.windows.firstMatch.frame.contains(discover.frame))
        XCTAssertEqual(app.buttons.matching(identifier: "pair.discover").count, 1, "more than one prominent action")
        XCTAssertFalse(app.buttons["pair.primary"].exists, "more than one prominent action")
    }

    /// How the home is run, in full: the mode sheet, from Plan, the one
    /// place it opens.
    @MainActor
    private func openSettings(_ app: XCUIApplication) {
        planMode(app).tap()
    }

    /// Plan's mode row, once the box has spoken: the row rests until then.
    @MainActor
    private func planMode(_ app: XCUIApplication) -> XCUIElement {
        let tab = app.buttons["tab.plan"]
        XCTAssertTrue(tab.waitForExistence(timeout: 10))
        Thread.sleep(forTimeInterval: 3)
        tab.tap()
        let mode = app.buttons["plan.mode"]
        XCTAssertTrue(mode.waitForExistence(timeout: 5))
        return mode
    }

    @MainActor
    /// Scrolls the mode sheet a little at a time until the middle of a row,
    /// where a tap lands, clears the receipt bar at its foot: on a small
    /// phone the sheet is full height and scrolls. The bar and the home
    /// indicator take less than 100 pt. Short, slow drags keep the rows
    /// above in place.
    private func reveal(_ row: XCUIElement, in app: XCUIApplication) {
        let window = app.windows.firstMatch.frame
        for _ in 0..<4 where row.frame.midY > window.maxY - 100 {
            let list = app.collectionViews.firstMatch
            list.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.8))
                .press(forDuration: 0.1, thenDragTo: list.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.6)), withVelocity: .slow, thenHoldForDuration: 0.3)
            Thread.sleep(forTimeInterval: 0.6)
        }
    }

    /// Hem as it opens, with no swipe: the nodes, the status line, the
    /// price and the pass take a tap where they stand, above the tab menu,
    /// and the page runs no further than its frame. Where the price card
    /// does not fit under the flow, the price comes in brief; either way it
    /// is `now.price`.
    @MainActor
    private func assertNowFits(_ app: XCUIApplication, at size: String, file: StaticString = #filePath, line: UInt = #line) {
        for node in ["solar", "battery", "home", "grid", "car"] {
            XCTAssertTrue(app.buttons["now.node.\(node)"].isHittable, "\(node) cannot be tapped at \(size)", file: file, line: line)
        }
        XCTAssertTrue(app.buttons["status.line"].isHittable, "the status line cannot be tapped at \(size)", file: file, line: line)
        // The tab menu is the app's own (no tab bar to query): its
        // Settings tab marks its top.
        let menu = app.buttons["tab.home"].frame
        for id in ["now.price", "now.plan"] {
            let card = app.buttons[id]
            XCTAssertTrue(card.waitForExistence(timeout: 5), "\(id) is missing at \(size)", file: file, line: line)
            XCTAssertLessThanOrEqual(card.frame.maxY, menu.minY, "\(id) at \(card.frame) runs under the tab menu at \(size)", file: file, line: line)
            XCTAssertTrue(card.isHittable, "\(id) cannot be tapped at \(size)", file: file, line: line)
        }
        assertPagesFit(app, at: size, file: file, line: line)
    }

    /// No scroll view on screen holds more than its frame. PullPage puts a
    /// page that fits in a scroll view exactly its size, for the pull
    /// (#257), so a scroll view alone says nothing; its content's height
    /// does. An element past the bottom of a scroll view still reports its
    /// frame, so the lowest frame inside it says how far its content runs.
    /// The pull's spinner sits above the page and is left out.
    @MainActor
    private func assertPagesFit(_ app: XCUIApplication, at size: String, file: StaticString = #filePath, line: UInt = #line) {
        for page in app.scrollViews.allElementsBoundByIndex {
            guard let tree = try? page.snapshot() else {
                XCTFail("no snapshot of the page at \(size)", file: file, line: line)
                continue
            }
            var lowest: (frame: CGRect, name: String)?
            var stack = tree.children
            while let node = stack.popLast() {
                stack += node.children
                let frame = node.frame
                guard node.elementType != .activityIndicator, !frame.isEmpty, !frame.isInfinite, !frame.isNull else { continue }
                if frame.maxY > (lowest?.frame.maxY ?? -.infinity) {
                    lowest = (frame, node.identifier.isEmpty ? node.label : node.identifier)
                }
            }
            let bottom = tree.frame.maxY
            XCTAssertLessThanOrEqual(lowest?.frame.maxY ?? bottom, bottom + 0.5, "the page runs past its frame at \(size): \(lowest?.name ?? "") ends at \(lowest?.frame.maxY ?? 0), the frame at \(bottom)", file: file, line: line)
        }
    }

    /// Scrolls the list on screen a little at a time until `done`: a lazy
    /// list draws only the rows near the screen, so a row further down is
    /// not there to find until the list comes to it. Slow drags with a
    /// hold leave no momentum, so a row is not carried past the top.
    @MainActor
    private func scroll(_ app: XCUIApplication, until done: () -> Bool) {
        let list = app.collectionViews.firstMatch
        for _ in 0..<8 where !done() {
            list.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.8))
                .press(forDuration: 0.1, thenDragTo: list.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.45)), withVelocity: .slow, thenHoldForDuration: 0.3)
            Thread.sleep(forTimeInterval: 0.5)
        }
    }

    private func shoot(_ app: XCUIApplication, _ name: String) {
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }
}
