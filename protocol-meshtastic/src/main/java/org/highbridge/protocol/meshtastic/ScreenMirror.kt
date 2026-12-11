// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.protocol.meshtastic

import org.meshtastic.proto.DisplayFrame
import org.meshtastic.proto.DisplayInfo
import org.meshtastic.proto.DisplayPalette

/** The radio's screen as its firmware describes it (firmware 2.8.3 and later); null on radios without a screen. */
data class MirrorScreen(val width: Int, val height: Int, val color: Boolean, val eInk: Boolean, val touch: Boolean) {
    companion object {
        fun of(d: DisplayInfo?): MirrorScreen? = d?.takeIf { it.width > 0 && it.height > 0 }?.let {
            MirrorScreen(it.width, it.height, color = it.format == DisplayFrame.Format.RGB565 || it.panel_class == DisplayInfo.PanelClass.TFT,
                eInk = it.panel_class == DisplayInfo.PanelClass.EINK, touch = it.has_touch)
        }
    }
}

/** One finished picture of the radio's screen: [argb] row by row, [width] × [height]. [serial] goes up with each new picture. */
class MirrorFrame(val width: Int, val height: Int, val argb: IntArray, val serial: Long)

/**
 * Puts the radio's screen back together from the pieces its firmware streams (FromRadio display_frame and
 * display_palette). Pieces of one picture arrive in order; a missing or out-of-place piece throws that picture
 * away, so a half-drawn screen is never shown. Monochrome screens come as one bit per pixel in eight-row
 * pages; colour (touchscreen) screens as RGB565 rectangles laid over the last picture.
 */
class ScreenMirrorDecoder {
    private var frameId = -1L
    private var buf: ByteArray? = null
    private var have = 0
    private var canvas: IntArray? = null
    private var canvasW = 0
    private var canvasH = 0
    private var serial = 0L

    // Colours for a monochrome screen painted on a colour panel: the finished palette, and one still arriving.
    private var palette: Palette? = null
    private var incoming: Palette? = null
    private var onMap: IntArray? = null
    private var offMap: IntArray? = null
    private var mapsFor = 0L

    private class Palette(val signature: Long, val defOn: Int, val defOff: Int, val total: Int, val regions: MutableList<DisplayPalette.ColorRegion>)

    /** Forgets everything, for a new connection. */
    fun reset() { frameId = -1; buf = null; have = 0; canvas = null; palette = null; incoming = null; onMap = null; offMap = null }

    /** Takes one palette piece. */
    fun onPalette(p: DisplayPalette) {
        val sig = p.signature.toLong() and 0xFFFFFFFFL
        if (sig == 0L) return
        var cur = incoming?.takeIf { it.signature == sig }
        if (p.region_offset == 0) cur = Palette(sig, rgb565(p.default_on_color), rgb565(p.default_off_color), p.region_total, mutableListOf())
        if (cur == null || p.region_offset != cur.regions.size) { incoming = null; return }
        cur.regions += p.regions
        if (cur.regions.size >= cur.total) { palette = cur; incoming = null; onMap = null } else incoming = cur
    }

    /** Takes one frame piece; returns the finished picture when this piece completes one. */
    fun onFrame(f: DisplayFrame): MirrorFrame? {
        val w = f.width; val h = f.height
        if (w <= 0 || h <= 0 || w > 2048 || h > 2048) return null
        val id = f.frame_id.toLong() and 0xFFFFFFFFL
        val total = f.total_size
        if (total <= 0 || total > MAX_BYTES) return null
        val data = f.data_.toByteArray()
        if (id != frameId || buf == null || buf!!.size != total) {
            if (f.offset != 0) { frameId = -1; buf = null; return null }   // joined part-way through a picture: wait for the next
            frameId = id; buf = ByteArray(total); have = 0
        }
        if (f.offset != have || have + data.size > total) { frameId = -1; buf = null; return null }   // a piece went missing
        data.copyInto(buf!!, have); have += data.size
        if (have < total) return null
        val bytes = buf!!; buf = null; frameId = -1
        return when (f.format) {
            DisplayFrame.Format.RGB565 -> colour(f, w, h, bytes)
            else -> mono(w, h, bytes, f.palette_signature.toLong() and 0xFFFFFFFFL)
        }
    }

