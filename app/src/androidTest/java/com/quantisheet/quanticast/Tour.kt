package com.quantisheet.quanticast

import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.click
import androidx.compose.ui.geometry.Offset
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.quantisheet.quanticast.cloud.Cloud
import com.quantisheet.quanticast.cloud.FakeDropbox
import com.quantisheet.quanticast.cloud.FakeOffice
import com.quantisheet.quanticast.cloud.Place
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Walks through the app with made-up content, as a person would, and saves a picture of each screen. */
@RunWith(AndroidJUnit4::class)
class Tour {
    @get:Rule val compose = createEmptyComposeRule()
    private lateinit var scenario: ActivityScenario<MainActivity>
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    @Before fun start() {
        finishAll()
        val c = InstrumentationRegistry.getInstrumentation().targetContext
        scenario = ActivityScenario.launch(Intent(c, MainActivity::class.java).putExtra("samples", true))
    }

    @After fun end() { scenario.close(); finishAll() }

    /** The emulator's own launcher sometimes stalls and Android asks whether to wait; that popup isn't ours, so wait it out. */
    private fun clearSystemPopups() {
        repeat(3) { device.findObject(By.text("Wait"))?.takeIf { device.hasObject(By.textContains("isn't responding")) }?.click() ?: return; Thread.sleep(500) }
    }

