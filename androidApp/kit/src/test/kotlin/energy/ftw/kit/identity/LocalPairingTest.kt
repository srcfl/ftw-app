package energy.ftw.kit.identity

import com.sun.net.httpserver.HttpServer
import energy.ftw.kit.HttpReply
import energy.ftw.kit.HttpRequest
import energy.ftw.kit.HttpSend
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.runNow
import energy.ftw.kit.state.PairModel
import energy.ftw.kit.state.ShellTests
import energy.ftw.kit.store.MemoryDefaults
import energy.ftw.kit.task
import energy.ftw.shared.SessionPhase
import energy.ftw.shared.Words
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.io.IOException
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** LocalPairingTests.swift's own suite. */
class LocalPairingTest {
    private fun error(block: () -> Unit): LocalPairingError = assertFailsWith<LocalPairingException> { block() }.error

    @Test
    fun acceptsAPastedCodeWithTheBoxAddress() {
        val input = LocalPairing.input("wrong.local", "http://192.168.1.42:8080#k7m2-9qrt")
        assertEquals("http://192.168.1.42:8080/api/app-link/pairing", input.url)
        assertEquals("K7M29QRT", input.code)
        assertEquals("00000011", LocalPairing.input("ftw.local:8080", "0000-OOIL").code)
        assertEquals("http://[fd00::1]:8080/api/app-link/pairing", LocalPairing.input("http://[fd00::1]:8080", "K7M2-9QRT").url)
        // What goes out is the host the guard approved, in its plain form.
        assertEquals("http://ftw.local:8080/api/app-link/pairing", LocalPairing.input("HTTP://FTW.Local:8080/", "K7M2-9QRT").url)
        assertEquals("http://[fe80::1%25en0]:8080/api/app-link/pairing", LocalPairing.input("http://[FE80::1%25en0]:8080", "K7M2-9QRT").url)
        // The code never shows when the input is printed.
        assertFalse("K7M29QRT" in LocalPairing.input("ftw.local", "K7M2-9QRT").toString())
    }

    /**
     * Not in Swift's tests: the guard reads the host that is sent. Each of
     * these decodes to a local name or sits in brackets around one, and
     * each once passed.
     */
    @Test
    fun refusesAHostThatIsNotWhatItSeems() {
        for (address in listOf(
            "http://%31%30.0.0.1", "http://evil.com%2Elocal", "http://evil.com%0d%0a.local", "http://[box.local]:80", "http://[10.0.0.1]",
            "http://[fe80::1%25]", "http://[fe80::1%en0]", "http://[fe80::1%25en%30]", "http://evil.com&x.local", "http://[v1.fe80::1]",
        )) {
            assertEquals(LocalPairingError.ADDRESS, error { LocalPairing.input(address, "K7M2-9QRT") }, address)
        }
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
        // The rules a sender must keep travel with the request.
        assertEquals(LocalPairing.DEADLINE_MS, sent!!.deadlineMs)
        assertEquals(LocalPairing.MAX_REPLY_BYTES, sent!!.maxReplyBytes)
        assertFalse(sent!!.followRedirects)
        assertFalse(sent!!.useProxy)
    }

    /** Not in Swift: a password a header cannot carry is the password's fault, not the network's, and is never sent. */
    @Test
    fun aPasswordAHeaderCannotCarryIsRefused() {
        for (password in listOf("house\r\nX-Evil: 1", "house\n", "hus\u00e5", "tab\there", "\u007f")) {
            var sent = false
            val client = LocalPairing { sent = true; HttpReply(200, ByteArray(0)) }
            assertEquals(LocalPairingError.PASSWORD, error { runNow { client.redeem("ftw.local", "K7M2-9QRT", password) } }, password)
            assertFalse(sent, password)
        }
    }

