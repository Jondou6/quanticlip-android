package com.quantisheet.quanticast.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.quantisheet.quanticast.cloud.Cloud
import com.quantisheet.quanticast.core.Live
import com.quantisheet.quanticast.core.Plan
import com.quantisheet.quanticast.core.Store
import kotlinx.coroutines.delay

@Composable
fun RecordScreen(record: (Boolean) -> Unit, stop: () -> Unit) {
    val p = LocalPalette.current
    val state by Live.state.collectAsState()
    val live = state is Live.State.Recording
    val busy = state is Live.State.Starting || state is Live.State.Finishing
    var open by remember { mutableStateOf<Store.Recording?>(null) }
    var saveTo by remember { mutableStateOf(false) }
    LaunchedEffect(Store.opened) { Store.opened?.let { open = it; Store.opened = null } }

    val wide = LocalWide.current; val touch = LocalTouch.current
    val first = LocalPageEntry.current
    // With a remote there is no finger to show where to start, so the focus starts on Record.
    // ...and it goes back there when the player closes, once the window has the focus again.
    // A closed dialog can leave the page's own window without key focus, so the arrows do nothing; take it back first.
    val view = androidx.compose.ui.platform.LocalView.current
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    LaunchedEffect(touch, open == null && !saveTo) {
        if (!touch && open == null && !saveTo) {
            var waited = 0; while (!view.hasWindowFocus() && waited < 3000) { delay(50); waited += 50 }
            delay(100); focusManager.clearFocus(force = true); view.requestFocus(); runCatching { first.requestFocus() }
        }
    }
    val press = if (touch) "Tap" else "Select"

    val controls: @Composable (Modifier) -> Unit = { m ->
        Panel(m, padding = 24.dp) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (live) "Recording" else "Ready to record", style = Type.title, color = if (live) Red else p.ink)
                if (live) { Spacer(Modifier.height(4.dp)); Elapsed((state as Live.State.Recording).since) }
                Spacer(Modifier.height(8.dp))
                Text(
                    if (live) "$press Stop here or in the notification when you're done. The recording then appears ${if (wide) "beside this" else "below"}."
                    else "$press Record, then Start. It records everything on your screen, in every app, until you stop it.",
                    style = Type.callout, color = p.soft, textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(22.dp))
                RecordButton(live, busy, Modifier.focusRequester(first)) { if (live) stop() else record(Store.mic) }
                Spacer(Modifier.height(22.dp))
                Divider()
                MicRow(live)
                SaveToRow(live) { saveTo = true }
                Spacer(Modifier.height(14.dp))
                if (touch) { Hint(Glyph.Tile, "You can also start and stop from Quick Settings: swipe down twice, tap Edit, and add Record screen.", Modifier.fillMaxWidth()); Spacer(Modifier.height(10.dp)) }
                Hint(Glyph.Info, "Phone calls and the other people in most meeting apps aren't shared by Android, and some apps hide protected video. Your microphone is still recorded.", Modifier.fillMaxWidth())
            }
        }
    }
    val list: @Composable (Modifier) -> Unit = { m ->
        Column(m) {
            SectionLabel("Recordings")
            val moved = Cloud.items.filter { i -> i.sent && Store.recordings.none { it.file.path == i.path } }
            if (Store.recordings.isEmpty() && moved.isNotEmpty()) Unit
            else if (Store.recordings.isEmpty()) Text("Your recordings appear here, ready to play, trim, save to your gallery or share.", style = Type.footnote, color = p.soft, modifier = Modifier.padding(horizontal = 4.dp))
            else {
                Panel(Modifier.fillMaxWidth(), padding = 0.dp) { Store.recordings.forEachIndexed { i, r -> if (i > 0) Divider(Modifier.padding(start = 64.dp)); RecordingRow(r) { open = r } } }
                Text("$press one to play, trim, save to your gallery or share it.", style = Type.footnote, color = p.soft, modifier = Modifier.padding(start = 4.dp, top = 10.dp))
            }
            UploadLine(live)
            if (moved.isNotEmpty()) MovedList(moved, Modifier.padding(top = if (Store.recordings.isEmpty()) 0.dp else 26.dp))
        }
    }

    Page("QuantiClip", wideContent = true) {
        if (wide) item {
            // Side by side on a TV or a sideways tablet, so nothing hides below the fold.
            Row(Modifier.widthWide(), horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.Top) {
                controls(Modifier.weight(1.1f)); list(Modifier.weight(1f))
            }
        } else {
            item { controls(Modifier.widthMax()) }
            item { list(Modifier.widthMax().padding(top = 30.dp)) }
        }
    }
    open?.let { r -> PlayerScreen(r) { open = null } }
    if (saveTo) SaveToScreen { saveTo = false }
}

