import FTWShared
import SwiftUI

/// FTW's palette and type on the phone, shared by the app and the widgets.
/// Every value lives in `Theme.xcassets` beside this file, one colour set
/// per role with its dark variant, in sRGB as the drawing is, so the system
/// switches them and both targets read the same source.
///
/// Light means live: only a reading the box has confirmed live may glow or
/// move. Colour is energy and the interface is ink. Each energy kind has
/// one hue, the battery two (gives and stores). Live and alarm are states,
/// never levels.
enum Theme {
    /// Every screen, and the body of every sheet: a blue-black void in dark.
    static let ground = Color("ftw.ground")
    /// Sheets, menus and list rows.
    static let raised = Color("ftw.raised")
    /// Only where two lists meet.
    static let hairline = Color("ftw.hairline")

    /// Figures, chrome, the system tint and the home.
    static let ink = Color("ftw.ink")
    /// Units, words and second lines.
    static let ink2 = Color("ftw.ink2")
    /// Axes, footers and idle strokes. Increase Contrast makes it ink2.
    static let ink3 = Color("ftw.ink3")

    /// The sun.
    static let solar = Color("ftw.solar")
    /// The battery giving power.
    static let gives = Color("ftw.gives")
    /// The battery storing power, and its level.
    static let stores = Color("ftw.stores")
    /// The grid, both ways. The side of zero and the word say buying or
    /// selling.
    static let grid = Color("ftw.grid")
    /// The car.
    static let car = Color("ftw.car")

    /// A button's fill and its edge on the ground, as the drawing has them
    /// (Change, the stepper, Restore).
    static let control = Color("ftw.control")
    static let controlEdge = Color("ftw.controlEdge")
    /// A warning in the drawing's orange: a goal the car will not reach, a car
    /// not plugged in, a paused charge (Now's car card and Charging).
    static let warn = Color("ftw.warn")
    /// The drawing's amber on Now: the pass card's kicker, a grid near its
    /// fuse, the last cell of a meter that empties.
    static let amber = Color("ftw.amber")
    /// The price ring on the plan's and the car's clock, in the drawing's
    /// three colours: the cheaper third, the middle and the dearer.
    /// Now's day line, from the cheapest quarter's blue to the dearest's
    /// gold (HannesB's drawing, `mk11`).
    /// The car on the night sheet's lanes (`COL.bil` in ux.js).
    static let nightCar = Color("ftw.nightCar")
    /// The battery as a node: its label, meter, trace and pass bar (#33B3D8
    /// in `nu.dc.html` and `detalj.dc.html`); the plan's own pills stay `stores`.
    static let batteryNode = Color("ftw.batteryNode")
    /// The grid's trace while the home sells (`K.elnat.down`).
    static let gridSold = Color("ftw.gridSold")
    /// Savings on the detail page (`K.besparing.up`).
    static let savings = Color("ftw.savings")
    /// The power peak's trace (`K.effekttopp`).
    static let peak = Color("ftw.peak")
    /// The battery band on the plan clock, dark to light by the power the
    /// plan moves (`chargeCol` and `giveCol` in `design/plan.dc.html`, KMAX 3.6 kW).
    static let planChargeLow = Color("ftw.planChargeLow")
    static let planChargeHigh = Color("ftw.planChargeHigh")
    static let planGiveLow = Color("ftw.planGiveLow")
    static let planGiveHigh = Color("ftw.planGiveHigh")
    /// The sun on the plan clock (`sunCol`, the sunrise tick in `design/plan.dc.html`).
    static let planSunLow = Color("ftw.planSunLow")
    static let planSunHigh = Color("ftw.planSunHigh")
    static let planSunRise = Color("ftw.planSunRise")
    /// The car band on the Charging clock, from here to the sun's gold (`passCol` in design/laddning.dc.html).
    static let planCarLow = Color("ftw.planCarLow")
    static let dayLow = Color("ftw.dayLow")
    static let dayHigh = Color("ftw.dayHigh")
    static let priceCheap = Color("ftw.priceCheap")
    static let priceNormal = Color("ftw.priceNormal")
    static let priceDear = Color("ftw.priceDear")
    static func level(_ third: PriceChart.Third) -> Color {
        switch third {
        case .cheap: return priceCheap
        case .middle: return priceNormal
        case .dear: return priceDear
        }
    }

    /// A state: live, or confirmed.
    static let live = Color("ftw.live")
    /// A state: dispatch blocked, refused, failed.
    static let alarm = Color("ftw.alarm")

    /// A figure: SF Pro with even digits, so a value that changes does not
    /// shift the line, and with no slashed zero or wide decimal gap.
    static func figure(_ size: CGFloat, weight: Font.Weight = .semibold) -> Font {
        .system(size: size, weight: weight).monospacedDigit()
    }

    /// The terminal layer only: status line, kickers, axis labels, footers,
    /// receipts and the scrub tag. Everything else is SF Pro.
    static func mono(_ style: Font.TextStyle = .caption2, weight: Font.Weight = .medium) -> Font {
        .system(style, design: .monospaced, weight: weight)
    }

    /// A price by its level against the hours around it, in ink: the
    /// dearer, the stronger (0.32, 0.50, 0.80), for places that draw no
    /// colour (a grey or monochrome widget). Elsewhere `level` colours it.
    static func price(_ tone: PriceStrip.Tone) -> Color {
        switch tone {
        case .cheap, .negative: return ink.opacity(0.32)
        case .flat: return ink.opacity(0.5)
        case .dear: return ink.opacity(0.8)
        }
    }

    /// A plan's marks, wherever it is drawn: their hue at this strength,
    /// weaker than the full one that says live; nearer full with Increase
    /// Contrast. 3:1 or more on the ground in both themes. Words keep full
    /// strength, so they stay easy to read.
    static func plan(_ contrast: ColorSchemeContrast) -> Double { contrast == .increased ? 0.9 : 0.75 }
    /// The sun's forecast on the dial, a thin dashed arc: stronger than the
    /// other plan marks, since at their strength it falls under 3:1 in
    /// light (3.8:1 here). Full with Increase Contrast (4.6:1), where its
    /// dashes still say it is a guess.
    static func planSun(_ contrast: ColorSchemeContrast) -> Double { contrast == .increased ? 1 : 0.9 }
    /// An old plan's marks, or one the box could not make: ink3, weaker
    /// than a plan's.
    static let oldPlan = ink3.opacity(0.45)

    /// One colour as it looks in one scheme, for a place that draws in a
    /// fixed one whatever the phone's: the Dynamic Island is always dark,
    /// and Control Center draws an on switch's glyph on white.
    static func fixed(_ color: Color, _ scheme: ColorScheme) -> Color {
        var environment = EnvironmentValues()
        environment.colorScheme = scheme
        return Color(color.resolve(in: environment))
    }
}
