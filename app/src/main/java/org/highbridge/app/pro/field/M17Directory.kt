// SPDX-License-Identifier: GPL-3.0-or-later
package org.highbridge.app.pro.field

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalUriHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URL
import javax.net.ssl.HttpsURLConnection

internal data class Reflector(val code: String, val name: String, val country: String, val modules: List<String>)

internal object M17Directory {
    private val code = Regex("[A-Z0-9]{2,5}-[A-Z0-9]{3}")
    fun parse(json: String): List<Reflector> {
        val rows = JSONObject(json).getJSONArray("reflectors")
        return buildList {
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val id = row.optString("designator")
                if (!code.matches(id)) continue
                val modules = row.optJSONArray("modules") ?: continue
                val blocked = row.optJSONArray("encrypted")
                val choices = (0 until modules.length()).map { modules.optString(it) }.filter { choice ->
                    choice.length == 1 && choice[0] in 'A'..'Z' &&
                        (blocked == null || (0 until blocked.length()).none { blocked.optString(it) == choice })
                }.distinct()
                if (choices.isEmpty()) continue
                add(Reflector(id, row.optString("name").filterNot { it.isISOControl() }.take(64),
                    row.optString("country").take(2), choices))
            }
        }.distinctBy { it.code }.sortedBy { it.code }
    }

    suspend fun fetch(): List<Reflector> = withContext(Dispatchers.IO) {
        val conn = URL(FavoriteNet.networks.getValue("M17")).openConnection() as HttpsURLConnection
        try {
            conn.connectTimeout = 10000
            conn.readTimeout = 15000
            conn.instanceFollowRedirects = false
            check(conn.responseCode == 200)
            val json = conn.inputStream.bufferedReader().use { reader ->
                val buf = CharArray(8192)
                buildString {
                    while (true) {
                        val n = reader.read(buf)
                        if (n < 0) break
                        check(length + n <= 4_000_000)
                        append(buf, 0, n)
                    }
                }
            }
            parse(json).also { check(it.isNotEmpty()) }
        } finally { conn.disconnect() }
    }
}

@Composable
internal fun ReflectorPicker(pick: (String) -> Unit) {
    var show by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var rows by remember { mutableStateOf<List<Reflector>?>(null) }
    var error by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Reflector?>(null) }
    val uri = LocalUriHandler.current
    TextButton(onClick = { show = !show }) { Text(if (show) "Close directory" else "Search M17 reflectors online") }
    if (!show) return
    LaunchedEffect(Unit) {
        if (rows == null) {
            error = false
            try { rows = M17Directory.fetch() }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { error = true }
        }
    }
    Text("Filtered public modules from DVRef via M17 Project · CC BY 4.0. Searches stay on this device.",
        style = MaterialTheme.typography.bodySmall)
    Row {
        TextButton(onClick = { runCatching { uri.openUri("https://dvref.com/") } }) { Text("DVRef ↗") }
        TextButton(onClick = { runCatching { uri.openUri("https://creativecommons.org/licenses/by/4.0/") } }) { Text("License ↗") }
    }
    val data = rows
    if (error) Text("Directory unavailable. Reopen to retry or enter a reflector manually.")
    else if (data == null) LinearProgressIndicator()
    else {
        OutlinedTextField(query, { query = it.take(64); selected = null }, singleLine = true,
            label = { Text("Name, code or country") })
        val matches = data.filter { "${it.code} ${it.country} ${it.name}".contains(query.trim(), true) }
        Text("${matches.size} matches · showing ${minOf(matches.size, 8)}")
        matches.take(8).forEach { r ->
            Column {
                TextButton(onClick = { selected = if (selected == r) null else r }) {
                    Text("${r.code} · ${r.country} · ${r.name}")
                }
                if (r == selected) {
                    var module by remember(r) { mutableStateOf(r.modules.first()) }
                    NetChoice("Module", module, r.modules) { module = it }
                    OutlinedButton(onClick = { pick("${r.code} $module"); show = false }) { Text("Use ${r.code} $module") }
                }
            }
        }
    }
}
