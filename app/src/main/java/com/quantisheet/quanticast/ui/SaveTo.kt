package com.quantisheet.quanticast.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.quantisheet.quanticast.cloud.Cloud
import com.quantisheet.quanticast.cloud.CloudProblem
import com.quantisheet.quanticast.cloud.Folder
import com.quantisheet.quanticast.cloud.Item
import com.quantisheet.quanticast.cloud.PhoneLink
import com.quantisheet.quanticast.cloud.Place
import com.quantisheet.quanticast.cloud.QuantiLink
import com.quantisheet.quanticast.cloud.Status
import com.quantisheet.quanticast.core.Plan
import com.quantisheet.quanticast.core.Quality
import com.quantisheet.quanticast.core.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Amber = Color(0xFFC77700)

/** "TV" or "device", for sentences. */
@Composable private fun here() = if (LocalTouch.current) "device" else "TV"

// ---- On the Record page ----

/** Where new recordings go, under the microphone switch. */
@Composable
fun SaveToRow(live: Boolean, open: () -> Unit) {
    val p = LocalPalette.current; val cloud = Cloud.on && Cloud.account != null
    Line(if (cloud) Glyph.Cloud else if (LocalTouch.current) Glyph.Phone else Glyph.Tv, "Save to", if (cloud) Cloud.where ?: "" else "This ${here()}", Modifier.testTag("save-to"), tint = if (cloud) Red else p.soft, enabled = !live, onClick = open)
}

/** One line under the recordings saying how uploads are going, when there is something to say. */
@Composable
fun UploadLine(recording: Boolean) {
    if (Cloud.account == null) return
    val s = Cloud.status(recording); val p = LocalPalette.current
    if (s.kind == Status.Kind.Ready || s.kind == Status.Kind.Done) return
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (s.kind == Status.Kind.Trouble) Glyph.Info else Glyph.CloudUp, null, Modifier.size(18.dp), tint = if (s.kind == Status.Kind.Trouble) Amber else p.soft)
        Spacer(Modifier.width(8.dp))
        Text(s.words, style = Type.footnote.copy(fontFeatureSettings = "tnum"), color = if (s.kind == Status.Kind.Trouble) Amber else p.soft, modifier = Modifier.weight(1f).testTag("upload-status"))
        if (Cloud.canRetry) TextAction("Try again", Modifier.testTag("upload-retry")) { Cloud.retry() }
    }
}

/** What a recording's own row says about its upload, or null when it has none. */
fun uploadWords(r: Store.Recording): String? {
    val i = Cloud.items.firstOrNull { it.path == r.file.path } ?: return null
    if (i.sent) return "In ${i.shown.substringBefore(" / ")}"
    return Cloud.moving?.takeIf { it.first == i.path }?.let { "Uploading ${(it.second * 100).toInt()}%" } ?: if (Cloud.on || i.byHand) "Waiting to upload" else null
}

