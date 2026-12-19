package com.quantisheet.quanticast.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

/**
 * Made-up content for tests and pictures of the app (debug builds started with the "samples" extra).
 * The sample recording goes through the same encoder and file writer as a real one.
 */
object Samples {
    var on = false

    /** A pretend app screen at phone size. */
    fun page(c: Context, w: Int = 1179, h: Int = 2556): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val k = w / 393f
        val cv = Canvas(b); cv.drawColor(Color.WHITE)
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(29, 29, 31); typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); textSize = 34 * k }
        cv.drawText("Bid Desk", 26 * k, 110 * k, ink)
        val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(29, 29, 31); textSize = 17 * k }
        val line = Paint().apply { color = Color.rgb(229, 229, 234) }
        for (i in 0 until 6) {
            val y = 180 * k + i * 56 * k
            cv.drawText("Item ${i + 1}", 26 * k, y, t)
            val v = "${i * 1250 + 400}"; cv.drawText(v, w - 26 * k - t.measureText(v), y, t)
            cv.drawRect(26 * k, y + 20 * k, w - 26 * k, y + 21 * k, line)
        }
        val btn = RectF(w / 2f - 70 * k, h - 140 * k, w / 2f + 70 * k, h - 92 * k)
        cv.drawRoundRect(btn, 24 * k, 24 * k, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(10, 132, 255) })
        val s = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 17 * k; textAlign = Paint.Align.CENTER; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
        cv.drawText("Save", btn.centerX(), btn.centerY() + 6 * k, s)
        return b
    }

    /** The guide part: on the main thread, since it changes what the screens show. */
    fun fillGuide(c: Context) {
        on = true
        Store.clearGuide()
        val p = page(c); Store.title = "Saving a bid"
        Store.addStep(p); Store.addStep(p)
        Store.steps[0] = Store.steps[0].copy(text = "Check the items"); Store.saveGuide()
    }

    /** The recording part: a few seconds of encoding, so off the main thread. */
    fun fillRecording(c: Context) {
        val dir = Store.recordingsDir(c); dir.listFiles()?.forEach { it.delete() }
        val t = System.nanoTime()
        val e = runCatching { write(File(dir, "Recording sample.mp4"), 6.0) }.onFailure { android.util.Log.e("QuantiClip", "sample recording failed", it) }.getOrNull()
        android.util.Log.i("QuantiClip", "sample recording: $e in ${(System.nanoTime() - t) / 1_000_000} ms")
    }

    /** Six seconds of a moving bar and a quiet tone, through MovieWriter. */
    fun write(f: File, seconds: Double, w: Int = 192, h: Int = 416): MovieWriter.Ending {
        val m = MovieWriter(f, w, h, 30, Quality.Small, withSound = true, surfaceInput = false)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val cv = Canvas(bmp); val px = IntArray(w * h)
        val bar = Paint().apply { color = Color.rgb(214, 48, 42) }
        val start = 10_000_000L; val frames = (seconds * 30).toInt()
        val pcm = ByteArray(1024 * 4); var soundFrames = 0L
        for (i in 0 until frames) {
            val us = start + i * 1_000_000L / 30
            while (start + soundFrames * 1_000_000L / MovieWriter.RATE <= us) {
                for (j in 0 until 1024) { val v = (sin(2 * PI * 440 * (soundFrames + j) / MovieWriter.RATE) * 3000).toInt(); for (ch in 0..1) { pcm[4 * j + 2 * ch] = v.toByte(); pcm[4 * j + 2 * ch + 1] = (v shr 8).toByte() } }
                m.sound(pcm, pcm.size, start + soundFrames * 1_000_000L / MovieWriter.RATE); soundFrames += 1024
            }
            cv.drawColor(Color.rgb(245, 245, 247)); val x = (i % 60) / 60f * (w - 40)
            cv.drawRect(x, h / 2f - 20, x + 40, h / 2f + 20, bar)
            bmp.getPixels(px, 0, w, 0, 0, w, h); m.picture(px, us)
        }
        return m.finish()
    }
}
