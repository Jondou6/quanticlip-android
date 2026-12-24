package com.quantisheet.quanticast.cloud

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Base64

/** Box's API, only the calls QuantiClip needs. A folder's path here is its Box id, so renaming a folder doesn't break uploads. */
class Box(private val tokens: Tokens, private val hosts: Hosts = Hosts(), private val pause: Long = 3000) : Service {
    data class Hosts(val api: String = "https://api.box.com/2.0", val upload: String = "https://upload.box.com/api/2.0")

    override val name = "Box"

    override fun account(): Account {
        val label = call("GET", "/users/me?fields=login").getString("login")
        return Account(label, folders("").firstOrNull { it.name == "QuantiClip" } ?: createFolder("", "QuantiClip"))
    }

    override fun folders(path: String): List<Folder> {
        val out = ArrayList<Folder>(); var next = ""
        do {
            val page = call("GET", "/folders/${path.ifEmpty { ROOT }}/items?fields=name&usemarker=true&limit=1000" + if (next.isEmpty()) "" else "&marker=" + URLEncoder.encode(next, "UTF-8"))
            page.getJSONArray("entries").objects().filter { it.getString("type") == "folder" }.forEach { out += Folder(it.getString("name"), it.getString("id"), it.getString("name")) }
            next = if (page.isNull("next_marker")) "" else page.optString("next_marker")
        } while (next.isNotEmpty())
        return out.sortedBy { it.name.lowercase() }
    }

    override fun createFolder(parent: String, name: String): Folder {
        val made = call("POST", "/folders", JSONObject().put("name", name).put("parent", JSONObject().put("id", parent.ifEmpty { ROOT })))
        return Folder(made.getString("name"), made.getString("id"), made.getString("name"))
    }

    /**
     * Sends a recording and checks the SHA-1 Box worked out for it. Big ones go in pieces, whose size Box picks. Box keeps one
     * file per name: if the name is taken by this very recording it already arrived, and if by another, this one gets a number.
     */
    override fun upload(u: Upload) {
        val size = u.file.length(); val sum = sha1(u.file)
        if (size < SMALL) return whole(u, size, sum)
        var session = u.session
        repeat(3) {
            try {
                val at = session ?: begin(u, size, sum)?.also { session = it; u.reached(it, 0) } ?: return
                val piece = call("GET", at).getLong("part_size")
                val parts = parts(at)
                var from = 0L; while (from < size) from += parts[from]?.getLong("size") ?: break
                inPieces(u, from, size, at, piece) { offset, count -> parts[offset] = piece(at, u, offset, count, size); offset + count }
                if (commit(at, u, parts, sum)) return
            } catch (_: Gone) {}
            // Too old, or already finished and only the answer got lost: starting again finds out which.
            session = null; u.reached(null, 0)
        }
        throw CloudProblem.TryLater("Box lost its place in the upload.")
    }

    /** Box no longer knows the upload session. */
    private class Gone : Exception()

    /** Starts an upload in pieces and returns its address, or null when Box already has this recording. */
    private fun begin(u: Upload, size: Long, sum: String): String? = named(u, sum) { name ->
        send("POST", "${hosts.upload}/files/upload_sessions", JSONObject().put("folder_id", u.folder.ifEmpty { ROOT }).put("file_size", size).put("file_name", name))
    }?.getJSONObject("session_endpoints")?.getString("upload_part")?.also {
        // The sign-in goes along with every piece, so only to Box itself.
        val at = URI(it); if (!it.startsWith(hosts.upload) && !(at.scheme == "https" && at.host.orEmpty().endsWith(".box.com"))) throw CloudProblem.TryLater("Box sent an address QuantiClip doesn't know.")
    }

    /** Runs [make] with the recording's name, then with a number added while other files have that name. Null when Box has it already. */
    private fun named(u: Upload, sum: String, make: (String) -> Reply): JSONObject? {
        for (n in 1..NAMES) {
            val r = make(numbered(u.name, n))
            if (r.code != 409) return read(r)
            if (sumOf(conflict(r) ?: throw failure(r)) == sum) return null
        }
        throw CloudProblem.Refused("That Box folder has too many files with the same name.")
    }

    /** The id of the file that already has the name, which Box gives as one object or as a list. */
    private fun conflict(r: Reply): String? = try {
        val c = JSONObject(r.text).getJSONObject("context_info").get("conflicts")
        (if (c is JSONArray) c.getJSONObject(0) else c as? JSONObject)?.optString("id")?.ifEmpty { null }
    } catch (_: JSONException) { null }

    private fun sumOf(id: String) = try { call("GET", "/files/$id?fields=sha1").optString("sha1") } catch (_: CloudProblem.Refused) { "" }

    /** The pieces Box has, by where they start. */
    private fun parts(at: String): HashMap<Long, JSONObject> {
        val out = HashMap<Long, JSONObject>(); var seen = 0
        while (true) {
            val page = call("GET", "$at/parts?limit=1000&offset=$seen"); val some = page.getJSONArray("entries").objects()
            some.forEach { out[it.getLong("offset")] = it }; seen += some.size
            if (some.isEmpty() || seen >= page.optInt("total_count")) return out
        }
    }

