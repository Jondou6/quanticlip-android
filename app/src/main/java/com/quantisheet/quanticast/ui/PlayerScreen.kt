package com.quantisheet.quanticast.ui

import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.foundation.focusable
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.quantisheet.quanticast.cloud.Cloud
import com.quantisheet.quanticast.core.Files
import com.quantisheet.quanticast.core.Movie
import com.quantisheet.quanticast.core.Plan
import com.quantisheet.quanticast.core.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Plays a recording, and trims its start and end without losing quality. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun PlayerScreen(r: Store.Recording, close: () -> Unit) {
    val p = LocalPalette.current; val c = LocalContext.current; val scope = rememberCoroutineScope()
    val player = remember { ExoPlayer.Builder(c).build().apply { setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(r.file))); prepare() } }
    var playing by remember { mutableStateOf(false) }
    val movie = remember { Movie.open(r.file) }
    var a by remember { mutableDoubleStateOf(0.0) }
    var b by remember { mutableDoubleStateOf(r.seconds) }
    var busy by remember { mutableStateOf(false) }
    val cut = a > 0.01 || b < r.seconds - 0.01
    DisposableEffect(Unit) {
        Cloud.open(r.file)
        val l = object : Player.Listener { override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying } }
        player.addListener(l)
        onDispose { player.removeListener(l); player.release(); movie?.close(); Cloud.open(null) }
    }
    // Stop at the end handle while trimming.
    LaunchedEffect(playing, b) { while (playing) { if (player.currentPosition / 1000.0 >= b) { player.pause(); player.seekTo((a * 1000).toLong()) }; delay(50) } }
    fun seek(t: Double) { player.pause(); player.seekTo((t * 1000).roundToInt().toLong()) }

    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(p.page).windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(r.name, style = Type.headline, color = p.ink, maxLines = 1, modifier = Modifier.weight(1f))
                TextAction("Done", strong = true) { close() }
            }
            Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color.Black), contentAlignment = Alignment.Center) {
                AndroidView({ PlayerView(it).apply { useController = false; this.player = player; resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT; setShutterBackgroundColor(android.graphics.Color.BLACK); layoutParams = ViewGroup.LayoutParams(-1, -1) } }, Modifier.fillMaxSize())
                Round(if (playing) Glyph.Pause else Glyph.Play, if (playing) "Pause" else "Play", Modifier.align(Alignment.Center), tint = Color.White, size = 64.dp) {
                    if (playing) player.pause() else { if (player.currentPosition / 1000.0 >= b - 0.05) player.seekTo((a * 1000).toLong()); player.play() }
                }
            }
            Spacer(Modifier.height(18.dp))
            TrimBar(r.seconds, a, b, { movie?.snap(it) ?: it }, { a = it; seek(it) }, { b = it; seek(it) })
            Spacer(Modifier.height(10.dp))
            Text(if (cut) "Keeping ${Plan.clock(a)} to ${Plan.clock(b)}" else if (LocalTouch.current) "Drag the red handles to trim" else "Select a red handle, then press left or right to trim", style = Type.callout.copy(fontFeatureSettings = "tnum"), color = p.soft, modifier = Modifier.align(Alignment.CenterHorizontally))
            Spacer(Modifier.height(16.dp))
            if (!cut) Pill("Save to gallery", Modifier.fillMaxWidth().testTag("gallery"), primary = true, icon = Glyph.Save) { player.pause(); Store.saveToGallery(r.file); close() }
            else Pill(if (busy) "Saving…" else "Save trimmed copy", Modifier.fillMaxWidth().testTag("trim"), primary = true, enabled = !busy) {
                val m = movie ?: return@Pill; player.pause(); busy = true
                val to = Files.beside(r.file, " trimmed"); val from = a; val end = b
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { m.trim(to, from, end) }
                    busy = false; if (ok) { Store.refresh(); close() } else { close(); Store.problem = "The copy couldn't be saved. Check that this device has room." }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Pill("Share", Modifier.weight(1f).testTag("share"), icon = Glyph.Share) { player.pause(); Store.share(c, r.file, "video/mp4") }
                Pill("Delete", Modifier.weight(1f), icon = Glyph.Trash) { player.pause(); Store.delete(r.file); close() }
            }
        }
    }
}

