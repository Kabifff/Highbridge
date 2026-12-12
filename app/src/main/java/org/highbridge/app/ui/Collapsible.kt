// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * Which folding sections are open. Every section starts closed when the app starts, so long pages open as a short
 * list of headings; what you open stays open while the app runs, so going back to a page finds it as you left it.
 * Keys are free-form, but each page prefixes its own ("settings:Location", "mt:lora") so pages don't share state.
 */
object OpenSections {
    private val open = mutableStateMapOf<String, Boolean>()
    /** Sections that start open until someone closes them (a page's overview). Not observed: it only sets the first look. */
    private val preferred = HashSet<String>()
    fun preferOpen(key: String) { preferred += key }
    fun isOpen(key: String, default: Boolean = false): Boolean = open[key] ?: (default || key in preferred)
    fun set(key: String, value: Boolean) { open[key] = value }
    fun toggle(key: String, default: Boolean = false) = set(key, !isOpen(key, default))
    fun setAll(keys: Iterable<String>, value: Boolean) = keys.forEach { open[it] = value }
    /** True when any of these is open, for an "Expand all" / "Collapse all" switch. */
    fun anyOpen(keys: Iterable<String>): Boolean = keys.any { open[it] == true }
    /** For tests. */
    fun clear() { open.clear(); preferred.clear() }
}

/** Open-state key for a section of a radio's settings panel, so the panel's jump bar can open the section it jumps to. */
fun panelKey(title: String) = "panel:$title"

/**
 * A heading that folds its content away: the title, a one-line summary of what's inside while it's closed, and a
 * chevron. [forceOpen] keeps it open whatever was chosen (a search found something inside, or it holds unsaved
 * changes). The content isn't drawn at all while it's closed, so a page of closed sections is quick to open.
 * Each app wraps it in its own card.
 */
@Composable
fun CollapsibleSection(
    title: String,
    summary: String? = null,
    key: String = title,
    forceOpen: Boolean = false,
    startOpen: Boolean = false,
    titleStyle: TextStyle = MaterialTheme.typography.titleSmall,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val open = forceOpen || OpenSections.isOpen(key, startOpen)
    val turn by animateFloatAsState(if (open) 180f else 0f, label = "chevron")
    val openLabel = tr("Open"); val closeLabel = tr("Close")
    val expanded = tr("Expanded"); val collapsed = tr("Collapsed")
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                .clickable(enabled = !forceOpen, role = Role.Button, onClickLabel = if (open) closeLabel else openLabel) { OpenSections.toggle(key, startOpen) }
                .semantics { stateDescription = if (open) expanded else collapsed }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            leading?.invoke()
            Column(Modifier.weight(1f)) {
                Text(title, style = titleStyle, fontWeight = FontWeight.SemiBold)
                if (!summary.isNullOrBlank()) Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (open) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis)
            }
            trailing?.invoke()
            if (!forceOpen) Icon(Icons.Filled.ExpandMore, null, Modifier.rotate(turn), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        AnimatedVisibility(open, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
        }
    }
}

/** "Expand all" until every section is open, then "Collapse all". */
@Composable
fun ExpandAllButton(keys: List<String>, modifier: Modifier = Modifier) = ExpandAllButton({ keys }, modifier)

/** The same, for pages that learn their sections' keys as they draw them. */
@Composable
fun ExpandAllButton(keys: () -> List<String>, modifier: Modifier = Modifier) {
    val now = keys()
    val all = now.isNotEmpty() && now.all { OpenSections.isOpen(it) }
    TextButton(onClick = { OpenSections.setAll(keys(), !all) }, modifier) { Text(tr(if (all) "Collapse all" else "Expand all")) }
}

/** One tool or page in a grouped menu. [route] is whatever the app uses to open it. */
data class MenuEntry(val route: String, val title: String, val subtitle: String, val keywords: String = "")

/** A group of [MenuEntry]s under one heading: Field tools is six of these instead of one long list. */
data class MenuGroup(val key: String, val title: String, val subtitle: String, val entries: List<MenuEntry>)

object GroupedMenu {
    /** The entries matching a search, across every group, in group order; blank finds nothing (the groups show instead). */
    fun search(groups: List<MenuGroup>, query: String): List<MenuEntry> {
        val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        return groups.flatMap { g -> g.entries.map { g to it } }.filter { (g, e) ->
            val hay = listOf(e.title, tr(e.title), e.subtitle, tr(e.subtitle), e.keywords, g.title, tr(g.title)).joinToString(" ").lowercase()
            words.all { it in hay }
        }.map { it.second }.distinctBy { it.route }
    }

    /** Recently opened routes, newest first, at most [max], as one line for storing. */
    fun pushRecent(stored: String, route: String, max: Int = 4): String =
        (listOf(route) + stored.split(',').filter { it.isNotBlank() && it != route }).take(max).joinToString(",")

    fun recent(groups: List<MenuGroup>, stored: String): List<MenuEntry> {
        val all = groups.flatMap { it.entries }.associateBy { it.route }
        return stored.split(',').mapNotNull { all[it] }
    }

    /** "Wardriving, Range test, Coverage prediction and 2 more": what's inside a closed group. */
    fun summary(g: MenuGroup, shown: Int = 3): String {
        val names = g.entries.map { tr(it.title) }
        return if (names.size <= shown) names.joinToString(", ")
        else names.take(shown).joinToString(", ") + " " + tr("and %d more").format(names.size - shown)
    }
}

/** The chat list's filter: "ALL", "UNREAD", "CHANNELS" or "DIRECT". Conversations are keyed "PROTOCOL:ch:N" or "PROTOCOL:dm:id". */
object ChatFilter {
    val KEYS = listOf("ALL", "UNREAD", "CHANNELS", "DIRECT")
    fun keep(filter: String, conversation: String, unread: Int): Boolean {
        val channel = conversation.split(':').getOrNull(1) == "ch"
        return when (filter) { "UNREAD" -> unread > 0; "CHANNELS" -> channel; "DIRECT" -> !channel; else -> true }
    }
}
