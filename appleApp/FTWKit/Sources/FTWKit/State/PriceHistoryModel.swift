import Foundation
import FTWShared
import Observation

/// The price view's history (HannesB's design, Fredrik 5 Dec 2026): the
/// box's stored prices for the stretch on screen and the stretch before
/// it, one row per day or per month (`price.summary.get`,
/// srcfl/ftw#2183), and for a day its own quarters. A stretch that is
/// over does not change, so each answer is kept for the launch; a pull
/// asks again.
@Observable
@MainActor
public final class PriceHistoryModel {
    /// The box's rows by stretch (`PricePeriod.id`): the stretch and the
    /// one before it, oldest first.
    public private(set) var summaries: [String: PriceSummary] = [:]
    /// A day's own quarters, by the day's first midnight.
    public private(set) var days: [Double: Prices] = [:]
    /// Why the stretch on screen has nothing yet: a sentence about the
    /// wire, never about the home.
    public private(set) var problem: String?
    /// The stretch on screen; nil when the history is not.
    public private(set) var focus: PricePeriod?

    @ObservationIgnored private unowned let site: SiteModel
    @ObservationIgnored private let phone: TimeZone
    @ObservationIgnored private var ask: LiveAsk?
    /// The pull each kept answer came after, so a step back to a stretch
    /// already read asks nothing, and a pull asks again.
    @ObservationIgnored private var answeredAtPull: [String: Int] = [:]

    public init(site: SiteModel, phone: TimeZone = .current) {
        self.site = site
        self.phone = phone
    }

    /// The household's calendar, in the zone the box cuts its rows in, as
    /// History's energy reads it (`EVText.householdZone`). A phone away
    /// from home still asks for the box's own days and months: a window cut
    /// at the phone's midnight spans one row more on each side, and a year
    /// of them is more than the box sends (`max_rows`).
    public var calendar: Calendar { EVText.calendar(EVText.householdZone(boxTZ: site.standing.box?.tz, phone: phone)) }

    /// Whether this box sums its stored prices. Unknown until its hello,
    /// so the tab holds its shape rather than saying the box is old.
    public var available: Bool {
        !site.heardFromBox || site.standing.caps.contains(Contract.capPriceSummary)
    }

    /// The stretch on screen, or nil when the history leaves it.
    public func show(_ period: PricePeriod?) {
        guard period != focus else { return }
        focus = period
        problem = nil
        if ask == nil, period != nil {
            ask = LiveAsk(site: site, want: { [weak self] in
                guard let self, let p = self.focus, self.site.heardFromBox, self.available else { return nil }
                return "price summary \(p.id)"
            }, ask: { [weak self] in try await self?.load() })
        }
        ask?.evaluate()
    }

    public func summary(_ p: PricePeriod) -> PriceSummary? { summaries[p.id] }

    /// A day's quarters; nil for a longer stretch.
    public func quarters(_ p: PricePeriod) -> Prices? { p.span == .day ? days[p.fromMs] : nil }

    func load() async throws {
        guard let p = focus else { return }
        if summaries[p.id] != nil, answeredAtPull[p.id] == site.pulls { return }
        let pulls = site.pulls
        do {
            // The stretch and the one before in one read: at most 62 days
            // or 24 months, the registry's `max_rows`.
            summaries[p.id] = try await site.priceSummary(fromMs: p.beforeFromMs, toMs: p.toMs, per: p.span.per)
            // A day draws its own quarters, one day under the bulk frame.
            if p.span == .day {
                days[p.fromMs] = try await site.prices(fromMs: p.fromMs, toMs: p.toMs)
            }
            answeredAtPull[p.id] = pulls
            if focus == p { problem = nil }
        } catch {
            // What the phone holds stays drawn and says nothing; with
            // nothing, the screen says what happens now. Rethrown so the
            // ask heals.
            if focus == p, summaries[p.id] == nil { problem = PriceModel.failure(error) }
            throw error
        }
    }
}
