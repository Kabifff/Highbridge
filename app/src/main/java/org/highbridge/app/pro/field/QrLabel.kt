// SPDX-License-Identifier: GPL-3.0-or-later
package org.highbridge.app.pro.field

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import org.highbridge.app.pro.SimplePdf

/** Square 30 mm label. Reserve four quiet modules on each edge. */
object QrLabel {
    private const val SIDE = 30.0 * 72.0 / 25.4

    fun pdf(link: String, caption: String): ByteArray {
        val matrix = QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, 0, 0,
            mapOf(EncodeHintType.MARGIN to 4, EncodeHintType.CHARACTER_SET to "UTF-8"))
        val doc = SimplePdf(SIDE, SIDE)
        doc.page()
        val module = (SIDE - 12) / matrix.width
        for (y in 0 until matrix.height) {
            var x = 0
            while (x < matrix.width) {
                if (!matrix[x, y]) { x++; continue }
                val start = x
                while (x < matrix.width && matrix[x, y]) x++
                val mid = (y + 0.5) * module
                doc.line(6 + start * module, mid, 6 + x * module, mid, module + 0.01)
            }
        }
        val title = caption.trim().ifEmpty { "Highbridge" }
        val text = if (title.length > 16) title.take(13) + "..." else title
        doc.text(4.0, SIDE - 4, text, minOf(6.5, (SIDE - 8) / text.length), bold = true)
        return doc.bytes()
    }
}
