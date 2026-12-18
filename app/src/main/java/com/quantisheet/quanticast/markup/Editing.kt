package com.quantisheet.quanticast.markup

import android.graphics.Bitmap
import android.graphics.PointF
import android.graphics.Rect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.hypot
import kotlin.math.max

/** A picture being marked up, with undo. Knows nothing about screens; the same rules as QuantiMarkup on iPhone. */
class Editing(image: Bitmap, private val fixedUnit: Float? = null) {
    private data class Step(val base: Bitmap, val marks: List<Mark>)

    var base by mutableStateOf(image); private set
    var marks by mutableStateOf<List<Mark>>(emptyList()); private set
    var tool by mutableStateOf(Tool.Arrow); private set
    var color by mutableIntStateOf(0); private set
    var current by mutableStateOf<Int?>(null); private set
    var typing by mutableStateOf(false); private set
    var changed by mutableStateOf(false)
    var note by mutableStateOf("")
    private var past by mutableStateOf<List<Step>>(emptyList())
    private var future by mutableStateOf<List<Step>>(emptyList())
    private var before = Step(image, emptyList())
    private var last = PointF(); private var dragging = false

    val canUndo get() = past.isNotEmpty()
    val canRedo get() = future.isNotEmpty()
    /** Marks grow with the picture, so they look the same on every screen. */
    val unit: Float get() = fixedUnit ?: (base.width / 1100f).coerceIn(0.8f, 3f)

    fun output(): Bitmap = Markup.flatten(base, marks.filter { it.tool != Tool.Write || it.text.isNotEmpty() })

    private val now get() = Step(base, marks)
    private fun set(s: Step) { base = s.base; marks = s.marks; current = null }
    private fun remember(s: Step) { past = (past + s).takeLast(60); future = emptyList(); changed = true; note = "" }

    fun choose(t: Tool) { if (t == tool) return; finishTyping(); current = null; note = ""; tool = t }
    fun undo() { finishTyping(); val s = past.lastOrNull() ?: return; past = past.dropLast(1); future = future + now; set(s); changed = true }
    fun redo() { finishTyping(); val s = future.lastOrNull() ?: return; future = future.dropLast(1); past = past + now; set(s); changed = true }
    fun chooseColor(c: Int) {
        color = c; val i = current ?: return
        if (!(typing || tool == Tool.Select) || marks[i].color == c) return
        if (!typing) remember(now)
        marks = marks.toMutableList().also { it[i] = it[i].copy(color = c) }
    }
    fun delete() { if (tool != Tool.Select) return; val i = current ?: return; remember(now); marks = marks.toMutableList().also { it.removeAt(i) }; current = null }

    private fun inside(p: PointF) = PointF(p.x.coerceIn(0f, base.width.toFloat()), p.y.coerceIn(0f, base.height.toFloat()))

    fun press(at: PointF) {
        if (typing) { finishTyping(); return }
        val p = inside(at); last = p; before = now
        if (tool == Tool.Select) {
            current = marks.indices.lastOrNull { val m = marks[it]; val b = m.bounds; b.inset(-8 * m.unit, -8 * m.unit); b.contains(p.x, p.y) }
            dragging = current != null; return
        }
        var m = Mark(tool, p, PointF(p.x, p.y), color, unit)
        if (tool == Tool.Number) { m = m.copy(n = (marks.filter { it.tool == Tool.Number }.maxOfOrNull { it.n } ?: 0) + 1); marks = marks + m; remember(before); return }
        if (tool == Tool.Write) { m = m.copy(a = PointF(p.x, max(0f, p.y - 13 * unit))); marks = marks + m; current = marks.size - 1; remember(before); typing = true; return }
        marks = marks + m; current = marks.size - 1; dragging = true
    }

    fun drag(at: PointF) {
        val i = current ?: return; if (!dragging) return
        val p = inside(at)
        marks = marks.toMutableList().also {
            if (tool == Tool.Select) { it[i] = it[i].moved(p.x - last.x, p.y - last.y); last = p } else it[i] = it[i].copy(b = p)
        }
    }

    fun release() {
        val i = current ?: return; if (!dragging) return
        dragging = false; val m = marks[i]
        if (tool == Tool.Select) { if (i < before.marks.size && !Markup.near(m.a, before.marks[i].a)) remember(before); return }
        current = null; val r = m.rect
        if (hypot(r.width(), r.height()) < 6 * m.unit) { marks = before.marks; return }
        if (tool == Tool.Crop) {
            marks = before.marks
            val c = Rect(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt())
            if (!c.intersect(0, 0, base.width, base.height) || c.width() <= 8 || c.height() <= 8) return
            base = Bitmap.createBitmap(base, c.left, c.top, c.width(), c.height())
            marks = marks.map { it.moved(-c.left.toFloat(), -c.top.toFloat()) }
            remember(before); tool = Tool.Arrow; return
        }
        remember(before)
    }

    fun type(s: String) { val i = current ?: return; if (typing) marks = marks.toMutableList().also { it[i] = it[i].copy(text = it[i].text + s) } }

    fun finishTyping() {
        if (!typing) return; val i = current ?: return
        typing = false; current = null
        if (marks[i].text.isBlank()) { marks = marks.toMutableList().also { it.removeAt(i) }; past = past.dropLast(1) }
    }
}
