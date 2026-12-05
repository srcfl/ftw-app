import Foundation
import Testing
@testable import FTWDemo
@testable import FTWKit
import FTWShared

/// The status line under Now's title: whether this is now, and who controls
/// the home, in a few mono words that never count seconds.
@Suite struct StatusLineTests {
    static let utc = TimeZone(identifier: "UTC")!
    /// 10:00 UTC.
    static let t = CarTextTests.t

    func line(_ reach: StatusLine.Reach, _ control: StatusLine.Control = .ftw, receipt: StatusLine.Receipt? = nil, asOf: Double? = nil) -> StatusLine {
        StatusLine.make(.init(reach: reach, control: control, receipt: receipt, asOfMs: asOf, zone: Self.utc))
    }

    @Test func liveIsALitDotAndWhoControlsTheHome() {
        AppWords.$language.withValue(.en) {
            let live = line(.live)
            #expect(live.dot == .lit)
            #expect(live.text == "LIVE · FTW IN CONTROL")
            #expect(live.opens == .control)
            #expect(line(.live, .you).text == "LIVE · YOU'RE IN CONTROL")
            #expect(line(.demo).text == "DEMO · SIMULATED HOME")
            #expect(line(.demo).dot == .lit)
        }
    }

    /// Anything not live is a hollow ring and the clock time of the oldest
    /// reading on screen. It holds still while the clock moves.
    @Test func notLiveIsAHollowRingAndAClockTime() {
        AppWords.$language.withValue(.en) {
            let cached = line(.connecting, asOf: Self.t + 5 * 60_000 + 40_000)
            #expect(cached.dot == .hollow)
            #expect(cached.text == "NOT LIVE · AS OF 10:05 · FTW IN CONTROL")
            #expect(line(.settled, asOf: Self.t).text == "NOT LIVE · AS OF 10:00 · FTW IN CONTROL")
            // Nothing on screen yet: connecting says only that.
            #expect(line(.connecting, asOf: nil).text == "CONNECTING…")
            #expect(line(.settled, asOf: nil).text == "CONNECTING…")
        }
    }

    @Test func outOfReachSaysSoAndOpensHelp() {
        AppWords.$language.withValue(.en) {
            // Where the second half says what is wrong, NOT LIVE would only
            // make the line longer.
            #expect(!line(.cantReach, asOf: Self.t).text.contains("NOT LIVE"))
            #expect(!line(.offline, asOf: Self.t).text.contains("NOT LIVE"))
            #expect(!line(.live).text.contains("NOT LIVE"))
            // A bar too narrow for the whole line drops NOT LIVE, which the
            // hollow dot and the clock time still say.
            #expect(line(.settled, asOf: Self.t).shorter?.text == "AS OF 10:00 · FTW IN CONTROL")
            #expect(line(.live).shorter == nil)
            #expect(line(.cantReach, asOf: Self.t).shorter == nil)
            let lost = line(.cantReach, asOf: Self.t)
            #expect(lost.text == "AS OF 10:00 · CAN'T REACH THE BOX ›")
            #expect(lost.opens == .help)
            #expect(line(.cantReach).text == "CAN'T REACH THE BOX ›")
            #expect(line(.offline, asOf: Self.t).text == "AS OF 10:00 · PHONE OFFLINE")
            #expect(line(.busy, asOf: Self.t).text == "AS OF 10:00 · FTW BUSY")
            #expect(line(.starting(45)).text == "BOX STARTING · 45\u{00A0}%")
            #expect(line(.ended, receipt: .sent).text == "ACCESS ENDED")
        }
    }

