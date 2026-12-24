package com.quantisheet.quanticast.cloud

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** An answer from a service. */
internal class Reply(val code: Int, val text: String, private val from: String) {
    fun json() = try { JSONObject(text) } catch (e: JSONException) { throw CloudProblem.TryLater("$from sent an answer QuantiClip couldn't read.", e) }
    /** One text field of an error, or an empty string when it isn't there. */
    fun field(name: String) = try { JSONObject(text).optString(name) } catch (_: JSONException) { "" }
}

/** What a request sends. It can be written more than once, for a second try. */
internal class Body(val size: Long, val write: (OutputStream) -> Unit) {
    constructor(bytes: ByteArray) : this(bytes.size.toLong(), { it.write(bytes) })

    companion object {
        /** [count] bytes of [u]'s file from [offset], read as they are sent so a piece never sits in memory whole. */
        fun piece(u: Upload, offset: Long, count: Long) = Body(count) { out ->
            RandomAccessFile(u.file, "r").use { f ->
                f.seek(offset); val b = ByteArray(64 * 1024); var left = count
                while (left > 0) {
                    if (!u.keepGoing()) throw IOException("stopped")
                    val n = f.read(b, 0, minOf(left, b.size.toLong()).toInt())
                    if (n < 0) throw IOException("the recording got shorter")
                    out.write(b, 0, n); left -= n; u.moved(offset + count - left)
                }
            }
        }
    }
}

/** One HTTP request. A lost connection becomes [CloudProblem.TryLater]; every answer, good or bad, comes back as a [Reply]. */
internal fun http(from: String, method: String, url: String, headers: Map<String, String>, body: Body? = null, patience: Int = 60_000): Reply {
    try {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            // Redirects aren't followed, so a sign-in is never passed on to another address.
            c.requestMethod = method; c.connectTimeout = 20_000; c.readTimeout = patience; c.instanceFollowRedirects = false
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            if (body != null) { c.doOutput = true; c.setFixedLengthStreamingMode(body.size); c.outputStream.use { body.write(it) } }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            return Reply(code, stream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: "", from)
        } finally { c.disconnect() }
    } catch (e: IOException) { throw CloudProblem.TryLater("No connection to $from.", e) }
}

internal fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }

/** Adds what is written to [d] and keeps nothing. */
internal class DigestTo(private val d: MessageDigest) : OutputStream() {
    override fun write(b: Int) = d.update(b.toByte())
    override fun write(b: ByteArray, off: Int, len: Int) = d.update(b, off, len)
}

internal fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

/** Reads [f] once from start to end in pieces of [size] bytes; the last may be shorter. */
internal fun eachBlock(f: File, size: Int, use: (ByteArray, Int) -> Unit) {
    val b = ByteArray(size)
    f.inputStream().use { s -> while (true) { var n = 0; while (n < size) { val r = s.read(b, n, size - n); if (r < 0) break; n += r }; if (n > 0) use(b, n); if (n < size) break } }
}
