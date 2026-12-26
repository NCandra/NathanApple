package id.nathanapple.carmirror

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.security.MessageDigest
import java.util.Collections
import kotlin.concurrent.thread

/**
 * A small web server that shows the latest picture to anyone with the secret link.
 * [accepts] is given the address a visitor connected to, so mobile data can be refused.
 */
class LiveServer(
    port: Int,
    private val token: String,
    private val page: String,
    private val accepts: (InetAddress) -> Boolean,
    private val onAsked: () -> Unit,
) : Closeable {
    private val server = ServerSocket(port)
    private val clients = Collections.synchronizedSet(mutableSetOf<Socket>())
    private val lock = Object()
    private var frame: ByteArray? = null
    private var number = 0L

    @Volatile private var lastAsked: Long? = null

    val port: Int get() = server.localPort

    init {
        thread(name = "live-accept", isDaemon = true) {
            while (!server.isClosed) {
                val socket = try {
                    server.accept()
                } catch (e: SocketException) {
                    break // Closed.
                } catch (e: IOException) {
                    continue
                }
                if (clients.size >= MAX_CLIENTS || !accepts(socket.localAddress)) {
                    socket.close()
                } else {
                    clients += socket
                    thread(name = "live-client", isDaemon = true) { serve(socket) }
                }
            }
        }
    }

    /** True while someone has the page open. */
    fun watched(): Boolean = lastAsked?.let { System.nanoTime() - it < WATCHED_NS } ?: false

    fun publish(jpeg: ByteArray) = synchronized(lock) {
        frame = jpeg
        number++
        lock.notifyAll()
    }

    /** Forgets the last picture, so a later visitor isn't shown an old one. */
    fun clear() = synchronized(lock) { frame = null }

    private fun serve(socket: Socket) {
        try {
            socket.use {
                it.soTimeout = IDLE_MS
                it.tcpNoDelay = true
                val input = BufferedInputStream(it.getInputStream())
                val output = it.getOutputStream()
                while (!server.isClosed) respond(readRequest(input) ?: return, output)
            }
        } catch (e: IOException) {
            // The visitor left or stayed silent too long.
        } finally {
            clients -= socket
        }
    }

    private fun respond(target: String, output: OutputStream) {
        val path = target.substringBefore('?')
        val query = target.substringAfter('?', "").split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
        val allowed = MessageDigest.isEqual(query["k"].orEmpty().toByteArray(), token.toByteArray())
        when {
            !allowed -> send(output, "404 Not Found", "text/plain", "Not found".toByteArray())
            path == "/" -> send(output, "200 OK", "text/html; charset=utf-8", page.toByteArray())
            path == "/frame" -> {
                lastAsked = System.nanoTime()
                onAsked()
                val next = nextFrame(query["after"]?.toLongOrNull() ?: 0)
                if (next == null) {
                    send(output, "204 No Content", null, ByteArray(0))
                } else {
                    send(output, "200 OK", "image/jpeg", next.second, "X-Frame: ${next.first}\r\n")
                }
            }
            else -> send(output, "404 Not Found", "text/plain", "Not found".toByteArray())
        }
    }

    /** Waits a while for a picture newer than [after]; null if the screen hasn't changed. */
    private fun nextFrame(after: Long): Pair<Long, ByteArray>? = synchronized(lock) {
        val deadline = System.nanoTime() + WAIT_NS
        while (!server.isClosed) {
            frame?.let { if (number > after) return Pair(number, it) }
            val left = (deadline - System.nanoTime()) / 1_000_000
            if (left <= 0) break
            lock.wait(left)
        }
        null
    }

    private fun send(output: OutputStream, status: String, type: String?, body: ByteArray, extra: String = "") {
        val head = "HTTP/1.1 $status\r\n" +
            (type?.let { "Content-Type: $it\r\nContent-Length: ${body.size}\r\n" } ?: "") +
            "Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff\r\n$extra\r\n"
        output.write(head.toByteArray() + body)
        output.flush()
    }

    override fun close() {
        server.close()
        synchronized(lock) { lock.notifyAll() }
        synchronized(clients) { clients.toList() }.forEach { it.close() }
    }

    private companion object {
        const val MAX_CLIENTS = 8
        const val MAX_REQUEST = 16_384
        const val IDLE_MS = 15_000
        const val WAIT_NS = 4_000_000_000L
        const val WATCHED_NS = 8_000_000_000L

        /** Reads one GET request and returns its target, or null when the visitor is done or it isn't one. */
        fun readRequest(input: InputStream): String? {
            val text = StringBuilder()
            while (!text.endsWith("\r\n\r\n")) {
                val next = input.read()
                if (next < 0 || text.length >= MAX_REQUEST) return null
                text.append(next.toChar())
            }
            val parts = text.lineSequence().first().split(' ')
            return parts.getOrNull(1)?.takeIf { parts[0] == "GET" }
        }
    }
}
