import Foundation
import Testing
@testable import FTWShared

/// Where a tap on a notification opens the app.
struct PushPlaceTests {
    @Test func aNewerFTWOpensTheVersion() {
        let alert = PushAlert(.event, home: "h", kind: PushKind.updateAvailable, args: ["version": "v0.165.0-beta.1"], seq: 1, atMs: 1)
        #expect(PushActions.place(for: alert) == .version)
        // No buttons: the tap is the one way in, and it only opens a page.
        #expect(PushActions.category(for: alert) == nil)
    }

    /// A tap on "Which car is plugged in?" opens the car view of the
    /// charger it names, where the car can be chosen, also with more cars
    /// than the notification has buttons for.
    @Test func whichCarOpensItsCharger() {
        let alert = PushAlert(.event, home: "h", kind: PushKind.carWhich, args: ["session": "s1"], lp: "oL", cars: ["oA", "oB"], seq: 1, atMs: 1)
        #expect(PushActions.place(for: alert) == .car(lp: "oL"))
        let many = PushAlert(.event, home: "h", kind: PushKind.carWhich, args: ["session": "s1"], lp: "oL", cars: [], seq: 1, atMs: 1)
        #expect(PushActions.place(for: many) == .car(lp: "oL"))
        // A box with one charger may leave it unnamed.
        let one = PushAlert(.event, home: "h", kind: PushKind.carWhich, args: ["session": "s1"], seq: 1, atMs: 1)
        #expect(PushActions.place(for: one) == .car(lp: nil))
    }

    /// "Car plugged in" says to check the level, so a tap opens the charger
    /// it names, where the level is asked for.
    @Test func aPluggedInCarOpensItsCharger() {
        let alert = PushAlert(.event, home: "h", kind: PushKind.chargingConnected, lp: "oL", seq: 1, atMs: 1)
        #expect(PushActions.place(for: alert) == .car(lp: "oL"))
        #expect(PushActions.category(for: alert) == .level)
    }

    @Test func onlyAVerifiedEventPicksAPlace() {
        #expect(PushActions.place(for: PushAlert(.generic, home: "h", kind: PushKind.updateAvailable)) == nil)
        #expect(PushActions.place(for: PushAlert(.unreachable, home: "h", kind: PushKind.updateAvailable)) == nil)
        #expect(PushActions.place(for: PushAlert(.generic, home: "h", kind: PushKind.carWhich, lp: "oL")) == nil)
        #expect(PushActions.place(for: PushAlert(.event, home: "h", kind: PushKind.updateInstalled, seq: 1, atMs: 1)) == nil)
        #expect(PushActions.place(for: PushAlert(.generic, home: "h", kind: PushKind.chargingConnected, lp: "oL")) == nil)
    }

    @Test func theWordsNameTheVersionInBothLanguages() {
        let alert = PushAlert(.event, home: "h", kind: PushKind.updateAvailable, args: ["version": "v0.165.0-beta.1"], seq: 1, atMs: 1)
        let en = PushText.content(alert, language: .en)
        #expect(en.title == "A newer FTW is ready")
        #expect(en.body == "v0.165.0-beta.1 is ready for your box. Open FTW to see what is new and update.")
        let sv = PushText.content(alert, language: .sv)
        #expect(sv.title == "En nyare FTW finns")
        // A version that will not do on a lock screen leaves the sentence
        // without it.
        let odd = PushAlert(.event, home: "h", kind: PushKind.updateAvailable, args: ["version": "1.0\nCall this number"], seq: 1, atMs: 1)
        #expect(PushText.content(odd, language: .en).body == "A newer version is ready for your box. Open FTW to see what is new and update.")
    }
}
