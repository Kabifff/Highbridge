// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface

/** Photos small enough for LoRa: WebP, about 160 pixels, a few KB (the same as the Android app). */
object Photos {
    fun compressForLoRa(source: ByteArray, maxDimensionPx: Int = 160, targetMaxBytes: Int = 3500): ByteArray {
        val img = Image.makeFromEncoded(source)
        var dim = maxDimensionPx
        var best = ByteArray(0)
        while (dim >= 48) {
            val scale = minOf(dim.toFloat() / img.width, dim.toFloat() / img.height, 1f)
            val w = (img.width * scale).toInt().coerceAtLeast(16)
            val h = (img.height * scale).toInt().coerceAtLeast(16)
            val surface = Surface.makeRasterN32Premul(w, h)
            surface.canvas.drawImageRect(img, Rect.makeWH(img.width.toFloat(), img.height.toFloat()), Rect.makeWH(w.toFloat(), h.toFloat()),
                SamplingMode.LINEAR, null, true)
            val scaled = surface.makeImageSnapshot()
            var quality = 55
            while (quality >= 10) {
                best = scaled.encodeToData(EncodedImageFormat.WEBP, quality)?.bytes ?: error("This computer can't make WebP pictures")
                if (best.size <= targetMaxBytes) return best
                quality -= 10
            }
            dim = (dim * 0.8f).toInt()
        }
        return best
    }
}
