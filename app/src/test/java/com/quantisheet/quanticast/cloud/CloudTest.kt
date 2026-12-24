package com.quantisheet.quanticast.cloud

import com.quantisheet.quanticast.cloud.FakeDropbox.Trouble
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.util.Base64
import java.util.Random
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

class CloudTest {
    @get:Rule val tmp = TemporaryFolder()

    private class Memory(override var refreshToken: String? = "refresh", override var teamRoot: String? = null) : Dropbox.Store
    private fun box(d: FakeDropbox) = Dropbox("key1", Memory(), d.hosts)

    /** A recording of two whole pieces and a bit. */
    private val bytes = ByteArray(20_000_000).also { Random(7).nextBytes(it) }
    private fun recording(name: String = "Recording 1.mp4", b: ByteArray = bytes) = File(tmp.root, name).apply { writeBytes(b) }
    private fun item(f: File, clear: Boolean = true, byHand: Boolean = false) = Item(f.path, f.name, 1797871867000, "/QuantiClip", "Dropbox / QuantiClip", clear = clear, byHand = byHand)
    private fun queue(vararg i: Item) = Queue(File(tmp.root, "uploads.json")).apply { i.forEach(::add) }
    private val there = "/QuantiClip/Recording 1.mp4"

    // ---- Dropbox ----

    @Test fun aRecordingGoesUpInPiecesAndArrivesWhole() = FakeDropbox().use { d ->
        val f = recording(); val q = queue(item(f))
        assertEquals(Pass.Done, q.send(box(d)))
        assertArrayEquals(bytes, d.files[there]); assertEquals(3, d.count("append_v2"))
        assertEquals("2026-12-21T16:51:07Z", d.seen.last().arg.getJSONObject("commit").getString("client_modified"))
        assertTrue(mayClear(q.all().single()))
    }

    @Test fun aDroppedConnectionCarriesOnWhereItStopped() {
        var pieces = 0
        FakeDropbox { if (it.path.endsWith("append_v2") && ++pieces == 2) Trouble(503 to "busy") else null }.use { d ->
            val f = recording(); val q = queue(item(f))
            assertEquals(Pass.TryLater, q.send(box(d)))
            assertFalse("not cleared before it arrived", mayClear(q.all().single()))
            // As after a restart: everything comes back from disk.
            assertEquals(Pass.Done, Queue(File(tmp.root, "uploads.json")).send(box(d)))
            assertArrayEquals(bytes, d.files[there]); assertEquals("one session", 1, d.count("start"))
            // Everything once, plus the one piece Dropbox was too busy to take.
            assertEquals(bytes.size + PIECE.toInt(), d.seen.filter { it.path.endsWith("append_v2") }.sumOf { it.body.size })
        }
    }

    @Test fun aLostAnswerToAPieceIsNoticed() {
        var pieces = 0
        FakeDropbox { if (it.path.endsWith("append_v2") && ++pieces == 1) Trouble(null) else null }.use { d ->
            val q = queue(item(recording()))
            repeat(3) { if (q.send(box(d)) == Pass.Done) return@repeat }
            assertArrayEquals(bytes, d.files[there]); assertEquals(1, d.count("start"))
        }
    }

    @Test fun aLostAnswerAtTheEndDoesNotSendItAllAgain() {
        var ends = 0
        FakeDropbox { if (it.path.endsWith("finish") && ++ends == 1) Trouble(null) else null }.use { d ->
            val q = queue(item(recording()))
            repeat(3) { q.send(box(d)) }
            assertTrue(q.all().single().sent); assertArrayEquals(bytes, d.files[there]); assertEquals(1, d.count("start"))
        }
    }

    @Test fun anExpiredUploadStartsOver() = FakeDropbox().use { d ->
        val f = recording(); val q = queue(item(f).copy(session = "old", offset = 8_388_608, size = f.length(), modified = f.lastModified()))
        assertEquals(Pass.Done, q.send(box(d))); assertArrayEquals(bytes, d.files[there])
    }

    @Test fun aCopyThatDoesNotMatchIsNeverCountedAsSent() = FakeDropbox { if (it.path.endsWith("finish")) Trouble(200 to """{"content_hash":"0000"}""") else null }.use { d ->
        val q = queue(item(recording()))
        assertEquals(Pass.TryLater, q.send(box(d)))
        val i = q.all().single(); assertFalse(i.sent); assertFalse(mayClear(i)); assertNull(i.session)
    }

