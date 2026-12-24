package com.quantisheet.quanticast.cloud

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Base64
import java.util.TreeMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A stand-in for our sign-in service, Box and ShareFile, which keeps upload sessions and files the way their documentation
 * describes them. [trouble] can answer a request itself, or return [LOST] to do the work and then hang up without saying so.
 */
class FakeOffice(private val trouble: (Request) -> Pair<Int, String>? = { null }) : FakeServer() {
    val seen = CopyOnWriteArrayList<Request>()
    /** What arrived, by folder and name, such as "7/Recording 1.mp4". */
    val files = ConcurrentHashMap<String, ByteArray>()
    /** Set once the person has finished in the browser. */
    @Volatile var approved: Place? = null
    /** The one access token that works, and the one renewal. */
    @Volatile var token = "T1"; @Volatile var renewal = "R1"
    /** ShareFile's finished uploads carry no checksum when this is false, and its files get theirs after a few looks. */
    @Volatile var promptly = true
    private var looks = 0

    private class Session(val name: String, val size: Long, val commit: String = "") { val parts = TreeMap<Long, ByteArray>() }
    private val sessions = ConcurrentHashMap<String, Session>()

    fun count(what: String) = seen.count { what in it.path }

    @Synchronized override fun answer(r: Request): Pair<Int, String>? {
        seen += r
        val t = trouble(r) ?: return work(r)
        return if (t == LOST) { work(r); null } else t
    }

    private fun work(r: Request): Pair<Int, String> {
        val path = r.path.substringBefore('?'); val j = if (r.text.startsWith("{")) JSONObject(r.text) else JSONObject()
        val q = r.path.substringAfter('?', "").split('&').associate { URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }
        when (path) {
            "/wait" -> return approved?.let { 200 to """{"service":"${it.id}",${tokens()}${if (it == Place.ShareFile) ""","host":"consensus.sharefile.com"""" else ""}}""" } ?: (202 to """{"waiting":true}""")
            "/box/refresh", "/sharefile/refresh" -> {
                if (j.getString("refresh_token") != renewal) return 401 to """{"error":"signed out"}"""
                token += "+"; renewal += "+"; return 200 to "{${tokens()}}"
            }
            "/box/revoke" -> { token = ""; renewal = ""; return 200 to "{}" }
            "/sf-chunk" -> return chunk(q, r.body)
            "/sf-finish" -> {
                val s = sessions.remove(q["id"]) ?: return 200 to """{"error":true,"errorMessage":"Upload not found","errorCode":605}"""
                val b = s.parts.values.fold(ByteArray(0)) { a, p -> a + p }; files[s.name] = b
                return 200 to """{"error":false,"value":[{"id":"${id(s.name)}","size":"${b.size}"${if (promptly) ""","md5":"${sum("MD5", b)}"""" else ""}}]}"""
            }
        }
        if (r.headers["authorization"] != "Bearer $token") return 401 to "{}"
        return if (path.startsWith("/sf/")) shareFile(r, path.removePrefix("/sf/v3"), q, j) else box(r, path.removePrefix("/2.0").removePrefix("/up"), j)
    }

    private fun tokens() = """"access_token":"$token","refresh_token":"$renewal","expires_in":3600"""

    // ---- Box ----

    private fun box(r: Request, path: String, j: JSONObject): Pair<Int, String> {
        val session = Regex("/files/upload_sessions/(\\w+)(/\\w+)?").matchEntire(path)
        return when {
            path == "/users/me" -> 200 to """{"type":"user","login":"jon@example.com"}"""
            path.startsWith("/folders/") -> 200 to """{"entries":[{"type":"folder","id":"8","name":"Meetings"},{"type":"file","id":"9","name":"notes.txt"}],"next_marker":null}"""
            path == "/folders" -> 201 to """{"type":"folder","id":"7","name":"${j.getString("name")}"}"""
            path == "/files/upload_sessions" -> {
                val to = "${j.getString("folder_id")}/${j.getString("file_name")}"
                if (files.containsKey(to)) return taken(to, list = true)
                val n = "S${sessions.size + 1}"; sessions[n] = Session(to, j.getLong("file_size"))
                201 to """{"id":"$n","part_size":$PART,"session_endpoints":{"upload_part":"$base/up/files/upload_sessions/$n"}}"""
            }
            path == "/files/content" -> {
                // Latin-1 keeps every byte as one letter, so the two parts can be cut out as text.
                val all = String(r.body, Charsets.ISO_8859_1); val edge = "--" + r.headers["content-type"]!!.substringAfter("boundary=")
                val (about, file) = all.split("$edge\r\n").drop(1).map { it.substringAfter("\r\n\r\n") }
                val a = JSONObject(about); val to = "${a.getJSONObject("parent").getString("id")}/${a.getString("name")}"
                if (files.containsKey(to)) return taken(to, list = false)
                val b = file.substringBefore("\r\n$edge--").toByteArray(Charsets.ISO_8859_1)
                if (sum("SHA-1", b) != r.headers["content-md5"]) return 400 to """{"code":"bad_digest"}"""
                files[to] = b; 201 to made(b)
            }
            session != null -> {
                val (n, what) = session.destructured; val s = sessions[n] ?: return 404 to """{"code":"not_found"}"""
                when {
                    what == "/parts" -> 200 to JSONObject().put("total_count", s.parts.size).put("entries", JSONArray(s.parts.map { (at, b) -> part(at, b) })).toString()
                    what == "/commit" -> {
                        val b = s.parts.values.fold(ByteArray(0)) { a, p -> a + p }
                        if (r.headers["digest"] != digest(b) || b.size.toLong() != s.size) return 400 to """{"code":"parts_mismatch"}"""
                        if (files.containsKey(s.name)) return taken(s.name, list = false)
                        sessions.remove(n); files[s.name] = b; 201 to made(b)
                    }
                    r.method == "PUT" -> {
                        val at = r.headers["content-range"]!!.substringAfter(' ').substringBefore('-').toLong()
                        if (r.headers["digest"] != digest(r.body)) return 412 to """{"code":"sha_mismatch"}"""
                        if (s.parts.containsKey(at) || at % PART != 0L) return 409 to """{"code":"range_overlaps_existing_part"}"""
                        s.parts[at] = r.body; 200 to JSONObject().put("part", part(at, r.body)).toString()
                    }
                    else -> 200 to """{"id":"$n","part_size":$PART}"""
                }
            }
            path.startsWith("/files/") -> files.entries.first { id(it.key) == path.removePrefix("/files/") }.let { 200 to """{"id":"${id(it.key)}","sha1":"${sum("SHA-1", it.value)}"}""" }
            else -> 404 to "{}"
        }
    }

