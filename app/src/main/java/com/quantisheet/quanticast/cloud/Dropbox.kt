package com.quantisheet.quanticast.cloud

import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Dropbox's HTTP API, only the calls QuantiClip needs. Sign-in happens on Dropbox's own page (OAuth with PKCE), so
 * QuantiClip never sees a password and the app holds no secret: the app key is public by design.
 */
class Dropbox(private val appKey: String, private val store: Store, private val hosts: Hosts = Hosts()) : Service {
    /** Where the lasting sign-in is kept between launches. */
    interface Store {
        var refreshToken: String?
        /** The account's root namespace when it belongs to a team with a shared team space, otherwise null. */
        var teamRoot: String?
    }

    data class Hosts(val api: String = "https://api.dropboxapi.com", val content: String = "https://content.dropboxapi.com", val web: String = "https://www.dropbox.com")

    override val name = "Dropbox"
    private var access: String? = null
    private var accessUntil = 0L

    // ---- Sign-in ----

    /**
     * Dropbox's sign-in page. Without a redirect address it ends by showing a code, which works on a TV too: the person signs
     * in on their phone and only the code comes back here. The code is useless without [verifier], which never leaves this device.
     */
    fun signInPage(verifier: String): String = "${hosts.web}/oauth2/authorize?" + form(
        "client_id" to appKey, "response_type" to "code", "code_challenge" to challenge(verifier), "code_challenge_method" to "S256",
        "token_access_type" to "offline",
    )

    /** Swaps the code from the sign-in page for lasting access. */
    @Synchronized fun finishSignIn(code: String, verifier: String) {
        val j = token("grant_type" to "authorization_code", "code" to code, "code_verifier" to verifier, "client_id" to appKey)
        store.teamRoot = null
        store.refreshToken = j.getString("refresh_token")
    }

    /** Ends QuantiClip's access at Dropbox too, not only on this phone. Forgets it here even when offline. */
    @Synchronized fun signOut() {
        try { if (store.refreshToken != null) request("${hosts.api}/2/auth/token/revoke", mapOf("Authorization" to "Bearer ${accessToken()}", "Content-Type" to "application/json"), Body(NOTHING)) } catch (_: CloudProblem) {}
        store.refreshToken = null; store.teamRoot = null; access = null
    }

    @Synchronized private fun accessToken(): String {
        access?.takeIf { System.currentTimeMillis() < accessUntil }?.let { return it }
        val refresh = store.refreshToken ?: throw CloudProblem.SignInAgain(SIGN_IN)
        token("grant_type" to "refresh_token", "refresh_token" to refresh, "client_id" to appKey)
        return access!!
    }

    @Synchronized private fun forget(token: String) { if (access == token) access = null }

    private fun token(vararg fields: Pair<String, String>): JSONObject {
        val r = request("${hosts.api}/oauth2/token", mapOf("Content-Type" to "application/x-www-form-urlencoded"), Body(form(*fields).toByteArray()))
        if (r.code == 400 || r.code == 401) throw CloudProblem.SignInAgain(SIGN_IN)
        if (r.code != 200) throw failure(r)
        return r.json().also {
            access = it.getString("access_token")
            // A minute early, so a token doesn't run out halfway through an upload.
            accessUntil = System.currentTimeMillis() + (it.optLong("expires_in", 14400) - 60) * 1000
        }
    }

    // ---- Files ----

    override fun account(): Account {
        val j = call("users/get_current_account", null, withRoot = false)
        val root = j.getJSONObject("root_info")
        val team = root.getString("root_namespace_id") != root.getString("home_namespace_id")
        store.teamRoot = if (team) root.getString("root_namespace_id") else null
        // In a team space the person's own folder sits beside the team's, and the top level is often closed to them.
        val home = if (team) root.optString("home_path") else ""
        return Account(j.optString("email").ifBlank { j.getJSONObject("name").getString("display_name") }, Folder("QuantiClip", "$home/QuantiClip"))
    }