    @Test fun aFullDropboxIsSaidAndTheRestStillGo() = FakeDropbox { r -> if (r.path.endsWith("finish") && "Recording 1" in r.arg.toString()) Trouble(409 to """{"error_summary":"path/insufficient_space/..","error":{".tag":"path"}}""") else null }.use { d ->
        val small = ByteArray(1000) { 5 }; val q = queue(item(recording(b = small)), item(recording("Recording 2.mp4", small)))
        var said: String? = null
        q.send(box(d), said = { said = it })
        assertEquals("Your Dropbox is full.", said); assertEquals(setOf("/QuantiClip/Recording 2.mp4"), d.files.keys.toSet())
    }

    @Test fun stoppingHoldsOffRightAway() = FakeDropbox().use { d ->
        val q = queue(item(recording())); var asked = 0
        assertEquals(Pass.TryLater, q.send(box(d), keepGoing = { ++asked < 20 })); assertTrue(d.files.isEmpty())
        assertEquals(Pass.Done, q.send(box(d))); assertArrayEquals(bytes, d.files[there])
    }

    @Test fun removedAccessAsksToSignInAgain() = FakeDropbox { if (it.path == "/oauth2/token") Trouble(400 to """{"error":"invalid_grant"}""") else null }.use { d ->
        var said: String? = null
        assertEquals(Pass.SignInAgain, queue(item(recording())).send(box(d), said = { said = it })); assertEquals(Dropbox.SIGN_IN, said)
    }

    @Test fun signInUsesACodeAndNoSecret() = FakeDropbox().use { d ->
        val u = Dropbox("key1", Memory()).signInPage("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk")
        // The worked example in RFC 7636, appendix B.
        assertEquals("https://www.dropbox.com/oauth2/authorize?client_id=key1&response_type=code&code_challenge=E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM&code_challenge_method=S256&token_access_type=offline", u)
        val m = Memory(null); val b = Dropbox("key1", m, d.hosts); b.finishSignIn("code9", "ver")
        assertEquals("refresh", m.refreshToken); assertEquals("grant_type=authorization_code&code=code9&code_verifier=ver&client_id=key1", d.seen.single().text)
        assertEquals(Account("jon@example.com", Folder("QuantiClip", "/QuantiClip")), b.account())
        assertThrows(CloudProblem.SignInAgain::class.java) { b.finishSignIn("wrong", "ver") }; Unit
    }

    // ---- What may be cleared, and the queue ----

    @Test fun onlyAnUnchangedFileThatArrivedIsCleared() {
        val f = recording(b = ByteArray(100)); val sent = item(f).copy(sentAt = 1, size = 100, modified = f.lastModified())
        assertTrue(mayClear(sent))
        assertFalse(mayClear(sent.copy(clear = false))); assertFalse(mayClear(sent.copy(sentAt = 0)))
        f.appendBytes(ByteArray(1)); assertFalse(mayClear(sent))
        f.delete(); assertFalse(mayClear(sent))
    }

    @Test fun theQueueKeepsEachRecordingOnceAndSurvivesARestart() {
        val f = recording(b = ByteArray(10)); val q = queue(item(f), item(f, byHand = true))
        assertTrue(q.all().single().byHand)
        assertEquals(q.all(), Queue(File(tmp.root, "uploads.json")).all())
        File(tmp.root, "uploads.json").writeText("{broken"); assertTrue(Queue(File(tmp.root, "uploads.json")).all().isEmpty())
    }

    @Test fun oldArrivalsAreForgottenButNotOnesStillHere() {
        val here = recording(b = ByteArray(10)); val q = queue(item(here).copy(sentAt = 1))
        for (k in 1..15) q.add(item(File(tmp.root, "gone $k.mp4")).copy(sentAt = 100L + k))
        q.tidy()
        assertEquals(11, q.all().size); assertTrue(q.find(here.path) != null); assertTrue(q.find(File(tmp.root, "gone 15.mp4").path) != null)
    }

    @Test fun aRecordingDeletedHereIsSkipped() = FakeDropbox().use { d ->
        val f = recording(); val q = queue(item(f)); f.delete()
        assertEquals(Pass.Done, q.send(box(d))); assertTrue(q.all().isEmpty() && d.seen.isEmpty())
    }

