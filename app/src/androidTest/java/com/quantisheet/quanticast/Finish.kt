package com.quantisheet.quanticast

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.quantisheet.quanticast.core.Samples
import com.quantisheet.quanticast.core.Store

val context: android.content.Context get() = InstrumentationRegistry.getInstrumentation().targetContext

/** Makes a short recording with the app's own encoder, as if one had just ended, and lets the app find it. */
fun newRecording(name: String): java.io.File {
    Thread.sleep(1100) // file times are whole seconds on some devices, and it has to be newer than the sign-in
    val f = java.io.File(Store.recordingsDir(context), "$name.mp4"); Samples.write(f, 2.0)
    InstrumentationRegistry.getInstrumentation().runOnMainSync { Store.refresh() }
    return f
}

/** Closes every QuantiClip window left by an earlier test, so each test sees one app. */
fun finishAll() {
    val inst = InstrumentationRegistry.getInstrumentation()
    repeat(3) {
        var any = false
        inst.runOnMainSync {
            val m = ActivityLifecycleMonitorRegistry.getInstance()
            for (s in listOf(Stage.PRE_ON_CREATE, Stage.CREATED, Stage.STARTED, Stage.RESUMED, Stage.PAUSED, Stage.STOPPED, Stage.RESTARTED))
                for (a in m.getActivitiesInStage(s)) if (!a.isFinishing) { a.finish(); any = true }
        }
        if (!any) return
        inst.waitForIdleSync(); Thread.sleep(500)
    }
}
