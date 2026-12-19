package com.quantisheet.quanticast.core

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.util.Log
import android.view.Surface
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/**
 * Encodes pictures (H.264) and sound (AAC) into a crash-safe fragmented MP4, then makes it an ordinary MP4.
 * Pictures come either from [surface] (a screen recording) or from [picture] (made-up samples for tests).
 */
class MovieWriter(
    val file: File,
    val width: Int,
    val height: Int,
    private val fps: Int,
    quality: Quality,
    withSound: Boolean,
    surfaceInput: Boolean,
) {
    private val h: Long = Native.writerOpen(file.path).also { if (it == 0L) throw IOException("The file couldn't be made. Check that this device has room."); writing.add(file.path) }
    private val video: MediaCodec
    val surface: Surface?
    private var sound: MediaCodec? = null
    private var soundTrack = -1
    @Volatile private var videoTrack = -1
    @Volatile private var started = false
    @Volatile var failure: String? = null; private set
    @Volatile var lastPictureUs = -1L; private set
    @Volatile var firstPictureUs = -1L; private set
    private var videoThread: Thread? = null
    private val soundInfo = MediaCodec.BufferInfo()
    private val soundLock = Object()

    init {
        try {
            if (withSound) {
                val bitrate = Plan.audioBitsPerSecond(quality)
                val f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 2).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
                }
                sound = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply { configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); start() }
                soundTrack = Native.writerAddAudio(h, RATE, 2, asc(RATE, 2), bitrate)
            }
            val f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, if (surfaceInput) MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface else MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                setInteger(MediaFormat.KEY_BIT_RATE, Plan.videoBitsPerSecond(width, height, fps, quality))
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
                setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
                setInteger(MediaFormat.KEY_PRIORITY, 0)
                // A still screen sends no new pictures; repeat the last one so the file keeps moving.
                if (surfaceInput) setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 1_000_000L / 10)
            }
            video = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            video.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            surface = if (surfaceInput) video.createInputSurface() else null
            video.start()
        } catch (e: Exception) {
            sound?.release(); Native.writerFinish(h); file.delete(); writing.remove(file.path)
            throw IOException("The recorder couldn't start on this device (${e.message ?: e.javaClass.simpleName}).", e)
        }
    }

    /** Starts writing pictures as the encoder makes them. */
    fun begin() {
        videoThread = Thread({ val info = MediaCodec.BufferInfo(); while (drainVideo(info)) Unit }, "QuantiClip pictures").apply { priority = Thread.MAX_PRIORITY; start() }
    }

    @Volatile private var idle = false

    private fun drainVideo(info: MediaCodec.BufferInfo, timeoutUs: Long = 20_000): Boolean {
        val i = try { video.dequeueOutputBuffer(info, timeoutUs) } catch (e: IllegalStateException) { fail("The picture encoder stopped. ${e.message}"); return false }
        idle = i == MediaCodec.INFO_TRY_AGAIN_LATER
        if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            val f = video.outputFormat
            val csd = bytes(f.getByteBuffer("csd-0")) + bytes(f.getByteBuffer("csd-1"))
            if (videoTrack < 0 && csd.isNotEmpty()) addVideo(f.getInteger(MediaFormat.KEY_WIDTH), f.getInteger(MediaFormat.KEY_HEIGHT), csd)
            return true
        }
        if (i < 0) return true
        val b = video.getOutputBuffer(i)
        if (b != null && info.size > 0) {
            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                if (videoTrack < 0) { val d = ByteArray(info.size); b.position(info.offset); b.get(d); addVideo(width, height, d) }
            } else if (videoTrack >= 0 && failure == null) {
                if (!started) { started = Native.writerStart(h, info.presentationTimeUs); firstPictureUs = info.presentationTimeUs; if (!started) fail("The file couldn't be written. Check that this device has room.") }
                if (started && !Native.writerSample(h, videoTrack, b, info.offset, info.size, info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0)) fail("The file couldn't be written. Check that this device has room.")
                lastPictureUs = info.presentationTimeUs
            }
        }
        video.releaseOutputBuffer(i, false)
        return info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM == 0
    }

    private fun addVideo(w: Int, h2: Int, csd: ByteArray) { videoTrack = Native.writerAddVideo(h, w, h2, csd); if (videoTrack < 0) fail("This device's encoder made pictures QuantiClip can't store.") }

    private fun fail(why: String) { if (failure == null) { failure = why; Log.w(TAG, why) } }

    /** 16-bit stereo sound at 48 kHz, starting at [us] on the same clock as the pictures (System.nanoTime / 1000). */
    fun sound(pcm: ByteArray, length: Int, us: Long) {
        val a = sound ?: return
        synchronized(soundLock) {
            var off = 0
            while (off < length) {
                val i = a.dequeueInputBuffer(10_000)
                if (i < 0) { drainSound(false); continue }
                val buf = a.getInputBuffer(i)!!; buf.clear()
                val n = minOf(buf.remaining() / 4 * 4, length - off)
                buf.put(pcm, off, n)
                a.queueInputBuffer(i, 0, n, us + (off / 4) * 1_000_000L / RATE, 0)
                off += n
            }
            drainSound(false)
        }
    }

    private fun drainSound(toEnd: Boolean) {
        val a = sound ?: return
        val until = System.nanoTime() + 3_000_000_000L
        while (true) {
            val i = a.dequeueOutputBuffer(soundInfo, if (toEnd) 10_000 else 0)
            if (i == MediaCodec.INFO_TRY_AGAIN_LATER) { if (!toEnd || System.nanoTime() > until) return; continue }
            if (i < 0) continue
            val b = a.getOutputBuffer(i)
            if (b != null && soundInfo.size > 0 && soundInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && started && failure == null)
                if (!Native.writerSample(h, soundTrack, b, soundInfo.offset, soundInfo.size, soundInfo.presentationTimeUs, true)) fail("The file couldn't be written. Check that this device has room.")
            a.releaseOutputBuffer(i, false)
            if (soundInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
        }
    }

    /** For made-up samples: one picture as ARGB pixels, at [us]. */
    fun picture(argb: IntArray, us: Long) {
        val info = MediaCodec.BufferInfo()
        while (true) {
            val i = video.dequeueInputBuffer(10_000)
            if (i >= 0) { val img = video.getInputImage(i)!!; Yuv.fill(img, argb, width, height); video.queueInputBuffer(i, 0, width * height * 3 / 2, us, 0); break }
            drainVideo(info, 0)
        }
        do drainVideo(info, 0) while (!idle)
    }

    enum class Ending { Saved, Nothing, Failed }

    /** Ends both streams, closes the file and makes it an ordinary MP4. Safe to call once. */
    fun finish(): Ending {
        try {
            if (surface != null) video.signalEndOfInputStream()
            else { val i = video.dequeueInputBuffer(500_000); if (i >= 0) video.queueInputBuffer(i, 0, 0, maxOf(0, lastPictureUs + 33_333), MediaCodec.BUFFER_FLAG_END_OF_STREAM) }
        } catch (_: Exception) {}
        videoThread?.join(5000) ?: run { val info = MediaCodec.BufferInfo(); val until = System.nanoTime() + 5_000_000_000L; while (System.nanoTime() < until && drainVideo(info)) Unit }
        sound?.let { a ->
            synchronized(soundLock) {
                try { val i = a.dequeueInputBuffer(200_000); if (i >= 0) a.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); drainSound(true) } catch (_: Exception) {}
            }
        }
        runCatching { video.stop() }; video.release(); surface?.release()
        sound?.let { runCatching { it.stop() }; it.release() }
        val closed = Native.writerFinish(h)
        try {
            if (!started) { file.delete(); Log.w(TAG, "nothing was written: ${failure ?: "no pictures came"}"); return if (failure != null) Ending.Failed else Ending.Nothing }
            val r = Native.finish(file.path); Log.i(TAG, "finished ${file.name}: closed=$closed finish=$r failure=$failure")
            return when (r) {
                0, 1 -> if (closed && failure == null) Ending.Saved else Ending.Failed
                2 -> { file.delete(); Ending.Nothing }
                else -> Ending.Failed
            }
        } finally { writing.remove(file.path) }
    }

    companion object {
        const val RATE = 48_000
        /** Files still being written, which the recordings list must leave alone. */
        val writing: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
        private const val TAG = "QuantiClip"
        private fun bytes(b: ByteBuffer?): ByteArray { if (b == null) return ByteArray(0); val d = ByteArray(b.remaining()); b.duplicate().get(d); return d }

        /** AAC-LC AudioSpecificConfig: the two bytes the encoder's csd-0 would hold. */
        fun asc(rate: Int, channels: Int): ByteArray {
            val rates = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000)
            val k = rates.indexOf(rate).coerceAtLeast(0)
            return byteArrayOf(((2 shl 3) or (k shr 1)).toByte(), (((k and 1) shl 7) or (channels shl 3)).toByte())
        }
    }
}
