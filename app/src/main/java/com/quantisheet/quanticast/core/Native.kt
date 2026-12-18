package com.quantisheet.quanticast.core

import java.nio.ByteBuffer

/** The C++ shared with Windows, Mac and iPhone: the crash-safe file writer, repair and lossless trimming. */
object Native {
    init { System.loadLibrary("quanticore") }

    @JvmStatic external fun writerOpen(path: String): Long
    @JvmStatic external fun writerAddVideo(h: Long, width: Int, height: Int, csd: ByteArray): Int
    @JvmStatic external fun writerAddAudio(h: Long, rate: Int, channels: Int, asc: ByteArray, bitrate: Int): Int
    @JvmStatic external fun writerStart(h: Long, firstUs: Long): Boolean
    @JvmStatic external fun writerSample(h: Long, track: Int, buf: ByteBuffer, offset: Int, size: Int, us: Long, key: Boolean): Boolean
    @JvmStatic external fun writerSampleBytes(h: Long, track: Int, data: ByteArray, us: Long, key: Boolean): Boolean
    @JvmStatic external fun writerFinish(h: Long): Boolean

    /** 0 = made into an ordinary MP4, 1 = already one, 2 = nothing recorded, 3 = not understood, 4 = disk error */
    @JvmStatic external fun finish(path: String): Int
    @JvmStatic external fun movieOpen(path: String): Long
    @JvmStatic external fun movieLength(h: Long): Double
    @JvmStatic external fun movieKeys(h: Long): DoubleArray
    @JvmStatic external fun movieTrim(h: Long, out: String, from: Double, to: Double): Boolean
    @JvmStatic external fun movieClose(h: Long)
}

/** A finished recording that can be trimmed without re-encoding. */
class Movie private constructor(private val h: Long, val length: Double, val keys: DoubleArray) : AutoCloseable {
    /** The nearest moment at or before [t] where a cut can begin. */
    fun snap(t: Double): Double = keys.lastOrNull { it <= t + 0.001 } ?: 0.0
    fun trim(to: java.io.File, from: Double, end: Double): Boolean = Native.movieTrim(h, to.path, from, end)
    override fun close() = Native.movieClose(h)

    companion object {
        fun open(f: java.io.File): Movie? { val h = Native.movieOpen(f.path); if (h == 0L) return null; return Movie(h, Native.movieLength(h), Native.movieKeys(h)) }
        /** Reads only the length, then closes. */
        fun length(f: java.io.File): Double? = open(f)?.use { it.length }
    }
}