    /// Out of reach with nothing more known, the sheet names three plain
    /// checks. A sentence of help from the app, or any other state, takes
    /// their place.
    @Test func outOfReachWithNoHelpSaysWhatToTry() {
        AppWords.$language.withValue(.en) {
            #expect(StatusLine.whatToTry(.cantReach, help: nil) == [
                "Check that the box has power.",
                "Check the home's internet.",
                "The box may be updating. Try again in a few minutes.",
            ])
            #expect(StatusLine.whatToTry(.cantReach, help: "Unlocking was cancelled. Try again to open your home.").isEmpty)
            for reach: StatusLine.Reach in [.live, .settled, .connecting, .offline, .busy, .starting(nil), .ended, .demo, .demoQuiet] {
                #expect(StatusLine.whatToTry(reach, help: nil).isEmpty)
            }
        }
        AppWords.$language.withValue(.sv) {
            #expect(StatusLine.whatToTry(.cantReach, help: nil).first == "Kontrollera att boxen har ström.")
        }
    }

    /// Dispatch blocked and devices gone quiet are said in alarm red; the
    /// rest of the line stays ink.
    @Test func aBlockOrAQuietDeviceIsAnAlarm() {
        AppWords.$language.withValue(.en) {
            let paused = line(.live, .paused)
            #expect(paused.text == "LIVE · ▲ PAUSED · METER STALE")
            #expect(paused.parts.map(\.tone) == [.ink, .alarm, .alarm])
            #expect(paused.dot == .lit)
            #expect(line(.live, .quiet(1)).text == "LIVE · ▲ 1 DEVICE QUIET")
            #expect(line(.settled, .quiet(2), asOf: Self.t).text == "AS OF 10:00 · ▲ 2 DEVICES QUIET")
            // ▲ says what is wrong; NOT LIVE before it only makes the line longer.
            #expect(line(.settled, .paused, asOf: Self.t).text.hasPrefix("AS OF 10:00 · ▲"))
        }
    }

    /// xorath, 5 Nov 2026: the battery charged while FTW asked it to
    /// discharge, the box's page said so, and the app said FTW was in
    /// control. Core's warnings and alarms take the line in any mode.
    @Test func aDeviceThatDoesNotFollowTakesTheLine() {
        let battery = ControlRow(driver: "pixii", kind: "battery", status: "not_following", reason: "power_wrong_direction", severity: "warning")
        let charger = ControlRow(driver: "easee", kind: "ev", status: "no_contact", reason: "readings_lost", severity: "alarm")
        AppWords.$language.withValue(.en) {
            let one = line(.live, .attention([battery]))
            #expect(one.text == "LIVE · ▲ BATTERY · NOT FOLLOWING")
            #expect(one.parts.map(\.tone) == [.ink, .alarm, .alarm])
            #expect(one.opens == .control)
            #expect(line(.live, .attention([charger])).text == "LIVE · ▲ CHARGER · LOST CONTROL")
            #expect(line(.live, .attention([battery, charger])).text == "LIVE · ▲ 2 DEVICES NEED A LOOK")
            #expect(line(.settled, .attention([battery]), asOf: Self.t).text == "AS OF 10:00 · ▲ BATTERY · NOT FOLLOWING")
            // What is wrong outranks saying the home is simulated.
            #expect(line(.demo, .attention([battery])).text == "DEMO · ▲ BATTERY · NOT FOLLOWING")
            #expect(line(.demo).text == "DEMO · SIMULATED HOME")
        }
        AppWords.$language.withValue(.sv) {
            #expect(line(.live, .attention([battery])).text == "LIVE · ▲ BATTERI · FÖLJER INTE")
            #expect(line(.live, .attention([battery, charger])).text == "LIVE · ▲ 2 ENHETER BEHÖVER SES ÖVER")
        }
    }

    /// A mode change takes the second half of the line until the box has
    /// answered; confirmed is lime, refused is alarm red.
    @Test func aModeChangeShowsTheBoxsReceipt() {
        AppWords.$language.withValue(.en) {
            #expect(line(.live, receipt: .waiting).text == "LIVE · SENDING…")
            #expect(line(.live, receipt: .sent).text == "LIVE · SENT ▸")
            #expect(line(.live, receipt: .accepted).text == "LIVE · SENT ▸ ACCEPTED ▸")
            let done = line(.live, receipt: .confirmed)
            #expect(done.text == "LIVE · SENT ▸ CONFIRMED")
            #expect(done.parts.last?.tone == .live)
            #expect(line(.live, receipt: .refused).parts.last == .init(text: "▲ REFUSED", tone: .alarm))
            #expect(line(.demo, receipt: .unconfirmed).text == "DEMO · ▲ NOT CONFIRMED")
        }
    }

    /// The parts that stay through a receipt are the same parts, so a
    /// screen keeps them in place and fades in only the new step. The
    /// receipt's words are the receipt log's, the car's too.
    @Test func aReceiptKeepsItsPartsAndTheReceiptLogsWords() {
        AppWords.$language.withValue(.en) {
            let steps: [StatusLine.Receipt] = [.sent, .accepted, .confirmed]
            let lines = steps.map { line(.demo, receipt: $0) }
            #expect(lines.map(\.text) == ["DEMO · SENT ▸", "DEMO · SENT ▸ ACCEPTED ▸", "DEMO · SENT ▸ CONFIRMED"])
            // DEMO and SENT ▸ hold from step to step, word and colour.
            for l in lines { #expect(Array(l.parts.prefix(2)) == Array(lines[0].parts.prefix(2))) }
            #expect(lines.allSatisfy { $0.dot == .lit })
            let sent = lines[0].parts[1]
            #expect(sent.text == "\(ReceiptLog.word(.sent)) ▸")
            #expect(lines[1].parts[2].text == "\(ReceiptLog.word(.accepted)) ▸")
            #expect(lines[2].parts[2] == .init(text: ReceiptLog.word(.confirmed), tone: .live, joiner: " "))
            #expect(line(.live, receipt: .refused).parts.last?.text == "▲ \(ReceiptLog.refusedWord)")
            // The line without the receipt keeps DEMO too.
            #expect(line(.demo).parts.first == lines[0].parts.first)
        }
    }

    /// The demo's stream gone quiet: a hollow ring and the clock time, as
    /// a real home says it, never a lit dot.
    @Test func aQuietDemoSaysAsOfWithAHollowRing() {
        AppWords.$language.withValue(.en) {
            let quiet = line(.demoQuiet, asOf: Self.t + 5 * 60_000)
            #expect(quiet.dot == .hollow)
            #expect(quiet.text == "DEMO · NOT LIVE · AS OF 10:05")
            #expect(line(.demoQuiet, receipt: .sent, asOf: Self.t).text == "DEMO · NOT LIVE · AS OF 10:00 · SENT ▸")
        }
    }

    @Test func inSwedish() {
        AppWords.$language.withValue(.sv) {
            #expect(line(.live).text == "LIVE · FTW STYR")
            #expect(line(.settled, asOf: Self.t).text == "INTE LIVE · PER 10:00 · FTW STYR")
            #expect(line(.live, .paused).text == "LIVE · ▲ PAUSAD · MÄTAREN TYST")
            // The receipt in the receipt log's words, which follow the
            // phone's language: SKICKAT ▸ BEKRÄFTAT on a Swedish phone.
            #expect(line(.live, receipt: .confirmed).text == "LIVE · \(ReceiptLog.word(.sent)) ▸ \(ReceiptLog.word(.confirmed))")
            #expect(line(.demoQuiet, asOf: Self.t).text == "DEMO · INTE LIVE · PER 10:00")
            #expect(line(.cantReach).text == "NÅR INTE BOXEN ›")
            #expect(line(.demo).text == "DEMO · SIMULERAT HEM")
        }
    }

    /// Fredrik's rule: no ticking seconds. No state, in either language,
    /// writes an age in seconds or minutes, and a clock time moves only by
    /// the minute.
    @Test func theLineNeverCountsSeconds() {
        let reaches: [StatusLine.Reach] = [.live, .settled, .connecting, .cantReach, .offline, .busy, .starting(12), .starting(nil), .ended, .demo, .demoQuiet]
        let controls: [StatusLine.Control] = [.ftw, .you, .paused, .quiet(1), .quiet(3), .unknown]
        let receipts: [StatusLine.Receipt?] = [nil, .waiting, .sent, .accepted, .confirmed, .unconfirmed, .refused]
        for language in [AppWords.Language.en, .sv] {
            AppWords.$language.withValue(language) {
                var seen = Set<String>()
                for r in reaches {
                    for c in controls {
                        for p in receipts {
                            for second in stride(from: 0.0, to: 60_000, by: 7_000) {
                                let text = line(r, c, receipt: p, asOf: Self.t + second).text
                                seen.insert(text)
                                #expect(text.range(of: #"\d+\s?(s|sek|min)\b"#, options: .regularExpression) == nil, "\(text)")
                                #expect(!text.lowercased().contains("ago"), "\(text)")
                                #expect(!text.contains("sedan"), "\(text)")
                            }
                        }
                    }
                }
                // Within one minute, the seconds never change the words.
                #expect(line(.settled, asOf: Self.t).text == line(.settled, asOf: Self.t + 59_000).text)
                #expect(seen.count >= 40)
            }
        }
    }
}

