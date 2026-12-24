package com.quantisheet.quanticast.cloud

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A stand-in for Dropbox: it keeps upload sessions and files the way Dropbox's API describes them.
 * [trouble] can answer a request differently, or return a null answer to do the work and then hang up without saying so.
 */
class FakeDropbox(private val trouble: (Seen) -> Trouble? = { null }) : FakeServer() {
    class Seen(val path: String, val arg: JSONObject, val body: ByteArray) { val text get() = String(body) }
    class Trouble(val answer: Pair<Int, String>?)

    val seen = CopyOnWriteArrayList<Seen>()
    /** What arrived, by its path in Dropbox. */
    val files = ConcurrentHashMap<String, ByteArray>()
    private val sessions = ConcurrentHashMap<String, ByteArrayOutputStream>()
    val hosts = Dropbox.Hosts(base, base, base)

    fun count(what: String) = seen.count { it.path.endsWith(what) }

    override fun answer(r: Request): Pair<Int, String>? {
        val got = Seen(r.path, JSONObject(r.headers["dropbox-api-arg"] ?: r.text.takeIf { it.startsWith("{") } ?: "{}"), r.body); seen += got
        val t = trouble(got) ?: return work(got)
        return t.answer.also { if (it == null) work(got) }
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
}
