// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.LocaleList
import org.highbridge.app.data.Prefs

/**
 * The app's Language setting. On Android 13 and newer it's the system's per-app language, so it matches
 * Settings › Apps › Highbridge › Language. Older Android has no per-app language, so it's kept in [Prefs].
 * Either way the change shows at once: MainActivity handles locale changes itself and nothing restarts.
 */
object AppLanguage {
    /** "" follows the phone. Language names are written in their own language. */
    val CHOICES = listOf("" to "Match phone", "en" to "English", "es" to "Español", "fr" to "Français", "de" to "Deutsch", "nb" to "Norsk")

    /** "" when following the phone, otherwise "en", "es", "nb", "fr" or "de". */
    fun current(ctx: Context, prefs: Prefs): String =
        if (Build.VERSION.SDK_INT >= 33) {
            val l = runCatching { ctx.getSystemService(LocaleManager::class.java)?.applicationLocales }.getOrNull()
            if (l == null || l.isEmpty) "" else I18n.fromLocale(l[0])
        } else prefs.language.value

    fun set(ctx: Context, prefs: Prefs, code: String) {
        if (Build.VERSION.SDK_INT >= 33) {
            val lm = runCatching { ctx.getSystemService(LocaleManager::class.java) }.getOrNull()
            runCatching { lm?.applicationLocales = if (code.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(code) }
            // Switch the text now; MainActivity.onConfigurationChanged confirms it when Android applies the change.
            I18n.refreshSystem(if (code.isEmpty()) runCatching { lm?.systemLocales?.get(0) }.getOrNull() ?: java.util.Locale.getDefault()
                               else java.util.Locale.forLanguageTag(code))
        } else {
            prefs.setLanguage(code)
            I18n.override = code
        }
    }

    /** At startup. Android 13+ already starts in the per-app language, so this only matters on older phones. */
    fun apply(prefs: Prefs) { if (Build.VERSION.SDK_INT < 33) I18n.override = prefs.language.value }
}