/// The line against a home: the simulated box over the loopback, a mode
/// change from tap to answer, and the line coming back afterwards.
@MainActor
@Suite struct StatusLineSiteTests {
    @Test func aLiveHomeSaysLiveAndFTWInControl() async throws {
        let rig = DemoRig()
        let site = SiteModel(siteId: "home", build: "test", ua: "test", scheduler: rig.scheduler, files: nil, shared: nil)
        site.start()
        let mode = ModeModel(site: site)
        AppWords.$language.withValue(.en) {
            let before = StatusLine.make(StatusLine.facts(site: site, mode: mode, demo: false, online: true, noCarrier: false, receipt: nil))
            #expect(before.text == "CONNECTING…")
            #expect(before.dot == .hollow)
        }
        site.connect(SimulatedBox.loopback(rig.scheduler))
        await rig.run(3_000)
        AppWords.$language.withValue(.en) {
            let live = StatusLine.make(StatusLine.facts(site: site, mode: mode, demo: false, online: true, noCarrier: false, receipt: nil))
            #expect(live.text == "LIVE · FTW IN CONTROL")
            #expect(live.dot == .lit)
            // Readings arriving now outrank an old sentence of help.
            let stillLive = StatusLine.make(StatusLine.facts(site: site, mode: mode, demo: false, online: true, noCarrier: true, receipt: nil))
            #expect(stillLive.text == "LIVE · FTW IN CONTROL")
        }
    }