    private fun piece(at: String, u: Upload, offset: Long, count: Long, size: Long): JSONObject {
        val d = MessageDigest.getInstance("SHA-1"); Body.piece(u.quiet(), offset, count).write(DigestTo(d))
        val r = tokens.signed { http(name, "PUT", at, it + mapOf("Digest" to digest(d.digest()), "Content-Range" to "bytes $offset-${offset + count - 1}/$size", "Content-Type" to "application/octet-stream"), Body.piece(u, offset, count)) }
        // The piece is there after all, or was damaged on the way: the next try asks Box what it has.
        if (r.code == 409 || r.code == 412) throw CloudProblem.TryLater("Box didn't take a piece of the recording.")
        return read(r, inSession = true).getJSONObject("part")
    }

    /** Puts the pieces together. False when Box says the name was taken meanwhile, so it has to go up under another. */
    private fun commit(at: String, u: Upload, parts: Map<Long, JSONObject>, sum: String): Boolean {
        val list = JSONArray(); parts.toSortedMap().values.forEach { p -> list.put(JSONObject().put("part_id", p.getString("part_id")).put("offset", p.getLong("offset")).put("size", p.getLong("size")).put("sha1", p.getString("sha1"))) }
        val body = JSONObject().put("parts", list).put("attributes", JSONObject().put("content_modified_at", Dropbox.utc(u.takenAt)))
        val digest = digest(sum.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
        repeat(60) {
            if (!u.keepGoing()) throw CloudProblem.TryLater("stopped")
            val r = send("POST", "$at/commit", body, mapOf("Digest" to digest), patience = 300_000)
            when {
                r.code == 409 -> return false
                // Box is still putting the pieces together, or hasn't noticed the last one yet.
                r.code == 202 || r.field("code") == "parts_mismatch" -> Thread.sleep(pause)
                else -> { check(u, read(r, inSession = true), sum); return true }
            }
        }
        throw CloudProblem.TryLater("Box is still working on the recording.")
    }

    private fun whole(u: Upload, size: Long, sum: String) {
        val edge = "quanticlip" + Dropbox.secret().take(24)
        named(u, sum) { name ->
            val about = JSONObject().put("name", name).put("parent", JSONObject().put("id", u.folder.ifEmpty { ROOT })).put("content_modified_at", Dropbox.utc(u.takenAt))
            val head = "--$edge\r\nContent-Disposition: form-data; name=\"attributes\"\r\nContent-Type: application/json\r\n\r\n$about\r\n--$edge\r\nContent-Disposition: form-data; name=\"file\"; filename=\"recording.mp4\"\r\nContent-Type: video/mp4\r\n\r\n".toByteArray()
            val foot = "\r\n--$edge--\r\n".toByteArray(); val file = Body.piece(u, 0, size)
            tokens.signed { http(name, "POST", "${hosts.upload}/files/content", it + mapOf("Content-Type" to "multipart/form-data; boundary=$edge", "Content-MD5" to sum), Body(head.size + size + foot.size) { out -> out.write(head); file.write(out); out.write(foot) }, 300_000) }
        }?.let { check(u, it, sum) }
    }

    private fun check(u: Upload, made: JSONObject, sum: String) {
        if (made.getJSONArray("entries").getJSONObject(0).optString("sha1") != sum) { u.reached(null, 0); throw CloudProblem.TryLater("Box's copy didn't match, so it will be sent again.") }
    }

    // ---- Plumbing ----

    private fun call(method: String, path: String, body: JSONObject? = null): JSONObject = read(send(method, if (path.startsWith("/")) hosts.api + path else path, body), inSession = "/upload_sessions/" in path)

    private fun send(method: String, url: String, body: JSONObject? = null, more: Map<String, String> = emptyMap(), patience: Int = 60_000) =
        tokens.signed { http(name, method, url, it + more + if (body != null) mapOf("Content-Type" to "application/json") else emptyMap(), body?.let { b -> Body(b.toString().toByteArray()) }, patience) }

    private fun read(r: Reply, inSession: Boolean = false): JSONObject {
        if (r.code in 200..201) return r.json()
        if (inSession && (r.code == 404 || r.code == 410)) throw Gone()
        throw failure(r)
    }

    private fun failure(r: Reply): CloudProblem {
        val why = r.field("code")
        return when {
            r.code == 429 || r.code >= 500 -> CloudProblem.TryLater("Box is busy.")
            why == "storage_limit_exceeded" -> CloudProblem.Refused("Your Box is full.")
            why == "file_size_limit_exceeded" || r.code == 413 -> CloudProblem.Refused("That recording is bigger than your Box plan allows for one file.")
            r.code == 403 -> CloudProblem.Refused("You can't add files to that Box folder.")
            r.code == 404 -> CloudProblem.Refused("That Box folder is gone.")
            r.code == 409 -> CloudProblem.Refused("Something with that name is already there.")
            else -> CloudProblem.Refused("Box didn't accept this (${r.code}).")
        }
    }

    companion object {
        /** Box's name for the top level. */
        private const val ROOT = "0"
        /** Box takes files in pieces only from 20 MB. */
        const val SMALL = 20L * 1024 * 1024

        fun sha1(f: File): String { val d = MessageDigest.getInstance("SHA-1"); eachBlock(f, 1 shl 20) { b, n -> d.update(b, 0, n) }; return d.digest().hex() }
        private fun digest(b: ByteArray) = "sha=" + Base64.getEncoder().encodeToString(b)
    }
}