    private fun photo(name: String) {
        compose.waitForIdle(); Thread.sleep(600); clearSystemPopups()
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "shots").apply { mkdirs() }
        InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()?.let { b -> File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    private fun waitFor(matcher: androidx.compose.ui.test.SemanticsMatcher, ms: Long = 20_000) = compose.waitUntil(ms) { compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }

    private fun chooserShown(): Boolean = device.wait(Until.hasObject(By.pkg("android").depth(0)), 12_000) || device.wait(Until.hasObject(By.res("android:id/resolver_list")), 3_000) || device.currentPackageName != InstrumentationRegistry.getInstrumentation().targetContext.packageName

    @Test fun recordings() {
        waitFor(hasTestTag("tab-Record")); compose.onNodeWithTag("tab-Record").performClick() // the app remembers the last tab between tests
        waitFor(hasText("Recording sample"), 90_000); photo("1-record")
        compose.onNodeWithText("00:00:06", substring = true).assertExists()
        compose.onAllNodesWithText("Recording sample").onFirst().performClick()
        waitFor(hasTestTag("from")); Thread.sleep(800); photo("2-player")
        val wide = compose.onAllNodes(isRoot()).onFirst().fetchSemanticsNode().size.width * 0.45f // past the key picture at 2 seconds
        compose.onNodeWithTag("from", useUnmergedTree = true).performTouchInput { swipe(center, Offset(center.x + wide, center.y), 500) }
        compose.onNodeWithTag("trim").assertExists().performClick()
        waitFor(hasText("Recording sample trimmed")); photo("3-trimmed")
    }

    @Test fun markup() {
        compose.onNodeWithTag("tab-Snap").performClick()
        waitFor(hasTestTag("sample")); photo("4-snap")
        compose.onNodeWithTag("sample").performClick()
        waitFor(hasTestTag("picture"))
        compose.onNodeWithTag("undo").assertIsNotEnabled()
        val pic = compose.onNodeWithTag("picture")
        pic.performTouchInput { swipe(Offset(width * 0.35f, height * 0.62f), Offset(width * 0.5f, height * 0.82f), 300) }
        compose.onNodeWithTag("undo").assertIsEnabled()
        compose.onNodeWithContentDescription("Blur").performClick()
        pic.performTouchInput { swipe(Offset(width * 0.52f, height * 0.18f), Offset(width * 0.72f, height * 0.33f), 300) }
        compose.onNodeWithContentDescription("Number").performClick()
        pic.performTouchInput { click(Offset(width * 0.33f, height * 0.16f)) }
        compose.onNodeWithContentDescription("Text").performClick()
        pic.performTouchInput { click(Offset(width * 0.33f, height * 0.5f)) }
        waitFor(hasTestTag("words")); compose.onNodeWithTag("words").performTextInput("Tap last"); compose.onNodeWithTag("add").performClick()
        photo("5-markup")
        compose.onNodeWithTag("finish").performClick()
        assertTrue("the share sheet opens", chooserShown()); photo("6-share")
    }

    @Test fun guide() {
        compose.onNodeWithTag("tab-Guide").performClick()
        waitFor(hasTestTag("step1")); photo("7-guide")
        compose.onAllNodesWithTag("unmarked", useUnmergedTree = true).onFirst().performScrollTo().performTouchInput { click(Offset(width * 0.5f, height * 0.35f)) }
        waitFor(hasTestTag("marked"))
        compose.onNodeWithTag("step2").performScrollTo().performTextInput("Tap Save")
        photo("8-guide-step")
        compose.onNodeWithTag("save").performClick()
        waitFor(hasTestTag("pdf")); compose.onNodeWithTag("pdf").performClick()
        assertTrue("the PDF can be shared", chooserShown()); photo("9-share-guide")
    }

    /** Saves to a pretend Dropbox on this device: sign in with a code, pick a folder, record, and send an older one by hand. */
    @Test fun saveToTheCloud() = FakeDropbox().use { d ->
        waitFor(hasTestTag("tab-Record")); compose.onNodeWithTag("tab-Record").performClick()
        waitFor(hasText("Recording sample"), 90_000)
        compose.runOnIdle { Cloud.signOut(); Cloud.standInDropbox(d.hosts) }
        compose.onNodeWithTag("save-to").performScrollTo().performClick()
        waitFor(hasTestTag("place-Dropbox")); photo("10-save-to")
        compose.onNodeWithTag("place-Dropbox").performClick()
        waitFor(hasTestTag("secret")); compose.onNodeWithTag("connect").assertIsNotEnabled()
        compose.onNodeWithTag("secret").performTextInput("wrong"); compose.onNodeWithTag("connect").performScrollTo().performClick()
        waitFor(hasTestTag("connect-problem")); photo("11-connect")
        compose.onNodeWithTag("secret").performTextReplacement("good-code"); compose.onNodeWithTag("connect").performScrollTo().performClick()
        waitFor(hasTestTag("folder")); compose.onNodeWithTag("keep").assertIsOn() // phones keep a copy unless told otherwise
        compose.onNodeWithTag("folder").performClick()
        waitFor(hasText("Meetings")); photo("12-folders"); compose.onNodeWithText("Meetings").performClick()
        waitFor(hasTestTag("folder-new")); compose.onNodeWithTag("folder-use").performClick()
        waitFor(hasText("Dropbox / Meetings")); photo("13-signed-in"); compose.onNodeWithTag("save-to-back").performClick()

        val f = newRecording("Recording for the cloud")
        waitFor(hasText("In Dropbox", substring = true), 60_000)
        assertTrue("it arrived", d.files.containsKey("/Meetings/${f.name}")); assertTrue("a copy stays here", f.exists())
        assertFalse("older recordings aren't sent by themselves", d.files.containsKey("/Meetings/Recording sample.mp4"))
        compose.onNodeWithContentDescription("Options for Recording sample").performScrollTo().performClick()
        compose.onNodeWithText("Send to Dropbox").performClick()
        compose.waitUntil(60_000) { d.files.containsKey("/Meetings/Recording sample.mp4") }
        compose.waitUntil(20_000) { compose.onAllNodesWithText("In Dropbox", substring = true).fetchSemanticsNodes().size == 2 }; photo("14-in-dropbox")
        compose.runOnIdle { Cloud.signOut() }
    }

    /** Saves to a pretend ShareFile: the sign-in finishes in a browser, which this test plays the part of. */
    @Test fun saveToShareFile() = FakeOffice().use { o ->
        waitFor(hasTestTag("tab-Record")); compose.onNodeWithTag("tab-Record").performClick()
        waitFor(hasText("Recording sample"), 90_000)
        compose.runOnIdle { Cloud.signOut(); Cloud.standInBrowser(o.base) }
        compose.onNodeWithTag("save-to").performScrollTo().performClick()
        waitFor(hasTestTag("place-ShareFile")); photo("15-all-places")
        compose.onNodeWithTag("place-ShareFile").performScrollTo().performClick()
        waitFor(hasTestTag("number")); photo("16-sharefile")
        o.approved = Place.ShareFile
        waitFor(hasText("ShareFile / Personal Folders / QuantiClip")); photo("17-sharefile-signed-in")
        compose.onNodeWithTag("folder").performScrollTo().performClick()
        waitFor(hasText("Bids")); photo("18-sharefile-folders"); compose.onNodeWithText("Bids").performClick()
        waitFor(hasTestTag("folder-new")); compose.onNodeWithTag("folder-use").performClick()
        waitFor(hasText("ShareFile / Bids")); compose.onNodeWithTag("save-to-back").performClick()
        val f = newRecording("Recording for ShareFile")
        waitFor(hasText("In ShareFile", substring = true), 60_000)
        assertTrue("it arrived", o.files.containsKey("fo-bids/${f.name}")); assertTrue("a copy stays here", f.exists())
        compose.runOnIdle { Cloud.signOut() }
    }
}
