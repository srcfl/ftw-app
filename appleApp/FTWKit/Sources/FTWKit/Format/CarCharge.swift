import Foundation
import FTWShared

/// The most a car's own charger takes, and on how many phases. The plan
/// holds to it when the house charger gives more. 0 and 0 is a car nobody
/// has set, planned at the charger's power.
public struct CarCharge: Hashable, Sendable {
    public var maxW: Int
    public var phases: Int

    public static let unset = CarCharge(maxW: 0, phases: 0)

    /// What cars are sold with. The watts are whole amps at 230 V, so 11 kW
    /// is the 16 A step and not the one below it. Some cars, VW's among
    /// them, take 7.4 kW on two phases.
    public static let known: [CarCharge] = [
        CarCharge(maxW: 3_680, phases: 1), CarCharge(maxW: 7_360, phases: 1), CarCharge(maxW: 7_360, phases: 2),
        CarCharge(maxW: 11_040, phases: 3), CarCharge(maxW: 22_080, phases: 3),
    ]

    public init(maxW: Int, phases: Int) {
        self.maxW = maxW
        self.phases = phases
    }

    public init(_ car: Car) {
        self.init(maxW: Int(car.maxW.rounded()), phases: car.phases)
    }

    /// The choices for a car. One the box got elsewhere, such as from an
    /// assistant, keeps a row of its own.
    public static func choices(_ current: CarCharge = .unset) -> [CarCharge] {
        let all = [unset] + known
        return all.contains(current) ? all : all + [current]
    }

    /// "11 kW, three phases", with the figure a car is sold with.
    public var label: String {
        let sold = [3_680: "3.7", 7_360: "7.4", 11_040: "11", 22_080: "22"]
        let power = maxW > 0 ? sold[maxW].map { AppWords.decimal($0) + "\u{00A0}kW" } ?? AppWords.power(Double(maxW)) : nil
        let on: String? = switch phases {
        case 1: CarWords.text("one phase")
        case 2: CarWords.text("two phases")
        case 3: CarWords.text("three phases")
        default: nil
        }
        let parts = [power, on].compactMap { $0 }
        return parts.isEmpty ? CarWords.text("Not set") : parts.joined(separator: ", ")
    }
}
