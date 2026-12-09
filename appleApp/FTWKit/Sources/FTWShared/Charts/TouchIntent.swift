import CoreGraphics
import Foundation

/// What a finger on a chart means, decided before the chart moves. A touch
/// that lifts before it has moved 6 pt and before 150 ms is a tap: it opens
/// the chart and never moves the scrub, the hero or the haptics. Until one
/// of the two comes, the scrub waits; a second finger is a span at once.
public struct TouchIntent: Equatable, Sendable {
    /// How far a finger moves before it scrubs.
    public static let slop: CGFloat = 6
    /// How long a finger rests before it scrubs.
    public static let holdMs: Double = 150

    public enum State: Equatable, Sendable {
        /// Down, not yet a scrub: nothing moves.
        case waiting
        case scrub
        /// One finger moving across a chart that can be moved through
        /// time: the window follows it and nothing is read. A finger that
        /// rested first reads instead, and keeps reading as it runs on.
        case pan
        /// Lifted while waiting.
        case tap
        /// Up or down first, on a page that scrolls: the page's, and
        /// nothing reads.
        case pass
    }

    public let start: CGPoint
    public let startMs: Double
    /// Whether a one-finger move moves this chart through time. A chart
    /// that cannot be moved reads on the move, as every chart always has.
    public let pans: Bool
    /// Whether a move up or down that comes first is the page's: the
    /// chart sits on a page that scrolls.
    public let passes: Bool
    public private(set) var state: State = .waiting
    /// How far the finger got from where it came down, the most so far.
    public private(set) var travel: CGFloat = 0

    public init(at start: CGPoint, ms: Double, pans: Bool = false, passes: Bool = false) {
        self.start = start
        startMs = ms
        self.pans = pans
        self.passes = passes
    }

    /// The finger is at `p`, with `fingers` down. Once it has decided, it
    /// keeps that decision until every finger lifts.
    @discardableResult
    public mutating func moved(to p: CGPoint, atMs ms: Double, fingers: Int = 1) -> State {
        travel = max(travel, hypot(p.x - start.x, p.y - start.y))
        guard state == .waiting else { return state }
        // A span, or a finger that rested, reads. Only a move that comes
        // first moves the window.
        if fingers >= 2 || ms - startMs >= Self.holdMs { state = .scrub }
        else if travel >= Self.slop {
            let upOrDown = abs(p.y - start.y) > abs(p.x - start.x)
            state = passes && upOrDown ? .pass : pans ? .pan : .scrub
        }
        return state
    }

    /// No event came, and the finger is still down at `ms`.
    @discardableResult
    public mutating func held(atMs ms: Double) -> State {
        if state == .waiting, ms - startMs >= Self.holdMs { state = .scrub }
        return state
    }

    /// Every finger lifted: a tap when the scrub never started.
    @discardableResult
    public mutating func lifted() -> State {
        if state == .waiting { state = .tap }
        return state
    }
}

/// The system's back swipe starts at the screen's leading edge. A chart,
/// the dial and the style scale take no touch that starts within 20 pt of
/// it, so the swipe goes back instead of scrubbing. A finger that starts
/// further in and slides past the end still has the first slot, clamped.
public enum EdgeRule {
    public static let edge: CGFloat = 20

    /// How much of a view whose leading side sits `minX` from the screen's
    /// leading edge leaves its touches to the system.
    public static func inset(minX: CGFloat) -> CGFloat {
        guard minX.isFinite else { return 0 }
        return max(0, edge - minX)
    }
}

/// A finger on a clock's ring. The ring scrubs on a move along it,
/// wherever on the ring it starts, or after the finger rests 0.1 s; a move
/// across the ring is the page's. The pages fit one screen and do not
/// scroll (Fredrik, 8 Dec 2026), so a move up or down on the ring's sides
/// is the ring's too.
public enum RingIntent {
    public static let holdMs: Double = 100

    public enum Decision: Equatable, Sendable {
        case scrub
        /// The page's: this touch never scrubs.
        case pass
    }

    /// `start` and `now` are the finger's points, `centre` the ring's
    /// centre, all in one space; `heldMs` the time since it came down. Nil
    /// while it is too soon to tell.
    public static func decide(start: CGPoint, now: CGPoint, centre: CGPoint, heldMs: Double) -> Decision? {
        let dx = now.x - start.x, dy = now.y - start.y
        let travel = hypot(dx, dy)
        // A finger that rested scrubs, wherever it goes next.
        if heldMs >= holdMs { return .scrub }
        guard travel >= TouchIntent.slop else { return nil }
        let rx = start.x - centre.x, ry = start.y - centre.y
        let r = hypot(rx, ry)
        guard r > 0 else { return .pass }
        // Along the ring is across the radius.
        let along = abs((dx * -ry + dy * rx) / r)
        let across = abs((dx * rx + dy * ry) / r)
        return along >= across ? .scrub : .pass
    }
}

/// A finger on the plan's lanes, inside the plan's scroll: the lanes run
/// left to right, so a move that is mostly sideways scrubs, and so does a
/// finger that rests 0.1 s; a move that is mostly up or down is the
/// page's, and it scrolls.
public enum LaneIntent {
    /// A move decides first, so a swipe whose first event comes late, after
    /// a stall, still scrolls when it runs up or down.
    public static func decide(start: CGPoint, now: CGPoint, heldMs: Double) -> RingIntent.Decision? {
        let dx = now.x - start.x, dy = now.y - start.y
        if hypot(dx, dy) >= TouchIntent.slop { return abs(dx) >= abs(dy) ? .scrub : .pass }
        return heldMs >= RingIntent.holdMs ? .scrub : nil
    }
}