/** Recordings that went to the cloud and are no longer on this device, so nobody wonders where they are. */
@Composable
fun MovedList(items: List<Item>, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Column(modifier) {
        SectionLabel("Moved to the cloud")
        Panel(Modifier.fillMaxWidth().testTag("moved"), padding = 0.dp) {
            items.forEachIndexed { k, i ->
                if (k > 0) Divider(Modifier.padding(start = 64.dp))
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(p.fill), contentAlignment = Alignment.Center) { Icon(Glyph.CloudDone, null, Modifier.size(22.dp), tint = p.soft) }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(i.name.removeSuffix(".mp4"), style = Type.body, color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(i.shown + "  ·  " + ago(i.sentAt), style = Type.footnote, color = p.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

private fun ago(at: Long, now: Long = System.currentTimeMillis()): CharSequence = if (now - at < DateUtils.MINUTE_IN_MILLIS) "Just now" else DateUtils.getRelativeTimeSpanString(at, now, DateUtils.MINUTE_IN_MILLIS)

// ---- The Save to screen ----

private sealed class View {
    data object Choose : View()
    data class Connect(val to: Place) : View()
    data object Folders : View()
}

@Composable
fun SaveToScreen(close: () -> Unit) {
    val p = LocalPalette.current
    var view by remember { mutableStateOf<View>(View.Choose) }
    val trail = remember { mutableStateListOf<Folder>() }
    fun back() { when { view == View.Choose -> close(); view == View.Folders && trail.size > 1 -> trail.removeAt(trail.lastIndex); else -> view = View.Choose } }
    Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(p.page).windowInsetsPadding(WindowInsets.safeDrawing).imePadding().padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.widthMax().padding(top = 14.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(when (val v = view) { View.Choose -> "Save recordings to"; is View.Connect -> "Connect ${v.to.label}"; View.Folders -> trail.lastOrNull()?.name ?: Cloud.place.label }, style = Type.title, color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                TextAction(if (view == View.Choose) "Done" else "Back", Modifier.testTag("save-to-back"), strong = true) { back() }
            }
            when (val v = view) {
                View.Choose -> Choose({ view = View.Connect(it) }) { trail.clear(); trail += Folder(Cloud.place.label, ""); view = View.Folders }
                is View.Connect -> Connect(v.to) { view = View.Choose }
                View.Folders -> Folders(trail) { view = View.Choose }
            }
        }
    }
}

/** With a remote, the focus starts on [to] once the window can take it. */
@Composable
private fun StartOn(to: FocusRequester, key: Any? = Unit) {
    val touch = LocalTouch.current; val view = LocalView.current
    LaunchedEffect(key) { if (!touch) { var n = 0; while (!view.hasWindowFocus() && n++ < 60) delay(50); delay(100); runCatching { to.requestFocus() } } }
}

@Composable
private fun Choose(connect: (Place) -> Unit, folders: () -> Unit) {
    val p = LocalPalette.current; val device = here(); val touch = LocalTouch.current
    val first = remember { FocusRequester() }; StartOn(first)
    val cloud = Cloud.on && Cloud.account != null
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Panel(Modifier.widthMax(), padding = 8.dp) {
            Choice(if (touch) Glyph.Phone else Glyph.Tv, "This $device", "Recordings stay here until you move or delete them", !cloud, Modifier.testTag("place-here").then(if (!cloud) Modifier.focusRequester(first) else Modifier)) { Cloud.turn(false) }
            Cloud.places.forEach { pl ->
                Divider(Modifier.padding(start = 48.dp))
                val mine = Cloud.account != null && Cloud.place == pl; val chosen = cloud && mine
                Choice(when (pl) { Place.Dropbox -> Glyph.Cloud; Place.QuantiLink -> Glyph.Link; Place.Box -> Glyph.Crate; Place.ShareFile -> Glyph.Shared }, pl.label, if (mine) Cloud.account!! else if (touch) "Sign in and pick a folder" else "Sign in with your phone, no typing on the TV", chosen,
                    Modifier.testTag("place-${pl.label}").then(if (chosen) Modifier.focusRequester(first) else Modifier)) {
                    if (mine && !Cloud.signInNeeded) Cloud.turn(true) else connect(pl)
                }
            }
        }
        if (cloud) {
            Spacer(Modifier.height(18.dp))
            Panel(Modifier.widthMax(), padding = 8.dp) {
                Line(Glyph.Folder, "Folder", Cloud.where ?: "Choose a folder", Modifier.testTag("folder"), onClick = folders)
                Divider(Modifier.padding(start = 48.dp))
                Toggle(Glyph.Copy, "Keep a copy on this $device", if (Cloud.keep) "Recordings stay here too, and take up room" else "Cleared from here once the uploaded copy is checked", Cloud.keep, Modifier.testTag("keep")) { Cloud.keep(it) }
                if (touch) {
                    Divider(Modifier.padding(start = 48.dp))
                    Toggle(Glyph.Wifi, "Wi-Fi only", if (Cloud.wifiOnly) "Recordings wait until you're on Wi-Fi" else "Uses mobile data too", Cloud.wifiOnly, Modifier.testTag("wifi-only")) { Cloud.wifiOnly(it) }
                }
            }
        }
        val s = Cloud.status(recording = false)
        Column(Modifier.widthMax().padding(start = 6.dp, end = 6.dp, top = 16.dp)) {
            if (Cloud.account != null && s.kind != Status.Kind.Ready) Text(s.words, style = Type.callout, color = if (s.kind == Status.Kind.Trouble) Amber else p.ink, modifier = Modifier.padding(bottom = 10.dp).testTag("upload-words"))
            if (cloud) {
                val c = LocalContext.current
                val hour = remember { val q = Quality.of(Store.prefs(c).getString("quality", null)); (Plan.videoBitsPerSecond(1920, 1080, 30, q) + Plan.audioBitsPerSecond(q)) * 450L }
                val free = remember(Cloud.items) { Store.recordingsDir(c).usableSpace }
                Hint(Glyph.Info, "Each recording is written on this $device first, so a dropped connection can't spoil it, and uploads when you stop. An hour needs about ${Plan.about(hour)}. This $device has ${Plan.about(free)} free.", Modifier.fillMaxWidth())
            } else if (touch) Hint(Glyph.Info, "For any other app on this device, such as ${if (Place.Box in Cloud.places) "" else "Box or "}WeTransfer, open a recording and press Share.", Modifier.fillMaxWidth())
            if (Cloud.account != null) TextAction("Sign out of ${Cloud.place.label}", Modifier.padding(top = 10.dp).testTag("sign-out")) { Cloud.signOut() }
        }
    }
}

// ---- Signing in ----

@Composable
private fun Connect(to: Place, done: () -> Unit) {
    val touch = LocalTouch.current
    var byHand by remember { mutableStateOf(touch) }
    if (to.inBrowser) InBrowser(to, done) else if (byHand) TypeIt(to, done) else WithPhone(to, done) { byHand = true }
}

/** On a TV: a square code for the phone, which does the signing in and sends the answer over the Wi-Fi. */
@Composable
private fun WithPhone(to: Place, done: () -> Unit, type: () -> Unit) {
    val p = LocalPalette.current; val view = LocalView.current
    var problem by remember { mutableStateOf<String?>(null) }
    var round by remember { mutableIntStateOf(0) }
    var address by remember { mutableStateOf<String?>(null) }
    val main = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    val first = remember { FocusRequester() }; StartOn(first)
    DisposableEffect(round) {
        val at = Cloud.localAddress()
        val link = if (at == null) null else runCatching {
            PhoneLink(at, if (to == Place.Dropbox) PhoneLink.dropboxPage(Cloud.dropboxPage()) else PhoneLink.quantiLinkPage(QuantiLink.HOME)) { text ->
                main.post {
                    // One code, one answer: if it was wrong, a new square takes its place.
                    val end: (String?) -> Unit = { why -> if (why == null) done() else { problem = why; round++ } }
                    if (to == Place.Dropbox) Cloud.finishDropbox(text, end) else Cloud.connectQuantiLink(QuantiLink.HOME, text, end)
                }
            }
        }.getOrNull()
        address = link?.address
        onDispose { link?.close() }
    }
    DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
    Row(Modifier.widthWide().padding(top = 16.dp).verticalScroll(rememberScrollState()).padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(44.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
        address?.let { Square(it, 260.dp, Modifier.testTag("square")) }
        Column(Modifier.weight(1f, fill = false)) {
            if (Cloud.signingIn) Text("Connecting to ${to.label}…", style = Type.title, color = p.ink)
            else if (address == null) Text("This TV isn't on a network a phone can reach. Check its Wi-Fi, or type the ${if (to == Place.Dropbox) "code" else "key"} here.", style = Type.body, color = p.ink)
            else {
                Step(1, "Point your phone's camera at the code", "The phone has to be on the same Wi-Fi as this TV")
                Step(2, if (to == Place.Dropbox) "Sign in to Dropbox and copy its code" else "Make an access key in QuantiLink and copy it", "The page on your phone takes you there")
                Step(3, "Paste it on the page and send", "This TV finishes by itself")
            }
            problem?.let { Text(it, style = Type.callout, color = Amber, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp).testTag("connect-problem")) }
            Spacer(Modifier.height(10.dp))
            Pill("Type it here instead", Modifier.focusRequester(first).testTag("type-instead"), onClick = type)
        }
    }
}

/**
 * Box and ShareFile sign in on their own page in a browser, on a phone for a TV, and the result comes here by itself. The
 * same number on both sides shows the person that it's this device they are connecting.
 */
@Composable
private fun InBrowser(to: Place, done: () -> Unit) {
    val p = LocalPalette.current; val c = LocalContext.current; val view = LocalView.current; val touch = LocalTouch.current
    var round by remember { mutableIntStateOf(0) }
    val signIn = remember(round) { Cloud.signIn(to) }
    var problem by remember { mutableStateOf<String?>(null) }
    var opened by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }; StartOn(first)
    LaunchedEffect(signIn) {
        while (true) {
            delay(2500)
            // A lost connection only means asking again; the sign-in waits for ten minutes.
            val a = withContext(Dispatchers.IO) { try { Cloud.arrived(signIn) } catch (_: CloudProblem) { null } } ?: continue
            Cloud.finishSignIn(to, a) { why -> if (why == null) done() else { problem = why; opened = false; round++ } }
            break
        }
    }
    DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
    @Composable fun trouble(m: Modifier) { problem?.let { Text(it, style = Type.callout, color = Amber, modifier = m.testTag("connect-problem")) } }
    if (touch) Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Panel(Modifier.widthMax(), padding = 22.dp) {
            Text("Sign in to ${to.label}", style = Type.headline, color = p.ink)
            Text("Your browser opens. Continue if it shows this same number, sign in, then come back here.", style = Type.callout, color = p.soft, modifier = Modifier.padding(top = 4.dp, bottom = 18.dp))
            Number(signIn.number, Modifier.align(Alignment.CenterHorizontally))
            Spacer(Modifier.height(20.dp))
            Pill(if (Cloud.signingIn) "Connecting…" else "Open ${to.label}", Modifier.fillMaxWidth().testTag("open-page"), primary = true, enabled = !Cloud.signingIn) {
                try { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(signIn.page))); opened = true; problem = null } catch (_: ActivityNotFoundException) { problem = "There's no browser on this device to sign in with." }
            }
            if (opened && !Cloud.signingIn) Text("Waiting for you to finish in the browser", style = Type.footnote, color = p.soft, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 12.dp))
            trouble(Modifier.padding(top = 12.dp))
        }
    } else Row(Modifier.widthWide().padding(top = 16.dp).verticalScroll(rememberScrollState()).padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(44.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
        Square(signIn.page, 260.dp, Modifier.testTag("square"))
        Column(Modifier.weight(1f, fill = false)) {
            if (Cloud.signingIn) Text("Connecting to ${to.label}…", style = Type.title, color = p.ink)
            else {
                Step(1, "Point your phone's camera at the code", "The phone can be on any connection")
                Step(2, "Check that it shows this number", null) { Number(signIn.number, Modifier.padding(top = 2.dp)) }
                Step(3, "Sign in to ${to.label} on the phone", "This TV finishes by itself")
            }
            trouble(Modifier.padding(top = 4.dp, bottom = 12.dp))
            Spacer(Modifier.height(10.dp))
            Pill("Show a new code", Modifier.focusRequester(first).testTag("new-code")) { problem = null; round++ }
        }
    }
}

