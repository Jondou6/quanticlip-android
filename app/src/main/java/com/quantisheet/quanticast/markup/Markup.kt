package com.quantisheet.quanticast.markup

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** The same eight tools, in the same order, as on iPhone, Mac and Windows. */
enum class Tool(val label: String) { Select("Select"), Arrow("Arrow"), Box("Box"), Mark("Highlight"), Write("Text"), Number("Number"), Blur("Blur"), Crop("Crop") }

/** Something added to a picture. Positions are pixels from the picture's top left. */
data class Mark(val tool: Tool, val a: PointF, val b: PointF, val color: Int = 0, val unit: Float = 1f, val text: String = "", val n: Int = 0) {
    val rect: RectF get() = RectF(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y))
    val bounds: RectF get() = when (tool) {
        Tool.Number -> RectF(a.x - 17 * unit, a.y - 17 * unit, a.x + 17 * unit, a.y + 17 * unit)
        Tool.Write -> { val p = Markup.textPaint(22 * unit, Color.BLACK); val fm = p.fontMetrics; RectF(a.x, a.y, a.x + p.measureText(text.ifEmpty { " " }), a.y + fm.descent - fm.ascent) }
        else -> rect
    }
    fun moved(dx: Float, dy: Float) = copy(a = PointF(a.x + dx, a.y + dy), b = PointF(b.x + dx, b.y + dy))
}

object Markup {
    val colors = intArrayOf(0xFFFF3B30.toInt(), 0xFFFF9500.toInt(), 0xFFFFCC00.toInt(), 0xFF34C759.toInt(), 0xFF0A84FF.toInt(), 0xFF1D1D1F.toInt())
    val colorNames = listOf("Red", "Orange", "Yellow", "Green", "Blue", "Black")
    var typeface: Typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)

    fun textPaint(size: Float, color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; this.color = color; typeface = Markup.typeface }

    /** The picture with everything added to it. Blurs go underneath the rest. */
    fun paint(c: Canvas, base: Bitmap, marks: List<Mark>) {
        c.drawBitmap(base, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        for (m in marks) if (m.tool == Tool.Blur) blur(c, base, m)
        for (m in marks) if (m.tool != Tool.Blur) draw(c, m)
    }

    fun flatten(base: Bitmap, marks: List<Mark>): Bitmap {
        val out = Bitmap.createBitmap(base.width, base.height, Bitmap.Config.ARGB_8888)
        paint(Canvas(out), base, marks); return out
    }

    /** Large solid blocks averaged from the picture: the original detail is gone. */
    private fun blur(c: Canvas, base: Bitmap, m: Mark) {
        val r = Rect(m.rect.left.toInt(), m.rect.top.toInt(), m.rect.right.toInt() + 1, m.rect.bottom.toInt() + 1)
        if (!r.intersect(0, 0, base.width, base.height) || r.width() < 1 || r.height() < 1) return
        val block = max(14 * m.unit, min(r.width(), r.height()) / 3f)
        val nx = max(1, (r.width() / block).toInt()); val ny = max(1, (r.height() / block).toInt())
        val part = Bitmap.createBitmap(base, r.left, r.top, r.width(), r.height())
        val tiny = Bitmap.createScaledBitmap(part, nx, ny, true)
        c.drawBitmap(tiny, null, r, Paint().apply { isFilterBitmap = false; isAntiAlias = false })
    }

    private fun draw(c: Canvas, m: Mark) {
        val u = m.unit; val color = colors[m.color]
        when (m.tool) {
            Tool.Arrow -> {
                var dx = m.b.x - m.a.x; var dy = m.b.y - m.a.y; val l = hypot(dx, dy); if (l < 2) return; dx /= l; dy /= l
                val head = min(l * 0.6f, 20 * u); val wide = head * 0.55f; val half = 2.4f * u
                fun at(along: Float, side: Float) = PointF(m.a.x + dx * along - dy * side, m.a.y + dy * along + dx * side)
                val pts = listOf(at(0f, half * 0.45f), at(l - head * 0.85f, half), at(l - head, wide), m.b, at(l - head, -wide), at(l - head * 0.85f, -half), at(0f, -half * 0.45f))
                val p = Path().apply { moveTo(pts[0].x, pts[0].y); for (q in pts.drop(1)) lineTo(q.x, q.y); close() }
                c.drawPath(p, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3 * u; this.color = Color.argb(204, 255, 255, 255); strokeJoin = Paint.Join.ROUND })
                c.drawPath(p, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; this.color = color })
            }
            Tool.Box -> {
                val r = m.rect; val k = min(5 * u, min(r.width() / 2, r.height() / 2))
                c.drawRoundRect(r, k, k, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4 * u; this.color = color; strokeJoin = Paint.Join.ROUND })
            }
            Tool.Mark -> c.drawRect(m.rect, Paint().apply { this.color = color; alpha = 89 })
            Tool.Number -> {
                c.drawCircle(m.a.x, m.a.y, 17 * u, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.argb(230, 255, 255, 255) })
                c.drawCircle(m.a.x, m.a.y, 15 * u, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
                val t = textPaint((if (m.n > 99) 12 else 17) * u, if (m.color == 2) Color.BLACK else Color.WHITE).apply { textAlign = Paint.Align.CENTER }
                val fm = t.fontMetrics; c.drawText(m.n.toString(), m.a.x, m.a.y - (fm.ascent + fm.descent) / 2, t)
            }
            Tool.Write -> {
                val fill = textPaint(22 * u, color); val y = m.a.y - fill.fontMetrics.ascent
                c.drawText(m.text, m.a.x, y, textPaint(22 * u, Color.WHITE).apply { style = Paint.Style.STROKE; strokeWidth = 5 * u; strokeJoin = Paint.Join.ROUND })
                c.drawText(m.text, m.a.x, y, fill)
            }
            Tool.Select, Tool.Blur, Tool.Crop -> Unit
        }
    }

    /** The ring that shows where a guide's tap was. */
    fun click(i: Bitmap, x: Float, y: Float, u: Float): Bitmap {
        val out = i.copy(Bitmap.Config.ARGB_8888, true); val c = Canvas(out)
        val r = RectF(x - 24 * u, y - 24 * u, x + 24 * u, y + 24 * u); val o = Color.rgb(255, 122, 0)
        c.drawOval(r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = o; alpha = 64 })
        c.drawOval(r, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 6 * u; color = Color.argb(204, 255, 255, 255) })
        c.drawOval(r, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3.5f * u; color = o })
        return out
    }

    /** Pixels per point of the screen a picture came from, near enough: phone screenshots are about 400 points wide, tablets 800. */
    fun density(w: Int, h: Int): Float { val s = min(w, h).toFloat(); val l = max(w, h).toFloat(); return (s / (if (l / s > 1.6f) 400f else 800f)).coerceIn(1f, 4f) }

    fun near(a: PointF, b: PointF) = abs(a.x - b.x) < 0.01f && abs(a.y - b.y) < 0.01f
}
