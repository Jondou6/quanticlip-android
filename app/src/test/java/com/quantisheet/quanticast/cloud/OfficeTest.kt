package com.quantisheet.quanticast.cloud

import com.quantisheet.quanticast.cloud.FakeOffice.Companion.LOST
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import java.util.Random

/** Box and ShareFile, and signing in to them, against a stand-in for all three. */
class OfficeTest {
    @get:Rule val tmp = TemporaryFolder()

    private var access: Access? = Access("T1", "R1", Long.MAX_VALUE, "consensus.sharefile.com")
    private fun tokens(o: FakeOffice, p: Place) = Tokens(p, Connector(o.base), { access }, { access = it })
    private fun box(o: FakeOffice) = Box(tokens(o, Place.Box), Box.Hosts("${o.base}/2.0", "${o.base}/up"), pause = 1)
    private fun shareFile(o: FakeOffice) = ShareFile(tokens(o, Place.ShareFile), { o.base }, pause = 1)
    /** Both services, each with a stand-in of its own. */
    private fun both(trouble: () -> (FakeServer.Request) -> Pair<Int, String>? = { { null } }, run: (FakeOffice, Service, String) -> Unit) {
        FakeOffice(trouble()).use { run(it, box(it), "7") }; tmp.root.listFiles()!!.forEach { it.delete() }
        FakeOffice(trouble()).use { run(it, shareFile(it), "fo-new") }
    }

    /** Longer than Box's limit for pieces, and not a whole number of them. */
    private val bytes = ByteArray(22_000_000).also { Random(7).nextBytes(it) }
    private val small = ByteArray(300_000).also { Random(8).nextBytes(it) }
    private fun recording(b: ByteArray = bytes, name: String = "Recording 1.mp4") = File(tmp.root, name).apply { writeBytes(b) }
    private fun queue(folder: String, vararg f: File) = Queue(File(tmp.root, "uploads.json")).apply { f.forEach { add(Item(it.path, it.name, 1797871867000, folder, "x", clear = true)) } }
    private val again get() = Queue(File(tmp.root, "uploads.json"))
    private fun isPiece(r: FakeServer.Request) = r.method == "PUT" || "/sf-chunk" in r.path
    private fun isEnd(r: FakeServer.Request) = r.path.endsWith("/commit") || "/sf-finish" in r.path

    @Test fun recordingsArriveWhole() = both { o, s, folder ->
        for (b in listOf(bytes, small)) {
            val f = recording(b, "Recording ${b.size}.mp4"); val q = queue(folder, f)
            assertEquals(Pass.Done, q.send(s)); assertArrayEquals(b, o.files["$folder/${f.name}"]); assertTrue(mayClear(q.find(f.path)!!))
        }
    }

    @Test fun aDroppedConnectionCarriesOnWhereItStopped() = both({ var n = 0; { r -> if (isPiece(r) && ++n == 2) 503 to "busy" else null } }) { o, s, folder ->
        val q = queue(folder, recording())
        assertEquals(Pass.TryLater, q.send(s)); assertFalse(mayClear(q.all().single()))
        assertEquals(Pass.Done, again.send(s)); assertArrayEquals(bytes, o.files["$folder/Recording 1.mp4"])
        assertEquals("one upload", 1, o.seen.count { it.path.endsWith("/upload_sessions") || it.path.endsWith("/Upload2") })
        val sent = o.seen.filter(::isPiece); assertEquals("only the lost piece twice", bytes.size + sent[1].body.size, sent.sumOf { it.body.size })
    }

    @Test fun aLostAnswerToAPieceIsNoticed() = both({ var n = 0; { r -> if (isPiece(r) && ++n == 2) LOST else null } }) { o, s, folder ->
        val q = queue(folder, recording())
        assertEquals(Pass.TryLater, q.send(s)); assertEquals(Pass.Done, again.send(s)); assertArrayEquals(bytes, o.files["$folder/Recording 1.mp4"])
    }

