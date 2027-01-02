// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.pro

import java.io.ByteArrayOutputStream
import java.util.Locale

/**
 * Writes plain PDF pages (US Letter, text in Helvetica, lines and circles), so site plans can be shared from every app
 * without a library. Coordinates are points from the top left. Text is limited to Western European letters.
 */
class SimplePdf(private val widthPt: Double = WIDTH, private val heightPt: Double = HEIGHT) {
    private val pages = ArrayList<StringBuilder>()
    private val cur get() = pages.last()
    private fun f(v: Double) = String.format(Locale.US, "%.2f", v)

    fun page() { pages += StringBuilder() }
    fun text(x: Double, y: Double, s: String, size: Double = 10.0, bold: Boolean = false) {
        cur.append("BT /${if (bold) "F2" else "F1"} ${f(size)} Tf ${f(x)} ${f(heightPt - y)} Td (${escape(s)}) Tj ET\n")
    }
    /** [rgb] parts run from 0 to 1. */
    fun color(r: Double, g: Double, b: Double) { cur.append("${f(r)} ${f(g)} ${f(b)} RG ${f(r)} ${f(g)} ${f(b)} rg\n") }
    fun line(x1: Double, y1: Double, x2: Double, y2: Double, width: Double = 1.0) { cur.append("${f(width)} w ${f(x1)} ${f(heightPt - y1)} m ${f(x2)} ${f(heightPt - y2)} l S\n") }
    fun circle(x: Double, y: Double, r: Double, fill: Boolean = false) {
        val k = r * 0.5523; val yy = heightPt - y
        cur.append("0.7 w ${f(x + r)} ${f(yy)} m ${f(x + r)} ${f(yy + k)} ${f(x + k)} ${f(yy + r)} ${f(x)} ${f(yy + r)} c ${f(x - k)} ${f(yy + r)} ${f(x - r)} ${f(yy + k)} ${f(x - r)} ${f(yy)} c " +
            "${f(x - r)} ${f(yy - k)} ${f(x - k)} ${f(yy - r)} ${f(x)} ${f(yy - r)} c ${f(x + k)} ${f(yy - r)} ${f(x + r)} ${f(yy - k)} ${f(x + r)} ${f(yy)} c ${if (fill) "f" else "S"}\n")
    }

    private fun escape(s: String) = s.map { c -> when {
        c == '(' || c == ')' || c == '\\' -> "\\$c"
        c == '–' || c == '—' -> "-"; c == '’' || c == '‘' -> "'"; c == '“' || c == '”' -> "\""; c == '≥' -> ">="; c == '→' -> "->"
        c.code in 32..126 || c.code in 160..255 -> c.toString()
        else -> "?"
    } }.joinToString("")

    fun bytes(): ByteArray {
        val out = ByteArrayOutputStream(); val at = ArrayList<Int>()
        fun w(s: String) = out.write(s.toByteArray(Charsets.ISO_8859_1))
        fun obj(body: String) { at += out.size(); w("${at.size} 0 obj\n$body\nendobj\n") }
        w("%PDF-1.4\n%âãÏÓ\n")
        obj("<< /Type /Catalog /Pages 2 0 R >>")
        obj("<< /Type /Pages /Count ${pages.size} /Kids [${pages.indices.joinToString(" ") { "${5 + it * 2} 0 R" }}] >>")
        obj("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>")
        obj("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding /WinAnsiEncoding >>")
        pages.forEachIndexed { i, p ->
            obj("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ${f(widthPt)} ${f(heightPt)}] /Resources << /Font << /F1 3 0 R /F2 4 0 R >> >> /Contents ${6 + i * 2} 0 R >>")
            val body = p.toString()
            obj("<< /Length ${body.toByteArray(Charsets.ISO_8859_1).size} >>\nstream\n${body}endstream")
        }
        val xref = out.size()
        w("xref\n0 ${at.size + 1}\n0000000000 65535 f \n"); at.forEach { w(String.format(Locale.US, "%010d 00000 n \n", it)) }
        w("trailer\n<< /Size ${at.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return out.toByteArray()
    }

    companion object { const val WIDTH = 612.0; const val HEIGHT = 792.0 }
}
