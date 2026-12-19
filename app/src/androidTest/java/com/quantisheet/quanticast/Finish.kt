package com.quantisheet.quanticast

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage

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
