package com.quantisheet.quanticast.ui

import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import com.quantisheet.quanticast.BuildConfig
import com.quantisheet.quanticast.markup.Editing
import com.quantisheet.quanticast.markup.Markup
import com.quantisheet.quanticast.markup.Tool
import com.quantisheet.quanticast.core.Samples
import com.quantisheet.quanticast.core.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Opens a picture the right way up, at most 4096 pixels on its long side, ready to draw on. */
fun loadPicture(c: Context, u: Uri): Bitmap? = runCatching {
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, u)) { d, info, _ ->
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; d.isMutableRequired = false
        val l = maxOf(info.size.width, info.size.height); if (l > 4096) d.setTargetSampleSize((l + 4095) / 4096)
    }.copy(Bitmap.Config.ARGB_8888, false)
}.getOrNull()

@Composable
fun SnapScreen() {
    val p = LocalPalette.current; val c = LocalContext.current; val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<Bitmap?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u ->
        if (u != null) scope.launch { val b = withContext(Dispatchers.IO) { loadPicture(c, u) }; if (b != null) editing = b else Store.problem = "That picture couldn't be opened." }
    }
    Page("Snap") {
        item {
            Panel(Modifier.widthMax(), padding = 28.dp) {
                Lead(Glyph.Snap, "Mark up a screenshot", if (LocalTouch.current) "Take it the usual way: press the power and volume down buttons together. Then choose it here to add arrows, boxes, text and numbers, or blur anything private." else "Choose a saved screenshot or picture here to add arrows, boxes, text and numbers, or blur anything private.")
                Spacer(Modifier.height(24.dp))
                Pill("Choose a screenshot", Modifier.fillMaxWidth().focusRequester(LocalPageEntry.current).testTag("choose"), primary = true, icon = Glyph.Photo) { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                Spacer(Modifier.height(10.dp))
                Pill("Paste a picture", Modifier.fillMaxWidth(), icon = Glyph.Paste) {
                    val u = (c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
                    if (u == null) Store.problem = "There's no picture to paste. Copy one first."
                    else scope.launch { val b = withContext(Dispatchers.IO) { loadPicture(c, u) }; if (b != null) editing = b else Store.problem = "There's no picture to paste. Copy one first." }
                }
                if (BuildConfig.DEBUG && Samples.on) { Spacer(Modifier.height(10.dp)); Pill("Sample", Modifier.fillMaxWidth().testTag("sample")) { editing = Samples.page(c) } }
            }
        }
    }
    editing?.let { b -> EditorScreen(b, done = null) { editing = null } }
}

/** The markup screen, for a screenshot or, with [done], a guide's picture. */
@Composable
fun EditorScreen(image: Bitmap, done: ((Bitmap) -> Unit)?, close: () -> Unit) {
    val p = LocalPalette.current; val c = LocalContext.current
    val e = remember(image) { Editing(image, Markup.density(image.width, image.height)) }
    var leaving by remember { mutableStateOf(false) }
    var words by remember { mutableStateOf("") }
    fun leave() { if (e.changed) leaving = true else close() }
    Dialog(onDismissRequest = { leave() }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnBackPress = false)) {
        BackHandler { leave() }
        Column(Modifier.fillMaxSize().background(p.page).windowInsetsPadding(WindowInsets.safeDrawing)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                TextAction("Cancel") { leave() }
                Spacer(Modifier.weight(1f))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Round(Glyph.Undo, "Undo", enabled = e.canUndo, modifier = Modifier.testTag("undo")) { e.undo() }
                    Round(Glyph.Redo, "Redo", enabled = e.canRedo) { e.redo() }
                    if (e.tool == Tool.Select) Round(Glyph.Trash, "Delete", enabled = e.current != null, tint = Red) { e.delete() }
                }
                Spacer(Modifier.weight(1f))
                TextAction(if (done == null) "Share" else "Done", strong = true, modifier = Modifier.testTag("finish")) {
                    val out = e.output(); if (done != null) { done(out); close() } else { e.changed = false; Store.shareImage(c, out); close() }
                }
            }
            Pad(e, Modifier.weight(1f).fillMaxWidth())
            Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(hint(e), style = Type.footnote, color = p.soft, maxLines = 1)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Markup.colors.forEachIndexed { i, col ->
                        val on = e.color == i
                        Box(Modifier.size(34.dp).clip(CircleShape).border(BorderStroke(2.5.dp, if (on) Red else Color.Transparent), CircleShape).padding(5.dp).clip(CircleShape).background(Color(col))
                            .clickable(role = Role.RadioButton) { e.chooseColor(i) }.semantics { contentDescription = Markup.colorNames[i]; selected = on })
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(1.dp)) { // all eight tools in view, no hidden scroll
                    Tool.entries.forEach { t ->
                        val on = e.tool == t
                        Column(
                            Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(if (on) p.fill else Color.Transparent).clickable(role = Role.Tab) { e.choose(t) }
                                .semantics { contentDescription = t.label; selected = on }.padding(vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(toolIcon(t), null, Modifier.size(22.dp), tint = if (on) Red else p.ink)
                            Spacer(Modifier.height(4.dp)); Text(t.label, style = Type.caption.copy(fontSize = 11.sp, letterSpacing = 0.sp), color = if (on) Red else p.ink, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(e.typing) { if (e.typing) words = "" }
    if (e.typing) AlertDialog(
        onDismissRequest = { e.finishTyping() }, containerColor = p.raised, shape = RoundedCornerShape(24.dp),
        title = { Text("Add text", style = Type.headline, color = p.ink) },
        text = { OutlinedTextField(words, { words = it }, singleLine = true, placeholder = { Text("Your text") }, modifier = Modifier.testTag("words"), shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Red, cursorColor = Red)) },
        confirmButton = { TextAction("Add", strong = true, modifier = Modifier.testTag("add")) { e.type(words); e.finishTyping() } },
        dismissButton = { TextAction("Cancel", color = p.soft) { e.finishTyping() } },
    )
    if (leaving) AlertDialog(
        onDismissRequest = { leaving = false }, containerColor = p.raised, shape = RoundedCornerShape(24.dp),
        title = { Text("Throw away your changes?", style = Type.headline, color = p.ink) },
        confirmButton = { TextAction("Throw Away", strong = true) { leaving = false; close() } },
        dismissButton = { TextAction("Keep Editing", color = p.soft) { leaving = false } },
    )
}

private fun hint(e: Editing): String {
    if (e.note.isNotEmpty()) return e.note
    return when (e.tool) {
        Tool.Crop -> "Drag over the part to keep"; Tool.Select -> "Tap something you added to move it"; Tool.Blur -> "Drag over anything private"
        Tool.Write -> "Tap where the text goes"; Tool.Number -> "Tap to add the next number"; else -> "Drag on the picture"
    }
}

fun toolIcon(t: Tool) = when (t) {
    Tool.Select -> Glyph.Select; Tool.Arrow -> Glyph.Arrow; Tool.Box -> Glyph.Box; Tool.Mark -> Glyph.Highlight
    Tool.Write -> Glyph.Text; Tool.Number -> Glyph.Number; Tool.Blur -> Glyph.Blur; Tool.Crop -> Glyph.Crop
}

/** The picture, fitted to the space, with everything drawn on it. */
@Composable
private fun Pad(e: Editing, modifier: Modifier) {
    val p = LocalPalette.current
    BoxWithConstraints(modifier.background(if (p.dark) Color(0xFF0C0C0D) else Color(0xFFEDEDF0)).testTag("picture").semantics { contentDescription = "Picture" }) {
        val w = e.base.width.toFloat(); val h = e.base.height.toFloat()
        Canvas(Modifier.fillMaxSize().pointerInput(e) {
            awaitEachGesture {
                fun map(o: Offset): android.graphics.PointF { val k = minOf((size.width - 48f) / w, (size.height - 48f) / h, 1f).coerceAtLeast(0.001f); val x0 = size.width / 2f - w * k / 2; val y0 = size.height / 2f - h * k / 2; return android.graphics.PointF((o.x - x0) / k, (o.y - y0) / k) }
                val down = awaitFirstDown(); e.press(map(down.position))
                while (true) {
                    val ev = awaitPointerEvent(); val ch = ev.changes.firstOrNull() ?: break
                    if (!ch.pressed) { e.release(); break }
                    e.drag(map(ch.position)); ch.consume()
                }
            }
        }) {
            val k = minOf((size.width - 48f) / w, (size.height - 48f) / h, 1f).coerceAtLeast(0.001f); val x0 = size.width / 2 - w * k / 2; val y0 = size.height / 2 - h * k / 2
            @Suppress("UNUSED_EXPRESSION") e.marks // redraw when marks change
            drawRect(Color.Black.copy(alpha = 0.18f), Offset(x0, y0 + 2f), androidx.compose.ui.geometry.Size(w * k, h * k))
            withTransform({ translate(x0, y0); scale(k, k, Offset.Zero) }) { drawIntoCanvas { Markup.paint(it.nativeCanvas, e.base, e.marks) } }
            val i = e.current
            if (i != null && i < e.marks.size && e.tool in listOf(Tool.Select, Tool.Crop, Tool.Blur)) {
                val b = e.marks[i].bounds
                drawRect(Red, Offset(x0 + b.left * k - 4, y0 + b.top * k - 4), androidx.compose.ui.geometry.Size(b.width() * k + 8, b.height() * k + 8), style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))))
            }
        }
    }
}
