package energy.ftw.kit.state

import kotlin.test.Test
import kotlin.test.assertEquals

/** The twin of BoxPageTests.swift. */
class BoxPageTests {
    /**
     * What pairing kept is used only when it is an address on the home
     * network; anything else opens `ftw.local`, where a box answers by name.
     */
    @Test
    fun thePageIsAHomeAddressWithItsPort() {
        val fallback = "http://ftw.local:8080"
        assertEquals(fallback, BoxPage.url(null))
        assertEquals(fallback, BoxPage.url(""))
        assertEquals(fallback, BoxPage.url("ftw.local"))
        assertEquals(fallback, BoxPage.url("http://FTW.Local:8080/"))
        assertEquals("http://ftw-2.local:8080", BoxPage.url("ftw-2.local:8080"))
        assertEquals("http://10.0.0.2:8080", BoxPage.url("10.0.0.2:8080"))
        assertEquals("http://10.1.2.3:8080", BoxPage.url("10.1.2.3"))
        assertEquals("http://192.168.1.50:8080", BoxPage.url("192.168.1.50:8080/settings?tab=devices"))
        assertEquals("http://[fe80::1]:8080", BoxPage.url("[fe80::1%en0]:8080"))
        assertEquals(fallback, BoxPage.url("8.8.8.8"))
        assertEquals(fallback, BoxPage.url("https://example.com"))
        assertEquals(fallback, BoxPage.url("evil.com:8080"))
        assertEquals(fallback, BoxPage.url("user@10.0.0.2:8080"))
        assertEquals(fallback, BoxPage.url("ftp://10.0.0.2"))
        assertEquals(fallback, BoxPage.url("10.0.0.2:0"))
        // A link made in a browser on the box itself names the box as that
        // browser saw it. On the phone that address is the phone.
        assertEquals(fallback, BoxPage.url("127.0.0.1:8080"))
        assertEquals(fallback, BoxPage.url("localhost:8080"))
        assertEquals(fallback, BoxPage.url("box.localhost"))
        assertEquals(fallback, BoxPage.url("[::1]:8080"))
    }

    /**
     * The guide from its start for a home with no device, and its devices
     * step for a new one, at the same address.
     */
    @Test
    fun theGuideAndItsDevicesStep() {
        assertEquals("http://ftw.local:8080/setup", BoxPage.setup(null))
        assertEquals("http://ftw.local:8080/setup?step=3", BoxPage.devices(null))
        assertEquals("http://10.0.0.2:8080/setup", BoxPage.setup("10.0.0.2:8080"))
        assertEquals("http://10.0.0.2:8080/setup?step=3", BoxPage.devices("http://10.0.0.2:8080/"))
        assertEquals("http://ftw.local:8080/setup?step=3", BoxPage.devices("evil.com:8080/setup?step=3"))
    }
}
