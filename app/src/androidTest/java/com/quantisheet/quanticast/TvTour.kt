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
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.quantisheet.quanticast.cloud.Cloud
import com.quantisheet.quanticast.cloud.FakeDropbox
import com.quantisheet.quanticast.cloud.FakeOffice
import com.quantisheet.quanticast.cloud.Place
import com.quantisheet.quanticast.core.Store
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
        finishAll(); Store.tab = Store.Tab.Record // the app remembers the last tab between tests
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

    /** Signs in to a pretend Dropbox the way a person would: scan the square on the TV with a phone, and paste the code there. */
    @Test fun saveToTheCloud() = FakeDropbox().use { d ->
        waitFor(hasText("Recording sample"), 90_000)
        compose.runOnIdle { Cloud.signOut(); Cloud.standInDropbox(d.hosts) }
        compose.waitUntil(5_000) { focused("record") }
        reach("save-to", KeyEvent.KEYCODE_DPAD_DOWN); photo("tv-6-save-to-row")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitUntil(10_000) { focused("place-here") }; photo("tv-7-save-to")
        reach("place-Dropbox", KeyEvent.KEYCODE_DPAD_DOWN); key(KeyEvent.KEYCODE_DPAD_CENTER)
        waitFor(hasTestTag("square"))
        // A wrong code first: the TV says so and shows a new square.
        val first = scan(); assertEquals("ok", phone(first, "wrong")); waitFor(hasTestTag("connect-problem")); photo("tv-8-wrong-code")
        compose.waitUntil(10_000) { runCatching { scan() }.getOrNull().let { it != null && it != first } }
        photo("tv-9-scan"); assertEquals("ok", phone(scan(), "good-code"))
        compose.waitUntil(20_000) { focused("place-Dropbox") }; photo("tv-10-signed-in")
        compose.onNodeWithTag("keep").assertIsOff() // a TV has little room, so recordings move by default
        reach("folder", KeyEvent.KEYCODE_DPAD_DOWN); reach("keep", KeyEvent.KEYCODE_DPAD_DOWN)
        key(KeyEvent.KEYCODE_BACK)
        compose.waitUntil(10_000) { focused("record") }

        val f = newRecording("Recording for the cloud")
        waitFor(hasTestTag("moved"), 60_000); photo("tv-11-moved")
        assertTrue("it arrived whole", (d.files["/QuantiClip/${f.name}"]?.size ?: 0) > 10_000)
        assertFalse("it was cleared off the TV", f.exists())
        assertTrue("older recordings stay", File(Store.recordingsDir(context), "Recording sample.mp4").exists())
        // The remote still gets around.
        tab("Snap"); waitFor(hasTestTag("sample"))
        compose.runOnIdle { Cloud.signOut() }
    }

    /** Signs in to a pretend Box: the square leads to a page in the phone's browser, and the TV finishes by itself. */
    @Test fun signInToBox() = FakeOffice().use { o ->
        waitFor(hasText("Recording sample"), 90_000)
        compose.runOnIdle { Cloud.signOut(); Cloud.standInBrowser(o.base) }
        compose.waitUntil(5_000) { focused("record") }
        reach("save-to", KeyEvent.KEYCODE_DPAD_DOWN); key(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitUntil(10_000) { focused("place-here") }; photo("tv-12-all-places")
        reach("place-Box", KeyEvent.KEYCODE_DPAD_DOWN); key(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitUntil(10_000) { focused("new-code") }
        val first = scan(); assertTrue(first, first.startsWith("${o.base}/box/")); photo("tv-13-box")
        key(KeyEvent.KEYCODE_DPAD_CENTER); compose.waitUntil(10_000) { runCatching { scan() }.getOrNull().let { it != null && it != first } }
        o.approved = Place.Box
        compose.waitUntil(20_000) { focused("place-Box") }; photo("tv-14-box-signed-in")
        key(KeyEvent.KEYCODE_BACK); compose.waitUntil(10_000) { focused("record") }
        val f = newRecording("Recording for Box")
        compose.waitUntil(60_000) { o.files.containsKey("7/${f.name}") && !f.exists() }
        compose.runOnIdle { Cloud.signOut() }
    }

    /** Reads the square code off a picture of the screen, as a phone's camera would. */
    private fun scan(): String {
        val b = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot(); val px = IntArray(b.width * b.height)
        b.copy(Bitmap.Config.ARGB_8888, false).getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        return QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(b.width, b.height, px))), mapOf(DecodeHintType.TRY_HARDER to true)).text
    }

    /** What the page does on the phone: scramble [text] with the key after the # and post it. */
    private fun phone(address: String, text: String): String {
        val u = java.net.URI(address); val k = java.util.Base64.getUrlDecoder().decode(u.fragment)
        val body = text.toByteArray().mapIndexed { i, c -> "%02x".format((c.toInt() xor k[i].toInt()) and 255) }.joinToString("")
        return java.net.Socket(u.host, u.port).use { s ->
            s.getOutputStream().apply { write("POST ${u.path} HTTP/1.1\r\nHost: tv\r\nContent-Length: ${body.length}\r\n\r\n$body".toByteArray()); flush() }
            String(s.getInputStream().readBytes()).substringAfterLast("\r\n")
        }
    }
}
