// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Slide a message to the right to reply to it, as in most chat apps. Past the threshold the phone ticks and a reply
 * arrow shows; letting go there quotes the message in the composer. The message springs back either way.
 */
@Composable
fun SwipeToReply(enabled: Boolean, onReply: () -> Unit, content: @Composable () -> Unit) {
    if (!enabled) { content(); return }
    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(0f) }
    val haptics = LocalHapticFeedback.current
    val threshold = with(LocalDensity.current) { 64.dp.toPx() }
    Box(Modifier.fillMaxWidth().draggable(
        state = rememberDraggableState { d ->
            val before = offset.value
            val after = (before + d).coerceIn(0f, threshold * 1.4f)
            if (before < threshold && after >= threshold) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            scope.launch { offset.snapTo(after) }
        },
        orientation = Orientation.Horizontal,
        onDragStopped = {
            if (offset.value >= threshold) onReply()
            offset.animateTo(0f)
        },
    )) {
        Icon(Icons.AutoMirrored.Filled.Reply, tr("Reply"),
            Modifier.align(Alignment.CenterStart).padding(start = 8.dp).size(22.dp).alpha((offset.value / threshold).coerceIn(0f, 1f)),
            tint = MaterialTheme.colorScheme.primary)
        Box(Modifier.offset { IntOffset(offset.value.roundToInt(), 0) }) { content() }
    }
}
