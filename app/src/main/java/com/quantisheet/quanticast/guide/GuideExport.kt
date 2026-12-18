package com.quantisheet.quanticast.guide

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import kotlin.math.ceil
import kotlin.math.min

/** One step of a guide. Pictures are PNG. */
class GuideStep(val text: String, val png: ByteArray, val width: Int, val height: Int)

/** PDF, Word and web page, laid out the same way as on iPhone, Mac and Windows. */
object GuideExport {
    var regular: Typeface = Typeface.DEFAULT
    var bold: Typeface = Typeface.DEFAULT_BOLD

    private fun esc(s: String): String {
        val o = StringBuilder()
        for (ch in s) when (ch) {
            '&' -> o.append("&amp;"); '<' -> o.append("&lt;"); '>' -> o.append("&gt;"); '"' -> o.append("&quot;"); '\n' -> o.append(' ')
            else -> if (ch.code >= 32 && ch.code != 0xFFFE && ch.code != 0xFFFF) o.append(ch)
        }
        return o.toString()
    }

    /** One self-contained page, pictures included. */
    fun html(title: String, steps: List<GuideStep>): ByteArray {
        val t = esc(title); val o = ByteArrayOutputStream()
        o.write(("""<!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>$t</title><style>
:root{color-scheme:light dark}body{font:17px/1.47 -apple-system,BlinkMacSystemFont,Inter,'Segoe UI',Roboto,sans-serif;margin:0;background:#fff;color:#1d1d1f}main{max-width:860px;margin:auto;padding:48px 20px}
h1{font-size:44px;letter-spacing:-.02em;line-height:1.1;margin:0 0 4px}p.n{color:#6e6e73;margin:0 0 32px}section{background:#f5f5f7;border-radius:18px;padding:22px;margin:0 0 20px;break-inside:avoid}
h2{font-size:18px;font-weight:600;margin:0;display:flex;gap:12px}h2 b{flex:none;width:28px;height:28px;border-radius:50%;background:#d6302a;color:#fff;font-size:14px;display:grid;place-items:center}
img{max-width:100%;height:auto;border-radius:10px;border:1px solid #e8e8ed;margin-top:16px;display:block}@media(prefers-color-scheme:dark){body{background:#000;color:#f5f5f7}section{background:#1d1d1f}img{border-color:#3a3a3e}}
@media print{body{background:#fff;color:#000}section{padding:0;background:#fff}main{padding:0}}</style></head><body><main><h1>$t</h1><p class="n">${steps.size} ${if (steps.size == 1) "step" else "steps"}</p>""").toByteArray())
        steps.forEachIndexed { i, s ->
            val x = esc(s.text)
            o.write("<section><h2><b>${i + 1}</b><span>$x</span></h2><img alt=\"$x\" src=\"data:image/png;base64,".toByteArray())
            o.write(Base64.encode(s.png, Base64.NO_WRAP)); o.write("\"></section>".toByteArray())
        }
        o.write("</main></body></html>".toByteArray()); return o.toByteArray()
    }