    private fun mono(w: Int, h: Int, bytes: ByteArray, sig: Long): MirrorFrame? {
        if (bytes.size < w * ((h + 7) / 8)) return null
        val pal = palette?.takeIf { sig != 0L && it.signature == sig }
        val px = IntArray(w * h)
        if (pal == null) {
            for (y in 0 until h) { val page = (y / 8) * w; val bit = 1 shl (y % 8)
                for (x in 0 until w) px[y * w + x] = if (bytes[page + x].toInt() and bit != 0) MONO_ON else MONO_OFF }
        } else {
            maps(pal, w, h)
            val on = onMap!!; val off = offMap!!
            for (y in 0 until h) { val page = (y / 8) * w; val bit = 1 shl (y % 8)
                for (x in 0 until w) { val i = y * w + x; px[i] = if (bytes[page + x].toInt() and bit != 0) on[i] else off[i] } }
        }
        canvas = px; canvasW = w; canvasH = h
        return MirrorFrame(w, h, px, ++serial)
    }

    /** Per-pixel on and off colours from the palette; later regions win where they overlap. */
    private fun maps(p: Palette, w: Int, h: Int) {
        val key = (p.signature shl 24) xor (w.toLong() shl 12) xor h.toLong()
        if (onMap != null && mapsFor == key && onMap!!.size == w * h) return
        val on = IntArray(w * h) { p.defOn }; val off = IntArray(w * h) { p.defOff }
        for (r in p.regions) {
            val c1 = rgb565(r.on_color); val c0 = rgb565(r.off_color)
            for (y in r.y until minOf(h, r.y + r.height)) for (x in r.x until minOf(w, r.x + r.width)) { on[y * w + x] = c1; off[y * w + x] = c0 }
        }
        onMap = on; offMap = off; mapsFor = key
    }

    private fun colour(f: DisplayFrame, w: Int, h: Int, bytes: ByteArray): MirrorFrame? {
        val rw = if (f.rect_width == 0) w else f.rect_width
        val rh = if (f.rect_height == 0) h else f.rect_height
        if (f.rect_x + rw > w || f.rect_y + rh > h || bytes.size < rw * rh * 2) return null
        if (canvas == null || canvasW != w || canvasH != h || canvas!!.size != w * h) { canvas = IntArray(w * h) { MONO_OFF }; canvasW = w; canvasH = h }
        val c = canvas!!
        var i = 0
        for (y in 0 until rh) {
            val row = (f.rect_y + y) * w + f.rect_x
            for (x in 0 until rw) { c[row + x] = rgb565((bytes[i].toInt() and 0xFF) or ((bytes[i + 1].toInt() and 0xFF) shl 8)); i += 2 }
        }
        return MirrorFrame(w, h, c.copyOf(), ++serial)
    }

    companion object {
        /** Biggest picture accepted (a 480 × 480 colour screen is 460,800 bytes). */
        const val MAX_BYTES = 2_000_000
        /** A lit pixel on a monochrome OLED: white with a touch of blue, as the screens look. */
        const val MONO_ON = 0xFFE8F1FF.toInt()
        const val MONO_OFF = 0xFF000000.toInt()

        /** RGB565 (RRRRRGGGGGGBBBBB) to opaque ARGB. */
        fun rgb565(v: Int): Int {
            val r = (v shr 11) and 0x1F; val g = (v shr 5) and 0x3F; val b = v and 0x1F
            return (0xFF shl 24) or (((r shl 3) or (r shr 2)) shl 16) or (((g shl 2) or (g shr 4)) shl 8) or ((b shl 3) or (b shr 2))
        }

        /**
         * Input event codes the firmware's input broker understands, for the buttons under a mirrored screen.
         * Same numbers as the rotary encoder settings (canned messages module).
         */
        const val KEY_UP = 17; const val KEY_DOWN = 18; const val KEY_LEFT = 19; const val KEY_RIGHT = 20
        const val KEY_SELECT = 10; const val KEY_SELECT_LONG = 11; const val KEY_BACK = 27; const val KEY_CANCEL = 24
        /** A typed character (sent with its code as the keyboard character), as the radios' own keyboards do. */
        const val KEY_ANY = 0xFF
    }
}
