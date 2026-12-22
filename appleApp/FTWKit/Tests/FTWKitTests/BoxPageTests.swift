import Testing
@testable import FTWKit

@Suite struct BoxPageTests {
    /// What pairing kept is used only when it is an address on the home
    /// network; anything else opens `ftw.local`, where a box answers by name.
    @Test func thePageIsAHomeAddressWithItsPort() {
        #expect(BoxPage.url(hint: nil) == "http://ftw.local:8080")
        #expect(BoxPage.url(hint: "") == "http://ftw.local:8080")
        #expect(BoxPage.url(hint: "ftw.local") == "http://ftw.local:8080")
        #expect(BoxPage.url(hint: "http://FTW.Local:8080/") == "http://ftw.local:8080")
        #expect(BoxPage.url(hint: "ftw-2.local:8080") == "http://ftw-2.local:8080")
        #expect(BoxPage.url(hint: "10.0.0.2:8080") == "http://10.0.0.2:8080")
        #expect(BoxPage.url(hint: "10.1.2.3") == "http://10.1.2.3:8080")
        #expect(BoxPage.url(hint: "192.168.1.50:8080/settings?tab=devices") == "http://192.168.1.50:8080")
        #expect(BoxPage.url(hint: "[fe80::1%en0]:8080") == "http://[fe80::1]:8080")
        #expect(BoxPage.url(hint: "8.8.8.8") == "http://ftw.local:8080")
        #expect(BoxPage.url(hint: "https://example.com") == "http://ftw.local:8080")
        #expect(BoxPage.url(hint: "evil.com:8080") == "http://ftw.local:8080")
        #expect(BoxPage.url(hint: "user@10.0.0.2:8080") == "http://ftw.local:8080")
        #expect(BoxPage.url(hint: "ftp://10.0.0.2") == "http://ftw.local:8080")
        #expect(BoxPage.url(hint: "10.0.0.2:0") == "http://ftw.local:8080")
        // A link made in a browser on the box itself names the box as that
        // browser saw it. On the phone that address is the phone.
        #expect(BoxPage.url(hint: "127.0.0.1:8080") == "http://ftw.local:8080")
        #expect(BoxPage.url(hint: "localhost:8080") == "http://ftw.local:8080")
        #expect(BoxPage.url(hint: "box.localhost") == "http://ftw.local:8080")
        #expect(BoxPage.url(hint: "[::1]:8080") == "http://ftw.local:8080")
    }

    /// The guide from its start for a home with no device, and its devices
    /// step for a new one, at the same address.
    @Test func theGuideAndItsDevicesStep() {
        #expect(BoxPage.setup(hint: nil) == "http://ftw.local:8080/setup")
        #expect(BoxPage.devices(hint: nil) == "http://ftw.local:8080/setup?step=3")
        #expect(BoxPage.setup(hint: "10.0.0.2:8080") == "http://10.0.0.2:8080/setup")
        #expect(BoxPage.devices(hint: "http://10.0.0.2:8080/") == "http://10.0.0.2:8080/setup?step=3")
        #expect(BoxPage.devices(hint: "evil.com:8080/setup?step=3") == "http://ftw.local:8080/setup?step=3")
    }
}
