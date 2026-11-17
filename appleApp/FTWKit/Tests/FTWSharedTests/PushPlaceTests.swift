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

    @Test func onlyAVerifiedEventPicksAPlace() {
        #expect(PushActions.place(for: PushAlert(.generic, home: "h", kind: PushKind.updateAvailable)) == nil)
        #expect(PushActions.place(for: PushAlert(.unreachable, home: "h", kind: PushKind.updateAvailable)) == nil)
        #expect(PushActions.place(for: PushAlert(.event, home: "h", kind: PushKind.updateInstalled, seq: 1, atMs: 1)) == nil)
        #expect(PushActions.place(for: PushAlert(.event, home: "h", kind: PushKind.chargingConnected, seq: 1, atMs: 1)) == nil)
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
