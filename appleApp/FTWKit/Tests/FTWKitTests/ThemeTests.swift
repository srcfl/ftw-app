import Foundation
import Testing

/// The app's palette, read from `FTWCharts/Theme.xcassets`, the one source
/// the app and the widgets draw with. The hues are the drawing's; these
/// tests hold only what keeps the app working: every role has a colour,
/// text can be read, the watch gets the dark half, and no colour is
/// written in code.
@Suite struct ThemeTests {
    struct RGB: Equatable { let r, g, b: Double; let srgb: Bool }

    enum Look: CaseIterable { case light, dark, lightHigh, darkHigh }

    static let catalog = "appleApp/FTWCharts/Theme.xcassets"
    static let roles = ["ground", "raised", "hairline", "ink", "ink2", "ink3", "solar", "gives", "stores", "grid", "car", "live", "alarm", "priceCheap", "priceNormal", "priceDear", "warn", "amber", "control", "controlEdge", "dayLow", "dayHigh", "nightCar", "batteryNode", "peak", "savings", "gridSold", "planChargeLow", "planChargeHigh", "planGiveLow", "planGiveHigh", "planSunLow", "planSunHigh", "planSunRise", "planCarLow"]

    /// One colour set, by look. A look the set does not name falls back the
    /// way the asset catalogue does: high contrast to normal, dark to light.
    func color(_ role: String, _ look: Look, in path: String? = nil, idiom: String = "universal") throws -> RGB {
        let text = try RepoFiles.read(path ?? "\(Self.catalog)/ftw.\(role).colorset/Contents.json")
        let json = try #require(try JSONSerialization.jsonObject(with: Data(text.utf8)) as? [String: Any])
        let colors = try #require(json["colors"] as? [[String: Any]])
        var byLook: [Set<String>: RGB] = [:]
        for c in colors where (c["idiom"] as? String ?? "universal") == idiom {
            let marks = Set(((c["appearances"] as? [[String: String]]) ?? []).compactMap { $0["value"] })
            let color = try #require(c["color"] as? [String: Any])
            let comps = try #require(color["components"] as? [String: String])
            func channel(_ k: String) throws -> Double {
                let v = try #require(comps[k])
                return v.hasPrefix("0x") ? Double(Int(v.dropFirst(2), radix: 16) ?? 0) / 255 : (Double(v) ?? 0)
            }
            byLook[marks] = RGB(r: try channel("red"), g: try channel("green"), b: try channel("blue"), srgb: color["color-space"] as? String == "srgb")
        }
        let wanted: [Set<String>]
        switch look {
        case .light: wanted = [[]]
        case .dark: wanted = [["dark"], []]
        case .lightHigh: wanted = [["high"], []]
        case .darkHigh: wanted = [["dark", "high"], ["dark"], []]
        }
        return try #require(wanted.lazy.compactMap { byLook[$0] }.first, "\(role) has no colour for \(look)")
    }

    /// Relative luminance, with the primaries of the colour's own space.
    func luminance(_ c: RGB) -> Double {
        func lin(_ x: Double) -> Double { x <= 0.040_45 ? x / 12.92 : pow((x + 0.055) / 1.055, 2.4) }
        let k = c.srgb ? (0.2126, 0.7152, 0.0722) : (0.228_975, 0.691_739, 0.079_287)
        return k.0 * lin(c.r) + k.1 * lin(c.g) + k.2 * lin(c.b)
    }

    func contrast(_ a: RGB, _ b: RGB) -> Double {
        let (x, y) = (luminance(a), luminance(b))
        return (max(x, y) + 0.05) / (min(x, y) + 0.05)
    }

    func ratio(_ role: String, on surface: String, _ look: Look) throws -> Double {
        contrast(try color(role, look), try color(surface, look))
    }

    /// Every role the code names has a colour in the catalog, in sRGB, the
    /// drawing's own space: the same values in Display P3 drew every hue
    /// stronger than the drawing.
    /// HannesB's drawing (hannesb90/ftw-design) sets the hues; this test only
    /// makes sure none is missing.
    @Test(arguments: ThemeTests.roles)
    func everyRoleHasAColour(_ role: String) throws {
        let light = try color(role, .light), dark = try color(role, .dark)
        #expect(light.srgb && dark.srgb, "\(role) is not authored in sRGB")
    }

    /// Ink, ink2 and ink3 are text: 4.5:1 on the ground and on raised rows.
    @Test(arguments: ["ink", "ink2", "ink3"])
    func textReadsOnEverySurface(_ role: String) throws {
        for look in [Look.light, .dark] {
            for surface in ["ground", "raised"] {
                let r = try ratio(role, on: surface, look)
                #expect(r >= 4.5, "\(role) on \(surface), \(look): \(String(format: "%.2f", r)):1")
            }
        }
    }

    /// watchOS compiles no dark appearance into a catalog, and a watch is
    /// always dark. So each role has a watch colour, and it is its dark one.
    @Test func theWatchWearsTheDarkHalf() throws {
        for role in Self.roles {
            #expect(try color(role, .light, idiom: "watch") == color(role, .dark), "\(role)")
        }
    }

    /// Colours live in the catalog, not in code, so a widget, the watch and
    /// Android can never drift from the app.
    @Test func noColourInCode() throws {
        for folder in ["appleApp/FTW", "appleApp/FTWCharts", "appleApp/FTWWidgets", "appleApp/FTWNotify", "appleApp/FTWWatch", "appleApp/FTWWatchShared", "appleApp/FTWWatchWidgets"] {
            let root = RepoFiles.root.appendingPathComponent(folder)
            let files = try #require(FileManager.default.enumerator(at: root, includingPropertiesForKeys: nil))
            for case let url as URL in files where url.pathExtension == "swift" {
                let text = try String(contentsOf: url, encoding: .utf8)
                let shown = url.path.replacingOccurrences(of: RepoFiles.root.path + "/", with: "")
                #expect(!text.contains("Color(red:"), "\(shown) writes a colour in code")
                #expect(text.firstMatch(of: /Pair\(0x/) == nil, "\(shown) writes a colour in code")
            }
        }
    }
}