@Composable
private fun Number(text: String, modifier: Modifier) = Text(text, modifier.testTag("number"), style = Type.title.copy(fontFeatureSettings = "tnum"), color = LocalPalette.current.ink)

@Composable
private fun Step(n: Int, title: String, words: String?, more: @Composable () -> Unit = {}) {
    val p = LocalPalette.current
    Row(Modifier.padding(bottom = 18.dp)) {
        Box(Modifier.size(28.dp).clip(RoundedCornerShape(9.dp)).background(Red.copy(alpha = if (p.dark) 0.2f else 0.09f)), contentAlignment = Alignment.Center) { Text("$n", style = Type.callout.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = Red) }
        Spacer(Modifier.width(14.dp))
        Column { Text(title, style = Type.headline, color = p.ink); if (words != null) Text(words, style = Type.callout, color = p.soft); more() }
    }
}

/** A square (QR) code, always dark on white with a clear edge so cameras read it in the dark look too. */
@Composable
private fun Square(text: String, size: Dp, modifier: Modifier = Modifier) {
    val m: BitMatrix = remember(text) { QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L)) }
    Box(modifier.clip(RoundedCornerShape(22.dp)).background(Color.White).border(BorderStroke(0.75.dp, LocalPalette.current.hairline), RoundedCornerShape(22.dp)).padding(20.dp).semantics { contentDescription = "Code to scan with your phone" }) {
        Canvas(Modifier.size(size)) {
            val k = this.size.width / m.width
            // Whole runs at once, a hair wide, so no light seams show between the squares.
            for (y in 0 until m.height) { var x = 0; while (x < m.width) { if (!m[x, y]) { x++; continue }; val from = x; while (x < m.width && m[x, y]) x++; drawRect(Color(0xFF1D1D1F), Offset(from * k, y * k), Size((x - from) * k + 0.5f, k + 0.5f)) } }
        }
    }
}

