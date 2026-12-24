package com.quantisheet.quanticast.cloud

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.quantisheet.quanticast.BuildConfig
import com.quantisheet.quanticast.core.Live
import com.quantisheet.quanticast.core.Native
import com.quantisheet.quanticast.core.Store
import com.quantisheet.quanticast.ui.hasTouch
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Where recordings can go besides this device. */
enum class Place(
    val label: String,
    /** Its folders are known by ids, and the top level only holds places to put things in, not files. */
    val shelves: Boolean = false,
    /** Signing in happens in a browser and finishes by itself (see [Connector]), so nothing is pasted. */
    val inBrowser: Boolean = false,
) { Dropbox("Dropbox"), QuantiLink("QuantiLink", shelves = true), Box("Box", inBrowser = true), ShareFile("ShareFile", shelves = true, inBrowser = true) }

/**
 * Saving to the cloud: every new recording goes to a folder the person picked, and is then cleared off this device unless they
 * keep a copy. Off until they choose a service and sign in.
 *
 * A recording is always written to this device first, so a dropped connection can't harm it. Once finished it is lined up here
 * and WorkManager sends it in the background, never while recording, and carries on after a restart. The copy on this device
 * is cleared only after the service has the whole file and its checksum matches.
 */
object Cloud {
    private const val TAG = "QuantiClip"
    private lateinit var app: Context
    private lateinit var sp: SharedPreferences
    private lateinit var queue: Queue
    private lateinit var vault: Vault
    private lateinit var dropbox: Dropbox
    private var quantiLink: QuantiLink? = null
    private lateinit var connector: Connector
    private lateinit var box: Box
    private lateinit var shareFile: ShareFile
    private val work = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    /** The places on offer: Dropbox only in a build that has an app key, Box and ShareFile once our sign-in service knows them. */
    var places by mutableStateOf(listOf(Place.QuantiLink)); private set
    var place by mutableStateOf(Place.Dropbox); private set
    /** The service in use, for browsing its folders. */
    val service: Service get() = when (place) {
        Place.Dropbox -> dropbox
        Place.QuantiLink -> quantiLink ?: QuantiLink(QuantiLink.HOME, "")
        Place.Box -> box
        Place.ShareFile -> shareFile
    }
    /** New recordings go to [place]. */
    var on by mutableStateOf(false); private set
    /** Recordings also stay on this device after they are uploaded. */
    var keep by mutableStateOf(true); private set
    var wifiOnly by mutableStateOf(false); private set
    /** The signed-in account's email, or null when signed out. */
    var account by mutableStateOf<String?>(null); private set
    var folder by mutableStateOf<Folder?>(null); private set
    var signingIn by mutableStateOf(false); private set
    /** Recordings waiting to go up and ones that have, newest first. */
    var items by mutableStateOf<List<Item>>(emptyList()); private set
    /** The recording going up now and how much of it has, from 0 to 1. */
    var moving by mutableStateOf<Pair<String, Float>?>(null); private set
    /** Something the person needs to know or fix, in words for the screen. */
    var problem by mutableStateOf<String?>(null); private set
    private var stalled by mutableStateOf(false)
    private var online by mutableStateOf(true)
    private var onWifi by mutableStateOf(true)
    /** The recording open in the player, which must not vanish under the person. */
    @Volatile private var inUse: String? = null

    /** Where recordings go now, in full, such as "Dropbox / QuantiClip". */
    val where: String? get() = folder?.let { f -> (listOf(place.label) + f.shown.split("/").map { it.trim() }.filter { it.isNotEmpty() }).joinToString(" / ") }

    fun status(recording: Boolean): Status =
        Progress(problem, items.count(::wanted), ((moving?.second ?: 0f) * 100).toInt(), stalled, recording, online, wifiOnly, onWifi, items.any { it.sent }).status()
    val signInNeeded get() = account != null && (problem == signInAgain(place.label) || problem == QuantiLink.SIGN_IN)
    /** True when pressing "Try again" can help. */
    val canRetry get() = !signInNeeded && items.any(::wanted) && (problem != null || stalled)

