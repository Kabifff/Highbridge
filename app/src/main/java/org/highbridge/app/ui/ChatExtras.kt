// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** @mentions: "@[Name]" (the MeshCore app's form, which Highbridge also reads in Meshtastic chats). */
object Mentions {
    private val typingAt = Regex("(?:^|\\s)@\\[?([^\\]@\\n\\[]{0,30})$")

    /** The partial name after an "@" at the end of [text], or null when the user isn't typing a mention. */
    fun typing(text: String): String? = typingAt.find(text)?.groupValues?.get(1)

    /** Names that start with (or contain) what's being typed, best matches first. */
    fun suggest(text: String, names: Collection<String>, max: Int = 6): List<String> {
        val q = typing(text)?.trim()?.lowercase() ?: return emptyList()
        val distinct = names.filter { it.isNotBlank() }.distinct()
        val starts = distinct.filter { it.lowercase().startsWith(q) }
        val contains = distinct.filter { q.isNotEmpty() && it.lowercase().contains(q) && it !in starts }
        return (starts.sortedBy { it.lowercase() } + contains.sortedBy { it.lowercase() }).take(max)
    }

    /** [text] with the mention being typed replaced by "@[name] ". */
    fun apply(text: String, name: String): String {
        val m = typingAt.find(text) ?: return "$text@[$name] "
        val at = text.lastIndexOf('@', m.range.last)
        return text.substring(0, at) + "@[$name] "
    }

    /** A mention of [name] to put in front of a draft. */
    fun tag(name: String) = "@[$name] "
}

/** Chips under the message box while an @mention is being typed. */
@Composable
fun MentionChips(text: String, names: Collection<String>, modifier: Modifier = Modifier, onPick: (String) -> Unit) {
    val list = remember(text, names) { Mentions.suggest(text, names) }
    if (list.isEmpty()) return
    LazyRow(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(list) { n -> SuggestionChip(onClick = { onPick(Mentions.apply(text, n)) }, label = { Text("@$n", maxLines = 1) }) }
    }
}

/** One emoji, its Unicode emoji version, English name and its five skin-tone forms (if it has them). */
data class Emoji(val emoji: String, val version: Float, val name: String, val tones: List<String>)

/** All of Unicode's emoji, in the order keyboards show them. */
object EmojiCatalog {
    val groups: List<Triple<String, String, List<Emoji>>> by lazy {
        EmojiData.groups.map { (name, icon, raw) ->
            Triple(name, icon, raw.lineSequence().filter { it.isNotBlank() }.map { l ->
                val p = l.split('\t')
                Emoji(p[0], p[1].toFloatOrNull() ?: 0f, p[2], p.getOrNull(3)?.split(' ')?.filter { it.isNotEmpty() }.orEmpty())
            }.toList())
        }
    }
    val all: List<Emoji> by lazy { groups.flatMap { it.third } }
    val count: Int get() = all.size

    /** Emoji whose names have every word of [query]. */
    fun search(query: String): List<Emoji> {
        val words = query.lowercase().split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return emptyList()
        return all.filter { e -> words.all { w -> e.name.lowercase().split(' ', ':', '-', ',').any { it.startsWith(w) } || e.emoji == w } }
    }

    /** [e] in skin tone [tone] (0 = the default yellow, 1–5 light to dark). */
    fun withTone(e: Emoji, tone: Int): String = if (tone in 1..5 && e.tones.size == 5) e.tones[tone - 1] else e.emoji

    /** Unicode's 5 skin tone modifiers, light to dark. */
    val TONE_SWATCHES = listOf(Color(0xFFFFCC22), Color(0xFFF7DECE), Color(0xFFF3D2A2), Color(0xFFD5AB88), Color(0xFFAF7E57), Color(0xFF7C533E))
}

/**
 * Picks any emoji: recent ones, every Unicode group, search by name, and skin tones.
 * [supported] hides emoji this device can't draw (newer than its emoji font).
 */
@Composable
fun EmojiPickerDialog(
    recents: List<String>,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
    supported: (Emoji) -> Boolean = { true },
    title: String = tr("React with any emoji"),
) {
    var query by remember { mutableStateOf("") }
    var tone by remember { mutableStateOf(0) }
    val grid = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val groups = remember { EmojiCatalog.groups.map { (n, i, l) -> Triple(n, i, l.filter(supported)) }.filter { it.third.isNotEmpty() } }
    // Grid index where each group's header sits (recents come first when there are any).
    val recentItems = recents.take(32)
    val headerIndex = remember(groups, recentItems.size) {
        var i = if (recentItems.isEmpty()) 0 else 1 + recentItems.size
        groups.map { g -> i.also { i += 1 + g.third.size } }
    }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(title, fontSize = 17.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text(tr("Search emoji")) })
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(tr("Skin tone"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    EmojiCatalog.TONE_SWATCHES.forEachIndexed { i, c ->
                        Box(Modifier.size(if (tone == i) 24.dp else 20.dp).clip(CircleShape).background(c).clickable { tone = i })
                    }
                }
                if (query.isBlank()) LazyRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(groups.indices.toList()) { gi ->
                        TextButton(onClick = { scope.launch { grid.scrollToItem(headerIndex[gi]) } }, contentPadding = androidx.compose.foundation.layout.PaddingValues(4.dp)) {
                            Text(groups[gi].second, fontSize = 20.sp)
                        }
                    }
                }
                val found = remember(query) { if (query.isBlank()) emptyList() else EmojiCatalog.search(query).filter(supported) }
                LazyVerticalGrid(GridCells.Adaptive(44.dp), Modifier.fillMaxWidth().height(320.dp), state = grid) {
                    @Composable fun cell(s: String) = Box(Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).clickable { onPick(s) }, contentAlignment = Alignment.Center) {
                        Text(s, fontSize = 26.sp)
                    }
                    if (query.isNotBlank()) {
                        if (found.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Text(tr("No emoji match"), Modifier.padding(8.dp)) }
                        items(found, key = { "s" + it.emoji }) { e -> cell(EmojiCatalog.withTone(e, tone)) }
                    } else {
                        if (recentItems.isNotEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) { Header(tr("Recent")) }
                            items(recentItems, key = { "r$it" }) { cell(it) }
                        }
                        groups.forEach { (name, _, list) ->
                            item(span = { GridItemSpan(maxLineSpan) }, key = "h$name") { Header(tr(name)) }
                            items(list, key = { name + it.emoji }) { e -> cell(EmojiCatalog.withTone(e, tone)) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("Close")) } })
}

@Composable
private fun Header(text: String) = Text(text, Modifier.padding(top = 8.dp, bottom = 2.dp), fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
    color = MaterialTheme.colorScheme.primary)

/** Keeps the most recently used emoji first, without repeats. */
fun pushRecentEmoji(recents: List<String>, used: String, max: Int = 32): List<String> = (listOf(used) + recents.filter { it != used }).take(max)