    @Test fun theStatusSaysWhatIsHappeningAndWhy() {
        fun words(p: Progress) = p.status().words
        assertEquals("Uploading 1 recording, 40%", words(Progress(waiting = 1, percent = 40)))
        assertEquals("2 recordings waiting until you stop recording", words(Progress(waiting = 2, recording = true)))
        assertEquals("2 recordings waiting for a connection", words(Progress(waiting = 2, online = false)))
        assertEquals("1 recording waiting to try again", words(Progress(waiting = 1, stalled = true)))
        assertEquals("Everything is uploaded", words(Progress(everDone = true)))
    }

    // ---- The phone that types for a TV ----

    private fun ask(address: String, method: String, body: String? = null): Pair<Int, String> {
        val c = URL(address.substringBefore('#')).openConnection() as HttpURLConnection; c.requestMethod = method
        if (body != null) { c.doOutput = true; c.outputStream.use { it.write(body.toByteArray()) } }
        return c.responseCode to ((if (c.responseCode < 400) c.inputStream else c.errorStream)?.readBytes()?.let(::String) ?: "")
    }
    private fun scramble(address: String, text: String): String { val k = Base64.getUrlDecoder().decode(address.substringAfter('#')); return text.toByteArray().mapIndexed { i, b -> "%02x".format((b.toInt() xor k[i].toInt()) and 255) }.joinToString("") }

    @Test fun aPhoneSendsTheCodeOnce() {
        val got = ArrayBlockingQueue<String>(2)
        PhoneLink(InetAddress.getByName("127.0.0.1"), PhoneLink.dropboxPage("https://www.dropbox.com/oauth2/authorize?a=1&b=2")) { got.add(it) }.use { l ->
            val (ok, page) = ask(l.address, "GET"); assertEquals(200, ok)
            assertTrue("a=1&amp;b=2" in page); assertFalse("the key stays out of the page", l.address.substringAfter('#') in page)
            assertEquals(404, ask(l.address.substringBeforeLast('/') + "/other", "GET").first)
            assertEquals(400, ask(l.address, "POST", "zz").first); assertEquals(400, ask(l.address, "POST", "00".repeat(200)).first)
            assertEquals(200, ask(l.address, "POST", scramble(l.address, "qlt_abc-DEF_123")).first)
            assertEquals("qlt_abc-DEF_123", got.poll(2, TimeUnit.SECONDS))
            assertEquals("one answer only", 410, ask(l.address, "POST", scramble(l.address, "again")).first); assertTrue(got.isEmpty())
        }
    }

    // ---- QuantiLink ----

    @Test fun quantiLinkAddressesMustBeHttps() {
        assertEquals("https://consensusportal.com", QuantiLink.address(" ConsensusPortal.com/ "))
        for (bad in listOf("http://consensusportal.com", "ftp://x.com", "https://", "https://me@x.com", "not an address")) assertNull(bad, QuantiLink.address(bad))
    }

    /** Runs against a real QuantiLink when QUANTILINK_TEST_URL and QUANTILINK_TEST_KEY are set; use a test account. */
    @Test fun aRealQuantiLinkTakesALongRecordingAndCarriesOn() {
        val url = System.getenv("QUANTILINK_TEST_URL"); val key = System.getenv("QUANTILINK_TEST_KEY")
        assumeTrue(url != null && key != null)
        val ql = QuantiLink(url!!, key!!); val home = ql.account().home
        assertEquals("My files / QuantiClip", home.shown); assertEquals("made once", home, ql.account().home)
        val name = "Recording ${System.nanoTime()}.mp4"; val f = recording(name); val q = queue(item(f).copy(folder = home.path))
        // Stopped partway through the second piece, then again from disk.
        assertEquals(Pass.TryLater, q.send(ql, keepGoing = { (q.all().single().offset) < PIECE }))
        assertEquals(PIECE, q.all().single().offset)
        val from = ArrayList<Long>()
        assertEquals(Pass.Done, Queue(File(tmp.root, "uploads.json")).send(ql, moved = { _, n -> from += n }))
        assertTrue("carried on", from.first() > PIECE)
        // The answer at the end got lost and the upload is gone: it is recognised by its checksum, not sent again.
        from.clear(); val again = Queue(File(tmp.root, "again.json")).apply { add(item(f).copy(folder = home.path, session = "0123456789abcdef01234567", offset = f.length(), size = f.length(), modified = f.lastModified())) }
        assertEquals(Pass.Done, again.send(ql, moved = { _, n -> from += n })); assertTrue(from.isEmpty())
        assertThrows(CloudProblem.SignInAgain::class.java) { QuantiLink(url, "qlt_wrong").account() }; Unit
    }
}