    @Synchronized fun init(c: Context) {
        if (::app.isInitialized) return
        val ctx = c.applicationContext
        sp = ctx.getSharedPreferences("quanticlip-uploads", Context.MODE_PRIVATE)
        queue = Queue(File(ctx.filesDir, "uploads.json"))
        vault = Vault(ctx)
        dropbox = Dropbox(BuildConfig.DROPBOX_KEY, vault)
        connector = Connector(BuildConfig.SIGN_IN); box = Box(tokens(Place.Box)); shareFile = ShareFile(tokens(Place.ShareFile))
        val ready = BuildConfig.SIGN_IN_PLACES.split(',').map { it.trim() }
        places = Place.entries.filter { if (it == Place.Dropbox) BuildConfig.DROPBOX_KEY.isNotEmpty() else !it.inBrowser || it.name in ready }
        place = Place.entries.firstOrNull { it.name == sp.getString("place", null) } ?: Place.Dropbox
        if (place == Place.QuantiLink) quantiLink = QuantiLink(vault.quantiLinkServer ?: QuantiLink.HOME, vault.quantiLinkKey ?: "")
        on = sp.getBoolean("on", false); wifiOnly = sp.getBoolean("wifiOnly", false)
        keep = sp.getBoolean("keep", hasTouch(ctx)) // a TV has little room, so there recordings move instead of being copied
        account = sp.getString("account", null)
        folder = sp.getString("folder", null)?.let { Folder(sp.getString("folderName", null) ?: it, it, sp.getString("folderShown", null) ?: it) }
        problem = sp.getString("problem", null)
        app = ctx
        show(); watchConnection()
        kick()
    }

