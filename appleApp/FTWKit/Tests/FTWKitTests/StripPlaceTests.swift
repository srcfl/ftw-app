import Foundation
import Testing
@testable import FTWDemo
@testable import FTWKit
import FTWShared

/// The plan's strip on Now, at one height and in one place, from the page
/// and the home's shape alone.
@Suite struct StripPlaceTests {
    /// The strip at its least on both phones below, at the default text
    /// size, as the simulator measured it: 457 px at 3x.
    static let strip: CGFloat = 457.0 / 3
    /// Now's car row at the default text size.
    static let car: CGFloat = 48

    /// Now's own arithmetic: the plan block holds the column's foot at its
    /// least plus what `NowLayout` grows the price row by, and the flow is
    /// `NowLayout`'s. With no car the strip is the whole block.
    @Test func nowsPlanHoldsTheFoot() {
        let axis = FlowPlan.least([.solar, .battery, .home, .grid])
        for column in stride(from: CGFloat(150), through: 1_100, by: 13) {
            for plan in [CGFloat(150), 218, 304] {
                for least in [NowLayout.minFlow, axis] {
                    let p = StripPlace(column: column, plan: plan, least: least)
                    let l = NowLayout(room: column - plan, least: least)
                    #expect(p.now == l)
                    #expect(p.price == l.price)
                    #expect(abs(p.planTop + p.planHeight - column) < 0.001, "\(column) \(plan)")
                    #expect(abs(p.planHeight - (plan + l.grow)) < 0.001)
                    #expect(p.top == p.planTop && p.height == p.planHeight)
                }
            }
        }
    }

    /// The two phones the change was checked on, with the demo's home (four
    /// corners and a car) at the default text size: the columns run from the
    /// bar at 116 pt and 101 pt to 16 pt over the tab bar, and the
    /// simulator drew the strip where these say on both tabs.
    @Test func theTwoPhones() {
        let over = Self.car + StripPlace.carGap
        let pro = StripPlace(column: 659, plan: Self.strip + over, carRow: over)
        #expect(abs(pro.top + 116 - 536.907) < 0.001)
        #expect(abs(pro.height - 238.093) < 0.001)
        #expect(abs(pro.price - 105.76) < 0.001)
        let e = StripPlace(column: 644, plan: Self.strip + over, carRow: over)
        #expect(abs(e.top + 101 - 510.507) < 0.001)
        #expect(abs(e.height - 234.493) < 0.001)
        #expect(abs(e.price - 102.16) < 0.001)
    }

    /// A window wider than high stands Now's flow and plan side by side.
    @Test func aWideWindowStandsSideBySide() {
        #expect(!StripPlace.sideBySide(CGSize(width: 402, height: 675)))
        #expect(!StripPlace.sideBySide(CGSize(width: 600, height: 500)))
        #expect(StripPlace.sideBySide(CGSize(width: 1_180, height: 700)))
    }

    /// Now draws the bare shape before the box has ever answered, so it
    /// opens with a car's row, then the stream's nodes.
    @MainActor
    @Test func nowDrawsTheShapeThenTheStream() async throws {
        let site = SiteModel(siteId: "s1", build: "test", ua: "test", scheduler: ManualScheduler(nowMs: CarTextTests.t), files: nil)
        let chargers = LoadpointsModel(site: site, charging: nil, cache: CacheReader(sources: []))
        #expect(NowFlow.drawn(site: site, loadpoints: chargers) == NowFlow.skeleton)

        let rig = DemoRig()
        rig.app.startDemo()
        let home = try #require(rig.app.home)
        await rig.run(1_500)
        #expect(!home.site.session.fields.isEmpty)
        let drawn = NowFlow.drawn(site: home.site, loadpoints: home.loadpoints)
        #expect(drawn == NowFlow.readings(site: home.site, loadpoints: home.loadpoints))
        #expect(drawn.contains { $0.node == .car })
    }
}
