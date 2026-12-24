package com.quantisheet.quanticast.core

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import com.quantisheet.quanticast.cloud.Cloud
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Everything the app shows: recordings, the guide being made, and messages. One per app. */
object Store {
    data class Recording(val file: File, val seconds: Double, val bytes: Long, val at: Long) { val name: String get() = file.nameWithoutExtension }
    data class Step(val id: String = UUID.randomUUID().toString(), val text: String = "", val width: Int, val height: Int, val x: Double? = null, val y: Double? = null, val version: Int = 0)
    enum class Tab { Record, Snap, Guide }

    var tab by mutableStateOf(Tab.Record)
    var recordings by mutableStateOf<List<Recording>>(emptyList()); private set
    var problem by mutableStateOf<String?>(null)
    var note by mutableStateOf<String?>(null)
    var opened by mutableStateOf<Recording?>(null)
    var title by mutableStateOf("")
    val steps = mutableStateListOf<Step>()
    var mic by mutableStateOf(true)

    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val known = HashMap<String, Recording>()
    private var openNext: String? = null

    fun init(c: Context) {
        if (::app.isInitialized) return
        app = c.applicationContext
        mic = prefs(app).getBoolean("mic", true)
        loadGuide()
        Cloud.init(app)
    }

    fun prefs(c: Context): SharedPreferences = c.getSharedPreferences("quanticlip", Context.MODE_PRIVATE)
    fun recordingsDir(c: Context) = File(c.filesDir, "Recordings").apply { mkdirs() }
    private val guideDir get() = File(app.filesDir, "guide").apply { mkdirs() }
    fun picture(s: Step) = File(guideDir, s.id + ".png")

    fun setMicOn(on: Boolean) { mic = on; prefs(app).edit().putBoolean("mic", on).apply() }

    /** Finds recordings. One cut off by a crash or a full device is repaired here, the same way as on Windows. */
    fun refresh() {
        if (!::app.isInitialized) return // an upload can finish without the app ever being opened
        val dir = recordingsDir(app); val busy = Live.busyFile?.path
        scope.launch {
            val list = withContext(Dispatchers.IO) {
                (dir.listFiles() ?: emptyArray()).filter { it.extension == "mp4" && it.path != busy && it.path !in MovieWriter.writing }.mapNotNull { f ->
                    val key = f.path + ":" + f.length() + ":" + f.lastModified()
                    known[key]?.let { return@mapNotNull it }
                    when (Native.finish(f.path)) { 2 -> { f.delete(); return@mapNotNull null } }
                    val secs = Movie.length(f) ?: return@mapNotNull null
                    Recording(f, secs, f.length(), f.lastModified()).also { known[f.path + ":" + f.length() + ":" + f.lastModified()] = it }
                }.sortedByDescending { it.at }
            }
            recordings = list
            Cloud.saw(list)
            // A recording that just ended opens by itself, ready to trim or share.
            openNext?.let { path -> list.firstOrNull { it.file.path == path }?.let { tab = Tab.Record; opened = it; openNext = null } }
        }
    }

    /** Says how a recording ended, and opens it. */
    fun arrived(r: ScreenRecorder.Result) {
        when (r) {
            is ScreenRecorder.Result.Failed -> problem = r.why
            ScreenRecorder.Result.Nothing -> problem = "Nothing was recorded. Tap Record, then Start, and stop it from the notification when you're done."
            is ScreenRecorder.Result.Saved -> { openNext = r.file.path; Cloud.open(r.file) }
        }
        refresh()
    }

    fun delete(f: File) { if (!f.delete()) problem = "That couldn't be deleted." else Cloud.deleted(f); refresh() }

    // ---- sharing and saving

    fun uri(f: File): Uri = FileProvider.getUriForFile(app, app.packageName + ".files", f)

    fun share(c: Context, f: File, type: String) {
        Cloud.spare(f)
        val i = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri(f)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        c.startActivity(Intent.createChooser(i, null))
    }