    /** Follows the connection, only to say why recordings are waiting. WorkManager decides by itself when to send. */
    private fun watchConnection() {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return
        online = cm.activeNetwork != null
        try {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) { online = true; onWifi = c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) }
                override fun onLost(n: Network) { online = false }
            })
        } catch (e: RuntimeException) { Log.w(TAG, "can't follow the connection", e) }
    }

    /** This device's own address on the Wi-Fi or cable, for [PhoneLink]; null when there isn't one a phone could reach. */
    fun localAddress(): InetAddress? {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return null
        return cm.getLinkProperties(cm.activeNetwork)?.linkAddresses?.map { it.address }?.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
    }

    // ---- Settings ----

    /** On: recordings made from now on go to [place]. Off: they stay here, as do ones still waiting, except those sent by hand. */
    fun turn(v: Boolean) {
        if (v && !on) sp.edit().putLong("since", System.currentTimeMillis()).apply()
        on = v; sp.edit().putBoolean("on", v).apply()
        if (!v) WorkManager.getInstance(app).cancelUniqueWork(WORK)
        kick(restart = !v)
    }
    fun wifiOnly(v: Boolean) { wifiOnly = v; sp.edit().putBoolean("wifiOnly", v).apply(); kick(restart = true) }
    /** Turning it on also spares recordings that were about to be cleared. */
    fun keep(v: Boolean) {
        keep = v; sp.edit().putBoolean("keep", v).apply()
        work.execute { queue.changeAll { if (v) it.copy(clear = false) else if (!it.sent && !it.byHand) it.copy(clear = true) else it }; show() }
    }
    fun folder(f: Folder) { folder = f; sp.edit().putString("folder", f.path).putString("folderName", f.name).putString("folderShown", f.shown).apply() }
    private fun wanted(i: Item) = !i.sent && (on || i.byHand)
    private fun say(p: String?) { problem = p; sp.edit().putString("problem", p).apply() }
    private fun show() { items = queue.all().sortedByDescending { it.takenAt } }

    // ---- Sign-in ----

    /** Dropbox's sign-in page for a new sign-in. It ends with a code for [finishDropbox]. */
    fun dropboxPage(): String { val v = Dropbox.secret(); vault.verifier = v; return dropbox.signInPage(v) }

    /** Finishes signing in with the code Dropbox showed. [done] gets what went wrong, or null, on the main thread. */
    fun finishDropbox(code: String, done: (String?) -> Unit) {
        val verifier = vault.verifier ?: return done("That sign-in ran out. Open Dropbox again for a new code.")
        connect(Place.Dropbox, "Dropbox didn't accept that code. Codes work once and run out quickly, so get a new one.", done) {
            dropbox.finishSignIn(code.filterNot { it.isWhitespace() }, verifier); vault.verifier = null; dropbox.account()
        }
    }

    /** Connects to QuantiLink with a key the person made there. [done] gets what went wrong, or null, on the main thread. */
    fun connectQuantiLink(address: String, key: String, done: (String?) -> Unit) {
        val server = standIn ?: QuantiLink.address(address) ?: return done("That isn't a web address QuantiClip can use. It should look like consensusportal.com.")
        val tidy = key.filterNot { it.isWhitespace() }
        if (tidy.isEmpty() || tidy.any { it.code !in 0x21..0x7E }) return done("That key has characters a QuantiLink key can't have. Copy it again.")
        connect(Place.QuantiLink, "QuantiLink didn't accept that key. Check that you copied all of it.", done) {
            val q = QuantiLink(server, tidy); val a = q.account()
            vault.quantiLinkServer = server; vault.quantiLinkKey = tidy; quantiLink = q; a
        }
    }

    /** Starts signing in to Box or ShareFile: show its page, then keep asking [arrived]. */
    fun signIn(to: Place) = connector.SignIn(to)

    /** The access from [s] once the person is done in the browser, or null. Blocks, so call it from a background thread. */
    fun arrived(s: Connector.SignIn): Access? = connector.ask(s)

    /** Finishes signing in to Box or ShareFile. [done] gets what went wrong, or null, on the main thread. */
    fun finishSignIn(to: Place, a: Access, done: (String?) -> Unit) = connect(to, "${to.label} didn't accept the sign-in. Try once more.", done) {
        vault.access(to, a); (if (to == Place.Box) box else shareFile).account()
    }

    /** One per service, so two threads never renew the same access twice. */
    private val tokens = HashMap<Place, Tokens>()
    @Synchronized private fun tokens(p: Place) = tokens.getOrPut(p) { Tokens(p, connector, { vault.access(p) }, { vault.access(p, it) }) }

    private fun connect(to: Place, wrong: String, done: (String?) -> Unit, sign: () -> Account) {
        signingIn = true
        work.execute {
            val said = try { connected(to, sign()); null }
                catch (e: CloudProblem.SignInAgain) { wrong }
                catch (e: CloudProblem) { Log.w(TAG, "sign-in", e); if (e is CloudProblem.TryLater) "Couldn't reach ${to.label}. Check the connection and try again." else e.message }
                finally { signingIn = false }
            main.post { done(said) }
        }
    }

    private fun connected(to: Place, a: Account) {
        // Recordings left over from another account must not land in this one. They stay on this device.
        if (place != to || (account != null && account != a.label)) { queue.clear(); folder = null; if (account != null && place != to) forget(place) }
        place = to; account = a.label
        sp.edit().putString("place", to.name).putString("account", a.label).apply()
        if (folder == null) folder(a.home)
        say(null); show(); turn(true)
    }

    private fun forget(p: Place) = when (p) {
        Place.Dropbox -> dropbox.signOut()
        Place.QuantiLink -> { vault.quantiLinkKey = null; vault.quantiLinkServer = null; quantiLink = null }
        Place.Box, Place.ShareFile -> tokens(p).end()
    }

    /** Signs out and forgets what was waiting. Recordings that haven't gone up stay on this device. */
    fun signOut() {
        turn(false)
        account = null; folder = null; stalled = false; say(null)
        sp.edit().remove("account").remove("folder").remove("folderName").remove("folderShown").apply()
        val was = place
        work.execute { queue.clear(); show(); forget(was) }
    }

    // ---- Lining up ----

    /** Called when a recording ends, however it ended, also when the app itself isn't open. */
    fun recordingEnded(f: File?) = work.execute {
        if (f != null && on && f.exists() && Native.finish(f.path) in 0..1) lineUp(f, 0.0, byHand = false)
        kick()
    }

    /**
     * Called with the recordings on this device. Ones made since saving to the cloud was turned on go up, which also covers
     * trimmed copies and recordings repaired after a crash.
     */
    fun saw(list: List<Store.Recording>) {
        if (!on || account == null) return
        val since = sp.getLong("since", Long.MAX_VALUE)
        work.execute {
            var more = false
            list.filter { it.at >= since }.forEach { r ->
                val i = queue.find(r.file.path)
                if (i == null || (i.sent && (i.size != r.bytes || i.modified != r.at))) { lineUp(r.file, r.seconds, byHand = false); more = true }
                else if (i.seconds == 0.0) queue.change(i.path) { it.copy(seconds = r.seconds) }
            }
            show(); clearSent(); if (more || !sending) kick()
        }
    }

    /** Sends one recording because the person asked. It also stays on this device. */
    fun sendByHand(r: Store.Recording) = work.execute { lineUp(r.file, r.seconds, byHand = true); say(null); kick(restart = !sending) }

    private fun lineUp(f: File, seconds: Double, byHand: Boolean) {
        val to = folder ?: return
        if (account == null || !f.exists()) return
        try { queue.add(Item(f.path, f.name, f.lastModified(), to.path, where ?: "", seconds, clear = !byHand && !keep, byHand = byHand)) }
        catch (e: Exception) { Log.e(TAG, "queue", e); say("A recording couldn't be lined up for upload. It's still on this device.") }
        show()
    }

    /** The person deleted it here. If it was still waiting, it isn't sent; a copy already in the cloud stays there. */
    fun deleted(f: File) = work.execute { if (queue.find(f.path)?.sent == false) queue.remove(f.path); queue.tidy(); show() }

    /** The person shared it or saved it elsewhere from here, so another app may still be reading it: leave it on this device. */
    fun spare(f: File) = work.execute { queue.change(f.path) { it.copy(clear = false) }; show() }

    /** The player opened or closed this recording. */
    fun open(f: File?) { inUse = f?.path; if (f == null) work.execute { clearSent() } }

    private fun clearSent() {
        val done = queue.all().filter { mayClear(it) && it.path != inUse }
        done.forEach { if (it.file.delete()) Log.i(TAG, "cleared ${it.name}, it is in the cloud") }
        queue.tidy(); show()
        if (done.isNotEmpty()) main.post { Store.refresh() }
    }

    // ---- Sending ----

    /**
     * Asks Android to send what is waiting. A pass already going is followed by another, for recordings added meanwhile; one
     * sitting out a delay after a failure is replaced, so opening the app or finishing a recording tries again right away.
     */
    fun kick(restart: Boolean = false) {
        if (account == null || queue.all().none(::wanted)) return
        val request = OneTimeWorkRequestBuilder<UploadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
        WorkManager.getInstance(app).enqueueUniqueWork(WORK, if (sending && !restart) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE, request)
    }

    /** The person pressed "Try again": start over now instead of when Android next gets to it. */
    fun retry() { stalled = false; say(null); kick(restart = true) }

    @Volatile private var sending = false
    private val oneAtATime = Any()

    /** One pass over the queue. Recording comes first: nothing is sent while it runs, so it can't make the picture stutter. */
    internal fun send(go: () -> Boolean): Pass = synchronized(oneAtATime) {
        if (account == null) return Pass.Done
        sending = true; stalled = false
        val who = account
        val keepGoing = { go() && Live.state.value == Live.State.Idle && account == who }
        try {
            queue.send(service, keepGoing, ::wanted, moved = { i, n -> val f = n.toFloat() / maxOf(1, i.file.length()); if (moving?.first != i.path || f >= (moving?.second ?: 0f) + 0.01f || f < (moving?.second ?: 0f)) moving = i.path to f },
                said = ::say, arrived = { show(); clearSent() }).also { stalled = it == Pass.TryLater && keepGoing() }
        } finally { sending = false; moving = null; show() }
    }

    /** For tests: the address of a stand-in for QuantiLink on this device, used whatever is typed. */
    @androidx.annotation.VisibleForTesting var standIn: String? = null

    /** For tests: a stand-in for Dropbox on this device. */
    @androidx.annotation.VisibleForTesting fun standInDropbox(hosts: Dropbox.Hosts) { dropbox = Dropbox("test", vault, hosts); places = listOf(Place.Dropbox, Place.QuantiLink) }

    /** For tests: a stand-in for the sign-in service, Box and ShareFile on this device. */
    @androidx.annotation.VisibleForTesting fun standInBrowser(at: String) {
        connector = Connector(at); places = Place.entries; tokens.clear()
        box = Box(tokens(Place.Box), Box.Hosts("$at/2.0", "$at/up"), pause = 50); shareFile = ShareFile(tokens(Place.ShareFile), { at }, pause = 50)
    }

    private const val WORK = "save-to-cloud"
}

/** One background pass over the queue. Android may stop it after ten minutes; the next one carries on where it was. */
class UploadWorker(c: Context, p: WorkerParameters) : Worker(c, p) {
    override fun doWork(): Result {
        Cloud.init(applicationContext)
        return when (Cloud.send { !isStopped }) {
            Pass.Done -> Result.success()
            Pass.TryLater -> Result.retry()
            Pass.SignInAgain -> Result.failure()
        }
    }
}