    @Test fun aLostAnswerAtTheEndDoesNotSendItAllAgain() = both({ var n = 0; { r -> if (isEnd(r) && ++n == 1) LOST else null } }) { o, s, folder ->
        val q = queue(folder, recording())
        assertEquals(Pass.TryLater, q.send(s)); val pieces = o.seen.count(::isPiece)
        assertEquals(Pass.Done, again.send(s)); assertEquals(pieces, o.seen.count(::isPiece)); assertEquals(setOf("$folder/Recording 1.mp4"), o.files.keys.toSet())
    }

    @Test fun anExpiredUploadStartsOver() = both { o, s, folder ->
        val f = recording(); val q = queue(folder)
        val old = if (s is Box) "${o.base}/up/files/upload_sessions/S99" else """{"chunk":"${o.base}/sf-chunk?id=U99","finish":"${o.base}/sf-finish?id=U99"}"""
        q.add(Item(f.path, f.name, 1797871867000, folder, "x", session = old, offset = PIECE, size = f.length(), modified = f.lastModified()))
        assertEquals(Pass.Done, q.send(s)); assertArrayEquals(bytes, o.files["$folder/Recording 1.mp4"])
    }

    @Test fun anotherFileWithTheSameNameIsLeftAlone() = both { o, s, folder ->
        for (b in listOf(bytes, small)) {
            o.files.clear(); o.files["$folder/Recording 1.mp4"] = byteArrayOf(1); o.files["$folder/Recording 1 (2).mp4"] = ByteArray(b.size)
            assertEquals(Pass.Done, queue(folder, recording(b)).send(s))
            assertArrayEquals(byteArrayOf(1), o.files["$folder/Recording 1.mp4"]); assertArrayEquals(b, o.files["$folder/Recording 1 (3).mp4"]); assertEquals(3, o.files.size)
            File(tmp.root, "uploads.json").delete()
        }
    }

    @Test fun aRecordingThatIsAlreadyThereIsNotSentAgain() = both { o, s, folder ->
        for (b in listOf(bytes, small)) {
            o.files["$folder/Recording 1.mp4"] = b; val q = queue(folder, recording(b))
            assertEquals(Pass.Done, q.send(s)); assertEquals(1, o.files.size); assertEquals(0, o.seen.count(::isPiece)); File(tmp.root, "uploads.json").delete()
        }
    }

    @Test fun aCopyThatDoesNotMatchIsNeverCountedAsSent() = both({ { r -> if (isEnd(r)) (if ("commit" in r.path) 201 to """{"entries":[{"sha1":"00"}]}""" else 200 to """{"error":false,"value":[{"id":"x","md5":"00"}]}""") else null } }) { _, s, folder ->
        val q = queue(folder, recording())
        assertEquals(Pass.TryLater, q.send(s)); val i = q.all().single(); assertFalse(i.sent); assertFalse(mayClear(i)); assertNull(i.session)
    }

    @Test fun boxTakesItsTimeToPutPiecesTogether() {
        var n = 0
        FakeOffice { r -> if (isEnd(r) && ++n < 4) (if (n == 1) 400 to """{"code":"parts_mismatch"}""" else 202 to "") else null }.use { o ->
            assertEquals(Pass.Done, queue("7", recording()).send(box(o))); assertArrayEquals(bytes, o.files["7/Recording 1.mp4"])
        }
    }

    @Test fun shareFileMayWorkOutTheChecksumLater() = FakeOffice().use { o ->
        o.promptly = false
        assertEquals(Pass.Done, queue("fo-new", recording(small)).send(shareFile(o))); assertArrayEquals(small, o.files["fo-new/Recording 1.mp4"])
    }

    @Test fun troubleIsSaidPlainly() {
        fun said(answer: Pair<Int, String>, s: (FakeOffice) -> Service): String? { var out: String? = null; FakeOffice { r -> if (r.method == "POST" && "/up/" in r.path || "Upload2" in r.path) answer else null }.use { o -> queue("7", recording()).send(s(o), said = { out = it }) }; return out }
        assertEquals("Your Box is full.", said(403 to """{"code":"storage_limit_exceeded"}""", ::box))
        assertEquals("That recording is bigger than your Box plan allows for one file.", said(403 to """{"code":"file_size_limit_exceeded"}""", ::box))
        assertEquals("You can't add files to that ShareFile folder.", said(403 to "{}", ::shareFile))
    }