/** The bar with a red handle at each end. The start snaps back to the nearest complete picture. */
@Composable
fun TrimBar(length: Double, a: Double, b: Double, snap: (Double) -> Double, setA: (Double) -> Unit, setB: (Double) -> Unit) {
    val p = LocalPalette.current; val d = LocalDensity.current
    val ca by rememberUpdatedState(a); val cb by rememberUpdatedState(b); val cs by rememberUpdatedState(snap); val sa by rememberUpdatedState(setA); val sb by rememberUpdatedState(setB)
    BoxWithConstraints(Modifier.fillMaxWidth().height(52.dp)) {
        val handle = 22.dp; val hp = with(d) { handle.toPx() }; val w = with(d) { maxWidth.toPx() } - 2 * hp
        fun x(t: Double) = (t / maxOf(0.001, length) * w).toFloat()
        fun t(px: Float) = (px.coerceIn(0f, w) / w * length).toDouble()
        Box(Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)).background(p.fill))
        Box(Modifier.offset { IntOffset((hp + x(a)).roundToInt(), 0) }.width(with(d) { maxOf(2f, x(b) - x(a)).toDp() }).fillMaxHeight().background(Red.copy(alpha = 0.2f)))
        var startA by remember { mutableDoubleStateOf(0.0) }; var startB by remember { mutableDoubleStateOf(0.0) }; var moved by remember { mutableDoubleStateOf(0.0) }
        // With a remote: focus a handle and press left or right. The start moves a whole key picture (2 seconds) at a time.
        Handle(Modifier.offset { IntOffset(x(a).roundToInt(), 0) }.arrows { dir -> val v = cs((ca + dir * 2.0).coerceIn(0.0, length)); if (v < cb - 0.2 && v != ca) { sa(v); true } else false }.testTag("from").semantics { contentDescription = "Start" }.pointerInput(length) {
            detectDragGestures(onDragStart = { startA = ca; moved = 0.0 }) { ch, drag -> ch.consume(); moved += drag.x; val v = cs(t(x(startA) + moved.toFloat())); if (v < cb - 0.2) sa(v) }
        }, handle)
        Handle(Modifier.offset { IntOffset((hp + x(b)).roundToInt(), 0) }.arrows { dir -> val v = (cb + dir * 1.0).coerceIn(0.0, length); if (v > ca + 0.2 && v != cb) { sb(v); true } else false }.testTag("to").semantics { contentDescription = "End" }.pointerInput(length) {
            detectDragGestures(onDragStart = { startB = cb; moved = 0.0 }) { ch, drag -> ch.consume(); moved += drag.x; val v = t(x(startB) + moved.toFloat()); if (v > ca + 0.2) sb(v) }
        }, handle)
    }
}

/** Left and right arrows on a focused control; [move] gets -1 or 1 and says whether it used the key. */
@Composable
private fun Modifier.arrows(move: (Int) -> Boolean): Modifier {
    val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    return this.ring(src, RoundedCornerShape(8.dp), LocalPalette.current.ink).onKeyEvent { e ->
        if (e.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) false
        else when (e.key) { androidx.compose.ui.input.key.Key.DirectionLeft -> move(-1); androidx.compose.ui.input.key.Key.DirectionRight -> move(1); else -> false }
    }.focusable(interactionSource = src)
}

@Composable
private fun Handle(modifier: Modifier, width: androidx.compose.ui.unit.Dp) {
    Box(modifier.width(width).fillMaxHeight().clip(RoundedCornerShape(8.dp)).background(Red), contentAlignment = Alignment.Center) {
        Box(Modifier.width(3.dp).height(20.dp).clip(CircleShape).background(Color.White))
    }
}
