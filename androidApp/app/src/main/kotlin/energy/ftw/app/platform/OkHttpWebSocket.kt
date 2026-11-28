package energy.ftw.app.platform

import energy.ftw.kit.carrier.WebSocketConnection
import energy.ftw.kit.carrier.WebSocketEvents
import energy.ftw.kit.carrier.WebSocketFactory
import okhttp3.ConnectionSpec
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.TlsVersion
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.net.InetAddress
import java.net.ProtocolException
import java.net.Proxy
import java.net.Socket
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

/**
 * FTW Cloud's WebSocket over OkHttp, the twin of the iPhone's
 * `URLSessionWebSocket`. The rules are Core's `docs/protocol-cloud.md`
 * (App session, Frames, Numbers in one place):
 *
 * - Binary messages out, nothing else. A text message in goes to the
 *   carrier, which closes on it.
 * - No `Origin` header; the web app's origin is the one the service
 *   accepts from a browser.
 * - No compression. OkHttp offers `permessage-deflate` on every upgrade;
 *   [NoCompression] takes the offer out, and an answer that names an
 *   extension anyway fails the socket before it opens.
 * - The service pings every 15 s, which OkHttp answers. The read deadline
 *   is 45 s: [DeadlineSockets] keeps it on the socket after the upgrade,
 *   where OkHttp would wait for ever, so a path that died quietly closes.
 *   The write deadline is 10 s. The phone sends no pings of its own, as
 *   the iPhone's does not.
 * - TLS 1.3 alone and no proxy. Cleartext only where [cleartext] allows
 *   it: a debug build's local `ftwcloudd` and the tests.
 * - A close code comes through as the service sent it, at once; a socket
 *   that fails, or never opened, closes with 1006.
 *
 * Every event reaches the carrier through [deliver], the main thread in
 * the app, in the order OkHttp gave it; a socket that has been closed
 * delivers nothing more, so a late frame never reaches its successor.
 * Use it from the main thread.
 */
