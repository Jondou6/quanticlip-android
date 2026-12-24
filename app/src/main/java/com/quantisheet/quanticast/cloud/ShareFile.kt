package com.quantisheet.quanticast.cloud

import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest

/** ShareFile's API, only the calls QuantiClip needs. A folder's path here is its ShareFile id, so renaming a folder doesn't break uploads. */
class ShareFile(private val tokens: Tokens, private val site: (host: String) -> String = { "https://$it" }, private val pause: Long = 3000) : Service {
    override val name = "ShareFile"
    private val api get() = site(tokens.host) + "/sf/v3"

    override fun account(): Account {
        val me = call("GET", "/Users")
        val label = me.optString("Email").ifEmpty { me.optString("Username") }.ifEmpty { "Signed in" }
        val top = folders("").firstOrNull() ?: throw CloudProblem.Refused("This ShareFile account has no folder you can add files to.")
        val home = folders(top.path).firstOrNull { it.name == "QuantiClip" } ?: createFolder(top.path, "QuantiClip")
        return Account(label, home.copy(shown = "${top.name} / ${home.name}"))
    }

    /** The top level is the person's own folder, which clients of a company may not have, and then the shared ones. */
    override fun folders(path: String): List<Folder> {
        if (path.isNotEmpty()) return children(path)
        val own = try { call("GET", "/Items(home)?\$select=Id,Name").let { Folder(it.getString("Name"), it.getString("Id")) } } catch (_: CloudProblem.Refused) { null }
        val shared = try { children("allshared") } catch (e: CloudProblem.Refused) { if (own == null) throw e else emptyList() }
        return listOfNotNull(own) + shared.filter { it.path != own?.path }
    }

    private fun children(id: String): List<Folder> {
        val out = ArrayList<Folder>(); val base = api
        var next = "$base/Items(${enc(id)})/Children?\$select=Id,Name,odata.type"
        while (next.startsWith(base)) {
            val page = read(send("GET", next))
            page.getJSONArray("value").objects().filter { it.optString("odata.type").endsWith(".Folder") }.forEach { out += Folder(it.getString("Name"), it.getString("Id")) }
            next = page.optString("odata.nextLink")
        }
        return out.sortedBy { it.name.lowercase() }
    }

    override fun createFolder(parent: String, name: String): Folder {
        val made = call("POST", "/Items(${enc(parent)})/Folder?overwrite=false&passthrough=false", JSONObject().put("Name", name).put("Description", ""))
        return Folder(made.getString("Name"), made.getString("Id"))
    }

    /**
     * Sends a recording in pieces, then checks the MD5 ShareFile worked out for it. If the name is taken by this very recording
     * it already arrived, and if by another, this one gets a number.
     */
    override fun upload(u: Upload) {
        val size = u.file.length(); val sum = md5(u.file)
        var session = u.session; var from = if (session == null) 0 else u.offset
        repeat(3) {
            // An upload carried on from an earlier try may be too old, and ShareFile doesn't say so in a way we could tell.
            val carriedOn = session != null
            val s = session ?: begin(u, size, sum)?.also { session = it; from = 0; u.reached(it, 0) } ?: return
            val to = JSONObject(s)
            try {
                inPieces(u, from, size, s) { offset, count -> piece(to.getString("chunk"), u, offset, count); offset + count }
                val made = answer(http(name, "POST", to.getString("finish"), emptyMap(), Body(ByteArray(0)), 300_000))
                val said = made?.optJSONArray("value")?.optJSONObject(0)
                check(u, said?.optString("md5").orEmpty(), said?.optString("id").orEmpty(), sum)
                return
            } catch (e: Unhappy) {
                if (!carriedOn) throw e.problem
            }
            session = null; u.reached(null, 0)
        }
        throw CloudProblem.TryLater("ShareFile lost its place in the upload.")
    }

    /** The upload address answered with a failure. */
    private class Unhappy(val problem: CloudProblem) : Exception()

