package com.quantisheet.quanticast.core

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.service.quicksettings.TileService
import android.content.ComponentName
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.quantisheet.quanticast.MainActivity
import com.quantisheet.quanticast.R
import com.quantisheet.quanticast.cloud.Cloud
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/** What the recorder is doing, for the app, the notification and the Quick Settings tile. */
object Live {
    sealed class State {
        data object Idle : State()
        data object Starting : State()
        data class Recording(val since: Long, val file: File) : State()
        data object Finishing : State()
    }
    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state
    /** How the last recording ended, until the app has shown it. */
    val ended = MutableStateFlow<ScreenRecorder.Result?>(null)
    internal fun set(s: State) { _state.value = s }
    val busyFile: File? get() = (state.value as? State.Recording)?.file
}

/** Keeps the recording going while other apps are in front: Android needs a visible notification for that. */
class RecordService : Service() {
    private var recorder: ScreenRecorder? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            STOP -> { if (recorder == null) { Live.set(Live.State.Idle); stopSelf() } else { Live.set(Live.State.Finishing); recorder?.stop(null) } }
            START -> start(intent)
        }
        return START_NOT_STICKY
    }

    private fun start(intent: Intent) {
        if (recorder != null) return
        val code = intent.getIntExtra(CODE, 0)
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(DATA, Intent::class.java) else @Suppress("DEPRECATION") intent.getParcelableExtra(DATA)
        val mic = intent.getBooleanExtra(MIC, true)
        val hearing = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        channel()
        val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or (if (hearing) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
        try {
            ServiceCompat.startForeground(this, NOTE, note(System.currentTimeMillis()), type)
        } catch (e: Exception) { return fail("Android didn't let QuantiClip start recording. (${e.message})") }
        if (data == null) return fail("Android didn't give QuantiClip the screen.")
        val projection = runCatching { getSystemService(MediaProjectionManager::class.java).getMediaProjection(code, data) }.getOrNull()
            ?: return fail("Android didn't give QuantiClip the screen.")
        val r = ScreenRecorder(this, projection, Store.recordingsDir(this), mic && hearing, hearing, Quality.of(Store.prefs(this).getString("quality", null))) { result ->
            Live.ended.value = result; Live.set(Live.State.Idle); recorder = null
            Cloud.init(this); Cloud.recordingEnded(when (result) { is ScreenRecorder.Result.Saved -> result.file; is ScreenRecorder.Result.Failed -> result.file; ScreenRecorder.Result.Nothing -> null })
            requestTile(); ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE); stopSelf()
        }
        try { r.start() } catch (e: Exception) { runCatching { projection.stop() }; return fail(e.message ?: "The recording couldn't start.") }
        recorder = r
        val since = System.currentTimeMillis()
        Live.set(Live.State.Recording(since, r.file)); requestTile()
        getSystemService(NotificationManager::class.java).notify(NOTE, note(since))
    }

    private fun fail(why: String) {
        Live.ended.value = ScreenRecorder.Result.Failed(why, null); Live.set(Live.State.Idle)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE); stopSelf()
    }

    override fun onDestroy() { recorder?.stop(null); super.onDestroy() }

    private fun channel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Recording", NotificationManager.IMPORTANCE_LOW).apply { description = "Shows while QuantiClip records your screen"; setShowBadge(false) })
    }

    private fun note(since: Long): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, RecordService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_record)
            .setColor(0xFFD6302A.toInt())
            .setContentTitle("Recording your screen")
            .setContentText("Tap Stop when you're done. The recording then appears in QuantiClip.")
            .setWhen(since).setUsesChronometer(true).setShowWhen(true)
            .setOngoing(true).setContentIntent(open)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    private fun requestTile() = runCatching { TileService.requestListeningState(this, ComponentName(this, RecordTile::class.java)) }

    companion object {
        const val START = "com.quantisheet.quanticast.START"
        const val STOP = "com.quantisheet.quanticast.STOP"
        private const val CODE = "code"
        private const val DATA = "data"
        private const val MIC = "mic"
        private const val CHANNEL = "recording"
        private const val NOTE = 7

        fun start(c: Context, code: Int, data: Intent, mic: Boolean) {
            Live.set(Live.State.Starting)
            ContextCompat.startForegroundService(c, Intent(c, RecordService::class.java).setAction(START).putExtra(CODE, code).putExtra(DATA, data).putExtra(MIC, mic))
        }
        fun stop(c: Context) { c.startService(Intent(c, RecordService::class.java).setAction(STOP)) }
    }
}
