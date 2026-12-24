package com.quantisheet.quanticast.cloud

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.net.URISyntaxException
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * QuantiLink through its integration API (v1). A person connects with an access key they make in QuantiLink, so uploads
 * are theirs in the audit log, folder permissions apply, and revoking the key there cuts QuantiClip off.
 *
 * A folder's path here is "space" or "space/folder" in QuantiLink's own ids, so renaming a folder doesn't break uploads.
 */
class QuantiLink(private val server: String, private val key: String) : Service {
    override val name = "QuantiLink"

    override fun account(): Account {
        val label = call("GET", "/api/v1/me").getString("email")
        val places = folders("")
        val space = places.firstOrNull { it.name == MINE } ?: places.firstOrNull() ?: throw CloudProblem.Refused("This QuantiLink account has no folder you can add files to.")
        val home = folders(space.path).firstOrNull { it.name == "QuantiClip" } ?: createFolder(space.path, "QuantiClip")
        return Account(label, home.copy(shown = "${space.name} / ${home.name}"))
    }

    override fun folders(path: String): List<Folder> {
        if (path.isEmpty()) {
            val a = call("GET", "/api/v1/destinations").getJSONArray("destinations")
            return a.objects().filter { it.optBoolean("canUpload") }.map { Folder(it.getString("name"), it.getString("id")) }
        }
        val a = call("GET", "/api/v1/folders?" + place(path)).getJSONArray("folders")
        return a.objects().map { Folder(it.getString("name"), path.substringBefore('/') + "/" + it.getString("id")) }.sortedBy { it.name.lowercase() }
    }

    override fun createFolder(parent: String, name: String): Folder {
        val space = parent.substringBefore('/'); val inside = parent.substringAfter('/', "")
        val args = JSONArray().put(space).put(inside.ifEmpty { JSONObject.NULL }).put(name)
        val made = call("POST", "/api/rpc", json("method" to "createFolder", "args" to args), JSON).getJSONObject("result")
        return Folder(made.getString("name"), "$space/${made.getString("id")}")
    }

    /**
     * Sends a recording in pieces through QuantiLink's resumable uploads, then checks the SHA-256 it reports. QuantiLink
     * compares contents, so sending the same recording to the same name twice leaves one copy.
     */
    override fun upload(u: Upload) {
        val size = u.file.length()
        var session = u.session; var offset = if (session == null) 0 else u.offset
        repeat(3) {
            try {
                val id = session ?: call("POST", "/api/upload/session", json("space" to u.folder.substringBefore('/'), "parent" to u.folder.substringAfter('/', "").ifEmpty { null }, "path" to u.name, "name" to u.name, "size" to size, "mime" to "video/mp4"), JSON)
                    .getString("id").also { session = it; offset = 0; u.reached(it, 0) }
                // Carrying on from an earlier try: ask how much arrived.
                if (it == 0 && u.session != null) offset = call("GET", "/api/upload/session/$id").getLong("offset")
                offset = inPieces(u, offset, size, id) { at, count -> piece(id, u, at, count) }
                val made = call("POST", "/api/upload/session/$id/finish", json(), JSON, patience = 300_000).getJSONObject("result")
                val sum = call("GET", "/api/v1/files/${enc(made.getString("id"))}").getJSONObject("file").optString("sha256")
                if (sum != sha256(u.file)) { u.reached(null, 0); throw CloudProblem.TryLater("QuantiLink's copy didn't match, so it will be sent again.") }
                return
            } catch (_: Gone) {
                // Expired, or already finished and only the answer got lost.
                if (alreadyThere(u, size)) return
                session = null; u.reached(null, 0)
            }
        }
        throw CloudProblem.TryLater("QuantiLink lost its place in the upload.")
    }

    /** QuantiLink no longer knows the upload session. */
    private class Gone : Exception()

    /** Sends one piece and returns where QuantiLink wants to carry on, which is elsewhere after a lost answer. */
    private fun piece(id: String, u: Upload, at: Long, count: Long): Long {
        val r = request("PUT", "/api/upload/session/$id?offset=$at", Body.piece(u, at, count), "application/octet-stream")
        return if (r.code == 409) r.json().getLong("offset") else read(r, inSession = true).getLong("offset")
    }

    private fun alreadyThere(u: Upload, size: Long): Boolean {
        val f = call("GET", "/api/v1/folders?" + place(u.folder)).getJSONArray("files").objects().firstOrNull { it.optString("name") == u.name } ?: return false
        return f.optLong("size") == size && f.optString("sha256") == sha256(u.file)
    }

    private fun place(path: String) = "space=" + enc(path.substringBefore('/')) + path.substringAfter('/', "").let { if (it.isEmpty()) "" else "&parent=" + enc(it) }

    private fun json(vararg f: Pair<String, Any?>) = Body(JSONObject().apply { f.forEach { (k, v) -> put(k, v ?: JSONObject.NULL) } }.toString().toByteArray())

    private fun call(method: String, path: String, body: Body? = null, type: String? = null, patience: Int = 60_000): JSONObject = read(request(method, path, body, type, patience), inSession = "/upload/session/" in path)

    private fun request(method: String, path: String, body: Body? = null, type: String? = null, patience: Int = 60_000) =
        http(name, method, server + path, buildMap { put("Authorization", "Bearer $key"); put("Accept", "application/json"); put("X-QuantiLink-Source", "QuantiClip"); if (type != null) put("Content-Type", type) }, body, patience)

    private fun read(r: Reply, inSession: Boolean = false): JSONObject {
        if (r.code == 200) return r.json()
        if (inSession && r.code == 404) throw Gone()
        // QuantiLink writes its errors to be shown to people as they are.
        val said = r.field("error").take(160)
        throw when {
            r.code == 401 -> CloudProblem.SignInAgain(SIGN_IN)
            r.code == 507 -> CloudProblem.Refused(said.ifBlank { "Your QuantiLink storage is full." })
            r.code == 429 || r.code >= 500 -> CloudProblem.TryLater("QuantiLink is busy.")
            else -> CloudProblem.Refused(said.ifBlank { "That address didn't answer like QuantiLink (${r.code})." })
        }
    }

    companion object {
        const val HOME = "https://consensusportal.com"
        const val SIGN_IN = "Your QuantiLink key no longer works. Connect again with a new one."
        /** What QuantiLink calls a person's own space. */
        private const val MINE = "My files"

        /** Tidies a typed address to "https://host", or null if it can't be one. The key is only ever sent over https. */
        fun address(typed: String): String? {
            val t = typed.trim().let { if ("://" in it) it else "https://$it" }
            val u = try { URI(t) } catch (_: URISyntaxException) { return null }
            if (!u.scheme.equals("https", ignoreCase = true) || u.host == null || u.userInfo != null) return null
            return "https://" + u.host.lowercase() + if (u.port > 0) ":${u.port}" else ""
        }

        private const val JSON = "application/json"

        fun sha256(f: File): String { val d = MessageDigest.getInstance("SHA-256"); eachBlock(f, 1 shl 20) { b, n -> d.update(b, 0, n) }; return d.digest().hex() }

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
    }
}