    /** Starts an upload and returns where the pieces go, or null when ShareFile already has this recording. */
    private fun begin(u: Upload, size: Long, sum: String): String? {
        val name = (1..NAMES).map { numbered(u.name, it) }.firstOrNull { n ->
            val there = existing(u.folder, n)
            if (there != null && there.optLong("FileSizeBytes") == size) {
                val hash = there.optString("Hash")
                if (hash.equals(sum, ignoreCase = true)) return null
                // Same size but no checksum yet: probably this one, just finished. Wait for ShareFile to say.
                if (hash.isEmpty()) throw CloudProblem.TryLater("ShareFile is still checking the recording.")
            }
            there == null
        } ?: throw CloudProblem.Refused("That ShareFile folder has too many files with the same name.")
        val taken = Dropbox.utc(u.takenAt)
        val made = call("POST", "/Items(${enc(u.folder)})/Upload2", JSONObject().put("Method", "threaded").put("Raw", true).put("FileName", name).put("FileSize", size)
            .put("Overwrite", false).put("ThreadCount", 1).put("Tool", "QuantiClip").put("ClientCreatedDate", taken).put("ClientModifiedDate", taken))
        val chunk = made.getString("ChunkUri"); val finish = made.getString("FinishUri")
        // These can be on a company's own server, so any address goes as long as it's encrypted. The sign-in isn't sent there.
        if (!secure(chunk) || !secure(finish)) throw CloudProblem.Refused("This ShareFile account's storage doesn't use a secure connection.")
        return JSONObject().put("chunk", chunk).put("finish", finish).toString()
    }

    private fun secure(url: String) = url.startsWith("https://") || url.startsWith(site(tokens.host))

    private fun existing(folder: String, name: String): JSONObject? {
        val r = send("GET", "$api/Items(${enc(folder)})/ByPath?path=${enc("/$name")}&\$select=Id,Hash,FileSizeBytes")
        return if (r.code == 404) null else read(r)
    }

    private fun piece(to: String, u: Upload, offset: Long, count: Long) {
        val d = MessageDigest.getInstance("MD5"); Body.piece(u.quiet(), offset, count).write(DigestTo(d))
        val url = "$to${if ('?' in to) '&' else '?'}index=${offset / PIECE}&byteOffset=$offset&hash=${d.digest().hex()}&fmt=json"
        answer(http(name, "POST", url, mapOf("Content-Type" to "application/octet-stream"), Body.piece(u, offset, count)))
    }

    /** What an upload address said. It can report trouble with a 200, as JSON or as text starting with ERROR. */
    private fun answer(r: Reply): JSONObject? {
        val j = try { JSONObject(r.text) } catch (_: JSONException) { null }
        if (r.code == 200 && j?.optBoolean("error") != true && !r.text.trimStart().startsWith("ERROR", ignoreCase = true)) return j
        throw Unhappy(CloudProblem.TryLater("ShareFile couldn't take the recording just now."))
    }

    /** The finished upload may report its checksum itself; if not, ask for the file until ShareFile has worked it out. */
    private fun check(u: Upload, said: String, id: String, sum: String) {
        var hash = said; var tries = 0
        while (hash.isEmpty() && id.isNotEmpty() && tries++ < 10) { if (tries > 1) Thread.sleep(pause); if (!u.keepGoing()) break; hash = call("GET", "/Items(${enc(id)})?\$select=Id,Hash").optString("Hash") }
        if (hash.equals(sum, ignoreCase = true)) return
        // Starting again looks at what is there first, so a copy that did arrive isn't sent twice.
        u.reached(null, 0)
        throw CloudProblem.TryLater(if (hash.isEmpty()) "ShareFile is still checking the recording." else "ShareFile's copy didn't match, so it will be sent again.")
    }

    // ---- Plumbing ----

    private fun call(method: String, path: String, body: JSONObject? = null) = read(send(method, api + path, body))

    private fun send(method: String, url: String, body: JSONObject? = null) =
        tokens.signed { http(name, method, url, it + if (body != null) mapOf("Content-Type" to "application/json") else emptyMap(), body?.let { b -> Body(b.toString().toByteArray()) }) }

    private fun read(r: Reply): JSONObject {
        if (r.code in 200..201) return r.json()
        throw when {
            r.code == 429 || r.code >= 500 -> CloudProblem.TryLater("ShareFile is busy.")
            r.code == 403 -> CloudProblem.Refused("You can't add files to that ShareFile folder.")
            r.code == 404 -> CloudProblem.Refused("That ShareFile folder is gone.")
            r.code == 409 -> CloudProblem.Refused("Something with that name is already there.")
            else -> CloudProblem.Refused("ShareFile didn't accept this (${r.code}).")
        }
    }

    companion object {
        fun md5(f: File): String { val d = MessageDigest.getInstance("MD5"); eachBlock(f, 1 shl 20) { b, n -> d.update(b, 0, n) }; return d.digest().hex() }
        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    }
}