    /** Android has no Local Network setting to send anyone to, in either language. */
    @Test
    fun theUnreachableSentenceIsTrueOnAndroid() {
        val en = LocalPairingError.UNREACHABLE.help
        assertEquals("Could not reach the box. Stay on your home Wi-Fi, check its address and pause any VPN on this phone.", en)
        val sv = AppWords.withLanguage(Words.Language.SV) { LocalPairingError.UNREACHABLE.help }
        assertEquals("Kunde inte nå boxen. Anslut till hemmets wifi, kontrollera adressen och pausa eventuell VPN i telefonen.", sv)
        for (e in LocalPairingError.entries) {
            val words = AppWords.withLanguage(Words.Language.SV) { e.help }
            assertFalse("iPhone" in e.help || "iPhone" in words, e.name)
            assertTrue(words != e.help, "${e.name} has no Swedish")
        }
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
    fun thePlainRequestFollowsNoRedirect() = withServer { base ->
        val reply = LocalPairing.request(HttpRequest("$base/api/app-link/pairing", "POST", mapOf("Content-Type" to "application/json"), "{}".encodeToByteArray(), 5_000))
        assertEquals(302, reply.status)
        val big = LocalPairing.request(HttpRequest("$base/big", timeoutMs = 5_000, maxReplyBytes = LocalPairing.MAX_REPLY_BYTES))
        assertEquals(200, big.status)
        assertEquals(LocalPairing.MAX_REPLY_BYTES + 1, big.body.size)
        // Through redeem, the redirect is the box saying no.
        val client = LocalPairing(HttpSend { LocalPairing.request(it) })
        assertEquals(LocalPairingError.UNAVAILABLE, assertFailsWith<LocalPairingException> { client.redeem(base.removePrefix("http://"), "K7M2-9QRT") }.error)
    }

    /** Not in Swift's tests: a box that never answers is given up on at the deadline, not at the read timeout. */
    @Test
    fun theRequestEndsAtItsDeadline() = withServer { base ->
        val started = System.nanoTime()
        assertFailsWith<IOException> { LocalPairing.request(HttpRequest("$base/silent", timeoutMs = 10_000, deadlineMs = 300)) }
        assertTrue(elapsedMs(started) < 3_000, "took ${elapsedMs(started)} ms")
    }

    /** Not in Swift's tests: cancelling the coroutine closes the connection at once. */
    @Test
    fun theRequestStopsWhenCancelled() = withServer { base ->
        var ended: Throwable? = null
        val job = launch(Dispatchers.Default) {
            try {
                LocalPairing.request(HttpRequest("$base/silent", timeoutMs = 10_000))
            } catch (e: Throwable) {
                ended = e
                throw e
            }
        }
        delay(300)
        val started = System.nanoTime()
        job.cancelAndJoin()
        assertTrue(elapsedMs(started) < 3_000, "took ${elapsedMs(started)} ms")
        assertTrue(job.isCancelled)
        assertTrue(ended is kotlinx.coroutines.CancellationException, "$ended")
    }

    /** Not in Swift's tests: a proxy the platform would choose is never used. */
    @Test
    fun theRequestUsesNoProxy() = withServer { base ->
        val before = ProxySelector.getDefault()
        var asked = 0
        // A proxy that is not there: going through it would fail.
        ProxySelector.setDefault(object : ProxySelector() {
            override fun select(uri: URI?): List<Proxy> {
                asked += 1
                return listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 9)))
            }

            override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {}
        })
        try {
            assertEquals(200, LocalPairing.request(HttpRequest("$base/big", timeoutMs = 5_000)).status)
            assertEquals(0, asked)
        } finally {
            ProxySelector.setDefault(before)
        }
    }

    /**
     * Not in Swift's tests: the app allows cleartext so the short code can
     * reach the box, and this is the one sender that may use it. Plain
     * HTTP goes only to a host the pairing guard calls local; FTW Cloud's
     * lookup and anything else go over HTTPS.
     */
    @Test
    fun plainHttpGoesOnlyToTheHomeNetwork() {
        for (url in listOf("http://example.com/x", "http://8.8.8.8/", "http://[2606:4700::1111]/", "http://cloud.ftw.energy/v1/offer")) {
            val e = assertFailsWith<IOException> { runBlocking { LocalPairing.request(HttpRequest(url, timeoutMs = 1_000)) } }
            assertTrue("home network" in (e.message ?: ""), url)
        }
    }

    /**
     * Not in Swift, and the iPhone lacks the check: a home-network name
     * that answers with an address off the home network gets nothing, not
     * the code and not the house password. Every address must be local,
     * and the connection goes to the one that was checked.
     */
    @Test
    fun aLocalNameThatAnswersWithAPublicAddressGetsNothing() = withServer { base ->
        val port = base.substringAfterLast(':').toInt()
        val asked = mutableListOf<String>()
        fun answering(vararg addresses: InetAddress) = LocalPairing.Resolver { host -> asked += host; addresses.toList() }

        // A .local name pointed at the internet: the unreachable sentence,
        // and nothing reached the box's port.
        val public = LocalPairing(HttpSend { LocalPairing.request(it, answering(InetAddress.getByName("93.184.216.34"))) })
        assertEquals(LocalPairingError.UNREACHABLE, assertFailsWith<LocalPairingException> { public.redeem("ftw.local:$port", "K7M2-9QRT", "house-secret") }.error)
        assertEquals(listOf("ftw.local"), asked)
        // One public address among local ones is enough to refuse; the
        // local one here is the test box, which hears nothing.
        val mixed = LocalPairing.Resolver { listOf(InetAddress.getByName("127.0.0.1"), InetAddress.getByName("8.8.8.8")) }
        for (resolver in listOf(mixed, answering(mapped(8, 8, 8, 8)), answering(InetAddress.getByName("2606:4700::1111")))) {
            val e = assertFailsWith<IOException> { LocalPairing.request(HttpRequest("http://box.home.arpa:$port/big", timeoutMs = 5_000), resolver) }
            assertTrue("home network" in (e.message ?: ""))
        }
        assertEquals(0, hits.get())
        // A local name that answers locally goes to the address it answered.
        assertEquals(200, LocalPairing.request(HttpRequest("http://box.local:$port/big", timeoutMs = 5_000), answering(InetAddress.getByName("127.0.0.1"))).status)
        assertEquals(1, hits.get())
    }

    /** Not in Swift: the address ranges, as bytes, IPv4-mapped IPv6 by its IPv4 half. */
    @Test
    fun onlyAHomeNetworkAddressIsLocal() {
        for (text in listOf("10.0.0.1", "127.0.0.1", "172.16.0.1", "172.31.255.254", "192.168.1.40", "169.254.3.4", "::1", "fd00::1", "fc00::1", "fe80::1")) {
            assertTrue(LocalPairing.localAddress(InetAddress.getByName(text).address), text)
        }
        assertTrue(LocalPairing.localAddress(mapped(192, 168, 1, 40).address))
        for (text in listOf("8.8.8.8", "172.32.0.1", "11.0.0.1", "100.64.0.1", "2606:4700::1111", "fec0::1", "::")) {
            assertFalse(LocalPairing.localAddress(InetAddress.getByName(text).address), text)
        }
        assertFalse(LocalPairing.localAddress(mapped(8, 8, 8, 8).address))
        assertFalse(LocalPairing.localAddress(ByteArray(5)))
    }

    /** `::ffff:a.b.c.d` kept as IPv6, as a resolver may hand it over; the JDK would turn the text into IPv4. */
    private fun mapped(a: Int, b: Int, c: Int, d: Int): InetAddress =
        Inet6Address.getByAddress(null, ByteArray(10) + byteArrayOf(-1, -1, a.toByte(), b.toByte(), c.toByte(), d.toByte()), null)

    private fun elapsedMs(since: Long): Long = (System.nanoTime() - since) / 1_000_000

    /** Requests the test box has answered. */
    private val hits = java.util.concurrent.atomic.AtomicInteger()

    /** A box on 127.0.0.1: a redirect, a long body, and one that never answers until the test ends. */
    private fun withServer(block: suspend kotlinx.coroutines.CoroutineScope.(String) -> Unit) {
        val release = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }
        server.createContext("/api/app-link/pairing") { ex ->
            ex.responseHeaders.add("Location", "http://example.com/")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        server.createContext("/big") { ex ->
            hits.incrementAndGet()
            val body = ByteArray(100_000) { 'x'.code.toByte() }
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/silent") { ex ->
            release.await(20, TimeUnit.SECONDS)
            ex.close()
        }
        server.start()
        try {
            runBlocking { block("http://127.0.0.1:${server.address.port}") }
        } finally {
            release.countDown()
            server.stop(0)
        }
    }
}

