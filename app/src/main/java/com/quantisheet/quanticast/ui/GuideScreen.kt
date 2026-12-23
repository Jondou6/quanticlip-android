package com.quantisheet.quanticast.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.quantisheet.quanticast.core.Store
import com.quantisheet.quanticast.guide.GuideExport
import com.quantisheet.quanticast.guide.GuideStep
import com.quantisheet.quanticast.markup.Markup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/** Guides from screenshots: Android doesn't let an app see taps in other apps without special access. */
@Composable
fun GuideScreen() {
    val p = LocalPalette.current; val c = LocalContext.current; val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<Pair<String, Bitmap>?>(null) }
    var clearing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var making by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(60)) { list ->
        if (list.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            var missed = 0
            for (u in list) { val b = withContext(Dispatchers.IO) { loadPicture(c, u) }; if (b != null) withContext(Dispatchers.IO) { Store.addStep(b) } else missed++ }
            Store.saveGuide()
            if (missed > 0) Store.problem = if (missed == 1) "One picture couldn't be opened." else "$missed pictures couldn't be opened."
        }
    }
    fun add() = pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    fun make(kind: String) {
        making = true; val name = Store.title.trim().ifEmpty { "Untitled guide" }; val all = Store.steps.toList()
        scope.launch {
            val data = withContext(Dispatchers.Default) {
                runCatching {
                    val g = all.mapIndexed { i, s -> GuideStep(s.text.ifBlank { "Step ${i + 1}" }, ringed(s), s.width, s.height) }
                    when (kind) { "pdf" -> GuideExport.pdf(name, g); "docx" -> GuideExport.docx(name, g); else -> GuideExport.html(name, g) }
                }.getOrNull()
            }
            making = false
            if (data == null) Store.problem = "The guide couldn't be made."
            else Store.share(c, data, GuideExport.fileName(name) + "." + kind, when (kind) { "pdf" -> "application/pdf"; "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"; else -> "text/html" })
        }
    }

    Page("Guide", trailing = {
        if (Store.steps.isNotEmpty()) Box {
            Pill(if (making) "Making…" else "Save", (if (Store.steps.isEmpty()) Modifier else Modifier.focusRequester(LocalPageEntry.current)).testTag("save"), primary = true, enabled = !making) { saving = true }
            DropdownMenu(saving, { saving = false }, shape = RoundedCornerShape(16.dp), containerColor = p.raised) {
                DropdownMenuItem({ Text("PDF", style = Type.body) }, { saving = false; make("pdf") }, leadingIcon = { Icon(Glyph.Doc, null) }, modifier = Modifier.testTag("pdf"))
                DropdownMenuItem({ Text("Word", style = Type.body) }, { saving = false; make("docx") }, leadingIcon = { Icon(Glyph.Doc, null) })
                DropdownMenuItem({ Text("Web page", style = Type.body) }, { saving = false; make("html") }, leadingIcon = { Icon(Glyph.Doc, null) })
            }
        }
    }) {
        if (Store.steps.isEmpty()) {
            item {
                Panel(Modifier.widthMax(), padding = 28.dp) {
                    Lead(Glyph.Guide, "Make a step-by-step guide", if (LocalTouch.current) "Take a screenshot at each step of your task. Then choose them here, in order, tap each one where people should tap, and say what to do." else "Take a screenshot at each step of your task. Then choose them here, in order, mark the spot people should select on each one, and say what to do.")
                    Spacer(Modifier.height(24.dp))
                    Pill("Choose screenshots", Modifier.fillMaxWidth().focusRequester(LocalPageEntry.current), primary = true, icon = Glyph.Photo) { add() }
                }
            }
        } else {
            item {
                Column(Modifier.widthMax()) {
                    Field(Store.title, { Store.title = it; Store.saveGuide() }, "Title", Type.title, Modifier.testTag("title"))
                    Spacer(Modifier.height(6.dp))
                    Text(if (LocalTouch.current) "Tap a picture to mark the spot to tap." else "Select a picture to mark the spot, then move it with the arrows.", style = Type.footnote, color = p.soft, modifier = Modifier.padding(start = 2.dp, bottom = 16.dp))
                }
            }
            itemsIndexed(Store.steps, key = { _, s -> s.id }) { i, s ->
                StepCard(i, s, edit = { scope.launch { val b = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(Store.picture(s).path) }; if (b != null) editing = s.id to b } })
            }
            item {
                Column(Modifier.widthMax().padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Pill("Add more screenshots", Modifier.fillMaxWidth(), icon = Glyph.Plus) { add() }
                    Pill("Start a new guide", Modifier.fillMaxWidth(), icon = Glyph.Trash) { clearing = true }
                }
            }
        }
    }
    editing?.let { (id, b) -> EditorScreen(b, done = { out -> Store.replacePicture(id, out) }) { editing = null } }
    if (clearing) AlertDialog(
        onDismissRequest = { clearing = false }, containerColor = p.raised, shape = RoundedCornerShape(24.dp),
        title = { Text("Start a new guide?", style = Type.headline, color = p.ink) },
        text = { Text("This one is removed from the app. Files you saved stay.", style = Type.callout, color = p.soft) },
        confirmButton = { TextAction("Delete This Guide", strong = true) { clearing = false; Store.clearGuide() } },
        dismissButton = { TextAction("Cancel", color = p.soft) { clearing = false } },
    )
}