/** On a phone or tablet, or on a TV whose phone can't reach it: open the page, then paste or type what it gives. */
@Composable
private fun TypeIt(to: Place, done: () -> Unit) {
    val p = LocalPalette.current; val c = LocalContext.current; val touch = LocalTouch.current; val dropbox = to == Place.Dropbox
    // One sign-in for as long as this is open: the code only fits the page it came from.
    val page = remember { if (dropbox) Cloud.dropboxPage() else QuantiLink.HOME }
    var text by remember { mutableStateOf("") }
    var site by remember { mutableStateOf(QuantiLink.HOME.removePrefix("https://")) }
    var problem by remember { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }; StartOn(first)
    val ready = text.isNotBlank() && !Cloud.signingIn
    fun go() { if (!ready) return; problem = null; val end: (String?) -> Unit = { if (it == null) done() else problem = it }; if (dropbox) Cloud.finishDropbox(text, end) else Cloud.connectQuantiLink(site, text, end) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Panel(Modifier.widthMax(), padding = 22.dp) {
            Text(if (dropbox) "Sign in to Dropbox" else "Make an access key", style = Type.headline, color = p.ink)
            Text(if (dropbox) "Press Allow on Dropbox's page. It then shows a code. ${if (touch) "Copy it and come back." else "Type it below."}" else "In QuantiLink, press your name, then Account settings, then Desktop sync. Make a key for this ${here()}${if (touch) " and copy it" else ""}.", style = Type.callout, color = p.soft, modifier = Modifier.padding(top = 4.dp, bottom = 14.dp))
            if (touch) Pill("Open ${to.label}", Modifier.fillMaxWidth().testTag("open-page")) {
                try { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page))) } catch (_: ActivityNotFoundException) { problem = "There's no browser on this device to sign in with." }
            } else if (dropbox) { Square(page, 180.dp); Spacer(Modifier.height(16.dp)) }
            Spacer(Modifier.height(16.dp))
            if (!dropbox) { Entry(site, { site = it }, "Address", KeyboardType.Uri, Modifier.testTag("site")) {}; Spacer(Modifier.height(10.dp)) }
            Entry(text, { text = it }, if (dropbox) "Code from Dropbox" else "Access key", KeyboardType.Ascii, Modifier.focusRequester(first).testTag("secret"), ::go)
            problem?.let { Text(it, style = Type.callout, color = Amber, modifier = Modifier.padding(top = 12.dp).testTag("connect-problem")) }
            Spacer(Modifier.height(16.dp))
            Pill(if (Cloud.signingIn) "Connecting…" else "Connect", Modifier.fillMaxWidth().testTag("connect"), primary = true, enabled = ready, onClick = ::go)
        }
    }
}