    @Test func aModeChangeHoldsTheLineUntilTheBoxAnswersThenLetsGo() async throws {
        let rig = DemoRig()
        rig.app.startDemo()
        let home = try #require(rig.app.home)
        let mode = home.nodes.mode
        await rig.run(3_000)
        func now() -> StatusLine {
            AppWords.$language.withValue(.en) {
                StatusLine.make(StatusLine.facts(site: home.site, mode: mode, demo: true, online: true, noCarrier: false, receipt: StatusLine.receipt(mode, nowMs: home.site.scheduler.nowMs)))
            }
        }
        #expect(now().text == "DEMO · SIMULATED HOME")
        // The clock moves only when the test moves it, so the command runs
        // beside it; the box answers 0.9 s after the tap.
        let task = Task { await mode.set("idle") }
        await rig.run(100)
        #expect(["DEMO · SENT ▸", "DEMO · SENT ▸ ACCEPTED ▸"].contains(now().text))
        await rig.run(1_500)
        await task.value
        #expect(now().text == "DEMO · SENT ▸ CONFIRMED")
        await rig.run(StatusLine.receiptShownMs)
        #expect(now().text == "DEMO · SIMULATED HOME")
    }

    /// The demo's stream goes quiet: the dot goes out and the line says
    /// when, as a real home's does; it lights again when the stream is back.
    @Test func aQuietDemoGoesHollow() async throws {
        let rig = DemoRig()
        rig.app.startDemo()
        let home = try #require(rig.app.home)
        let box = try #require(rig.box)
        await rig.run(3_000)
        func now() -> StatusLine {
            AppWords.$language.withValue(.en) {
                StatusLine.make(StatusLine.facts(site: home.site, mode: home.nodes.mode, demo: true, online: true, noCarrier: false, receipt: nil))
            }
        }
        #expect(now().text == "DEMO · SIMULATED HOME")
        #expect(now().dot == .lit)
        box.mute = true
        await rig.run(5_000)
        #expect(now().dot == .hollow)
        #expect(["DEMO · NOT LIVE · AS OF 11:59", "DEMO · NOT LIVE · AS OF 12:00"].contains(now().text))
        box.mute = false
        await rig.run(3_000)
        #expect(now().text == "DEMO · SIMULATED HOME")
    }

