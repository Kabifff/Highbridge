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
    @Test fun exportedImageScansBackToExactLink() {
        val link = "https://meshtastic.org/e/#example-test-only"
        val image = ImageIO.read(ByteArrayInputStream(qrPng(link)))
        val pixels = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
        val source = RGBLuminanceSource(image.width, image.height, pixels)
        assertEquals(link, QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text)
    }
}