class OkHttpWebSocket private constructor(
    private val events: WebSocketEvents,
    private val deliver: Executor,
) : WebSocketConnection {
    private var socket: WebSocket? = null
    private var closed = false
    private var opened = false

    override fun send(data: ByteArray) {
        if (closed) return
        socket?.send(data.toByteString())
    }

    override fun close() {
        if (closed) return
        closed = true
        // An open socket closes cleanly, so the service frees the session at
        // once. One still dialling is called off, rather than left to finish
        // its upgrade for up to the dial's 30 s only to close then.
        if (opened) socket?.close(NORMAL, null) else socket?.cancel()
        socket = null
    }

    private fun didOpen() {
        if (closed || opened) return
        opened = true
        events.onOpen()
    }

    private fun didClose(code: Int, reason: String) {
        if (closed) return
        closed = true
        socket = null
        events.onClose(code, reason)
    }

    /** OkHttp's threads to [deliver], in order. */
    private inner class Listener : WebSocketListener() {
        private fun post(event: () -> Unit) = deliver.execute(event)

        override fun onOpen(webSocket: WebSocket, response: Response) = post { didOpen() }

        override fun onMessage(webSocket: WebSocket, text: String) = post {
            if (closed) return@post
            didOpen()
            events.onText(text)
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = post {
            if (closed) return@post
            didOpen()
            if (bytes.size > MAX_MESSAGE_BYTES) {
                // As URLSession's maximumMessageSize: the socket goes.
                webSocket.cancel()
                didClose(ABNORMAL, "")
                return@post
            }
            events.onBinary(bytes.toByteArray())
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            // Answer the close; the code the service sent is the one that counts.
            webSocket.close(NORMAL, null)
            post { didClose(code, reason) }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = post { didClose(code, reason) }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = post { didClose(ABNORMAL, "") }
    }

    /**
     * Takes OkHttp's `permessage-deflate` offer out of the upgrade, and
     * refuses an answer that turns an extension on anyway. An application
     * interceptor, since OkHttp runs no network interceptor for a socket.
     */
    internal object NoCompression : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val upgrade = request.header("Upgrade").equals("websocket", ignoreCase = true)
            val sent = if (upgrade) request.newBuilder().removeHeader(EXTENSIONS).build() else request
            val response = chain.proceed(sent)
            if (upgrade && response.header(EXTENSIONS) != null) {
                response.close()
                throw ProtocolException("the service turned on a WebSocket extension")
            }
            return response
        }
    }

    /**
     * Plain sockets whose read deadline survives the upgrade: OkHttp sets
     * no timeout (0) on a socket it hands to a WebSocket, and this keeps
     * [readDeadlineMs] there instead. Any byte resets it, the service's
     * ping too.
     */
    internal class DeadlineSockets(private val readDeadlineMs: Int) : SocketFactory() {
        private fun socket(): Socket = object : Socket() {
            override fun setSoTimeout(timeout: Int) {
                super.setSoTimeout(if (timeout == 0) readDeadlineMs else timeout)
            }
        }

        override fun createSocket(): Socket = socket()

        override fun createSocket(host: String, port: Int): Socket = socket().apply { connect(java.net.InetSocketAddress(host, port)) }

        override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket = socket().apply {
            bind(java.net.InetSocketAddress(localHost, localPort))
            connect(java.net.InetSocketAddress(host, port))
        }

        override fun createSocket(host: InetAddress, port: Int): Socket = socket().apply { connect(java.net.InetSocketAddress(host, port)) }

        override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket = socket().apply {
            bind(java.net.InetSocketAddress(localAddress, localPort))
            connect(java.net.InetSocketAddress(address, port))
        }
    }

    companion object {
        /** RFC 6455's normal closure, which the phone sends. */
        const val NORMAL: Int = 1000

        /** What a socket that failed, or never opened, closes with, as on iPhone. */
        const val ABNORMAL: Int = 1006

        /** The largest message taken, as the iPhone's `maximumMessageSize`. */
        const val MAX_MESSAGE_BYTES: Int = 1 shl 20

        /** Pings, read deadline, write deadline: 15 s, 45 s, 10 s (protocol-cloud.md). */
        const val READ_DEADLINE_MS: Int = 45_000
        const val WRITE_DEADLINE_MS: Long = 10_000

        /** As the iPhone's `timeoutIntervalForRequest`, for the dial and the upgrade. */
        const val DIAL_TIMEOUT_MS: Long = 30_000

        private const val EXTENSIONS = "Sec-WebSocket-Extensions"

        /**
         * The client FTW Cloud's sockets share. [cleartext] lets `ws://`
         * through, for a debug build's local service and the tests; the
         * app's own client takes TLS 1.3 alone.
         */
        fun client(cleartext: Boolean = false, readDeadlineMs: Int = READ_DEADLINE_MS): OkHttpClient {
            val tls13 = ConnectionSpec.Builder(ConnectionSpec.RESTRICTED_TLS).tlsVersions(TlsVersion.TLS_1_3).build()
            return OkHttpClient.Builder()
                .proxy(Proxy.NO_PROXY)
                .connectionSpecs(if (cleartext) listOf(tls13, ConnectionSpec.CLEARTEXT) else listOf(tls13))
                .socketFactory(DeadlineSockets(readDeadlineMs))
                .addInterceptor(NoCompression)
                .connectTimeout(DIAL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .readTimeout(DIAL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .writeTimeout(WRITE_DEADLINE_MS, TimeUnit.MILLISECONDS)
                .webSocketCloseTimeout(5, TimeUnit.SECONDS)
                .retryOnConnectionFailure(false)
                .followRedirects(false)
                .cache(null)
                .build()
        }

        /** Sockets on [client], each event through [deliver]. */
        fun factory(client: OkHttpClient, deliver: Executor): WebSocketFactory = WebSocketFactory { url, events ->
            val socket = OkHttpWebSocket(events, deliver)
            socket.socket = client.newWebSocket(Request.Builder().url(url.toString()).build(), socket.Listener())
            socket
        }
    }
}
