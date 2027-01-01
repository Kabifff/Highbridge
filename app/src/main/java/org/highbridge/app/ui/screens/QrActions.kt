// SPDX-License-Identifier: GPL-3.0-or-later
package org.highbridge.app.ui.screens

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.print.PrintHelper
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Use a fresh read-only grant per share. Channel codes may contain private keys. */
internal fun qrImageIntent(
    ctx: Context, bitmap: Bitmap, link: String,
    contentUri: (File) -> android.net.Uri = { FileProvider.getUriForFile(ctx, ctx.packageName + ".files", it) }
): Intent {
    val dir = File(ctx.cacheDir, "exports/qr").apply { mkdirs() }
    val cutoff = System.currentTimeMillis() - 86_400_000L
    dir.listFiles()?.filter { it.isFile && it.lastModified() < cutoff }?.forEach { it.delete() }
    val file = File.createTempFile("share-", ".png", dir)
    try {
        file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        val uri = contentUri(file)
        return Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            clipData = ClipData.newRawUri("QR", uri)
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, link)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    } catch (error: Exception) {
        file.delete()
        throw error
    }
}

@Composable
internal fun QrActions(bitmap: Bitmap, link: String) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    fun failed() = Toast.makeText(ctx, "Could not open the QR action.", Toast.LENGTH_SHORT).show()
    Row {
        TextButton(enabled = !busy, onClick = {
            busy = true
            scope.launch {
                try {
                    val intent = withContext(Dispatchers.IO) { qrImageIntent(ctx, bitmap, link) }
                    ctx.startActivity(Intent.createChooser(intent, "Share QR and link"))
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    failed()
                } finally {
                    busy = false
                }
            }
        }) { Text("Share QR + link") }
        if (PrintHelper.systemSupportsPrint()) TextButton(onClick = {
            runCatching {
                PrintHelper(ctx).apply { scaleMode = PrintHelper.SCALE_MODE_FIT }
                    .printBitmap("Highbridge QR", bitmap)
            }.onFailure { failed() }
        }) { Text("Print QR") }
    }
}