    /** A Word document. */
    fun docx(title: String, steps: List<GuideStep>): ByteArray {
        val X = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"; val O = "http://schemas.openxmlformats.org"
        val W = "$O/wordprocessingml/2006/main"; val R = "$O/officeDocument/2006/relationships"; val P = "$O/package/2006"; val A = "$O/drawingml/2006"
        val z = Zip()
        z.add("[Content_Types].xml", "$X<Types xmlns=\"$P/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Default Extension=\"png\" ContentType=\"image/png\"/><Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/><Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/></Types>")
        z.add("_rels/.rels", "$X<Relationships xmlns=\"$P/relationships\"><Relationship Id=\"rId1\" Type=\"$R/officeDocument\" Target=\"word/document.xml\"/></Relationships>")
        z.add("word/styles.xml", "$X<w:styles xmlns:w=\"$W\"><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Aptos\" w:hAnsi=\"Aptos\" w:cs=\"Arial\"/><w:sz w:val=\"22\"/></w:rPr></w:rPrDefault></w:docDefaults><w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/></w:style>" +
            "<w:style w:type=\"paragraph\" w:styleId=\"Title\"><w:name w:val=\"Title\"/><w:basedOn w:val=\"Normal\"/><w:pPr><w:spacing w:after=\"240\"/></w:pPr><w:rPr><w:b/><w:sz w:val=\"48\"/></w:rPr></w:style><w:style w:type=\"paragraph\" w:styleId=\"Heading1\"><w:name w:val=\"heading 1\"/><w:basedOn w:val=\"Normal\"/><w:pPr><w:keepNext/><w:spacing w:before=\"320\" w:after=\"120\"/><w:outlineLvl w:val=\"0\"/></w:pPr><w:rPr><w:b/><w:sz w:val=\"26\"/></w:rPr></w:style></w:styles>")
        val rel = StringBuilder("$X<Relationships xmlns=\"$P/relationships\"><Relationship Id=\"rIdS\" Type=\"$R/styles\" Target=\"styles.xml\"/>")
        val d = StringBuilder("$X<w:document xmlns:w=\"$W\" xmlns:r=\"$R\" xmlns:wp=\"$A/wordprocessingDrawing\" xmlns:a=\"$A/main\" xmlns:pic=\"$A/picture\"><w:body><w:p><w:pPr><w:pStyle w:val=\"Title\"/></w:pPr><w:r><w:t>${esc(title)}</w:t></w:r></w:p>")
        steps.forEachIndexed { i, s ->
            val n = i + 1; val t = esc(s.text); val w = maxOf(1, s.width) * 9525.0; val h = maxOf(1, s.height) * 9525.0
            val k = min(1.0, min(5_943_600 / w, 3_291_840 / h)); val e = "cx=\"${(w * k).toLong()}\" cy=\"${(h * k).toLong()}\""
            z.add("word/media/image$n.png", s.png); rel.append("<Relationship Id=\"rId$n\" Type=\"$R/image\" Target=\"media/image$n.png\"/>")
            d.append("<w:p><w:pPr><w:pStyle w:val=\"Heading1\"/></w:pPr><w:r><w:t xml:space=\"preserve\">$n.  $t</w:t></w:r></w:p><w:p><w:r><w:drawing><wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\"><wp:extent $e/><wp:docPr id=\"$n\" name=\"Step $n\" descr=\"$t\"/><a:graphic><a:graphicData uri=\"$A/picture\"><pic:pic><pic:nvPicPr><pic:cNvPr id=\"$n\" name=\"image$n.png\"/><pic:cNvPicPr/></pic:nvPicPr>")
            d.append("<pic:blipFill><a:blip r:embed=\"rId$n\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill><pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext $e/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom><a:ln w=\"6350\"><a:solidFill><a:srgbClr val=\"D5D5DA\"/></a:solidFill></a:ln></pic:spPr></pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>")
        }
        d.append("<w:sectPr><w:pgSz w:w=\"12240\" w:h=\"15840\"/><w:pgMar w:top=\"1440\" w:right=\"1440\" w:bottom=\"1440\" w:left=\"1440\" w:header=\"720\" w:footer=\"720\" w:gutter=\"0\"/></w:sectPr></w:body></w:document>")
        z.add("word/document.xml", d.toString()); z.add("word/_rels/document.xml.rels", rel.append("</Relationships>").toString())
        return z.done()
    }

