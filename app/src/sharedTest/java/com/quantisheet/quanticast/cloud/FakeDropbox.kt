package com.quantisheet.quanticast.cloud

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * A stand-in for Dropbox: a tiny HTTP server that keeps upload sessions and files the way Dropbox's API describes them.
 * [trouble] can answer a request differently, or return a null answer to do the work and then hang up without saying so.
 */
class FakeDropbox(private val trouble: (Seen) -> Trouble? = { null }) : AutoCloseable {
    class Seen(val path: String, val arg: JSONObject, val body: ByteArray) { val text get() = String(body) }
    class Trouble(val answer: Pair<Int, String>?)

    val seen = CopyOnWriteArrayList<Seen>()
    /** What arrived, by its path in Dropbox. */
    val files = ConcurrentHashMap<String, ByteArray>()
    private val sessions = ConcurrentHashMap<String, ByteArrayOutputStream>()
    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val base = "http://127.0.0.1:${socket.localPort}"
    val hosts = Dropbox.Hosts(base, base, base)

    init { thread(isDaemon = true) { while (!socket.isClosed) try { val s = socket.accept(); thread(isDaemon = true) { s.use { runCatching { answer(it) } } } } catch (_: java.io.IOException) {} } }

    fun count(what: String) = seen.count { it.path.endsWith(what) }

    private fun answer(s: Socket) {
        val input = s.getInputStream().buffered()
        fun line() = buildString { while (true) { val b = input.read(); if (b < 0 || b == '\n'.code) break; if (b != '\r'.code) append(b.toChar()) } }
        val path = line().split(" ").getOrNull(1) ?: return
        val headers = generateSequence { line().ifEmpty { null } }.associate { it.substringBefore(":").lowercase() to it.substringAfter(":").trim() }
        val body = ByteArray(headers["content-length"]?.toInt() ?: 0); var n = 0
        while (n < body.size) { val r = input.read(body, n, body.size - n); if (r < 0) return; n += r }
        val got = Seen(path, JSONObject(headers["dropbox-api-arg"] ?: String(body).takeIf { it.startsWith("{") } ?: "{}"), body); seen += got
        val t = trouble(got)
        val (code, text) = t?.answer ?: work(got).also { if (t != null) return }
        val out = text.toByteArray()
        s.getOutputStream().apply { write("HTTP/1.1 $code X\r\nContent-Type: application/json\r\nContent-Length: ${out.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(out); flush() }
    }

    private fun work(r: Seen): Pair<Int, String> {
        fun lost(tag: String, nested: Boolean, more: String = "") = 409 to if (nested) """{"error_summary":"lookup_failed/$tag/..","error":{".tag":"lookup_failed","lookup_failed":{".tag":"$tag"$more}}}""" else """{"error_summary":"$tag/..","error":{".tag":"$tag"$more}}"""
        return when (r.path) {
            "/oauth2/token" -> if ("code=wrong" in r.text) 400 to """{"error":"invalid_grant"}""" else 200 to """{"access_token":"access","refresh_token":"refresh","expires_in":14400}"""
            "/2/users/get_current_account" -> 200 to """{"email":"jon@example.com","name":{"display_name":"Jon"},"root_info":{".tag":"user","root_namespace_id":"1","home_namespace_id":"1"}}"""
            "/2/files/list_folder" -> 200 to """{"entries":[{".tag":"folder","name":"Bids","path_display":"${r.arg.getString("path")}/Bids"},{".tag":"folder","name":"Meetings","path_display":"${r.arg.getString("path")}/Meetings"}],"has_more":false}"""
            "/2/files/create_folder_v2" -> r.arg.getString("path").let { 200 to """{"metadata":{"name":"${it.substringAfterLast('/')}","path_display":"$it"}}""" }
            "/2/files/get_metadata" -> files[r.arg.getString("path")]?.let { 200 to about(r.arg.getString("path"), it) } ?: (409 to """{"error_summary":"path/not_found/..","error":{".tag":"path","path":{".tag":"not_found"}}}""")
            "/2/files/upload_session/start" -> "s${sessions.size + 1}".let { sessions[it] = ByteArrayOutputStream().apply { write(r.body) }; 200 to """{"session_id":"$it"}""" }
            "/2/files/upload_session/append_v2", "/2/files/upload_session/finish" -> {
                val end = r.path.endsWith("finish"); val c = r.arg.getJSONObject("cursor")
                val s = sessions[c.getString("session_id")] ?: return lost("not_found", end)
                if (c.getLong("offset") != s.size().toLong()) return lost("incorrect_offset", end, ""","correct_offset":${s.size()}""")
                s.write(r.body)
                if (!end) return 200 to "null"
                sessions.remove(c.getString("session_id")); val to = r.arg.getJSONObject("commit").getString("path")
                files[to] = s.toByteArray(); 200 to about(to, s.toByteArray())
            }
            else -> 200 to "null"
        }
    }

    private fun about(path: String, b: ByteArray): String {
        val f = File.createTempFile("fake", null); try { f.writeBytes(b); return """{"name":"${path.substringAfterLast('/')}","path_display":"$path","size":${b.size},"content_hash":"${Dropbox.contentHash(f)}"}""" } finally { f.delete() }
    }

    override fun close() = socket.close()
}