    /// The stream goes quiet: the dot goes out, and the line says the clock
    /// time of the last reading and holds it while the clock runs.
    @Test func aQuietStreamSaysAsOfAndHoldsStill() async throws {
        let rig = DemoRig()
        rig.app.startDemo()
        let home = try #require(rig.app.home)
        let box = try #require(rig.box)
        await rig.run(3_000)
        func now() -> StatusLine {
            AppWords.$language.withValue(.en) {
                StatusLine.make(StatusLine.facts(site: home.site, mode: home.nodes.mode, demo: false, online: true, noCarrier: false, receipt: nil))
            }
        }
        #expect(now().text == "LIVE · FTW IN CONTROL")
        box.mute = true
        await rig.run(5_000)
        let quiet = now()
        #expect(quiet.dot == .hollow)
        // The oldest reading on screen: the box read its devices a moment
        // before the last frame, which left at 12:00:03.
        #expect(["NOT LIVE · AS OF 11:59 · FTW IN CONTROL", "NOT LIVE · AS OF 12:00 · FTW IN CONTROL"].contains(quiet.text))
        await rig.run(20_000)
        #expect(now() == quiet)
        box.mute = false
        await rig.run(3_000)
        #expect(now().text == "LIVE · FTW IN CONTROL")
    }

    /// A manual mode is the household's own choice: the line says so.
    /// The box's answer is read while a bar is on screen, and only again
    /// when it may have changed: a steady home asks a few times a minute
    /// at most, never on a timer.
    @Test func aBatteryThatDoesNotFollowIsAskedForAndShown() async throws {
        let rig = DemoRig()
        rig.app.startDemo()
        let home = try #require(rig.app.home)
        let box = try #require(rig.box)
        box.batteryNotFollowing = true
        await rig.run(1_500)
        home.control.activate()
        await rig.run(1_500)
        #expect(home.control.attention.map(\.reason).contains { $0 == "power_wrong_direction" || $0 == "no_power_response" })
        if case .attention(let rows) = StatusLine.control(site: home.site, mode: home.nodes.mode, attention: home.control.attention) {
            #expect(rows.count == 1)
        } else {
            Issue.record("the line does not say the battery needs a look")
        }
        let reads = box.receivedRequests.filter { $0 == "GET /api/status" }.count
        #expect(reads >= 1)
        await rig.run(30_000, step: 250)
        let later = box.receivedRequests.filter { $0 == "GET /api/status" }.count
        #expect(later - reads <= 3, "the answer was read \(later - reads) times in 30 s")
        // Looking again a minute on asks again, and a battery that follows
        // gives the line back.
        home.control.deactivate()
        // Nobody looks: the answer no longer speaks for now.
        #expect(home.control.attention.isEmpty)
        box.batteryNotFollowing = false
        await rig.run(61_000, step: 500)
        home.control.activate()
        await rig.run(1_500)
        #expect(home.control.attention.isEmpty)
        #expect(StatusLine.control(site: home.site, mode: home.nodes.mode, attention: home.control.attention) == .ftw)
        home.control.deactivate()
    }

