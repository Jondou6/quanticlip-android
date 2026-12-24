package com.quantisheet.quanticast.cloud

import org.json.JSONException
import org.json.JSONObject
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Locale

/** Lasting access to a service: a short-lived [token], the [renewal] that gets the next one, and the account's own [host] if it has one. */
data class Access(val token: String, val renewal: String, val until: Long, val host: String = "") {
    fun text(): String = JSONObject().put("token", token).put("renewal", renewal).put("until", until).put("host", host).toString()

    companion object {
        fun of(text: String): Access? = try { JSONObject(text).run { Access(getString("token"), getString("renewal"), getLong("until"), getString("host")) } } catch (_: JSONException) { null }
    }
}

/**
 * Signing in to Box and ShareFile. Their access needs a secret that an app can't keep, so a small service of ours holds it
 * (the `connect` folder). The person signs in on Box's or ShareFile's own page in a browser, on this device or on a phone,
 * and the service hands the result to this device once. Recordings never go through it.
 */
class Connector(private val at: String) {
    /** One sign-in. The browser only sees the SHA-256 of [secret], so seeing the address isn't enough to pick up the result. */
    inner class SignIn(place: Place) {
        internal val secret = Dropbox.secret().take(43)
        private val id = Dropbox.challenge(secret)
        val page = "$at/${place.id}/$id"
        /** The browser shows the same number, so the person knows they are connecting this device and not someone else's. */
        val number: String = ByteBuffer.wrap(MessageDigest.getInstance("SHA-256").digest(secret.toByteArray())).int.toUInt().rem(1_000_000u).toString().padStart(6, '0').let { "${it.take(3)} ${it.drop(3)}" }
    }

    /** The result of [s], or null while the person is still signing in. */
    fun ask(s: SignIn): Access? {
        val r = post("wait", "secret" to s.secret)
        return when (r.code) { 200 -> read(r, r.json().optString("host")); 202 -> null; else -> throw CloudProblem.TryLater("The sign-in service is busy.") }
    }

    /** Box takes each renewal only once, so the caller has to keep the answer before using it. */
    fun renew(place: Place, a: Access): Access {
        val r = post("${place.id}/refresh", "refresh_token" to a.renewal, "host" to a.host)
        return when (r.code) { 200 -> read(r, a.host); 401 -> throw CloudProblem.SignInAgain(signInAgain(place.label)); else -> throw CloudProblem.TryLater("The sign-in service is busy.") }
    }

    /** Ends the access at Box too. ShareFile has no such call; its access runs out by itself. */
    fun end(place: Place, a: Access) { if (place == Place.Box) post("box/revoke", "token" to a.token) }

    private fun read(r: Reply, host: String): Access = r.json().let {
        // A minute early, so a token doesn't run out halfway through an upload.
        Access(it.getString("access_token"), it.getString("refresh_token"), System.currentTimeMillis() + (it.getLong("expires_in") - 60) * 1000, host)
    }

    private fun post(path: String, vararg f: Pair<String, String>) =
        http("the sign-in service", "POST", "$at/$path", mapOf("Content-Type" to "application/json"), Body(JSONObject(f.toMap()).toString().toByteArray()))
}

internal fun signInAgain(name: String) = "Sign in to $name again to keep uploading."

/** Keeps one service's [Access] fresh, and signs its requests with it. */
class Tokens(private val place: Place, private val connector: Connector, private val load: () -> Access?, private val save: (Access?) -> Unit) {
    val host: String get() = now().host

    private fun now() = load() ?: throw CloudProblem.SignInAgain(signInAgain(place.label))

    @Synchronized private fun fresh(): Access {
        val a = now()
        return if (System.currentTimeMillis() < a.until) a else connector.renew(place, a).also(save)
    }
    @Synchronized private fun expire(token: String) { load()?.takeIf { it.token == token }?.let { save(it.copy(until = 0)) } }

    /** Forgets the sign-in here even when offline. */
    @Synchronized fun end() { try { if (load() != null) connector.end(place, fresh()) } catch (_: CloudProblem) {}; save(null) }

    /** Runs a request, once more with a new token if the service no longer takes the one in hand. */
    internal fun signed(send: (Map<String, String>) -> Reply): Reply {
        repeat(2) {
            val token = fresh().token
            val r = send(mapOf("Authorization" to "Bearer $token", "Accept" to "application/json"))
            if (r.code != 401) return r
            expire(token)
        }
        throw CloudProblem.SignInAgain(signInAgain(place.label))
    }
}

/** [name], or "name (2)", "name (3)" and so on, for services that don't make room for a second file by themselves. */
internal fun numbered(name: String, n: Int) = if (n == 1) name else name.substringBeforeLast('.') + " ($n)" + name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
internal const val NAMES = 50

internal val Place.id get() = name.lowercase(Locale.ROOT)
