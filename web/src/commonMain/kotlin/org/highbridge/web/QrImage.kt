// SPDX-License-Identifier: GPL-3.0-or-later
package org.highbridge.web

/** Render locally. A channel link can contain the shared key. Wasm supplies a canvas data URL,
 * while the iOS renderer returns raw PNG bytes. */
internal fun qrImage(link: String): ByteArray {
    require(link.isNotBlank() && link.length <= 1500)
    val ink = qrcode.color.DefaultColorFunction(background = qrcode.color.Colors.WHITE)
    val code = qrcode.QRCode(link, squareSize = 8, colorFn = ink)
    return code.resize(code.canvasSize + 64).renderToBytes(xOffset = 32, yOffset = 32)
}

internal const val QR_LICENSE = """MIT License

Copyright (c) 2021 Rafael Madureira Lins de Araújo

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE."""
