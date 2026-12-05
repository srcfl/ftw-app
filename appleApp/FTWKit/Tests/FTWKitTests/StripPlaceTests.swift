import Foundation
import Testing
@testable import FTWDemo
@testable import FTWKit
import FTWShared

/// Now's plan block, at one height and in one place, from the page and
/// the home's shape alone.
@Suite struct StripPlaceTests {
    /// The price card and the pass card at their least on the phone below,
    /// at the default text size, as the simulator measured them (294.3 pt).
    static let block: CGFloat = 294

    /// Now's own arithmetic: the plan block holds the column's foot at its
    /// least plus what `NowLayout` grows the price chart by, and the flow is
    /// `NowLayout`'s.
    @Test func nowsPlanHoldsTheFoot() {
        let axis = FlowPlan.least([.solar, .battery, .home, .grid])
        for column in stride(from: CGFloat(150), through: 1_100, by: 13) {
            for plan in [CGFloat(150), 218, 304] {
                for least in [NowLayout.minFlow, axis] {
                    let p = StripPlace(column: column, plan: plan, least: least)
                    let l = NowLayout(room: column - plan, least: least)
                    #expect(p.now == l)
                    #expect(p.grow == l.grow)
                    #expect(abs(p.planTop + p.planHeight - column) < 0.001, "\(column) \(plan)")
                    #expect(abs(p.planHeight - (plan + l.grow)) < 0.001)
                }
            }
        }
    }

    /// The drawing's phone, an iPhone 17 Pro with the demo's home at the
    /// default text size: its column runs 659 pt, from the bar to 16 pt
    /// over the tab bar, as the simulator measured it, and the ring stands about as tall as HannesB drew
    /// it, 290 pt, over a chart about 70 pt tall.
    @Test func theDrawingsPhone() {
        let pro = StripPlace(column: 659, plan: Self.block)
        #expect(abs(pro.now.flow - 290) < 15, "\(pro.now.flow)")
        #expect(pro.grow > 10 && pro.grow < 40, "\(pro.grow)")
    }

    /// A window wider than high stands Now's flow and plan side by side.
    @Test func aWideWindowStandsSideBySide() {
        #expect(!StripPlace.sideBySide(CGSize(width: 402, height: 675)))
        #expect(!StripPlace.sideBySide(CGSize(width: 600, height: 500)))
        #expect(StripPlace.sideBySide(CGSize(width: 1_180, height: 700)))
    }

    /// Now draws the bare shape before the box has ever answered, so it
    /// opens with the car's corner, then the stream's nodes.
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
