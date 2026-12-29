package com.quantisheet.quanticast.core

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import java.io.File

/**
 * Records the whole screen, the sound of other apps (those that allow it) and the microphone into one file.
 * Everything already written survives a crash; [stop] ends it cleanly.
 */
class ScreenRecorder(
    private val context: Context,
    private val projection: MediaProjection,
    private val folder: File,
    private val mic: Boolean,
    private val sound: Boolean,
    private val quality: Quality,
    private val ended: (Result) -> Unit,
) {
    sealed class Result {
        data class Saved(val file: File) : Result()
        data object Nothing : Result()
        data class Failed(val why: String, val file: File?) : Result()
    }

    lateinit var file: File; private set
    private lateinit var writer: MovieWriter
    private var display: VirtualDisplay? = null
    private val thread = HandlerThread("QuantiClip recorder").apply { start() }
    private val handler = Handler(thread.looper)
    @Volatile private var running = false
    @Volatile private var stopping = false
    @Volatile private var reason: String? = null
    private var audioThread: Thread? = null

    private val callback = object : MediaProjection.Callback() {
        override fun onStop() { stop(null) } // the system's own Stop, or the screen was locked
    }

    /** Throws with a sentence for people if it can't start. */
    fun start() {
        folder.mkdirs()
        val (sw, sh, dpi) = screen()
        file = Files.free(folder, Files.stamp("Recording"))
        writer = try {
            val (w, h) = Plan.encodedSize(sw, sh)
            MovieWriter(file, w, h, 30, quality, sound, surfaceInput = true)
        } catch (e: Exception) {
            Log.w(TAG, "full size failed, trying smaller", e)
            val (w, h) = Plan.encodedSize(sw, sh, 1280, 720)
            MovieWriter(file, w, h, 30, quality, sound, surfaceInput = true)
        }
        projection.registerCallback(callback, handler)
        display = projection.createVirtualDisplay("QuantiClip", writer.width, writer.height, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, writer.surface, null, handler)
        running = true
        writer.begin()
        if (sound) audioThread = Thread({ listen() }, "QuantiClip sound").apply { priority = Thread.MAX_PRIORITY; start() }
        handler.postDelayed(object : Runnable {
            override fun run() {
                if (!running) return
                writer.failure?.let { return stop("The recording stopped early. Everything up to now was saved. ($it)") }
                if (folder.usableSpace in 1 until (300L shl 20)) return stop("This device is almost full, so recording stopped. Everything up to now was saved.")
                handler.postDelayed(this, 3000)
            }
        }, 3000)
    }

    private fun screen(): Triple<Int, Int, Int> {
        val dpi = context.resources.displayMetrics.densityDpi
        if (Build.VERSION.SDK_INT >= 30) {
            val b = context.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
            return Triple(b.width(), b.height(), dpi)
        }
        val m = DisplayMetrics()
        @Suppress("DEPRECATION") context.getSystemService(DisplayManager::class.java).getDisplay(android.view.Display.DEFAULT_DISPLAY).getRealMetrics(m)
        return Triple(m.widthPixels, m.heightPixels, dpi)
    }

    @SuppressLint("MissingPermission") // only started when RECORD_AUDIO is granted
    private fun listen() {
        val rate = MovieWriter.RATE
        val chunk = 1024
        val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(4096)
        fun format(mask: Int) = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(mask).build()
        val micRec = if (!mic) null else runCatching {
            AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.MIC).setAudioFormat(format(AudioFormat.CHANNEL_IN_MONO)).setBufferSizeInBytes(minBuf * 4).build()
                .takeIf { it.state == AudioRecord.STATE_INITIALIZED }
        }.getOrNull()
        val appRec = runCatching {
            val c = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA).addMatchingUsage(AudioAttributes.USAGE_GAME).addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build()
            AudioRecord.Builder().setAudioFormat(format(AudioFormat.CHANNEL_IN_STEREO)).setBufferSizeInBytes(minBuf * 4).setAudioPlaybackCaptureConfig(c).build()
                .takeIf { it.state == AudioRecord.STATE_INITIALIZED }
        }.getOrNull()
        val primary = micRec ?: appRec ?: return
        val second = if (primary === micRec) appRec else null
        val monoPrimary = primary === micRec
        try {
            primary.startRecording(); second?.startRecording()
            val a = ShortArray(chunk * 2); val b = ShortArray(chunk * 2); val out = ByteArray(chunk * 4)
            var frame0Us = -1L; var clock: SoundClock? = null; var read = 0L; var chunks = 0
            val ts = AudioTimestamp(); val silence = ByteArray(rate * 2 * 4)
            while (running) {
                val want = if (monoPrimary) chunk else chunk * 2
                var got = 0
                while (got < want && running) { val n = primary.read(a, got, want - got); if (n <= 0) break; got += n }
                if (got < want) break
                if (frame0Us < 0) {
                    frame0Us = if (primary.getTimestamp(ts, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS) (ts.nanoTime - ts.framePosition * 1_000_000_000L / rate) / 1000
                    else System.nanoTime() / 1000 - chunk * 1_000_000L / rate
                    clock = SoundClock(rate, frame0Us)
                }
                val sc = clock!!
                if (monoPrimary) for (i in chunk - 1 downTo 0) { a[2 * i + 1] = a[i]; a[2 * i] = a[i] }
                if (second != null) { val n = second.read(b, 0, chunk * 2, AudioRecord.READ_NON_BLOCKING); for (i in 0 until maxOf(0, n)) a[i] = (a[i] + b[i]).coerceIn(-32768, 32767).toShort() }
                for (i in 0 until chunk * 2) { val s = a[i].toInt(); out[2 * i] = s.toByte(); out[2 * i + 1] = (s shr 8).toByte() }
                // About twice a second, check the sound against Android's own clock and put in or leave out a little to stay in sync with the picture.
                var skip = 0
                if (++chunks % 24 == 0 && primary.getTimestamp(ts, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS) {
                    val fix = sc.correction(ts.nanoTime, ts.framePosition, read, chunk)
                    if (fix > 0) { writer.sound(silence, fix * 4, sc.stampUs()); sc.wrote(fix); Log.i(TAG, "sound was early: added ${fix * 1000L / rate} ms of silence") }
                    else if (fix < 0) { skip = -fix; Log.i(TAG, "sound was late: left out ${skip * 1000L / rate} ms") }
                }
                if (skip < chunk) { writer.sound(out.copyOfRange(skip * 4, out.size), (chunk - skip) * 4, sc.stampUs()); sc.wrote(chunk - skip) }
                read += chunk
            }
        } catch (e: Exception) {
            Log.w(TAG, "sound stopped", e)
        } finally {
            runCatching { primary.stop() }; primary.release()
            second?.let { runCatching { it.stop() }; it.release() }
        }
    }

    /** Ends the recording. [why] says why, when it wasn't the person's choice. */
    fun stop(why: String?) {
        synchronized(this) { if (stopping) return; stopping = true }
        reason = why
        Thread({
            running = false
            audioThread?.join(3000)
            display?.release(); display = null
            val e = writer.finish()
            runCatching { projection.unregisterCallback(callback) }
            runCatching { projection.stop() }
            thread.quitSafely()
            ended(when (e) {
                MovieWriter.Ending.Saved -> if (reason != null) Result.Failed(reason!!, file) else Result.Saved(file)
                MovieWriter.Ending.Nothing -> Result.Nothing
                MovieWriter.Ending.Failed -> Result.Failed(reason ?: writer.failure ?: "The recording stopped early.", file.takeIf { it.exists() })
            })
        }, "QuantiClip finish").start()
    }

    companion object { private const val TAG = "QuantiClip" }
}