    /** Writes [data] to a new file that can be shared, then shares it. */
    fun share(c: Context, data: ByteArray, name: String, type: String) {
        val dir = File(app.cacheDir, "share").apply { mkdirs() }
        val f = File(dir, name)
        try { f.writeBytes(data) } catch (e: Exception) { problem = "The file couldn't be made. Check that this device has room."; return }
        share(c, f, type)
    }

    fun shareImage(c: Context, b: Bitmap) = scope.launch {
        val d = withContext(Dispatchers.Default) { java.io.ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray() }
        share(c, d, Files.stamp("Screenshot") + ".png", "image/png")
    }

    /** Copies a recording into the phone's gallery, under Movies, QuantiClip. */
    fun saveToGallery(f: File) = scope.launch {
        Cloud.spare(f)
        val ok = withContext(Dispatchers.IO) {
            runCatching {
                val r = app.contentResolver
                val v = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, f.name); put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/QuantiClip"); put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val u = r.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v) ?: return@runCatching false
                r.openOutputStream(u)!!.use { o -> f.inputStream().use { it.copyTo(o) } }
                r.update(u, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null); true
            }.getOrDefault(false)
        }
        if (ok) note = "Saved to your gallery" else problem = "It couldn't be saved to your gallery. Check that this device has room."
    }

    fun saveImageToGallery(b: Bitmap) = scope.launch {
        val ok = withContext(Dispatchers.IO) {
            runCatching {
                val r = app.contentResolver
                val v = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, Files.stamp("Screenshot") + ".png"); put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/QuantiClip"); put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val u = r.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v) ?: return@runCatching false
                r.openOutputStream(u)!!.use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
                r.update(u, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null); true
            }.getOrDefault(false)
        }
        if (ok) note = "Saved to your gallery" else problem = "It couldn't be saved to your gallery."
    }

    // ---- the guide being made; pictures are kept as files, the rest as JSON

    fun addStep(b: Bitmap) {
        val s = Step(width = b.width, height = b.height)
        File(guideDir, s.id + ".png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        steps.add(s)
    }

    fun replacePicture(id: String, b: Bitmap) {
        val k = steps.indexOfFirst { it.id == id }; if (k < 0) return
        val s = steps[k]
        File(guideDir, s.id + ".png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val sameSize = b.width == s.width && b.height == s.height
        steps[k] = s.copy(width = b.width, height = b.height, x = if (sameSize) s.x else null, y = if (sameSize) s.y else null, version = s.version + 1)
        saveGuide()
    }

    fun removeStep(i: Int) { val s = steps.removeAt(i); File(guideDir, s.id + ".png").delete(); saveGuide() }

    fun clearGuide() { steps.forEach { File(guideDir, it.id + ".png").delete() }; steps.clear(); title = ""; saveGuide() }

    fun saveGuide() {
        val a = JSONArray(); steps.forEach { s -> a.put(JSONObject().put("id", s.id).put("text", s.text).put("w", s.width).put("h", s.height).apply { if (s.x != null && s.y != null) { put("x", s.x); put("y", s.y) } }) }
        val d = JSONObject().put("title", title).put("steps", a).toString()
        runCatching { val t = File(guideDir, "guide.json.tmp"); t.writeText(d); t.renameTo(File(guideDir, "guide.json")) }
    }

    private fun loadGuide() {
        val j = runCatching { JSONObject(File(guideDir, "guide.json").readText()) }.getOrNull() ?: return
        title = j.optString("title")
        val a = j.optJSONArray("steps") ?: return
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i); val id = o.getString("id")
            if (!File(guideDir, "$id.png").exists()) continue
            steps.add(Step(id, o.optString("text"), o.getInt("w"), o.getInt("h"), if (o.has("x")) o.getDouble("x") else null, if (o.has("y")) o.getDouble("y") else null))
        }
    }
}
