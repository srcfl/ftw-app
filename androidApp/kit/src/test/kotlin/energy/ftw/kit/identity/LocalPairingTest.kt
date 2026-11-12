package energy.ftw.kit.identity

import com.sun.net.httpserver.HttpServer
import energy.ftw.kit.HttpReply
import energy.ftw.kit.HttpRequest
import energy.ftw.kit.HttpSend
import energy.ftw.kit.runNow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * LocalPairingTests.swift's own suite. LocalPairingFlowTests drives
 * PairModel and the simulated world, neither of them ported yet.
 */
class LocalPairingTest {
    private fun error(block: () -> Unit): LocalPairingError = assertFailsWith<LocalPairingException> { block() }.error

    @Test
    fun acceptsAPastedCodeWithTheBoxAddress() {
        val input = LocalPairing.input("wrong.local", "http://192.168.1.42:8080#k7m2-9qrt")
        assertEquals("http://192.168.1.42:8080/api/app-link/pairing", input.url)
        assertEquals("K7M29QRT", input.code)
        assertEquals("00000011", LocalPairing.input("ftw.local:8080", "0000-OOIL").code)
        assertEquals("http://[fd00::1]:8080/api/app-link/pairing", LocalPairing.input("http://[fd00::1]:8080", "K7M2-9QRT").url)
    }

    @Test
    fun refusesPublicTargetsAndCredentialsInAddresses() {
        for (address in listOf(
            "https://example.com", "http://8.8.8.8", "http://[2606:4700::1111]", "http://user:pass@ftw.local",
            "http://ftw.local/path", "http://ftw.local?code=secret", "ftp://ftw.local", "http://ftw.local:0",
        )) {
            assertEquals(LocalPairingError.ADDRESS, error { LocalPairing.input(address, "K7M2-9QRT") }, address)
        }
        assertEquals(LocalPairingError.CODE, error { LocalPairing.input("ftw.local", "1234") })
    }

    @Test
    fun postsTheCodeLocallyThenReadsTheUnchangedV3Payload() {
        // The Go-generated v3 vector also used by EnrollmentTest.
        val link = EnrollmentTest.V3
        val client = LocalPairing { request ->
            assertEquals("http://ftw.local:8080/api/app-link/pairing", request.url)
            assertEquals("POST", request.method)
            assertEquals("Bearer house-secret", request.header("Authorization"))
            val body = Json.parseToJsonElement(request.body!!.decodeToString()).jsonObject
            assertEquals(mapOf("kind" to JsonPrimitive("claim"), "code" to JsonPrimitive("K7M29QRT")), body.toMap())
            HttpReply(200, """{"url":"$link"}""".encodeToByteArray())
        }
        assertEquals(link, runNow { client.redeem("ftw.local:8080", "K7M2-9QRT", "house-secret") })
    }

    @Test
    fun explainsARequiredPasswordAndARejectedOrExpiredCode() {
        for ((status, expected) in listOf(
            401 to LocalPairingError.PASSWORD, 400 to LocalPairingError.CODE,
            403 to LocalPairingError.UNAVAILABLE, 302 to LocalPairingError.UNAVAILABLE,
        )) {
            val client = LocalPairing { HttpReply(status, ByteArray(0)) }
            assertEquals(expected, error { runNow { client.redeem("ftw.local", "K7M2-9QRT") } }, "$status")
        }
    }

    /** Not in Swift: no answer, a reply that is too long or not a pairing link, and no password header without a password. */
    @Test
    fun anythingButAPairingLinkIsUnavailable() {
        assertEquals(LocalPairingError.UNREACHABLE, error { runNow { LocalPairing { throw java.io.IOException("no route") }.redeem("ftw.local", "K7M2-9QRT") } })
        val padded = """{"url":"${EnrollmentTest.V3}","pad":"${"x".repeat(LocalPairing.MAX_REPLY_BYTES)}"}"""
        for (body in listOf(padded, """{"url":"https://example.com/p#v3.x"}""", "not json", """{"url":7}""")) {
            assertEquals(LocalPairingError.UNAVAILABLE, error { runNow { LocalPairing { HttpReply(200, body.encodeToByteArray()) }.redeem("ftw.local", "K7M2-9QRT") } })
        }
        var sent: HttpRequest? = null
        runNow {
            LocalPairing { sent = it; HttpReply(200, """{"url":"${EnrollmentTest.V3}"}""".encodeToByteArray()) }.redeem("ftw.local", "K7M2-9QRT")
        }
        assertEquals(null, sent!!.header("Authorization"))
        assertEquals(20_000, sent!!.timeoutMs)
    }

    /** Not in Swift: the private hosts, and the near misses that are public. */
    @Test
    fun onlyAHomeNetworkHostIsLocal() {
        for (host in listOf(
            "localhost", "ftw.local", "box.home.arpa", "x.localhost", "10.1.2.3", "127.0.0.1", "172.16.0.1", "172.31.255.255",
            "192.168.0.1", "169.254.1.1", "::1", "[::1]", "fd00::1", "fc00::1", "fe80::1", "FE80::1%en0", "0:0:0:0:0:0:0:1",
        )) {
            assertTrue(LocalPairing.localHost(host), host)
        }
        for (host in listOf(
            "example.com", "8.8.8.8", "172.32.0.1", "172.15.0.1", "192.169.0.1", "11.0.0.1", "010.1.2.3", "10.1.2", "10.1.2.3.4",
            "256.1.1.1", "192.168.1.1.nip.io", "2606:4700::1111", "::", "::ffff:192.168.1.1", "fe80::1::2", "fec0::1", "local",
        )) {
            assertFalse(LocalPairing.localHost(host), host)
        }
    }

    /** Not in Swift's tests: the platform request it ships follows no redirect and reads a capped body. */
    @Test
    fun thePlainRequestFollowsNoRedirect() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/app-link/pairing") { ex ->
            ex.responseHeaders.add("Location", "http://example.com/")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        server.createContext("/big") { ex ->
            val body = ByteArray(100_000) { 'x'.code.toByte() }
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val reply = LocalPairing.request(HttpRequest("$base/api/app-link/pairing", "POST", mapOf("Content-Type" to "application/json"), "{}".encodeToByteArray(), 5_000))
            assertEquals(302, reply.status)
            val big = LocalPairing.request(HttpRequest("$base/big", timeoutMs = 5_000))
            assertEquals(200, big.status)
            assertTrue(big.body.size in (LocalPairing.MAX_REPLY_BYTES + 1)..(LocalPairing.MAX_REPLY_BYTES + 4096))
            // Through redeem, the redirect is the box saying no.
            val client = LocalPairing(HttpSend { LocalPairing.request(it) })
            assertEquals(LocalPairingError.UNAVAILABLE, error { runNow { client.redeem("127.0.0.1:${server.address.port}", "K7M2-9QRT") } })
        } finally {
            server.stop(0)
        }
    }
}