    @Test func movedPowerAndAWaitingDeviceAskAgain() {
        let bat = Contract.FID.batteryW, ev = Contract.FID.evW
        #expect(!ControlCheck.moved([bat: 2_300], [bat: 2_000]))
        #expect(ControlCheck.moved([bat: 2_300], [bat: -800]))
        #expect(ControlCheck.moved([bat: 0], [bat: 600]))
        #expect(!ControlCheck.moved([bat: 0, ev: 0], [bat: 300, ev: 400]))
        #expect(ControlCheck.moved([ev: 11_000], [ev: 6_000]))
        let waiting = ControlRow(driver: "pixii", kind: "battery", status: "waiting", reason: "waiting_response")
        let car = ControlRow(driver: "easee", kind: "ev", status: "waiting", reason: "waiting_response")
        let idle = ControlRow(driver: "pixii", kind: "battery", status: "following", reason: "idle")
        #expect(ControlCheck.followUpMs([idle]) == nil)
        #expect(ControlCheck.followUpMs([idle, waiting]) == ControlCheck.respondsMs)
        #expect(ControlCheck.followUpMs([waiting, car]) == ControlCheck.carRespondsMs)
    }

    @Test func aManualModeSaysYoureInControl() async throws {
        let rig = DemoRig()
        rig.app.startDemo()
        let home = try #require(rig.app.home)
        await rig.run(3_000)
        #expect(StatusLine.control(site: home.site, mode: home.nodes.mode) == .ftw)
        let task = Task { await home.nodes.mode.set("idle") }
        await rig.run(2_000)
        await task.value
        #expect(StatusLine.control(site: home.site, mode: home.nodes.mode) == .you)
    }
}

/// The home's name as Now's title.
@Suite struct HomeNameTests {
    @Test func aHomeWithoutANameIsHomeInThePhonesLanguage() {
        AppWords.$language.withValue(.en) {
            #expect(HomeName.title(nil) == "Home")
            #expect(HomeName.title("Home") == "Home")
            #expect(HomeName.title("Stugan") == "Stugan")
            #expect(HomeName.demo == "Demo home")
        }
        AppWords.$language.withValue(.sv) {
            #expect(HomeName.title("Home") == "Hem")
            #expect(HomeName.demo == "Demohem")
        }
    }
}

/// Now's fixed page: the flow's size and place come from the screen and the
/// home's shape alone.
@Suite struct NowLayoutTests {
    /// 78 % of the room, from 232 pt to 420 pt, centred: the ground above
    /// the flow and the ground below it match.
    @Test func theFlowTakesItsShareOfTheRoomCentred() {
        // A small room: its share, centred.
        let small = NowLayout(room: 300)
        #expect(abs(small.flow - 300 * NowLayout.share) < 0.001)
        // A middle room: 78 % of the room, then the ground past the air.
        let se = NowLayout(room: 444)
        #expect(se.flow > 444 * NowLayout.share)
        #expect(abs(se.flow - (444 - se.grow - 2 * NowLayout.air)) < 0.001)
        let pro = NowLayout(room: 520)
        #expect(abs(pro.flow - (520 - pro.grow - 2 * NowLayout.air)) < 0.001)
        // A Pro Max reaches the cap: never more than 420 pt.
        let pm = NowLayout(room: 731)
        #expect(pm.flow == 420)
        #expect(NowLayout(room: 2_000).flow == 420)
        for l in [se, pm, NowLayout(room: 2_000), NowLayout(room: 300)] {
            let room = l.flow + l.grow + 2 * l.above
            let below = room - l.above - l.flow - l.grow
            #expect(abs(l.above - below) < 0.001, "\(l)")
        }
    }