/** LocalPairingTests.swift's second suite: a typed code through PairModel to a home that streams. */
class LocalPairingFlowTests {
    @Test
    fun aNewPhoneOpensItsHomeFromATypedCode() = runTest {
        val world = ShellTests.World(this)
        val app = world.app()
        val model = PairModel(app, MemoryDefaults())
        val link = world.pairingURL
        val client = LocalPairing { HttpReply(200, """{"url":"$link"}""".encodeToByteArray()) }
        model.enterCode()
        model.code = "K7M2-9QRT"
        val t = task { model.connectCode(client) }
        world.run(1_000.0)
        t.value
        assertEquals(SessionPhase.STREAMING, app.site?.session?.phase)
        assertContentEquals(world.endpoint.staticKey.publicKey, app.sites.current()?.boxStaticKey)
        assertNull(model.message)
    }

    @Test
    fun aFailedCodeKeepsTheFormAndNeverStoresAHome() = runTest {
        val world = ShellTests.World(this)
        val app = world.app()
        val model = PairModel(app, MemoryDefaults())
        model.enterCode()
        model.code = "K7M2-9QRT"
        val client = LocalPairing { HttpReply(401, ByteArray(0)) }
        model.connectCode(client)
        assertTrue(model.stage == PairModel.Stage.ENTERING_CODE && model.needsPassword)
        assertTrue(!model.codeBusy && app.sites.all().isEmpty())
        model.password = "house-secret"
        model.cancel()
        assertTrue(model.password.isEmpty() && model.stage == PairModel.Stage.INTRO)
    }
}
