package energy.ftw.app.platform

import energy.ftw.kit.carrier.WebSocketConnection
import energy.ftw.kit.carrier.WebSocketEvents
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.junit.After
import org.junit.Before
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * FTW Cloud's socket against OkHttp's mock server, on the JVM. The rules
 * are Core's docs/protocol-cloud.md; the twin is URLSessionWebSocket.swift,
 * which has no test of its own.
 */
class OkHttpWebSocketTest {
    private lateinit var server: MockWebServer

    /** The app's main thread, in a test: one thread, in order. */
    private val main = Executors.newSingleThreadExecutor { r -> Thread(r, "main").apply { isDaemon = true } }

    /** Every event the carrier saw, with the thread it came on. */
    private val seen = LinkedBlockingQueue<Pair<String, String>>()

    private val events = WebSocketEvents(
        onOpen = { seen += "open" to Thread.currentThread().name },
        onText = { seen += "text:$it" to Thread.currentThread().name },
        onBinary = { seen += "binary:${it.toByteString().hex()}" to Thread.currentThread().name },
        onClose = { code, reason -> seen += "close:$code:$reason" to Thread.currentThread().name },
    )

    /** The service's end of one socket. */
    private class Service : WebSocketListener() {
        val opened = CountDownLatch(1)
        var socket: WebSocket? = null
        val got = LinkedBlockingQueue<ByteString>()
        val texts = LinkedBlockingQueue<String>()

        override fun onOpen(webSocket: WebSocket, response: Response) {
            socket = webSocket
            opened.countDown()
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            got += bytes
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            texts += text
        }
    }

    @Before
    fun start() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun stop() {
        server.close()
        main.shutdownNow()
    }

    private fun url(): URI = URI(server.url("/v1/app?home=abc").toString().replaceFirst("http", "ws"))

    private fun dial(readDeadlineMs: Int = OkHttpWebSocket.READ_DEADLINE_MS, cleartext: Boolean = true): WebSocketConnection {
        val factory = OkHttpWebSocket.factory(OkHttpWebSocket.client(cleartext = cleartext, readDeadlineMs = readDeadlineMs), main)
        var socket: WebSocketConnection? = null
        // The factory is called on the main thread, as the carriers call it.
        main.submit { socket = factory.open(url(), events) }.get()
        return checkNotNull(socket)
    }

    private fun next(timeoutMs: Long = 5_000): String = checkNotNull(seen.poll(timeoutMs, TimeUnit.MILLISECONDS)) { "no event" }.first

    private fun upgrade(service: Service): MockResponse = MockResponse.Builder().webSocketUpgrade(service).build()

    @Test
    fun binaryGoesBothWaysWithNoOriginAndNoCompression() {
        val service = Service()
        server.enqueue(upgrade(service))
        val socket = dial()
        assertEquals("open", next())
        val request = server.takeRequest()
        assertNull(request.headers["Origin"])
        // OkHttp offers permessage-deflate on every upgrade; this one does not.
        assertNull(request.headers["Sec-WebSocket-Extensions"])
        assertEquals("/v1/app?home=abc", request.target)

        main.submit { socket.send(byteArrayOf(1, 6, 0, 0)) }.get()
        assertEquals("01060000", service.got.poll(5, TimeUnit.SECONDS)?.hex())
        assertTrue(service.texts.isEmpty())

        assertTrue(service.opened.await(5, TimeUnit.SECONDS))
        service.socket!!.send(byteArrayOf(9, 8).toByteString())
        assertEquals("binary:0908", next())
        // A text message is the carrier's to refuse.
        service.socket!!.send("hello")
        assertEquals("text:hello", next())
    }

    /** A service that turns compression on anyway never gets an open socket. */
    @Test
    fun anAnswerThatTurnsOnCompressionNeverOpens() {
        server.enqueue(MockResponse.Builder().webSocketUpgrade(Service()).addHeader("Sec-WebSocket-Extensions", "permessage-deflate").build())
        dial()
        assertEquals("close:1006:", next())
        assertNull(seen.poll(300, TimeUnit.MILLISECONDS))
    }

    /** The service's close codes reach the carrier unchanged: 4403 and 4421 carry meaning. */
    @Test
    fun closeCodesComeThroughAsSent() {
        for ((code, reason) in listOf(4403 to "", 4421 to "cloud-2.ftw.energy", 4503 to "30000", 1013 to "")) {
            val service = Service()
            server.enqueue(upgrade(service))
            dial()
            assertEquals("open", next())
            assertTrue(service.opened.await(5, TimeUnit.SECONDS))
            service.socket!!.close(code, reason)
            assertEquals("close:$code:$reason", next())
            assertNull(seen.poll(200, TimeUnit.MILLISECONDS), "one close only")
        }
    }