    /// What the flow's 78 % leaves, the price chart takes half of, growing
    /// by up to 56 pt, and never the gap the flow keeps from the plan.
    @Test func thePriceRowGrowsWithTheGround() {
        let pm = NowLayout(room: 731)
        #expect(pm.price == NowLayout.maxPrice)
        #expect(pm.grow == 56)
        let se = NowLayout(room: 444)
        #expect(abs(se.price - (444 - 444 * NowLayout.share) * NowLayout.priceShare) < 0.001)
        #expect(NowLayout(room: 2_000).price == NowLayout.maxPrice)
        #expect(abs(NowLayout(room: 300).price - (300 - 300 * NowLayout.share) * NowLayout.priceShare) < 0.001)
        #expect(NowLayout(room: 240).price == 20)
        #expect(NowLayout(room: 240).grow == 0)
    }

    /// At every height the flow, the grown strip and the ground around
    /// them fill the room exactly, the ground below is at least the gap,
    /// and the strip never asks for a price row its drawing cannot reach.
    @Test func everyRoomFitsAndTheStripCanReachWhatItIsGiven() {
        for room in stride(from: CGFloat(232), through: 1_200, by: 7) {
            let l = NowLayout(room: room)
            let below = room - l.above - l.flow - l.grow
            #expect(below >= NowLayout.gap - 0.001, "\(room)")
            #expect(l.above >= 0 && l.flow > 0, "\(room)")
            #expect(l.price >= NowLayout.minPrice && l.price <= NowLayout.maxPrice, "\(room)")
        }
    }

    /// Past 32 pt above the flow and below it, the ground goes to the flow
    /// up to its cap, so the ring is as large as the page allows; the price
    /// row keeps what it had (Fredrik, 21 Nov 2026).
    @Test func theFlowTakesTheGroundPastTheAir() {
        for room in stride(from: CGFloat(232), through: 1_200, by: 7) {
            let l = NowLayout(room: room)
            let below = room - l.above - l.flow - l.grow
            #expect(l.above <= NowLayout.air + 0.001 || l.flow == NowLayout.maxFlow, "\(room)")
            #expect(below <= NowLayout.air + 0.001 || l.flow == NowLayout.maxFlow, "\(room)")
            #expect(l.flow >= min(NowLayout.maxFlow, max(NowLayout.minFlow, room * NowLayout.share)) - 0.001 || l.flow == room - NowLayout.gap, "\(room)")
        }
        // A middle room: the ground is 32 pt each side.
        let pro = NowLayout(room: 444)
        #expect(abs(pro.above - NowLayout.air) < 0.001)
        // A small phone has no ground to spare and keeps its share.
        #expect(abs(NowLayout(room: 300).flow - 300 * NowLayout.share) < 0.001)
        // A Pro Max is at the cap already.
        #expect(NowLayout(room: 731).flow == NowLayout.maxFlow)
    }

    /// A small room: the flow gives way before the gap does, and nothing is
    /// ever below zero.
    @Test func aSmallRoomKeepsTheGap() {
        #expect(NowLayout(room: 200).flow == 200 - NowLayout.gap)
        #expect(NowLayout(room: 200).above == 0)
        #expect(NowLayout(room: 240).above == 0)
        #expect(NowLayout(room: -5).flow == 0)
        #expect(NowLayout(room: -5).above == 0)
        #expect(NowLayout(room: -5).price == 20)
    }

    /// A node on the axis asks for more, past the cap, within the room.
    @Test func aNodeOnTheAxisAsksForMore() {
        let y = FlowPlan.least([.solar, .battery, .home, .grid])
        #expect(y > NowLayout.minFlow)
        // Where 78 % of the room is less than the axis needs.
        #expect(NowLayout(room: 380, least: y).flow == y)
        #expect(NowLayout(room: 2_000, least: y).flow == max(y, 420))
        #expect(NowLayout(room: 250, least: y).flow == 250 - NowLayout.gap)
        #expect(FlowPlan.least([.solar, .battery, .home, .grid, .car]) == NowLayout.minFlow)
    }
}