    /** Text stays text, so it can be searched and copied. Two steps to a page where they fit. */
    fun pdf(title: String, steps: List<GuideStep>): ByteArray {
        val pw = 612; val ph = 792; val edge = 54f; val indent = 30f; val width = pw - 2 * edge; val bottom = ph - edge
        val ink = Color.rgb(28, 28, 30); val grey = Color.rgb(115, 115, 115); val red = Color.rgb(214, 48, 42)
        val doc = PdfDocument(); var page: PdfDocument.Page? = null; var c: Canvas? = null; var y = edge; var n = 0
        fun paint(size: Float, bold: Boolean, color: Int) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; typeface = if (bold) GuideExport.bold else regular; this.color = color }
        fun layout(s: String, p: TextPaint, w: Float) = StaticLayout.Builder.obtain(s, 0, s.length, p, w.toInt()).setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
        fun open() {
            n++; page = doc.startPage(PdfDocument.PageInfo.Builder(pw, ph, n).create()); c = page!!.canvas
            val p = paint(9f, false, grey).apply { textAlign = Paint.Align.CENTER }; c!!.drawText("$n", pw / 2f, ph - 30f, p); y = edge
        }
        fun close() { page?.let { doc.finishPage(it) }; page = null }
        fun put(l: StaticLayout, x: Float, top: Float) { c!!.save(); c!!.translate(x, top); l.draw(c!!); c!!.restore() }
        open()
        val t = layout(title, paint(26f, true, ink), width); put(t, edge, y); y += t.height + 2
        put(layout("${steps.size} ${if (steps.size == 1) "step" else "steps"}", paint(11f, false, grey), width), edge, y); y += 30
        steps.forEachIndexed { i, s ->
            val line = layout(s.text, paint(12.5f, true, ink), width - indent); val h = maxOf(20f, line.height.toFloat())
            val w = maxOf(1, s.width).toFloat(); val hh = maxOf(1, s.height).toFloat(); val k = min(min(width / w, 262f / hh), 0.75f)
            val picW = w * k; val picH = hh * k
            if (y + h + 10 + picH > bottom && y > edge) { close(); open() }
            c!!.drawOval(RectF(edge, y, edge + 20, y + 20), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = red })
            val num = paint(if (i > 98) 8f else 10.5f, true, Color.WHITE).apply { textAlign = Paint.Align.CENTER }
            c!!.drawText("${i + 1}", edge + 10, y + 10 - (num.descent() + num.ascent()) / 2, num)
            put(line, edge + indent, y + 2); y += h + 10
            val r = RectF(edge, y, edge + picW, y + picH)
            picture(s.png, ceil(picW * 2.5f).toInt())?.let { c!!.drawBitmap(it, null, r, Paint(Paint.FILTER_BITMAP_FLAG)) }
            c!!.drawRect(r, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 0.5f; color = Color.rgb(212, 212, 212) })
            y += picH + 24
        }
        close()
        val o = ByteArrayOutputStream(); doc.writeTo(o); doc.close(); return o.toByteArray()
    }

    /** Scaled to about the size it is printed at, which keeps a long guide small enough to email. */
    private fun picture(png: ByteArray, w: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeByteArray(png, 0, png.size, o)
        var s = 1; while (o.outWidth / (s * 2) >= w) s *= 2
        val b = BitmapFactory.decodeByteArray(png, 0, png.size, BitmapFactory.Options().apply { inSampleSize = s }) ?: return null
        if (b.width <= w) return b
        return Bitmap.createScaledBitmap(b, w, maxOf(1, b.height * w / b.width), true)
    }

    fun fileName(title: String) = com.quantisheet.quanticast.core.Files.fromTitle(title)
}

/** Files stored as they are: the pictures are compressed already. */
class Zip {
    private val out = ByteArrayOutputStream(); private val dir = ByteArrayOutputStream(); private var count = 0
    private fun le(o: ByteArrayOutputStream, v: Long, bytes: Int) { for (i in 0 until bytes) o.write(((v shr (8 * i)) and 255).toInt()) }
    fun add(name: String, s: String) = add(name, s.toByteArray())
    fun add(name: String, d: ByteArray) {
        val at = out.size().toLong(); val n = name.toByteArray(); val crc = CRC32().apply { update(d) }.value
        val h = ByteArrayOutputStream()
        for ((v, b) in listOf(20L to 2, 0L to 2, 0L to 2, 0L to 2, 0x5A21L to 2, crc to 4, d.size.toLong() to 4, d.size.toLong() to 4, n.size.toLong() to 2, 0L to 2)) le(h, v, b)
        le(out, 0x04034b50, 4); out.write(h.toByteArray()); out.write(n); out.write(d)
        le(dir, 0x02014b50, 4); le(dir, 20, 2); dir.write(h.toByteArray()); for ((v, b) in listOf(0L to 2, 0L to 2, 0L to 2, 0L to 4, at to 4)) le(dir, v, b); dir.write(n); count++
    }
    fun done(): ByteArray {
        val a = out.size().toLong(); val b = dir.size().toLong(); out.write(dir.toByteArray())
        for ((v, n) in listOf(0x06054b50L to 4, 0L to 4, count.toLong() to 2, count.toLong() to 2, b to 4, a to 4, 0L to 2)) le(out, v, n)
        return out.toByteArray()
    }
}