@Composable
private fun Entry(value: String, change: (String) -> Unit, hint: String, type: KeyboardType, modifier: Modifier, go: () -> Unit) {
    val p = LocalPalette.current; val src = remember { MutableInteractionSource() }; val focus = LocalFocusManager.current
    BasicTextField(value, change, modifier.fillMaxWidth()
        // Up and down leave the field, or a remote would be stuck in it.
        .onPreviewKeyEvent { e -> if (e.key != Key.DirectionUp && e.key != Key.DirectionDown) false else { if (e.type == KeyEventType.KeyDown) focus.moveFocus(if (e.key == Key.DirectionUp) FocusDirection.Up else FocusDirection.Down); true } }
        .ring(src, RoundedCornerShape(14.dp), lift = 1f).semantics { contentDescription = hint },
        textStyle = Type.body.copy(color = p.ink), cursorBrush = SolidColor(Red), singleLine = true, interactionSource = src,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = type, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { focus.moveFocus(FocusDirection.Down); go() }),
        decorationBox = { inner -> Box(Modifier.clip(RoundedCornerShape(14.dp)).background(p.fill).padding(horizontal = 16.dp, vertical = 14.dp)) { if (value.isEmpty()) Text(hint, style = Type.body, color = p.faint); inner() } })
}

// ---- Picking a folder ----

