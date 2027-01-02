// SPDX-License-Identifier: GPL-3.0-or-later
package org.highbridge.desktop

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals

class QrExportTest {
    @Test fun labelUsesPhysicalSizeAndKeepsLinkOutOfText() {
        val link = "https://meshtastic.org/e/#example-test-only"
        val data = org.highbridge.app.pro.field.QrLabel.pdf(link, "Field net")
        val pdf = data.toString(Charsets.ISO_8859_1)
        kotlin.test.assertTrue(pdf.contains("/MediaBox [0 0 85.04 85.04]"))
        kotlin.test.assertTrue(pdf.contains("(Field net)"))
        kotlin.test.assertFalse(pdf.contains(link))
    }
    @Test fun exportedImageScansBackToExactLink() {
        val link = "https://meshtastic.org/e/#example-test-only"
        val image = ImageIO.read(ByteArrayInputStream(qrPng(link)))
        val pixels = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
        val source = RGBLuminanceSource(image.width, image.height, pixels)
        assertEquals(link, QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text)
    }
}
