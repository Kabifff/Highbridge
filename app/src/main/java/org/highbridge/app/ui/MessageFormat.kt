// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration

/**
 * Bold, italic, strikethrough and code in messages, written the way other mesh apps show them:
 * **bold**, *italic* or _italic_, ~~struck~~ and `code`. The markers go over the air as plain text, so
 * someone on an app without formatting sees them as typed. Shared with the desktop app.
 */
object MessageFormat {
    enum class Style(val open: String, val close: String = open) { BOLD("**"), ITALIC("*"), STRIKE("~~"), CODE("`") }

    // Longest markers first. A marker hugs its text (no space just inside it), and single * or _ only count
    // between words, so "2 * 3 * 4" and snake_case_names stay as they are.
    private val token = Regex(
        "\\*\\*(?=\\S)(.+?)(?<=\\S)\\*\\*" +
            "|~~(?=\\S)(.+?)(?<=\\S)~~" +
            "|`([^`\\n]+)`" +
            "|(?<![\\w*])\\*(?=[^\\s*])(.+?)(?<=[^\\s*])\\*(?![\\w*])" +
            "|(?<![\\w_])_(?=[^\\s_])(.+?)(?<=[^\\s_])_(?![\\w_])"
    )

    /** True if [text] has any formatting to show. */
    fun has(text: String): Boolean = token.containsMatchIn(text)

    fun format(text: String): AnnotatedString = buildAnnotatedString { append(text, 0) }

    private fun AnnotatedString.Builder.append(text: String, depth: Int) {
        if (depth > 3) { append(text); return }
        var at = 0
        for (m in token.findAll(text)) {
            append(text.substring(at, m.range.first))
            val g = m.groups
            when {
                g[1] != null -> { pushStyle(SpanStyle(fontWeight = FontWeight.Bold)); append(g[1]!!.value, depth + 1); pop() }
                g[2] != null -> { pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)); append(g[2]!!.value, depth + 1); pop() }
                g[3] != null -> { pushStyle(SpanStyle(fontFamily = FontFamily.Monospace)); append(g[3]!!.value); pop() }
                g[4] != null -> { pushStyle(SpanStyle(fontStyle = FontStyle.Italic)); append(g[4]!!.value, depth + 1); pop() }
                else -> { pushStyle(SpanStyle(fontStyle = FontStyle.Italic)); append(g[5]!!.value, depth + 1); pop() }
            }
            at = m.range.last + 1
        }
        append(text.substring(at))
    }

    /** [text] without its markers, for previews and notifications. */
    fun plain(text: String): String = format(text).text

    /**
     * Wraps the selection in [style]'s markers, or takes them off if it's already wrapped. With nothing selected, it
     * puts a pair of markers at the cursor and the cursor between them, ready to type.
     */
    fun toggle(v: TextFieldValue, style: Style): TextFieldValue {
        val s = v.selection.min; val e = v.selection.max; val t = v.text
        val o = style.open; val c = style.close
        if (s >= o.length && e + c.length <= t.length && t.substring(s - o.length, s) == o && t.substring(e, e + c.length) == c) {
            val out = t.substring(0, s - o.length) + t.substring(s, e) + t.substring(e + c.length)
            return TextFieldValue(out, TextRange(s - o.length, e - o.length))
        }
        val out = t.substring(0, s) + o + t.substring(s, e) + c + t.substring(e)
        return TextFieldValue(out, TextRange(s + o.length, e + o.length))
    }
}
