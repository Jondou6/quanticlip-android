package com.quantisheet.quanticast

import android.Manifest
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.quantisheet.quanticast.core.Live
import com.quantisheet.quanticast.core.Movie
import com.quantisheet.quanticast.core.RecordService
import com.quantisheet.quanticast.core.ScreenRecorder
import com.quantisheet.quanticast.core.Store
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern
import kotlin.math.PI
import kotlin.math.sin

/**
 * A real screen recording, on whatever device runs the test (a phone in Firebase Test Lab, or an emulator):
 * accepts Android's "Start recording" question, records 10 seconds with a tone playing, stops, then checks
 * the saved file has pictures and sound, can be trimmed, and plays from start to end.
 */
@RunWith(AndroidJUnit4::class)
class RealRecording {
    @get:Rule val perms: GrantPermissionRule = if (Build.VERSION.SDK_INT >= 33) GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS) else GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO)
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(inst)

    @Test fun recordSaveAndPlay() {
        finishAll()
        val c = inst.targetContext
        Store.prefs(c).edit().putBoolean("asked", true).putBoolean("mic", true).commit()
        val before = Store.recordingsDir(c).listFiles()?.map { it.name }?.toSet() ?: emptySet()
        // Started as the Quick Settings tile does. (ActivityScenario would wait for the app to be in front, but Android's question covers it.)
        c.startActivity(Intent(c, MainActivity::class.java).setAction(MainActivity.RECORD).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        // Android's own question. Its wording differs between versions and makers.
        val start = Pattern.compile("(?i)(start now|start recording|start|begin|allow|share screen)")
        assertTrue("Android asks to start recording", device.wait(Until.hasObject(By.text(start).clickable(true)), 15_000) || device.wait(Until.hasObject(By.text(start)), 2_000))
        device.findObject(By.text(start))!!.click()
        assertTrue("recording starts", waitUntil(15_000) { Live.state.value is Live.State.Recording })
        val file = (Live.state.value as Live.State.Recording).file

        // Something to see and hear: the app itself, and a tone other apps would make.
        val tone = tone(); tone.play()
        Thread.sleep(10_000)
        tone.stop(); tone.release()

        val done = CountDownLatch(1); var result: ScreenRecorder.Result? = null
        Thread { while (Live.ended.value == null && Live.state.value !is Live.State.Idle) Thread.sleep(100); result = Live.ended.value; done.countDown() }.start()
        RecordService.stop(c)
        assertTrue("recording ends", done.await(30, TimeUnit.SECONDS))
        assertTrue("saved: $result", result == null || result is ScreenRecorder.Result.Saved)
        assertTrue("the file is there", file.exists() && file.length() > 50_000)
        assertTrue("it is new", file.name !in before)

        val m = Movie.open(file); assertNotNull("it can be opened for trimming", m)
        m!!.use { mv ->
            assertTrue("about 10 seconds long, was ${mv.length}", mv.length in 7.0..14.0)
            val cut = File(file.parentFile, file.nameWithoutExtension + " test cut.mp4")
            assertTrue("it trims", mv.trim(cut, 2.0, 6.0)); cut.delete()
        }
        val x = MediaExtractor(); x.setDataSource(file.path)
        val kinds = (0 until x.trackCount).map { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME) ?: "" }; x.release()
        assertTrue("has pictures: $kinds", kinds.any { it == MediaFormat.MIMETYPE_VIDEO_AVC })
        assertTrue("has sound: $kinds", kinds.any { it == MediaFormat.MIMETYPE_AUDIO_AAC })

        // Plays from start to end.
        val ended = CountDownLatch(1); var error: String? = null
        inst.runOnMainSync {
            val p = ExoPlayer.Builder(c).build()
            p.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(s: Int) { if (s == Player.STATE_ENDED) { ended.countDown(); p.release() } }
                override fun onPlayerError(e: androidx.media3.common.PlaybackException) { error = e.message; ended.countDown(); p.release() }
            })
            p.setMediaItem(MediaItem.fromUri(Uri.fromFile(file))); p.volume = 0f; p.setPlaybackSpeed(4f); p.prepare(); p.play()
        }
        assertTrue("playback reaches the end", ended.await(30, TimeUnit.SECONDS))
        assertEquals("plays without errors", null, error)
        finishAll()
        file.copyTo(File(c.getExternalFilesDir(null), "shots/real-recording.mp4").apply { parentFile?.mkdirs() }, overwrite = true)
    }

    private fun waitUntil(ms: Long, f: () -> Boolean): Boolean { val end = System.currentTimeMillis() + ms; while (System.currentTimeMillis() < end) { if (f()) return true; Thread.sleep(100) }; return false }

    private fun tone(): AudioTrack {
        val rate = 48_000; val n = rate * 2; val pcm = ShortArray(n) { (sin(2 * PI * 523.25 * it / rate) * 6000).toInt().toShort() }
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(n * 2).build()
        t.write(pcm, 0, n); t.setLoopPoints(0, n, -1); return t
    }
}
