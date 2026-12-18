package com.quantisheet.quanticast.core

import android.media.Image

/** ARGB pixels into an encoder's YUV 4:2:0 input picture, whatever its plane layout. */
object Yuv {
    fun fill(img: Image, argb: IntArray, w: Int, h: Int) {
        val p = img.planes
        val y = p[0].buffer; val ys = p[0].rowStride; val yp = p[0].pixelStride
        val u = p[1].buffer; val us = p[1].rowStride; val up = p[1].pixelStride
        val v = p[2].buffer; val vs = p[2].rowStride; val vp = p[2].pixelStride
        for (r in 0 until h) for (c in 0 until w) {
            val px = argb[r * w + c]; val R = px shr 16 and 255; val G = px shr 8 and 255; val B = px and 255
            y.put(r * ys + c * yp, (((66 * R + 129 * G + 25 * B + 128) shr 8) + 16).toByte())
            if (r and 1 == 0 && c and 1 == 0) {
                val ui = (r / 2) * us + (c / 2) * up; val vi = (r / 2) * vs + (c / 2) * vp
                if (ui < u.limit()) u.put(ui, (((-38 * R - 74 * G + 112 * B + 128) shr 8) + 128).toByte())
                if (vi < v.limit()) v.put(vi, (((112 * R - 94 * G - 18 * B + 128) shr 8) + 128).toByte())
            }
        }
    }
}
