import Foundation
import Testing
@testable import FTWDemo
@testable import FTWKit
import FTWShared

/// The plan's strip at one height and in one place on Now and on Plan
/// (Hannes, 21 Nov 2026), from the page and the home's shape alone.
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

    /// Plan measures the parts, Now the whole block: the same place. The
    /// strip starts the car's row and its gap under the block's top, and
    /// its foot is the column's.
    @Test func thePartsGiveNowsPlace() {
        for column in stride(from: CGFloat(150), through: 1_100, by: 11) {
            for car in [CGFloat?.none, 48, 53] {
                let over = car.map { $0 + StripPlace.carGap } ?? 0
                let whole = StripPlace(column: column, plan: Self.strip + over)
                let parts = StripPlace.parts(column: column, strip: Self.strip, car: car)
                #expect(parts.now == whole.now)
                #expect(parts.planTop == whole.planTop)
                #expect(parts.planHeight == whole.planHeight)
                #expect(abs(parts.top - (whole.planTop + over)) < 0.001)
                #expect(abs(parts.top + parts.height - column) < 0.001)
                #expect(abs(parts.height - (Self.strip + parts.now.grow)) < 0.001)
            }
        }
    }

    /// The two phones the change was checked on, with the demo's home (four
    /// corners and a car) at the default text size: the columns run from the
    /// bar at 116 pt and 101 pt to 16 pt over the tab bar, and the
    /// simulator drew the strip where these say on both tabs.
    @Test func theTwoPhones() {
        let pro = StripPlace.parts(column: 659, strip: Self.strip, car: Self.car)
        #expect(abs(pro.top + 116 - 536.907) < 0.001)
        #expect(abs(pro.height - 238.093) < 0.001)
        #expect(abs(pro.price - 105.76) < 0.001)
        let e = StripPlace.parts(column: 644, strip: Self.strip, car: Self.car)
        #expect(abs(e.top + 101 - 510.507) < 0.001)
        #expect(abs(e.height - 234.493) < 0.001)
        #expect(abs(e.price - 102.16) < 0.001)
        // Both give the dial its full size.
        #expect(pro.dial(width: 370, inset: 12)?.side == StripPlace.mostDial)
        #expect(e.dial(width: 358, inset: 12)?.side == StripPlace.mostDial)
    }

    /// The dial takes the room over the strip: centred in it, at least the
    /// gap over the strip, never past its largest or the width, and none
    /// where the room holds less than its least.
    @Test func theDialTakesTheRoomOverTheStrip() {
        let inset: CGFloat = 12
        var some = 0, none = 0
        for column in stride(from: CGFloat(150), through: 1_100, by: 7) {
            for width in [CGFloat(280), 358, 370, 640] {
                let p = StripPlace.parts(column: column, strip: Self.strip, car: Self.car)
                guard let d = p.dial(width: width, inset: inset) else {
                    #expect(min(StripPlace.mostDial, width, p.top - inset - StripPlace.dialGap) < StripPlace.leastDial)
                    none += 1
                    continue
                }
                some += 1
                #expect(d.side >= StripPlace.leastDial && d.side <= StripPlace.mostDial && d.side <= width)
                #expect(d.y >= inset - 0.001)
                let above = d.y - inset, below = p.top - (d.y + d.side)
                #expect(below >= StripPlace.dialGap - 0.001)
                #expect(abs(above - (below - StripPlace.dialGap)) < 0.001, "\(column) \(width)")
            }
        }
        #expect(some > 0 && none > 0)
        // A narrow page: the width bounds the dial.
        #expect(StripPlace.parts(column: 900, strip: Self.strip, car: Self.car).dial(width: 300, inset: inset)?.side == 300)
    }

    /// A window wider than high stands Now's flow and plan side by side.
    @Test func aWideWindowStandsSideBySide() {
        #expect(!StripPlace.sideBySide(CGSize(width: 402, height: 675)))
        #expect(!StripPlace.sideBySide(CGSize(width: 600, height: 500)))
        #expect(StripPlace.sideBySide(CGSize(width: 1_180, height: 700)))
    }

    /// Plan reads the nodes Now draws: the bare shape before the box has
    /// ever answered, so both open with a car's row, then the stream's.
    @MainActor
    @Test func planReadsTheNodesNowDraws() async throws {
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

    /// The legend under the dial takes its room from the dial's, and the
    /// dial stays centred in what is left (HannesB, 29 Nov 2026).
    @Test func theDialMakesRoomForItsLegend() throws {
        let p = StripPlace.parts(column: 760, strip: 180, car: nil)
        let plain = try #require(p.dial(width: 370, inset: 12))
        let kept = try #require(p.dial(width: 370, inset: 12, under: 60))
        #expect(kept.side <= plain.side)
        #expect(kept.y + kept.side + 60 + StripPlace.dialGap <= p.top + 0.5)
        // Too little room for both: the plan stacks and scrolls.
        #expect(StripPlace.parts(column: 560, strip: 180, car: nil).dial(width: 370, inset: 12, under: 200) == nil)
    }
}