@Composable
private fun MicRow(live: Boolean) {
    val p = LocalPalette.current; val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp).ring(src, RoundedCornerShape(14.dp)).clip(RoundedCornerShape(14.dp))
            .toggleable(Store.mic, src, androidx.compose.foundation.LocalIndication.current, enabled = !live, role = Role.Switch) { Store.setMicOn(it) }
            .testTag("mic").padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (Store.mic) Glyph.Mic else Glyph.MicOff, null, Modifier.size(22.dp), tint = if (Store.mic) Red else p.soft)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Microphone", style = Type.headline, color = p.ink)
            Text(if (Store.mic) "Your voice is recorded with the screen" else "Only the screen and app sound", style = Type.footnote, color = p.soft)
        }
        Switch(Store.mic, null, enabled = !live,
            colors = SwitchDefaults.colors(checkedTrackColor = Red, checkedThumbColor = Color.White, uncheckedThumbColor = Color.White, uncheckedTrackColor = p.fill, uncheckedBorderColor = Color.Transparent,
                disabledCheckedTrackColor = Red.copy(alpha = 0.55f), disabledCheckedThumbColor = Color.White, disabledUncheckedTrackColor = p.fill, disabledUncheckedThumbColor = Color.White.copy(alpha = 0.7f), disabledUncheckedBorderColor = Color.Transparent)) // still reads as on while locked during a recording
    }
}

@Composable
private fun Elapsed(since: Long) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(since) { while (true) { now = System.currentTimeMillis(); delay(250) } }
    Text(Plan.clock((now - since) / 1000.0), style = Type.headline.copy(fontFeatureSettings = "tnum"), color = LocalPalette.current.soft)
}

/** Big red capsule; while recording it breathes gently and says Stop. */
@Composable
private fun RecordButton(live: Boolean, busy: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val pulse = rememberInfiniteTransition(label = "pulse")
    val a by pulse.animateFloat(1f, 0.55f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "a")
    Box(contentAlignment = Alignment.Center) {
        Pill(if (busy) "One moment…" else if (live) "Stop" else "Record", modifier.width(210.dp).height(56.dp).testTag("record").semantics { contentDescription = if (live) "Stop" else "Record" },
            primary = true, icon = if (live) Glyph.Stop else null, enabled = !busy, onClick = onClick)
        if (live) Box(Modifier.align(Alignment.CenterStart).padding(start = 26.dp).size(8.dp).alpha(a).clip(CircleShape).background(Color.White))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecordingRow(r: Store.Recording, open: () -> Unit) {
    val p = LocalPalette.current; val c = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val focused by src.collectIsFocusedAsState()
    Row(
        Modifier.fillMaxWidth().background(if (focused) Red.copy(alpha = if (p.dark) 0.22f else 0.1f) else Color.Transparent)
            .combinedClickable(src, androidx.compose.foundation.LocalIndication.current, role = Role.Button, onLongClick = { menu = true }, onClick = open).padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(Red.copy(alpha = if (p.dark) 0.2f else 0.09f)), contentAlignment = Alignment.Center) { Icon(Glyph.Film, null, Modifier.size(22.dp), tint = Red) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(r.name, style = Type.body, color = p.ink, maxLines = 1)
            Text("${Plan.clock(r.seconds)}  ·  ${Plan.size(r.bytes)}${uploadWords(r)?.let { "  ·  $it" } ?: ""}", maxLines = 1, style = Type.footnote.copy(fontFeatureSettings = "tnum"), color = p.soft)
        }
        Box {
            Round(Glyph.More, "Options for ${r.name}", filled = false, tint = p.soft) { menu = true }
            DropdownMenu(menu, { menu = false }, shape = RoundedCornerShape(16.dp), containerColor = p.raised) {
                DropdownMenuItem({ Text("Share", style = Type.body) }, { menu = false; Store.share(c, r.file, "video/mp4") }, leadingIcon = { Icon(Glyph.Share, null) })
                if (Cloud.account != null && Cloud.items.none { it.path == r.file.path }) DropdownMenuItem({ Text("Send to ${Cloud.place.label}", style = Type.body) }, { menu = false; Cloud.sendByHand(r) }, leadingIcon = { Icon(Glyph.CloudUp, null) })
                DropdownMenuItem({ Text("Save to gallery", style = Type.body) }, { menu = false; Store.saveToGallery(r.file) }, leadingIcon = { Icon(Glyph.Save, null) })
                DropdownMenuItem({ Text("Delete", style = Type.body, color = Red) }, { menu = false; Store.delete(r.file) }, leadingIcon = { Icon(Glyph.Trash, null, tint = Red) })
            }
        }
    }
}
