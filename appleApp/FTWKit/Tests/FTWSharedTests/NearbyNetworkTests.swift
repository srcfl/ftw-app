import Foundation
import Testing
@testable import FTWShared

@Suite struct NearbyNetworkTests {
    private func hex(_ data: Data) -> String { data.map { String(format: "%02x", $0) }.joined() }

    /// The box reads these bytes (TestANetworkIsTheBytesThePhoneWrites in
    /// srcfl/ftw, go/internal/nearby/wire_test.go).
    @Test func writesTheBytesTheBoxReads() throws {
        #expect(hex(try NearbyNetwork.bytes(name: "Orion", password: "correct horse")) == "0100054f72696f6e636f727265637420686f727365")
        #expect(hex(try NearbyNetwork.bytes(name: Data("Café".utf8), password: "", hidden: true, wpa3Only: true)) == "010305436166c3a9")
    }

    @Test func takesOnlyANetworkWiFiCouldHave() throws {
        let key = String(repeating: "0123456789abcdef", count: 4)
        for password in ["", "12345678", String(repeating: "x", count: 63), key] {
            _ = try NearbyNetwork.bytes(name: "Home", password: password)
        }
        _ = try NearbyNetwork.bytes(name: String(repeating: "n", count: 32), password: "")
        #expect(throws: NearbyNetwork.Trouble.name) { try NearbyNetwork.bytes(name: "", password: "") }
        #expect(throws: NearbyNetwork.Trouble.name) { try NearbyNetwork.bytes(name: String(repeating: "n", count: 33), password: "") }
        // Four bytes each: 9 of them is longer than Wi-Fi allows.
        #expect(throws: NearbyNetwork.Trouble.name) { try NearbyNetwork.bytes(name: String(repeating: "😀", count: 9), password: "") }
        for password in ["1234567", String(repeating: "x", count: 64), String(repeating: "x", count: 65), "pass\nword", "lösenord!"] {
            #expect(throws: NearbyNetwork.Trouble.password) { try NearbyNetwork.bytes(name: "Home", password: password) }
        }
    }
}