    private fun taken(name: String, list: Boolean): Pair<Int, String> { val c = """{"type":"file","id":"${id(name)}"}"""; return 409 to """{"code":"item_name_in_use","context_info":{"conflicts":${if (list) "[$c]" else c}}}""" }
    private fun made(b: ByteArray) = """{"total_count":1,"entries":[{"type":"file","sha1":"${sum("SHA-1", b)}"}]}"""
    private fun part(at: Long, b: ByteArray) = JSONObject().put("part_id", "P$at").put("offset", at).put("size", b.size).put("sha1", sum("SHA-1", b))
    private fun digest(b: ByteArray) = "sha=" + Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest(b))

    // ---- ShareFile ----

    private fun shareFile(r: Request, path: String, q: Map<String, String>, j: JSONObject): Pair<Int, String> {
        val (id, what) = Regex("/Items\\((.+?)\\)(/\\w+)?").matchEntire(path)?.destructured ?: return if (path == "/Users") 200 to """{"Email":"jon@example.com"}""" else 404 to "{}"
        fun about(name: String): String { val b = files[name]!!; return """{"Id":"${id(name)}","FileSizeBytes":${b.size}${if (promptly || ++looks > 2) ""","Hash":"${sum("MD5", b)}"""" else ""}}""" }
        return when (what) {
            "/Children" -> 200 to if (id == "allshared") """{"value":[{"odata.type":"ShareFile.Api.Models.Folder","Id":"fo-bids","Name":"Bids"}]}"""
                else if ("page=2" in r.path) """{"value":[{"odata.type":"ShareFile.Api.Models.Folder","Id":"fo-meetings","Name":"Meetings"}]}"""
                else """{"value":[{"odata.type":"ShareFile.Api.Models.File","Id":"fi1","Name":"notes.txt"}],"odata.nextLink":"$base/sf/v3$path?page=2"}"""
            "/Folder" -> 200 to """{"Id":"fo-new","Name":"${j.getString("Name")}"}"""
            "/ByPath" -> (id + q["path"]).let { if (files.containsKey(it)) 200 to about(it) else 404 to """{"code":"NotFound"}""" }
            "/Upload2" -> "U${sessions.size + 1}".let { n -> sessions[n] = Session("$id/${j.getString("FileName")}", j.getLong("FileSize")); 200 to """{"Method":"Threaded","ChunkUri":"$base/sf-chunk?id=$n","FinishUri":"$base/sf-finish?id=$n"}""" }
            "" -> if (id == "home") 200 to """{"Id":"fo-home","Name":"Personal Folders"}""" else 200 to about(files.keys.first { id(it) == id })
            else -> 404 to "{}"
        }
    }

    private fun chunk(q: Map<String, String>, b: ByteArray): Pair<Int, String> {
        val s = sessions[q["id"]] ?: return 200 to "ERROR: upload not found"
        if (sum("MD5", b) != q["hash"] || q["index"]!!.toLong() * PIECE != q["byteOffset"]!!.toLong()) return 200 to """{"error":true,"errorMessage":"bad chunk"}"""
        s.parts[q["byteOffset"]!!.toLong()] = b; return 200 to """{"error":false}"""
    }

    private fun id(name: String) = "f" + name.hashCode().toUInt()

    companion object {
        /** An answer to give for [trouble]: the work gets done, but nobody hears about it. */
        val LOST = 0 to ""
        /** The size of the pieces this Box asks for, different from QuantiClip's own. */
        const val PART = 6_000_000L
        fun sum(how: String, b: ByteArray) = MessageDigest.getInstance(how).digest(b).hex()
    }
}