    @Test fun theSignInOnlyGoesToTheServiceItself() {
        FakeOffice { r -> if (r.path.endsWith("/upload_sessions")) 201 to """{"session_endpoints":{"upload_part":"https://box.com.evil.example/x"}}""" else null }.use { assertEquals(Pass.TryLater, queue("7", recording()).send(box(it))) }
        FakeOffice { r -> if ("Upload2" in r.path) 200 to """{"ChunkUri":"http://store.example/x","FinishUri":"http://store.example/y"}""" else null }.use { o ->
            var said: String? = null; queue("fo-new", recording()).send(shareFile(o), said = { said = it }); assertTrue(said!!.contains("secure")) }
        FakeOffice().use { o -> queue("fo-new", recording()).send(shareFile(o)); assertTrue(o.seen.filter { "/sf-" in it.path }.none { "authorization" in it.headers }) }
    }

    @Test fun accountsAndFolders() = FakeOffice().use { o ->
        assertEquals(Account("jon@example.com", Folder("QuantiClip", "7", "QuantiClip")), box(o).account())
        assertEquals(listOf("Meetings"), box(o).folders("").map { it.name })
        val s = shareFile(o)
        assertEquals(Account("jon@example.com", Folder("QuantiClip", "fo-new", "Personal Folders / QuantiClip")), s.account())
        assertEquals(listOf("fo-home", "fo-bids"), s.folders("").map { it.path }); assertEquals(listOf("fo-meetings"), s.folders("fo-home").map { it.path })
    }

    @Test fun accessIsRenewedOnceAndKept() = FakeOffice().use { o ->
        access = access!!.copy(until = 0); box(o).folders("")
        assertEquals("R1+", access!!.renewal); assertEquals("T1+", access!!.token); box(o).folders(""); assertEquals(1, o.count("/refresh"))
        // The service stopped taking it early.
        o.token = "other"; box(o).folders(""); assertEquals("R1++", access!!.renewal)
        // Taken away for good.
        o.token = "other"; o.renewal = "none"; assertThrows(CloudProblem.SignInAgain::class.java) { box(o).folders("") }; Unit
    }

    @Test fun troubleAtTheSignInServiceSignsNobodyOut() = FakeOffice { r -> if ("/refresh" in r.path) 502 to "{}" else null }.use { o ->
        access = access!!.copy(until = 0); assertThrows(CloudProblem.TryLater::class.java) { box(o).folders("") }; assertEquals("R1", access!!.renewal)
    }

    @Test fun signingInThroughTheBrowser() = FakeOffice().use { o ->
        val c = Connector(o.base); val s = c.SignIn(Place.ShareFile); val h = MessageDigest.getInstance("SHA-256").digest(s.secret.toByteArray())
        assertEquals("${o.base}/sharefile/${Base64.getUrlEncoder().withoutPadding().encodeToString(h)}", s.page); assertFalse(s.secret in s.page); assertEquals(43, s.secret.length)
        // The same sum as in connect/worker.test.js.
        val n = h.take(4).fold(0L) { a, b -> a * 256 + (b.toLong() and 255) } % 1_000_000; assertEquals("%06d".format(n), s.number.replace(" ", ""))
        assertNull(c.ask(s)); o.approved = Place.ShareFile
        assertEquals(listOf("T1", "R1", "consensus.sharefile.com"), c.ask(s)!!.let { listOf(it.token, it.renewal, it.host) })
        val a = Access("t", "r", 5, "h"); assertEquals(a, Access.of(a.text()))
        access = access!!.copy(until = Long.MAX_VALUE); tokens(o, Place.Box).end(); assertNull(access); assertEquals(1, o.count("/box/revoke"))
    }
}
