// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.highbridge.protocol.meshtastic.MeshtasticRadio
import org.highbridge.protocol.meshtastic.MirrorFrame
import org.highbridge.protocol.meshtastic.ScreenMirrorDecoder as K

/**
 * The connected Meshtastic radio's own screen, live in the app, with its buttons underneath (firmware 2.8.3 and
 * later). Tapping the picture touches a touchscreen; on a computer the arrow keys, Enter and Esc work the radio's
 * buttons and typed letters go to radios with a keyboard. Shared by the Android, Windows and Mac apps.
 */
@Composable
fun RadioScreenMirrorPanel(mt: MeshtasticRadio, notify: (String, Boolean) -> Unit) {
    val screen by mt.mirrorScreen.collectAsState()
    val frame by mt.mirrorFrame.collectAsState()
    val scope = rememberCoroutineScope()
    var live by remember(mt) { mutableStateOf(false) }
    val hint = MaterialTheme.colorScheme.onSurfaceVariant
    val s = screen
    if (s == null) {
        Text(tr("This radio can't show its screen here. Radios with a screen can, on Meshtastic firmware 2.8.3 or later."), fontSize = 12.sp, color = hint)
        return
    }
    // Stop the stream when this page closes, so the radio doesn't keep sending pictures nobody sees.
    DisposableEffect(mt) { onDispose { if (live) kotlinx.coroutines.MainScope().launch { mt.setScreenMirror(false) } } }
    fun run(block: suspend () -> Result<Unit>) { scope.launch { block().onFailure { notify(it.message ?: tr("Didn't work"), false) } } }
    fun key(code: Int, ch: Int = 0) = run { mt.pressRadioKey(code, ch) }

    Text(tr(if (s.eInk) "An e-ink screen redraws slowly, so ask for one picture at a time." else "See the radio's screen here and press its buttons from the app."),
        fontSize = 12.sp, color = hint)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (!live) Button(onClick = { run { mt.setScreenMirror(true).onSuccess { live = true } } }) { Text(tr("Show it live")) }
        else OutlinedButton(onClick = { run { mt.setScreenMirror(false).onSuccess { live = false } } }) { Text(tr("Stop")) }
        OutlinedButton(onClick = { run { mt.requestScreenFrame() } }) { Text(tr("One picture")) }
        Text("${s.width} × ${s.height}" + if (s.touch) " · " + tr("touchscreen") else "", fontSize = 12.sp, color = hint)
    }
    val f = frame
    if (f != null) {
        val focus = remember { FocusRequester() }
        val img = remember(f.serial) { imageOf(f) }
        Box(Modifier.widthIn(max = if (f.width <= 160) 512.dp else 640.dp).fillMaxWidth().aspectRatio(f.width.toFloat() / f.height)
            .clip(RoundedCornerShape(6.dp)).border(2.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp))
            .semantics { contentDescription = tr("The radio's screen") }
            // The key handler goes before focusable() so it hears keys while the picture has focus.
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (e.key) {
                    Key.DirectionUp -> key(K.KEY_UP); Key.DirectionDown -> key(K.KEY_DOWN)
                    Key.DirectionLeft -> key(K.KEY_LEFT); Key.DirectionRight -> key(K.KEY_RIGHT)
                    Key.Enter, Key.NumPadEnter -> key(K.KEY_SELECT); Key.Escape -> key(K.KEY_BACK)
                    Key.Backspace -> key(K.KEY_BACK, 8)
                    else -> { val c = e.utf16CodePoint; if (c in 32..126) key(K.KEY_ANY, c) else return@onPreviewKeyEvent false }
                }
                true
            }
            .focusRequester(focus).focusable()
            .pointerInput(f.width, f.height, s.touch) {
                detectTapGestures { o ->
                    focus.requestFocus()
                    if (s.touch) {
                        val x = (o.x / size.width * f.width).toInt().coerceIn(0, f.width - 1)
                        val y = (o.y / size.height * f.height).toInt().coerceIn(0, f.height - 1)
                        run { mt.touchRadioScreen(x, y) }
                    }
                }
            }) {
            Image(img, null, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth, filterQuality = FilterQuality.None)
        }
    } else if (live) Text(tr("Waiting for the first picture…"), fontSize = 12.sp, color = hint)

    // The radio's buttons, laid out like a direction pad.
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 4.dp)) {
        PadKey("▲", tr("Up")) { key(K.KEY_UP) }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            PadKey("◀", tr("Left")) { key(K.KEY_LEFT) }
            FilledTonalButton(onClick = { key(K.KEY_SELECT) }, Modifier.size(width = 72.dp, height = 44.dp)) { Text(tr("OK")) }
            PadKey("▶", tr("Right")) { key(K.KEY_RIGHT) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { key(K.KEY_BACK) }) { Text(tr("Back")) }
            PadKey("▼", tr("Down")) { key(K.KEY_DOWN) }
            OutlinedButton(onClick = { key(K.KEY_SELECT_LONG) }) { Text(tr("Hold OK")) }
        }
    }
    Text(tr("On a computer: arrow keys, Enter for OK and Esc for Back once you've clicked the picture. Letters you type go to radios with a keyboard."),
        fontSize = 11.sp, color = hint)
}

@Composable
private fun PadKey(symbol: String, label: String, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, Modifier.size(width = 56.dp, height = 44.dp).semantics { contentDescription = label }) { Text(symbol) }
}

/** Paints a picture at the radio's own resolution, one run of same-coloured pixels at a time; it's scaled up without smoothing. */
private fun imageOf(f: MirrorFrame): ImageBitmap {
    val bmp = ImageBitmap(f.width, f.height)
    val c = androidx.compose.ui.graphics.Canvas(bmp)
    val paint = Paint().apply { isAntiAlias = false }
    paint.color = Color.Black
    c.drawRect(0f, 0f, f.width.toFloat(), f.height.toFloat(), paint)
    val px = f.argb
    for (y in 0 until f.height) {
        var x = 0
        val row = y * f.width
        while (x < f.width) {
            val col = px[row + x]
            var e = x + 1
            while (e < f.width && px[row + e] == col) e++
            if (col != BLACK) { paint.color = Color(col); c.drawRect(x.toFloat(), y.toFloat(), e.toFloat(), y + 1f, paint) }
            x = e
        }
    }
    return bmp
}

private const val BLACK = 0xFF000000.toInt()
