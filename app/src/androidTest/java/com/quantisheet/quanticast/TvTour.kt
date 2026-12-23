package com.quantisheet.quanticast

import android.content.Intent
import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.quantisheet.quanticast.ui.hasTouch
import org.junit.After
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Drives the app with nothing but a TV remote's keys, as on Android TV, and saves a picture of each screen. */
@RunWith(AndroidJUnit4::class)
class TvTour {
    @get:Rule val compose = createEmptyComposeRule()
    private lateinit var scenario: ActivityScenario<MainActivity>
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    @Before fun start() {
        val c = InstrumentationRegistry.getInstrumentation().targetContext
        assumeFalse("only on a TV", hasTouch(c))
        finishAll()
        scenario = ActivityScenario.launch(Intent(c, MainActivity::class.java).putExtra("samples", true))
    }

    @After fun end() { if (::scenario.isInitialized) scenario.close(); finishAll() }

    private fun photo(name: String) {
        compose.waitForIdle(); Thread.sleep(700)
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "shots").apply { mkdirs() }
        InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()?.let { b -> File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    private fun waitFor(m: SemanticsMatcher, ms: Long = 30_000) = compose.waitUntil(ms) { compose.onAllNodes(m, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
    private fun focused(tag: String) = compose.onAllNodes(hasTestTag(tag) and isFocused()).fetchSemanticsNodes().isNotEmpty()
    private fun key(code: Int) {
        device.pressKeyCode(code); compose.waitForIdle(); Thread.sleep(250)
        val f = compose.onAllNodes(isFocused(), useUnmergedTree = true).fetchSemanticsNodes().joinToString { n -> (n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.TestTag) ?: "") + "/" + (n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString() ?: "") + "@" + n.boundsInRoot }
        android.util.Log.i("QuantiClip", "pressed ${KeyEvent.keyCodeToString(code)} -> focus [$f]")
    }

    /** Presses [code] until [tag] has the focus, as a person would with the arrows. */
    private fun reach(tag: String, code: Int, tries: Int = 8) {
        repeat(tries) { if (focused(tag)) return; key(code) }
        if (!focused(tag)) {
            photo("tv-fail-$tag")
            val now = compose.onAllNodes(isFocused(), useUnmergedTree = true).fetchSemanticsNodes().joinToString { it.config.toString() }
            error("$tag never got the focus; focused now: [$now]")
        }
    }

    private val tabs = listOf("Record", "Snap", "Guide")
    private fun onTab() = tabs.firstOrNull { focused("tab-$it") }

    /** Up to the tab bar, then left or right to [name], and select it. */
    private fun tab(name: String) {
        repeat(10) { if (onTab() == null) key(KeyEvent.KEYCODE_DPAD_UP) }
        repeat(4) { val at = onTab() ?: return@repeat; if (at == name) return@repeat; key(if (tabs.indexOf(at) < tabs.indexOf(name)) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT) }
        reach("tab-$name", KeyEvent.KEYCODE_DPAD_UP, 1)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    @Test fun remote() {
        waitFor(hasText("Recording sample"), 90_000)
        compose.waitUntil(5_000) { focused("record") } // the focus starts on Record
        photo("tv-1-record")

        reach("mic", KeyEvent.KEYCODE_DPAD_DOWN)
        key(KeyEvent.KEYCODE_DPAD_CENTER); compose.onNodeWithTag("mic").assertIsOff()
        key(KeyEvent.KEYCODE_DPAD_CENTER); compose.onNodeWithTag("mic").assertIsOn()
        photo("tv-2-mic-focused")

        // Up to the tabs, then across to each one.
        tab("Snap"); waitFor(hasTestTag("sample")); photo("tv-4-snap")
        tab("Guide"); waitFor(hasTestTag("step1")); photo("tv-5-guide")
        tab("Record"); waitFor(hasText("Recording sample"))
        // Down into the page, over to the recordings, and open the sample.
        reach("record", KeyEvent.KEYCODE_DPAD_DOWN, 4)
        repeat(4) { if (compose.onAllNodes(hasText("Recording sample", substring = true) and isFocused(), useUnmergedTree = false).fetchSemanticsNodes().isEmpty()) key(KeyEvent.KEYCODE_DPAD_RIGHT) }
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        waitFor(hasTestTag("from")); photo("tv-3-player")
        key(KeyEvent.KEYCODE_BACK); Thread.sleep(800)
        android.util.Log.i("QuantiClip", "after back: " + device.executeShellCommand("dumpsys window displays").lines().filter { "mCurrentFocus" in it || "mFocusedApp" in it }.joinToString(" | "))
        photo("tv-3b-after-back")
        // After the player, the remote must still get around: up to the tabs and over to Snap.
        tab("Snap"); waitFor(hasTestTag("sample"))


    }
}
