package com.quantisheet.quanticast.core

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.pow
import kotlin.math.roundToInt

/** File sizes and rates, the same rules as on Windows, Mac and iPhone. */
enum class Quality(val label: String) {
    Small("Smaller file"), Standard("Standard"), Best("Best");

    companion object { fun of(name: String?) = entries.firstOrNull { it.name == name } ?: Small }
}

object Plan {
    /** Long side at most 1920 and short side at most 1080, in steps of 16 that every encoder accepts. */
    fun encodedSize(w: Int, h: Int, long: Int = 1920, short: Int = 1080): Pair<Int, Int> {
        val portrait = h > w
        val (lw, sw) = if (portrait) h to w else w to h
        val k = minOf(1.0, long.toDouble() / lw, short.toDouble() / sw)
        fun step(v: Int) = maxOf(16, ((v * k) / 16).toInt() * 16)
        val a = step(lw); val b = step(sw)
        return if (portrait) b to a else a to b
    }

    fun videoBitsPerSecond(w: Int, h: Int, fps: Int, q: Quality): Int {
        val base = doubleArrayOf(1.2, 4.0, 10.0)[q.ordinal]
        val f = if (fps <= 15) 0.8 else if (fps > 30) 1.5 else 1.0
        return ((base * (w.toDouble() * h / 2_073_600).pow(0.75) * f).coerceIn(0.4, 60.0) * 1e6).toInt()
    }

    fun audioBitsPerSecond(q: Quality) = if (q == Quality.Small) 96_000 else 192_000

    fun clock(seconds: Double): String { val s = seconds.coerceAtLeast(0.0).toLong(); return "%02d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) }

    /** A size for a sentence, without digits nobody needs. */
    fun about(bytes: Long): String = if (bytes < 1_000_000_000) "${(bytes / 1e7).roundToInt() * 10} MB" else "%.1f GB".format(bytes / 1e9)

    fun size(bytes: Long): String = when {
        bytes < 1000 -> "$bytes bytes"
        bytes < 1_000_000 -> "%.0f KB".format(bytes / 1e3)
        bytes < 1_000_000_000 -> "%.1f MB".format(bytes / 1e6)
        else -> "%.2f GB".format(bytes / 1e9)
    }
}

object Files {
    fun stamp(what: String, d: Date = Date()) = "$what " + SimpleDateFormat("yyyy-MM-dd HH-mm-ss", Locale.US).format(d)

    /** A name that isn't taken, for a new file or a copy next to the original. */
    fun free(dir: File, base: String, ext: String = "mp4"): File {
        var i = 1
        while (true) { val f = File(dir, if (i == 1) "$base.$ext" else "$base ($i).$ext"); if (!f.exists()) return f; i++ }
    }

    fun beside(f: File, suffix: String) = free(f.parentFile!!, f.nameWithoutExtension + suffix)

    /** A file name made from a guide's title. */
    fun fromTitle(title: String): String {
        val s = title.map { if ("/\\:*?\"<>|".contains(it) || it.code < 32) ' ' else it }.joinToString("").split(' ').filter { it.isNotEmpty() }.joinToString(" ")
        val t = (if (s.length > 80) s.take(79) + "…" else s).trim('.', ' ')
        return t.ifEmpty { "Guide" }
    }
}