    @Test
    fun aSocketThatNeverOpensClosesWith1006() {
        // Refused at the upgrade.
        server.enqueue(MockResponse.Builder().code(403).build())
        dial()
        assertEquals("close:1006:", next())
        // Nobody there.
        server.close()
        dial()
        assertEquals("close:1006:", next())
        assertNull(seen.poll(200, TimeUnit.MILLISECONDS))
    }

    /** The app's own client takes TLS 1.3 alone, so FTW Cloud's socket can never go out in the clear. */
    @Test
    fun theAppsClientRefusesCleartext() {
        server.enqueue(upgrade(Service()))
        dial(cleartext = false)
        assertEquals("close:1006:", next())
        assertEquals(0, server.requestCount)
    }

    /** A path that goes quiet closes at the read deadline; one that speaks stays open. */
    @Test
    fun aQuietPathClosesAtTheReadDeadline() {
        val talking = Service()
        server.enqueue(upgrade(talking))
        dial(readDeadlineMs = 400)
        assertEquals("open", next())
        assertTrue(talking.opened.await(5, TimeUnit.SECONDS))
        repeat(8) {
            Thread.sleep(150)
            talking.socket!!.send(byteArrayOf(it.toByte()).toByteString())
            assertTrue(next().startsWith("binary:"))
        }

        val quiet = Service()
        server.enqueue(upgrade(quiet))
        dial(readDeadlineMs = 400)
        assertEquals("open", next())
        val started = System.nanoTime()
        assertEquals("close:1006:", next(3_000))
        val ms = (System.nanoTime() - started) / 1_000_000
        assertTrue(ms in 300..2_500, "closed after $ms ms")
    }

    @Test
    fun everyEventComesOnTheMainThreadInOrder() {
        val service = Service()
        server.enqueue(upgrade(service))
        dial()
        assertTrue(service.opened.await(5, TimeUnit.SECONDS))
        repeat(200) { service.socket!!.send(byteArrayOf((it shr 8).toByte(), it.toByte()).toByteString()) }
        service.socket!!.close(4408, "")
        val order = CopyOnWriteArrayList<String>()
        val threads = mutableSetOf<String>()
        repeat(202) {
            val (e, thread) = checkNotNull(seen.poll(5, TimeUnit.SECONDS))
            order += e
            threads += thread
        }
        assertEquals(listOf("open") + (0 until 200).map { "binary:%04x".format(it) } + "close:4408:", order)
        assertEquals(setOf("main"), threads)
    }

    /** Once the carrier closes a socket, nothing more of it reaches the carrier. */
    @Test
    fun aClosedSocketSaysNothingMore() {
        val service = Service()
        server.enqueue(upgrade(service))
        val socket = dial()
        assertEquals("open", next())
        assertTrue(service.opened.await(5, TimeUnit.SECONDS))
        main.submit { socket.close() }.get()
        service.socket!!.send(byteArrayOf(1).toByteString())
        service.socket!!.close(4400, "")
        assertNull(seen.poll(500, TimeUnit.MILLISECONDS))
        main.submit { socket.send(byteArrayOf(2)) }.get()
        assertNull(service.got.poll(200, TimeUnit.MILLISECONDS))
    }

    /** A socket closed while it still dials is called off at once, not left to its 30 s upgrade. */
    @Test
    fun closingWhileDiallingCallsTheDialOff() {
        java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { silent ->
            val factory = OkHttpWebSocket.factory(OkHttpWebSocket.client(cleartext = true), main)
            var socket: WebSocketConnection? = null
            main.submit { socket = factory.open(URI("ws://127.0.0.1:${silent.localPort}/v1/app"), events) }.get()
            // The upgrade arrives and is never answered.
            val accepted = silent.accept()
            accepted.soTimeout = 5_000
            val started = System.nanoTime()
            main.submit { checkNotNull(socket).close() }.get()
            val input = accepted.getInputStream()
            val ended = runCatching {
                while (input.read() >= 0) Unit
            }
            val ms = (System.nanoTime() - started) / 1_000_000
            assertTrue(ms < 2_000, "the dial lived on ${ms} ms (${ended.exceptionOrNull()})")
            assertTrue(ended.exceptionOrNull() !is java.net.SocketTimeoutException)
            // The carrier closed it, so it hears nothing more.
            assertNull(seen.poll(300, TimeUnit.MILLISECONDS))
            accepted.close()
        }
    }

    /** A message larger than the iPhone takes closes the socket. */
    @Test
    fun aMessageTooLargeClosesTheSocket() {
        val service = Service()
        server.enqueue(upgrade(service))
        dial()
        assertEquals("open", next())
        assertTrue(service.opened.await(5, TimeUnit.SECONDS))
        service.socket!!.send(ByteArray(OkHttpWebSocket.MAX_MESSAGE_BYTES + 1).toByteString())
        assertEquals("close:1006:", next())
        assertNotNull(service.socket)
    }
}