    override fun folders(path: String): List<Folder> {
        val out = ArrayList<Folder>()
        var page = call("files/list_folder", JSONObject().put("path", path).put("limit", 1000))
        while (true) {
            val entries = page.getJSONArray("entries")
            for (i in 0 until entries.length()) {
                val e = entries.getJSONObject(i)
                if (e.getString(".tag") == "folder") out += Folder(e.getString("name"), e.optString("path_display").ifBlank { "$path/${e.getString("name")}" })
            }
            if (!page.optBoolean("has_more")) break
            page = call("files/list_folder/continue", JSONObject().put("cursor", page.getString("cursor")))
        }
        return out.sortedBy { it.name.lowercase() }
    }

    override fun createFolder(parent: String, name: String): Folder {
        val m = call("files/create_folder_v2", JSONObject().put("path", "$parent/$name").put("autorename", false)).getJSONObject("metadata")
        return Folder(m.getString("name"), m.optString("path_display").ifBlank { "$parent/$name" })
    }

    /**
     * Sends a recording in pieces through an upload session, then checks Dropbox's own checksum of it. Sending the same
     * recording to the same name twice leaves one copy, so it is safe to try again after a dropped connection.
     */
    override fun upload(u: Upload) {
        val size = u.file.length()
        var session = u.session; var offset = if (session == null) 0 else u.offset
        repeat(3) {
            val id = session ?: call("files/upload_session/start", JSONObject().put("close", false), Body(NONE)).getString("session_id").also { session = it; offset = 0; u.reached(it, 0) }
            try {
                // Carrying on from an earlier try: an empty piece costs nothing and gets the true mark if ours is off.
                if (it == 0 && u.session != null) call("files/upload_session/append_v2", JSONObject().put("cursor", cursor(id, offset)).put("close", false), Body(NONE))
                offset = inPieces(u, offset, size, id) { at, count ->
                    try { call("files/upload_session/append_v2", JSONObject().put("cursor", cursor(id, at)).put("close", false), Body.piece(u, at, count)); at + count }
                    catch (e: Moved) { e.offset }
                }
                val commit = JSONObject().put("path", "${u.folder}/${u.name}").put("mode", "add").put("autorename", true).put("mute", true).put("client_modified", utc(u.takenAt))
                val made = call("files/upload_session/finish", JSONObject().put("cursor", cursor(id, offset)).put("commit", commit), Body(NONE), patience = 300_000)
                if (made.optString("content_hash") != contentHash(u.file)) { u.reached(null, 0); throw CloudProblem.TryLater("Dropbox's copy didn't match, so it will be sent again.") }
                return
            } catch (e: Moved) { offset = e.offset; u.reached(id, offset) }
            catch (_: Gone) {
                // Too old, or already finished and only the answer got lost.
                if (alreadyThere(u, size)) return
                session = null; u.reached(null, 0)
            }
        }
        throw CloudProblem.TryLater("Dropbox lost its place in the upload.")
    }

    /** Dropbox has more, or less, of the file than we thought. */
    private class Moved(val offset: Long) : Exception()
    /** Dropbox no longer knows the upload session. */
    private class Gone : Exception()

    private fun cursor(session: String, offset: Long) = JSONObject().put("session_id", session).put("offset", offset)

    private fun alreadyThere(u: Upload, size: Long): Boolean {
        val m = try { call("files/get_metadata", JSONObject().put("path", "${u.folder}/${u.name}")) } catch (_: CloudProblem.Refused) { return false }
        return m.optLong("size") == size && m.optString("content_hash") == contentHash(u.file)
    }

    // ---- Plumbing ----

    private fun call(what: String, body: JSONObject?, withRoot: Boolean = true): JSONObject = authorized(withRoot) { auth ->
        request("${hosts.api}/2/$what", auth + ("Content-Type" to "application/json"), Body(body?.toString()?.toByteArray() ?: NOTHING))
    }.json()

    /** A call that carries file contents: its arguments go in a header. Appending answers with nothing. */
    private fun call(what: String, arg: JSONObject, content: Body, patience: Int = 60_000): JSONObject = authorized(true) { auth ->
        request("${hosts.content}/2/$what", auth + mapOf("Dropbox-API-Arg" to headerSafe(arg.toString()), "Content-Type" to "application/octet-stream"), content, patience)
    }.let { if (it.text.isBlank() || it.text == "null") JSONObject() else it.json() }

