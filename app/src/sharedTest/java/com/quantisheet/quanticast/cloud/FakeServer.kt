package com.quantisheet.quanticast.cloud

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** A tiny HTTP server on this device, for stand-ins of the services recordings go to. A null answer hangs up without a word. */
abstract class FakeServer : AutoCloseable {
    class Request(val method: String, val path: String, val headers: Map<String, String>, val body: ByteArray) { val text get() = String(body) }

    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val base = "http://127.0.0.1:${socket.localPort}"

    protected abstract fun answer(r: Request): Pair<Int, String>?

    init { thread(isDaemon = true) { while (!socket.isClosed) try { val s = socket.accept(); thread(isDaemon = true) { s.use { runCatching { serve(it) } } } } catch (_: java.io.IOException) {} } }

    private fun serve(s: Socket) {
        val input = s.getInputStream().buffered()
        fun line() = buildString { while (true) { val b = input.read(); if (b < 0 || b == '\n'.code) break; if (b != '\r'.code) append(b.toChar()) } }
        val first = line().split(" "); val path = first.getOrNull(1) ?: return
        val headers = generateSequence { line().ifEmpty { null } }.associate { it.substringBefore(":").lowercase() to it.substringAfter(":").trim() }
        val body = ByteArray(headers["content-length"]?.toInt() ?: 0); var n = 0
        while (n < body.size) { val r = input.read(body, n, body.size - n); if (r < 0) return; n += r }
        val (code, text) = answer(Request(first[0], path, headers, body)) ?: return
        val out = text.toByteArray()
        s.getOutputStream().apply { write("HTTP/1.1 $code X\r\nContent-Type: application/json\r\nContent-Length: ${out.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(out); flush() }
    }

    override fun close() = socket.close()
}