/** The picture with its ring drawn in, for the saved guide. */
private fun ringed(s: Store.Step): ByteArray {
    val f = Store.picture(s); val png = f.readBytes()
    val x = s.x ?: return png; val y = s.y ?: return png
    val b = BitmapFactory.decodeByteArray(png, 0, png.size) ?: return png
    val out = Markup.click(b, (x * b.width).toFloat(), (y * b.height).toFloat(), Markup.density(b.width, b.height))
    return ByteArrayOutputStream().also { out.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}

@Composable
private fun StepCard(i: Int, s: Store.Step, edit: () -> Unit) {
    val p = LocalPalette.current; var menu by remember { mutableStateOf(false) }
    fun update(f: (Store.Step) -> Store.Step) { val k = Store.steps.indexOfFirst { it.id == s.id }; if (k >= 0) { Store.steps[k] = f(Store.steps[k]); Store.saveGuide() } }
    Panel(Modifier.widthMax().padding(bottom = 14.dp), padding = 16.dp) {
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.padding(top = 1.dp).size(28.dp).clip(CircleShape).background(Red), contentAlignment = Alignment.Center) { Text("${i + 1}", style = Type.caption.copy(fontSize = Type.footnote.fontSize), color = Color.White) }
            Spacer(Modifier.width(12.dp))
            Field(s.text, { t -> update { it.copy(text = t) } }, "What should they do?", Type.headline, Modifier.weight(1f).padding(top = 3.dp).testTag("step${i + 1}"))
            Box {
                Round(Glyph.More, "Step ${i + 1} options", filled = false, tint = p.soft, size = 34.dp) { menu = true }
                DropdownMenu(menu, { menu = false }, shape = RoundedCornerShape(16.dp), containerColor = p.raised) {
                    DropdownMenuItem({ Text("Edit picture", style = Type.body) }, { menu = false; edit() }, leadingIcon = { Icon(Glyph.Pencil, null) })
                    DropdownMenuItem({ Text("Move up", style = Type.body) }, { menu = false; Store.steps.add(i - 1, Store.steps.removeAt(i)); Store.saveGuide() }, enabled = i > 0, leadingIcon = { Icon(Glyph.Up, null) })
                    DropdownMenuItem({ Text("Move down", style = Type.body) }, { menu = false; Store.steps.add(i + 1, Store.steps.removeAt(i)); Store.saveGuide() }, enabled = i < Store.steps.size - 1, leadingIcon = { Icon(Glyph.Down, null) })
                    DropdownMenuItem({ Text("Delete step", style = Type.body, color = Red) }, { menu = false; Store.removeStep(i) }, leadingIcon = { Icon(Glyph.Trash, null, tint = Red) })
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        StepPicture(s) { x, y -> update { it.copy(x = x, y = y) } }
    }
}

/** Step pictures already decoded, so scrolling back up doesn't decode them again. */
private object Thumbs : android.util.LruCache<String, Bitmap>(48 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
}

@Composable
private fun StepPicture(s: Store.Step, tap: (Double, Double) -> Unit) {
    val p = LocalPalette.current; val d = LocalDensity.current
    val key = "${s.id}:${s.version}"
    val img by produceState(Thumbs.get(key), key) {
        if (value == null) value = withContext(Dispatchers.IO) {
            val o = BitmapFactory.Options().apply { inSampleSize = maxOf(1, s.width / 1000) }
            BitmapFactory.decodeFile(Store.picture(s).path, o)?.also { Thumbs.put(key, it) }
        }
    }
    val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    BoxWithConstraints(
        Modifier.fillMaxWidth().heightIn(max = 440.dp).aspectRatio(s.width.toFloat() / maxOf(1, s.height), matchHeightConstraintsFirst = true)
            .clip(RoundedCornerShape(12.dp)).border(BorderStroke(0.75.dp, p.hairline), RoundedCornerShape(12.dp)).background(p.fill)
            .ring(src, RoundedCornerShape(12.dp))
            // With a remote: the arrows move the spot and the centre button puts it in the middle.
            .onKeyEvent { e ->
                if (e.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onKeyEvent false
                val x = s.x ?: 0.5; val y = s.y ?: 0.5; val step = 0.04
                when (e.key) {
                    androidx.compose.ui.input.key.Key.DirectionCenter, androidx.compose.ui.input.key.Key.Enter -> { tap(x, y); true }
                    androidx.compose.ui.input.key.Key.DirectionLeft -> if (s.x == null) false else { tap((x - step).coerceIn(0.0, 1.0), y); true }
                    androidx.compose.ui.input.key.Key.DirectionRight -> if (s.x == null) false else { tap((x + step).coerceIn(0.0, 1.0), y); true }
                    androidx.compose.ui.input.key.Key.DirectionUp -> if (s.x == null || y - step < 0) false else { tap(x, y - step); true }
                    androidx.compose.ui.input.key.Key.DirectionDown -> if (s.x == null || y + step > 1) false else { tap(x, y + step); true }
                    else -> false
                }
            }
            .onFocusChanged { Arrows.taken = it.isFocused && s.x != null }
            .focusable(interactionSource = src)
            .pointerInput(s.id) { detectTapGestures { o -> tap((o.x / size.width).toDouble().coerceIn(0.0, 1.0), (o.y / size.height).toDouble().coerceIn(0.0, 1.0)) } }
            .semantics { contentDescription = if (s.x == null) "Picture, no spot marked" else "Picture, spot marked" }.testTag(if (s.x == null) "unmarked" else "marked"),
    ) {
        img?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
        if (s.x != null && s.y != null) {
            val r = 20.dp; val px = with(d) { (maxWidth.toPx() * s.x).roundToInt() - r.roundToPx() }; val py = with(d) { (maxHeight.toPx() * s.y).roundToInt() - r.roundToPx() }
            Box(Modifier.offset { IntOffset(px, py) }.size(r * 2).clip(CircleShape).background(Color(0xFFFF7A00).copy(alpha = 0.25f)).border(BorderStroke(3.dp, Color(0xFFFF7A00)), CircleShape))
        }
    }
}

/** Text that edits in place, without a box around it. */
@Composable
fun Field(value: String, change: (String) -> Unit, placeholder: String, style: androidx.compose.ui.text.TextStyle, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    BasicTextField(value, change, modifier, textStyle = style.copy(color = p.ink), cursorBrush = SolidColor(Red), decorationBox = { inner ->
        Box { if (value.isEmpty()) Text(placeholder, style = style, color = p.faint); inner() }
    })
}