    /** Runs a request, once more with a new access token if Dropbox no longer takes the one in hand. */
    private fun authorized(withRoot: Boolean, send: (Map<String, String>) -> Reply): Reply {
        repeat(2) {
            val token = accessToken()
            val r = send(buildMap {
                put("Authorization", "Bearer $token")
                store.teamRoot?.takeIf { withRoot }?.let { put("Dropbox-API-Path-Root", JSONObject().put(".tag", "root").put("root", it).toString()) }
            })
            when {
                r.code == 200 -> return r
                r.code == 401 -> { if ("missing_scope" in r.text) throw CloudProblem.Refused("Dropbox didn't give QuantiClip permission for this."); forget(token) }
                // The person joined or left a team, so the root moved: look it up again.
                r.code == 422 && withRoot -> account()
                else -> { session(r); throw failure(r) }
            }
        }
        throw CloudProblem.SignInAgain(SIGN_IN)
    }

    /** Sorts out what Dropbox says about an upload session, which can be nested one level down. */
    private fun session(r: Reply) {
        if (r.code != 409) return
        val e = try { JSONObject(r.text).optJSONObject("error") } catch (_: org.json.JSONException) { null } ?: return
        val s = e.optJSONObject("lookup_failed") ?: e
        when (s.optString(".tag")) { "incorrect_offset" -> throw Moved(s.getLong("correct_offset")); "closed" -> throw Gone() }
        val why = r.field("error_summary")
        if (why.startsWith("not_found") || why.startsWith("lookup_failed/not_found")) throw Gone()
    }

    private fun failure(r: Reply): CloudProblem {
        val why = r.field("error_summary")
        return when {
            r.code == 429 || r.code >= 500 -> CloudProblem.TryLater("Dropbox is busy.")
            "too_many_write_operations" in why || "too_many_requests" in why -> CloudProblem.TryLater("Dropbox is busy.")
            "insufficient_space" in why -> CloudProblem.Refused("Your Dropbox is full.")
            "no_write_permission" in why || "access_denied" in why || "team_folder" in why -> CloudProblem.Refused("You can't add files to that Dropbox folder.")
            "not_found" in why -> CloudProblem.Refused("That Dropbox folder is gone.")
            "conflict" in why -> CloudProblem.Refused("Something with that name is already there.")
            "malformed_path" in why || "disallowed_name" in why -> CloudProblem.Refused("Dropbox doesn't allow that folder name.")
            else -> CloudProblem.Refused("Dropbox didn't accept this (${r.code}).")
        }
    }

    private fun request(url: String, headers: Map<String, String>, body: Body, patience: Int = 60_000) = http(name, "POST", url, headers, body, patience)

    companion object {
        const val SIGN_IN = "Sign in to Dropbox again to keep uploading."

        /** What a call that takes no arguments sends. */
        private val NOTHING = "null".toByteArray()
        private val NONE = ByteArray(0)

        /** Dropbox's checksum: the SHA-256 of the SHA-256s of every 4 MB. */
        fun contentHash(f: File): String {
            val all = MessageDigest.getInstance("SHA-256"); val one = MessageDigest.getInstance("SHA-256")
            eachBlock(f, 4 * 1024 * 1024) { b, n -> one.update(b, 0, n); all.update(one.digest()) }
            return all.digest().hex()
        }

        /** 43 to 128 unguessable characters, as PKCE asks. */
        fun secret(): String = url64(ByteArray(48).also { SecureRandom().nextBytes(it) })
        fun challenge(verifier: String): String = url64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
        private fun url64(b: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(b)

        /** HTTP headers carry plain ASCII only, so other letters go as JSON escapes. */
        fun headerSafe(json: String) = buildString { json.forEach { if (it.code in 0x20..0x7E) append(it) else append(String.format(Locale.US, "\\u%04x", it.code)) } }

        fun utc(ms: Long): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))

        private fun form(vararg f: Pair<String, String>) = f.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
    }
}
