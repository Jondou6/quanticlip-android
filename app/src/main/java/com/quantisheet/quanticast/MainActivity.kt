package com.quantisheet.quanticast

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.quantisheet.quanticast.core.Live
import com.quantisheet.quanticast.core.RecordService
import com.quantisheet.quanticast.core.Samples
import com.quantisheet.quanticast.core.Store
import com.quantisheet.quanticast.guide.GuideExport
import com.quantisheet.quanticast.markup.Markup
import com.quantisheet.quanticast.ui.AppShell
import com.quantisheet.quanticast.ui.QuantiTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private var wantMic = true

    private val screen = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode == Activity.RESULT_OK && data != null) RecordService.start(this, r.resultCode, data, wantMic)
    }

    private val asks = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { askForScreen() }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        Store.init(this)
        ResourcesCompat.getFont(this, R.font.inter_semibold)?.let { Markup.typeface = it; GuideExport.bold = it }
        ResourcesCompat.getFont(this, R.font.inter_regular)?.let { GuideExport.regular = it }
        val samples = BuildConfig.DEBUG && intent.getBooleanExtra("samples", false)
        if (samples) Samples.on = true
        setContent { QuantiTheme { AppShell(record = ::record, stop = { RecordService.stop(this) }) } }
        lifecycleScope.launch {
            if (samples) { Samples.fillGuide(this@MainActivity); withContext(Dispatchers.IO) { Samples.fillRecording(this@MainActivity) } }
            Store.refresh()
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { Live.ended.collect { r -> if (r != null) { Live.ended.value = null; Store.arrived(r) } } }
                launch { Live.state.collect { Store.refresh() } }
            }
        }
        handle(intent)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handle(intent) }

    override fun onResume() { super.onResume(); Store.refresh() }

    private fun handle(i: Intent?) { if (i?.action == RECORD) { i.action = null; Store.tab = Store.Tab.Record; if (Live.state.value == Live.State.Idle) record(Store.mic) } }

    /** Asks for the microphone (also needed for app sound) and notifications once, then for the screen. */
    private fun record(mic: Boolean) {
        wantMic = mic
        val need = buildList {
            if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val prefs = Store.prefs(this)
        if (need.isNotEmpty() && !prefs.getBoolean("asked", false)) { prefs.edit().putBoolean("asked", true).apply(); asks.launch(need.toTypedArray()) }
        else if (mic && need.contains(Manifest.permission.RECORD_AUDIO) && shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) asks.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
        else askForScreen()
    }

    private fun askForScreen() {
        val m = getSystemService(MediaProjectionManager::class.java)
        // The whole screen, as on iPhone: Android 14 and later would otherwise also offer a single app.
        val i = if (Build.VERSION.SDK_INT >= 34) m.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay()) else m.createScreenCaptureIntent()
        screen.launch(i)
    }

    companion object { const val RECORD = "com.quantisheet.quanticast.RECORD" }
}