@Composable
private fun Folders(trail: MutableList<Folder>, done: () -> Unit) {
    val p = LocalPalette.current; val scope = rememberCoroutineScope()
    val at = trail.last()
    val inside = !Cloud.place.shelves || trail.size > 1
    var list by remember { mutableStateOf<List<Folder>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    val first = remember { FocusRequester() }
    LaunchedEffect(at, tries) {
        list = null; problem = null
        try { list = withContext(Dispatchers.IO) { Cloud.service.folders(at.path) } } catch (e: CloudProblem) { problem = e.message }
    }
    if (list != null || problem != null) StartOn(first, at to tries)
    fun use(f: Folder) { Cloud.folder(f.copy(shown = trail.drop(1).joinToString(" / ") { it.name })); done() }
    val hasOwn = list?.any { it.name == "QuantiClip" } == true
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (inside) {
            Pill("Save here", Modifier.widthMax().focusRequester(first).testTag("folder-use"), primary = true, enabled = list != null) { use(at) }
            Spacer(Modifier.height(16.dp))
        }
        val l = list
        when {
            problem != null -> { Text(problem!!, style = Type.callout, color = p.soft, textAlign = TextAlign.Center); Spacer(Modifier.height(10.dp)); Pill("Try again", if (inside) Modifier else Modifier.focusRequester(first)) { tries++ } }
            l == null -> Text("Loading…", style = Type.callout, color = p.faint, modifier = Modifier.padding(24.dp))
            else -> Panel(Modifier.widthMax(), padding = 8.dp) {
                if (l.isEmpty()) Text("No folders in here", style = Type.callout, color = p.soft, modifier = Modifier.padding(14.dp))
                l.forEachIndexed { i, f ->
                    if (i > 0) Divider(Modifier.padding(start = 48.dp))
                    Line(Glyph.Folder, f.name, null, if (i == 0 && !inside) Modifier.focusRequester(first) else Modifier) { trail += f }
                }
                if (inside && !hasOwn) {
                    Divider(Modifier.padding(start = 48.dp))
                    Line(Glyph.Plus, "New folder “QuantiClip”", null, Modifier.testTag("folder-new")) {
                        scope.launch { try { trail += withContext(Dispatchers.IO) { Cloud.service.createFolder(at.path, "QuantiClip") } } catch (e: CloudProblem) { problem = e.message } }
                    }
                }
            }
        }
    }
}

// ---- Rows ----

/** The shared shape of the rows here and on the Record page: icon, title, words, and something at the end. */
@Composable
private fun RowBody(icon: ImageVector, title: String, words: String?, modifier: Modifier, tint: Color, end: @Composable () -> Unit) {
    val p = LocalPalette.current
    Row(modifier.fillMaxWidth().padding(vertical = 10.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(22.dp), tint = tint); Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.headline, color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (words != null) Text(words, style = Type.footnote, color = p.soft, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(10.dp)); end()
    }
}

private val RowShape = RoundedCornerShape(14.dp)

/** A row that leads somewhere, with a chevron. */
@Composable
private fun Line(icon: ImageVector, title: String, words: String?, modifier: Modifier = Modifier, tint: Color = LocalPalette.current.soft, enabled: Boolean = true, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    RowBody(icon, title, words, modifier.ring(src, RowShape, lift = 1f).clip(RowShape).alpha(if (enabled) 1f else 0.45f).clickable(src, LocalIndication.current, enabled = enabled, role = Role.Button, onClick = onClick), tint) {
        Icon(Glyph.Next, null, Modifier.size(16.dp), tint = LocalPalette.current.faint)
    }
}

/** One of several, with a check mark on the chosen one. */
@Composable
private fun Choice(icon: ImageVector, title: String, words: String, chosen: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    RowBody(icon, title, words, modifier.ring(src, RowShape, lift = 1f).clip(RowShape).selectable(chosen, src, LocalIndication.current, role = Role.RadioButton, onClick = onClick), if (chosen) Red else LocalPalette.current.soft) {
        Box(Modifier.size(22.dp)) { if (chosen) Icon(Glyph.Check, null, Modifier.fillMaxSize(), tint = Red) }
    }
}

@Composable
private fun Toggle(icon: ImageVector, title: String, words: String, on: Boolean, modifier: Modifier, change: (Boolean) -> Unit) {
    val p = LocalPalette.current; val src = remember { MutableInteractionSource() }
    RowBody(icon, title, words, modifier.ring(src, RowShape, lift = 1f).clip(RowShape).toggleable(on, src, LocalIndication.current, role = Role.Switch, onValueChange = change), p.soft) {
        Switch(on, null, colors = SwitchDefaults.colors(checkedTrackColor = Red, checkedThumbColor = Color.White, uncheckedThumbColor = Color.White, uncheckedTrackColor = p.fill, uncheckedBorderColor = Color.Transparent))
    }
}
