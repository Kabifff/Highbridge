// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.highbridge.protocol.meshtastic.MeshtasticRadio
import org.highbridge.protocol.meshtastic.MtSection
import org.highbridge.protocol.meshtastic.ProtoFields
import org.meshtastic.proto.AdminMessage
import org.meshtastic.proto.ChannelSettings

/** A platform-specific part of the panel (power plans, profile files, firmware update…), shown before the part named [before]. */
class MtPanelExtra(val key: String, val chip: String, val title: String, val subtitle: String?, val before: String, val content: @Composable () -> Unit)

/**
 * Every Meshtastic radio and module setting, shared by the Android app and the Windows app, for this radio
 * ([target] null) or another node over the mesh (remote admin). Highbridge's own arrangement: who you are, how you
 * sound on the air, what you relay, where you are, how you reach the internet, then hardware, add-ons and upkeep.
 * Each part of the radio's setup keeps one draft, however many cards show pieces of it, and a card's Save writes
 * every part it touches. [section] draws a titled card in each app's style; [notify] shows a result.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun MeshtasticSettingsPanel(
    mt: MeshtasticRadio,
    target: String?,
    section: @Composable (title: String, subtitle: String?, content: @Composable () -> Unit) -> Unit,
    notify: (text: String, ok: Boolean) -> Unit,
    myLocation: (() -> Pair<Double, Double>?)? = null,
    extras: List<MtPanelExtra> = emptyList(),
) {
    val local by mt.settings.collectAsState()
    val remote by mt.remoteSettings.collectAsState()
    val st = if (target == null) local else remote[target] ?: MeshtasticRadio.Settings()
    val scope = rememberCoroutineScope()
    val drafts = remember(mt, target) { mutableStateMapOf<MtSection, ProtoFields>() }
    val bad = remember(mt, target) { mutableStateMapOf<String, Boolean>() }
    val more = remember(mt, target) { mutableStateMapOf<String, Boolean>() }
    var busy by remember(mt, target) { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<Pair<String, suspend () -> Result<*>>?>(null) }
    val originals = remember(st) { mutableMapOf<MtSection, ProtoFields>() }
    fun orig(s: MtSection) = originals.getOrPut(s) { runCatching { ProtoFields.parse(st.bytesOf(s)) }.getOrDefault(ProtoFields.EMPTY) }
    fun cur(s: MtSection) = drafts[s] ?: orig(s)
    fun have(s: MtSection) = st.bytesOf(s) != null
    fun dirty(s: MtSection) = drafts[s]?.let { it != orig(s) } == true
    val nodeName = target?.let { t -> mt.discoveredNodes.value.firstOrNull { it.id == t }?.longName } ?: target

    LaunchedEffect(mt) { mt.notices.collect { notify(it, false) } }
    LaunchedEffect(mt, target) {
        // This radio sends its config while connecting; these few parts only come when asked.
        if (target == null) mt.requestSections(null, listOf(MtSection.OWNER, MtSection.CANNED_TEXT, MtSection.RINGTONE, MtSection.UI))
    }
    fun act(done: String, block: suspend () -> Result<*>) {
        scope.launch { block().fold({ notify(tr(done), true) }, { notify(it.message ?: tr("Didn't work"), false) }) }
    }
    fun read(what: String, secs: Collection<MtSection>) {
        if (busy != null) return
        busy = what
        scope.launch { mt.requestSections(target, secs).onFailure { notify(it.message ?: tr("Didn't work"), false) }; busy = null }
    }

    // ---------------- Visibility
    fun numOf(key: String): Long? {
        val f = MtSpec.fields[key] ?: return null
        val sec = f.sec ?: return null
        return cur(sec).at(f.path.dropLast(1)).num(f.path.last())
    }
    fun hardwareOk(f: MtF): Boolean {
        // Every radio answers with touchscreen settings, but only radios running the touchscreen interface fill them in.
        if (f.need == "mui") return st.deviceUi?.let { it.version != 0 || it.screen_brightness != 0 } == true ||
            st.metadata?.display?.panel_class == org.meshtastic.proto.DisplayInfo.PanelClass.TFT
        val md = st.metadata ?: return true
        return when (f.need) { "wifi" -> md.hasWifi; "eth" -> md.hasEthernet; "bt" -> md.hasBluetooth; else -> true }
    }
    // A part whose settings are all advanced shows them without asking.
    val allAdv = MtSpec.parts.associate { p -> p.key to p.rows.filterIsInstance<MtRow.Field>().all { MtSpec.fields[it.key]?.adv == true } }
    fun shown(f: MtF, part: String, ignoreAdv: Boolean = false): Boolean {
        val sec = f.sec ?: return true
        if (!have(sec) || st.excludes(sec) || !hardwareOk(f)) return false
        if (f.adv && !ignoreAdv && more[part] != true && allAdv[part] != true) return false
        f.showIf?.let { (k, vals) ->
            val v = numOf(k)
            // A setting that depends on a set of flags shows when any of the named bits is on.
            val ok = if (MtSpec.fields[k]?.kind == MtK.FLAGS) v != null && vals.any { v and it != 0L } else v in vals
            if (!ok) return false
        }
        return true
    }

    // ---------------- Jump bar and remote header
    val anchors = remember { mutableMapOf<String, BringIntoViewRequester>() }
    val partsShown = MtSpec.parts.filter { p -> partVisible(p, target, st) }
    val chips = buildList {
        partsShown.forEach { p -> extras.filter { it.before == p.key }.forEach { add(it.key to it.chip) }; add(p.key to p.chip) }
        extras.filter { e -> partsShown.none { it.key == e.before } }.forEach { add(it.key to it.chip) }
    }
    // Every part folds away; the overview starts open, and a chip opens its part and scrolls to it.
    val titleOf = (MtSpec.parts.associate { it.key to tr(it.title) } + extras.associate { it.key to tr(it.title) })
    MtSpec.parts.firstOrNull { it.key == "glance" }?.let { OpenSections.preferOpen(panelKey(tr(it.title))) }
    Line(gapDp = 6) {
        chips.forEach { (k, label) ->
            AssistChip(onClick = {
                titleOf[k]?.let { OpenSections.set(panelKey(it), true) }
                scope.launch { androidx.compose.runtime.withFrameNanos { }; anchors[k]?.bringIntoView(androidx.compose.ui.geometry.Rect(0f, 0f, 1f, 100_000f)) }
            }, label = { Text(tr(label), fontSize = 12.sp) })
        }
        ExpandAllButton(chips.mapNotNull { (k, _) -> titleOf[k]?.let { panelKey(it) } })
    }
    if (target != null) {
        Text(tr("Settings come over the mesh a few at a time, so each part has its own Read button. %s only answers if it lists this radio's public key as an admin key, or still uses an old-style \"admin\" channel.").format(nodeName),
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Line {
            OutlinedButton(enabled = busy == null, onClick = { read("all", listOf(MtSection.METADATA, MtSection.OWNER) + MtSection.EDITABLE.filter { it != MtSection.OWNER }) }) {
                Text(tr(if (busy == "all") "Reading everything…" else "Read everything"))
            }
            OutlinedButton(onClick = { confirm = tr("Restart %s?").format(nodeName) to { mt.adminTo(AdminMessage(reboot_seconds = 5), target) } }) { Text(tr("Restart it")) }
        }
        if (busy != null) LinearProgressIndicator(Modifier.fillMaxWidth())
    }

    @Composable
    fun anchored(key: String, title: String, subtitle: String?, content: @Composable () -> Unit) {
        val r = anchors.getOrPut(key) { BringIntoViewRequester() }
        Box(Modifier.bringIntoViewRequester(r)) { section(title, subtitle, content) }
    }

    @Composable
    fun field(f: MtF, part: String) {
        val sec = f.sec ?: return
        val parent = f.path.dropLast(1)
        MtFieldEditor(f, cur(sec).at(parent), onBad = { b -> if (b) bad[f.key] = true else bad.remove(f.key) }) { edited ->
            drafts[sec] = cur(sec).update(parent) { edited }
        }
    }

    for (p in partsShown) {
        extras.filter { it.before == p.key }.forEach { e -> anchored(e.key, tr(e.title), e.subtitle?.let { tr(it) }) { e.content() } }
        val fields = p.rows.filterIsInstance<MtRow.Field>().mapNotNull { MtSpec.fields[it.key] }
        val secs = fields.mapNotNull { it.sec }.distinct().filter { !st.excludes(it) }
        val missing = secs.filter { !have(it) }
        val hasAdv = allAdv[p.key] != true && fields.any { it.adv && shown(it, p.key, ignoreAdv = true) }
        // A closed part with edits in it says so, so they aren't forgotten.
        val pending = secs.any { dirty(it) }
        anchored(p.key, tr(p.title), if (pending) listOfNotNull(tr("Unsaved changes"), p.subtitle?.let { tr(it) }).joinToString(" · ") else p.subtitle?.let { tr(it) }) {
            if (target != null && missing.isNotEmpty()) {
                Line {
                    OutlinedButton(enabled = busy == null, onClick = { read(p.key, missing) }) {
                        Text(if (busy == p.key) tr("Reading…") else if (missing.size == secs.size) tr("Read from %s").format(nodeName) else tr("Read the rest"))
                    }
                }
            }
            // Group rows under their headings so a heading only shows with something under it.
            val blocks = mutableListOf<Pair<String?, MutableList<MtRow>>>(null to mutableListOf())
            p.rows.forEach { r -> if (r is MtRow.Head) blocks += r.text to mutableListOf() else blocks.last().second += r }
            for ((head, rows) in blocks) {
                val visible = rows.filter { r -> when (r) { is MtRow.Field -> MtSpec.fields[r.key]?.let { shown(it, p.key) } == true; is MtRow.Piece -> pieceVisible(r.id, target, st); else -> false } }
                if (visible.isEmpty()) continue
                head?.let { Text(tr(it), fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp)) }
                for (r in visible) when (r) {
                    is MtRow.Field -> field(MtSpec.fields.getValue(r.key), p.key)
                    is MtRow.Piece -> MtPiece(r.id, mt, target, st, ::cur, { s, v -> drafts[s] = v }, notify, myLocation, { q, a -> confirm = q to a }, ::act, ::read, busy)
                    else -> {}
                }
            }
            if (hasAdv) TextButton(onClick = { more[p.key] = more[p.key] != true }) { Text(tr(if (more[p.key] == true) "Fewer options" else "More options")) }
            val changed = secs.filter { dirty(it) }
            if (changed.isNotEmpty()) {
                val invalid = fields.any { bad[it.key] == true && it.sec in changed }
                if (invalid) Text(tr("Fix the highlighted values to save."), fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                Line {
                    Button(enabled = !invalid, onClick = {
                        val batch = changed.associateWith { cur(it).encode() }
                        scope.launch {
                            mt.saveSections(batch, target).fold({
                                batch.keys.forEach { drafts.remove(it) }
                                notify(tr(if (target == null) "Saved. The radio may restart to apply it; Highbridge reconnects by itself." else "Sent. Read it again in a minute to check it took."), true)
                            }, { notify(it.message ?: tr("Didn't work"), false) })
                        }
                    }) { Text(tr("Save changes")) }
                    OutlinedButton(onClick = { changed.forEach { drafts.remove(it) }; bad.keys.removeAll { k -> MtSpec.fields[k]?.sec in changed } }) { Text(tr("Undo")) }
                    if (changed.any { s -> MtSpec.parts.any { o -> o.key != p.key && o.rows.any { r -> r is MtRow.Field && MtSpec.fields[r.key]?.sec == s } } })
                        Text(tr("Includes changes made in other parts that share these settings."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    extras.filter { e -> partsShown.none { it.key == e.before } }.forEach { e -> anchored(e.key, tr(e.title), e.subtitle?.let { tr(it) }) { e.content() } }

    confirm?.let { (q, action) ->
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text(tr("Are you sure?")) }, text = { Text(q) },
            confirmButton = { TextButton(onClick = { confirm = null; act("Sent to the radio") { action() } }) { Text(tr("Yes")) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(tr("Cancel")) } })
    }
}

private fun partVisible(p: MtPart, target: String?, st: MeshtasticRadio.Settings): Boolean {
    val secs = p.rows.filterIsInstance<MtRow.Field>().mapNotNull { MtSpec.fields[it.key]?.sec }.distinct().filter { !st.excludes(it) }
    if (p.rows.any { it is MtRow.Piece && pieceVisible(it.id, target, st) }) return true
    // Remote: show every part that can be read. Local: only parts the radio actually has.
    return if (target != null) secs.isNotEmpty() else secs.any { st.bytesOf(it) != null }
}

private fun pieceVisible(id: String, target: String?, st: MeshtasticRadio.Settings): Boolean = when (id) {
    "fixedpos" -> st.position != null
    "privkey" -> st.security != null
    "tz", "settime" -> st.device != null || target != null
    "ringtone" -> !st.excludes(MtSection.ALERTS)
    "canned" -> !st.excludes(MtSection.CANNED)
    // Mirroring only works over a direct connection, and only on firmware that describes its screen.
    "mirror" -> target == null && (st.metadata?.display?.width ?: 0) > 0
    else -> true
}

// ======================================================================= Field editors

private fun ProtoFields.read(f: MtF): Long = num(f.path.last())
private fun clampText(s: String, f: MtF): String = if (f.maxLen <= 0) s else if (f.lenInBytes) {
    var t = s; while (t.encodeToByteArray().size > f.maxLen) t = t.dropLast(1); t
} else s.take(f.maxLen)

/** Tells the panel whether this field holds a value it can't save, and forgets that once the field leaves the screen. */
@Composable
private fun ReportBad(isBad: Boolean, onBad: (Boolean) -> Unit) {
    LaunchedEffect(isBad) { onBad(isBad) }
    DisposableEffect(Unit) { onDispose { onBad(false) } }
}

/** One setting's editor. [m] is the message holding it; [onChange] gets that message back with the edit applied. */
@Composable
internal fun MtFieldEditor(f: MtF, m: ProtoFields, onBad: (Boolean) -> Unit = {}, onChange: (ProtoFields) -> Unit) {
    val tag = f.path.last()
    val label = if (f.noTr) f.label else tr(f.label)
    val help = f.help?.let { tr(it) }
    val clip = LocalClipboardManager.current
    when (f.kind) {
        MtK.BOOL -> Toggle(label, m.bool(tag), help) { onChange(m.withBool(tag, it, keepDefault = f.optional)) }
        MtK.ENUM -> {
            val v = m.num(tag)
            val set = !f.optional || m.has(tag)
            val opts = f.opts.map { (n, l) -> n to if (f.noTr) l else tr(l) }.let { o ->
                val withUnknown = if (set && o.none { it.first == v }) o + (v to tr("Other") + " ($v)") else o
                if (f.optional) listOf(-1L to tr("Not set")) + withUnknown else withUnknown
            }
            Pick(label, opts, if (set) v else -1L) { n -> onChange(if (n == -1L) m.without(tag) else m.withNum(tag, n, keepDefault = f.optional)) }
            f.optHelp[v]?.takeIf { set }?.let { Text(tr(it), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            help?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        MtK.PRECISION -> {
            val v = m.num(tag)
            val opts = f.opts.map { (n, l) -> n to tr(l) }.let { o -> if (o.none { it.first == v }) o + (v to "$v bits") else o }
            Pick(label, opts, v) { onChange(m.withNum(tag, it)) }
            help?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        MtK.FLAGS -> {
            val v = m.num(tag)
            Text(label, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Line(gapDp = 6) {
                f.opts.forEach { (bit, l) -> FilterChip(v and bit != 0L, { onChange(m.withNum(tag, v xor bit)) }, label = { Text(tr(l), fontSize = 12.sp) }) }
            }
            help?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        MtK.UINT, MtK.INT, MtK.PIN, MtK.HEX, MtK.SECRET_NUM -> NumberEditor(f, m, label, help, onBad, onChange)
        MtK.SECS -> SecondsEditor(f, m, label, help, onBad, onChange)
        MtK.FLOAT -> {
            var text by remember(f.key, m.float(tag)) { mutableStateOf(m.float(tag).let { if (it == 0f) "" else it.toString() }) }
            val parsed = text.trim().replace(',', '.').let { if (it.isEmpty()) 0f else it.toFloatOrNull() }
            ReportBad(parsed == null, onBad)
            OutlinedTextField(text, { t -> text = t; t.trim().replace(',', '.').let { if (it.isEmpty()) 0f else it.toFloatOrNull() }?.let { onChange(m.withFloat(tag, it)) } },
                Modifier.widthIn(max = 360.dp).fillMaxWidth(), singleLine = true, isError = parsed == null,
                label = { Text(label + (f.unit?.let { " ($it)" } ?: "")) }, supportingText = help?.let { { Text(it) } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        }
        MtK.TEXT, MtK.SECRET -> {
            var reveal by remember { mutableStateOf(false) }
            val v = m.string(tag)
            OutlinedTextField(v, { onChange(m.withString(tag, clampText(it, f))) }, Modifier.widthIn(max = 480.dp).fillMaxWidth(), singleLine = true,
                label = { Text(label) },
                supportingText = { Text(listOfNotNull(help, if (f.maxLen > 0) "${if (f.lenInBytes) v.encodeToByteArray().size else v.length} / ${f.maxLen}" else null).joinToString("  ·  ")) },
                visualTransformation = if (f.kind == MtK.SECRET && !reveal) PasswordVisualTransformation() else VisualTransformation.None,
                trailingIcon = if (f.kind == MtK.SECRET) { { TextButton(onClick = { reveal = !reveal }) { Text(tr(if (reveal) "Hide" else "Show"), fontSize = 12.sp) } } } else null)
        }
        MtK.KEY -> {
            val k = m.bytes(tag)
            Text(label, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            if (k.isEmpty()) Text(tr("None yet"), fontSize = 13.sp) else {
                val b64 = java.util.Base64.getEncoder().encodeToString(k)
                SelectionContainer { Text(b64, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
                TextButton(onClick = { clip.setText(AnnotatedString(b64)) }) { Text(tr("Copy")) }
            }
            help?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        MtK.PSK -> PskEditor(f, m, label, help, onBad, onChange)
        MtK.KEYS -> {
            val keys = m.allBytes(tag)
            var text by remember(f.key, keys.size, keys.sumOf { it.contentHashCode() }) { mutableStateOf(keys.joinToString("\n") { java.util.Base64.getEncoder().encodeToString(it) }) }
            val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val decoded = lines.map { l -> decodeKey(l) }
            val ok = decoded.all { it != null && it.size == 32 } && lines.size <= f.maxItems
            ReportBad(!ok, onBad)
            OutlinedTextField(text, { t -> text = t
                val ls = t.lines().map { it.trim() }.filter { it.isNotEmpty() }; val d = ls.map { decodeKey(it) }
                if (d.all { it != null && it.size == 32 } && ls.size <= f.maxItems) onChange(m.withAllBytes(tag, d.map { it!! }))
            }, Modifier.widthIn(max = 560.dp).fillMaxWidth(), isError = !ok, minLines = 2, label = { Text(label) },
                supportingText = { Text(listOfNotNull(help, tr("One key per line, as Base64 or hex.")).joinToString(" ")) })
        }
        MtK.NODES -> {
            val nums = m.nums(tag)
            var text by remember(f.key, nums) { mutableStateOf(nums.joinToString(", ") { "!%08x".format(it) }) }
            val parsed = parseNodeList(text)
            val ok = parsed != null && parsed.size <= f.maxItems
            ReportBad(!ok, onBad)
            OutlinedTextField(text, { t -> text = t; parseNodeList(t)?.takeIf { it.size <= f.maxItems }?.let { onChange(m.withNums(tag, it)) } },
                Modifier.widthIn(max = 480.dp).fillMaxWidth(), singleLine = true, isError = !ok, label = { Text(label) },
                supportingText = { Text(listOfNotNull(help, tr("Node IDs such as !a1b2c3d4, separated by commas.")).joinToString(" ")) })
        }
        MtK.IPV4 -> {
            val v = m.num(tag)
            var text by remember(f.key, v) { mutableStateOf(if (v == 0L) "" else ipString(v)) }
            val parsed = if (text.isBlank()) 0L else parseIp(text)
            ReportBad(parsed == null, onBad)
            OutlinedTextField(text, { t -> text = t; (if (t.isBlank()) 0L else parseIp(t))?.let { onChange(m.withFixed32(tag, it.toInt())) } },
                Modifier.width(240.dp), singleLine = true, isError = parsed == null, label = { Text(label) })
        }
        MtK.COLOR -> {
            val v = m.num(tag)
            var text by remember(f.key, v) { mutableStateOf(if (v == 0L) "" else "#%06X".format(v and 0xFFFFFF)) }
            val parsed = text.trim().removePrefix("#").let { if (it.isEmpty()) 0L else if (it.length == 6) it.toLongOrNull(16) else null }
            ReportBad(parsed == null, onBad)
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                OutlinedTextField(text, { t -> text = t.take(7); t.trim().removePrefix("#").let { if (it.isEmpty()) 0L else if (it.length == 6) it.toLongOrNull(16) else null }?.let { onChange(m.withNum(tag, it)) } },
                    Modifier.width(180.dp), singleLine = true, isError = parsed == null, label = { Text(label) }, placeholder = { Text("#RRGGBB") })
                parsed?.takeIf { it != 0L }?.let { c ->
                    Box(Modifier.padding(start = 10.dp).size(28.dp).background(Color(0xFF000000 or c), androidx.compose.foundation.shape.RoundedCornerShape(6.dp)))
                }
            }
        }
        MtK.LIST -> ListEditor(f, m, label, help, onBad, onChange)
    }
}

@Composable
private fun NumberEditor(f: MtF, m: ProtoFields, label: String, help: String?, onBad: (Boolean) -> Unit, onChange: (ProtoFields) -> Unit) {
    val tag = f.path.last()
    val set = !f.optional || m.has(tag)
    val v = m.num(tag)
    val signed = f.kind == MtK.INT
    fun show(n: Long) = if (f.kind == MtK.HEX) (if (n == 0L) "0" else "0x%02X".format(n)) else if (signed) n.toInt().toString() else n.toString()
    var text by remember(f.key, v, set) { mutableStateOf(if (!set) "" else show(v)) }
    var reveal by remember { mutableStateOf(false) }
    fun parse(t: String): Long? {
        val s = t.trim()
        if (s.isEmpty()) return if (f.optional) -1L else 0L
        val n = if (f.kind == MtK.HEX && s.startsWith("0x", true)) s.drop(2).toLongOrNull(16) else s.toLongOrNull() ?: return null
        n ?: return null
        if (!signed && (n < 0 || n > 0xFFFFFFFFL)) return null
        if (signed && (n < Int.MIN_VALUE || n > Int.MAX_VALUE)) return null
        if (n != 0L && f.min != null && n < f.min) return null
        if (f.max != null && n > f.max) return null
        return n
    }
    val parsed = parse(text)
    ReportBad(parsed == null, onBad)
    val range = when { f.min != null && f.max != null -> "${f.min}–${f.max}"; f.max != null -> "≤ ${f.max}"; f.min != null -> "≥ ${f.min}"; else -> null }
    OutlinedTextField(text, { t ->
        text = t.filter { it.isLetterOrDigit() || it == '-' }.take(12)
        parse(text)?.let { n -> onChange(if (n == -1L && f.optional) m.without(tag) else m.withNum(tag, n, keepDefault = f.optional)) }
    }, Modifier.width(if (f.kind == MtK.PIN) 200.dp else 300.dp), singleLine = true, isError = parsed == null,
        label = { Text(label + (f.unit?.let { " (${tr(it)})" } ?: "")) },
        visualTransformation = if (f.kind == MtK.SECRET_NUM && !reveal) PasswordVisualTransformation() else VisualTransformation.None,
        trailingIcon = if (f.kind == MtK.SECRET_NUM) { { TextButton(onClick = { reveal = !reveal }) { Text(tr(if (reveal) "Hide" else "Show"), fontSize = 12.sp) } } } else null,
        keyboardOptions = KeyboardOptions(keyboardType = if (f.kind == MtK.HEX) KeyboardType.Ascii else KeyboardType.Number))
    val notes = listOfNotNull(help, range?.takeIf { parsed == null }, if (f.optional && help?.contains(tr("Blank")) != true) tr("Blank = not set.") else null)
    if (notes.isNotEmpty()) Text(notes.joinToString(" "), fontSize = 12.sp, color = if (parsed == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Seconds, typed in seconds, minutes or hours, whichever the current value fits. */
@Composable
private fun SecondsEditor(f: MtF, m: ProtoFields, label: String, help: String?, onBad: (Boolean) -> Unit, onChange: (ProtoFields) -> Unit) {
    val tag = f.path.last()
    val v = m.num(tag)
    val units = listOf(1L to tr("seconds"), 60L to tr("minutes"), 3600L to tr("hours"))
    var unit by remember(f.key) { androidx.compose.runtime.mutableLongStateOf(if (v == 0L) 1L else units.last { v % it.first == 0L }.first) }
    val eff = if (v % unit == 0L) unit else 1L
    var text by remember(f.key, v, eff) { mutableStateOf((v / eff).toString()) }
    fun parse(t: String, u: Long): Long? {
        val n = t.trim().ifEmpty { "0" }.toLongOrNull() ?: return null
        val s = n * u
        if (s < 0 || s > 0xFFFFFFFFL) return null
        if (s != 0L && f.min != null && s < f.min) return null
        if (f.max != null && s > f.max) return null
        return s
    }
    val parsed = parse(text, eff)
    ReportBad(parsed == null, onBad)
    Line {
        OutlinedTextField(text, { t -> text = t.filter { it.isDigit() }.take(10); parse(text, eff)?.let { onChange(m.withNum(tag, it)) } },
            Modifier.width(300.dp), singleLine = true, isError = parsed == null, label = { Text(label) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        UnitPick(units, eff) { u -> unit = u; parse(text, u)?.let { onChange(m.withNum(tag, it)) } }
    }
    val notes = listOfNotNull(help, f.min?.takeIf { parsed == null }?.let { tr("At least %s.").format(span(it)) },
        f.max?.takeIf { parsed == null }?.let { tr("At most %s.").format(span(it)) }, parsed?.takeIf { it >= 120 && eff == 1L }?.let { "= " + span(it) })
    if (notes.isNotEmpty()) Text(notes.joinToString(" "), fontSize = 12.sp, color = if (parsed == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun UnitPick(units: List<Pair<Long, String>>, value: Long, onPick: (Long) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) { Text(units.firstOrNull { it.first == value }?.second ?: "") }
        androidx.compose.material3.DropdownMenu(open, { open = false }) {
            units.forEach { (u, l) -> androidx.compose.material3.DropdownMenuItem(text = { Text(l) }, onClick = { open = false; onPick(u) }) }
        }
    }
}

/** A short readable length of time: "90 min", "3 h", "2 d 4 h". */
internal fun span(sec: Long): String = when {
    sec < 120 -> "$sec s"
    sec < 3600 -> if (sec % 60 == 0L) "${sec / 60} min" else "${sec / 60} min ${sec % 60} s"
    sec < 172_800 -> if (sec % 3600 == 0L) "${sec / 3600} h" else "${sec / 3600} h ${sec % 3600 / 60} min"
    else -> if (sec % 86_400 == 0L) "${sec / 86_400} d" else "${sec / 86_400} d ${sec % 86_400 / 3600} h"
}

@Composable
private fun PskEditor(f: MtF, m: ProtoFields, label: String, help: String?, onBad: (Boolean) -> Unit, onChange: (ProtoFields) -> Unit) {
    val tag = f.path.last()
    val k = m.bytes(tag)
    var reveal by remember { mutableStateOf(false) }
    var text by remember(f.key, k.contentHashCode()) { mutableStateOf(if (k.isEmpty()) "" else java.util.Base64.getEncoder().encodeToString(k)) }
    val parsed = if (text.isBlank()) ByteArray(0) else decodeKey(text.trim())?.takeIf { it.size in setOf(1, 16, 32) }
    ReportBad(parsed == null, onBad)
    val kindNote = when {
        parsed == null -> tr("A key is 16 or 32 bytes (or 1 byte for a numbered default key).")
        parsed.isEmpty() -> if (f.sec == null) tr("No key: messages on this channel aren't encrypted.") else tr("No key.")
        parsed.size == 1 && parsed[0] == 1.toByte() -> tr("The public default key: anyone with Meshtastic can read it.")
        parsed.size == 1 -> tr("A numbered default key: anyone with Meshtastic can read it.")
        parsed.size == 16 -> tr("A 128-bit key.")
        else -> tr("A 256-bit key.")
    }
    OutlinedTextField(text, { t -> text = t.trim(); val d = if (text.isBlank()) ByteArray(0) else decodeKey(text)?.takeIf { it.size in setOf(1, 16, 32) }; d?.let { onChange(m.withBytes(tag, it)) } },
        Modifier.widthIn(max = 560.dp).fillMaxWidth(), singleLine = true, isError = parsed == null, label = { Text(label) },
        supportingText = { Text(listOfNotNull(kindNote, help).joinToString(" ")) },
        visualTransformation = if (!reveal) PasswordVisualTransformation() else VisualTransformation.None,
        trailingIcon = { TextButton(onClick = { reveal = !reveal }) { Text(tr(if (reveal) "Hide" else "Show"), fontSize = 12.sp) } })
    Line {
        TextButton(onClick = { val r = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }; text = java.util.Base64.getEncoder().encodeToString(r); onChange(m.withBytes(tag, r)) }) { Text(tr("New random key")) }
        TextButton(onClick = { text = "AQ=="; onChange(m.withBytes(tag, byteArrayOf(1))) }) { Text(tr("Public default key")) }
    }
}

@Composable
private fun ListEditor(f: MtF, m: ProtoFields, label: String, help: String?, onBad: (Boolean) -> Unit, onChange: (ProtoFields) -> Unit) {
    val tag = f.path.last()
    val items = m.msgs(tag)
    Text(label, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
    help?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    items.forEachIndexed { i, item ->
        Column(Modifier.padding(start = 12.dp, top = 4.dp)) {
            Text("${i + 1}", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            f.sub.forEach { s ->
                MtFieldEditor(s, item, onBad) { edited -> onChange(m.withMsgs(tag, items.toMutableList().also { it[i] = edited })) }
            }
            TextButton(onClick = { onChange(m.withMsgs(tag, items.filterIndexed { j, _ -> j != i })) }) { Text(tr("Remove"), color = MaterialTheme.colorScheme.error) }
        }
    }
    if (items.size < f.maxItems) OutlinedButton(onClick = { onChange(m.withMsgs(tag, items + ProtoFields.EMPTY)) }) { Text(tr("Add")) }
}

internal fun decodeKey(s: String): ByteArray? {
    val t = s.trim()
    if (t.length == 64 && t.all { it in "0123456789abcdefABCDEF" }) return ByteArray(32) { t.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    return runCatching { java.util.Base64.getDecoder().decode(t.replace('-', '+').replace('_', '/').let { if (it.length % 4 != 0) it + "=".repeat(4 - it.length % 4) else it }) }.getOrNull()
}

internal fun parseNodeList(s: String): List<Long>? {
    val parts = s.split(',', ' ', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }
    return parts.map { p -> p.removePrefix("!").toLongOrNull(16)?.takeIf { it in 1..0xFFFFFFFFL } ?: return null }
}

/** Meshtastic keeps IPv4 addresses with the first number in the lowest byte. */
internal fun ipString(v: Long) = "${v and 0xFF}.${v shr 8 and 0xFF}.${v shr 16 and 0xFF}.${v shr 24 and 0xFF}"
internal fun parseIp(s: String): Long? {
    val p = s.trim().split('.')
    if (p.size != 4) return null
    val n = p.map { it.toIntOrNull()?.takeIf { x -> x in 0..255 } ?: return null }
    return n[0].toLong() or (n[1].toLong() shl 8) or (n[2].toLong() shl 16) or (n[3].toLong() shl 24)
}

/**
 * This device's time zone as a POSIX rule for the radio's clock, like "CST6CDT,M3.2.0,M11.1.0". POSIX writes the
 * offset the other way round (hours to add to reach UTC). Zones without a usable short name get "<+03>" style names.
 */
internal fun posixTz(zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String {
    val rules = zone.rules
    val now = java.time.Instant.now()
    val std = rules.getStandardOffset(now)
    fun off(o: java.time.ZoneOffset): String {
        val s = -o.totalSeconds; val a = kotlin.math.abs(s)
        return (if (s < 0) "-" else "") + (a / 3600) + (if (a % 3600 != 0) ":%02d".format(a % 3600 / 60) else "")
    }
    fun name(dst: Boolean, o: java.time.ZoneOffset): String {
        val a = java.util.TimeZone.getTimeZone(zone).getDisplayName(dst, java.util.TimeZone.SHORT, java.util.Locale.US)
        if (a.matches(Regex("[A-Za-z]{3,6}"))) return a
        val t = o.totalSeconds; val h = kotlin.math.abs(t) / 3600; val mm = kotlin.math.abs(t) % 3600 / 60
        return "<" + (if (t < 0) "-" else "+") + "%02d".format(h) + (if (mm != 0) "%02d".format(mm) else "") + ">"
    }
    val tr = rules.transitionRules
    val start = tr.firstOrNull { it.offsetAfter.totalSeconds > it.offsetBefore.totalSeconds }
    val end = tr.firstOrNull { it.offsetAfter.totalSeconds < it.offsetBefore.totalSeconds }
    if (start == null || end == null) {
        val o = rules.getOffset(now)
        return name(false, o) + off(o)
    }
    fun rule(r: java.time.zone.ZoneOffsetTransitionRule): String {
        val dom = r.dayOfMonthIndicator
        val week = when { dom < 0 -> 5; dom + 6 >= r.month.maxLength() -> 5; else -> (dom - 1) / 7 + 1 }
        val dow = (r.dayOfWeek?.value ?: 7) % 7
        var secs = (if (r.isMidnightEndOfDay) 86_400 else r.localTime.toSecondOfDay()) + when (r.timeDefinition) {
            java.time.zone.ZoneOffsetTransitionRule.TimeDefinition.UTC -> r.offsetBefore.totalSeconds
            java.time.zone.ZoneOffsetTransitionRule.TimeDefinition.STANDARD -> r.offsetBefore.totalSeconds - r.standardOffset.totalSeconds
            else -> 0
        }
        val time = if (secs == 7200) "" else "/" + (secs / 3600) + (if (secs % 3600 != 0) ":%02d".format(secs % 3600 / 60) else "")
        return "M${r.month.value}.$week.$dow$time"
    }
    val dstOff = start.offsetAfter
    val dstPart = name(true, dstOff) + if (dstOff.totalSeconds - std.totalSeconds != 3600) off(dstOff) else ""
    return name(false, std) + off(std) + dstPart + "," + rule(start) + "," + rule(end)
}

// ======================================================================= Hand-built pieces

@Composable
private fun MtPiece(
    id: String, mt: MeshtasticRadio, target: String?, st: MeshtasticRadio.Settings,
    cur: (MtSection) -> ProtoFields, setDraft: (MtSection, ProtoFields) -> Unit,
    notify: (String, Boolean) -> Unit, myLocation: (() -> Pair<Double, Double>?)?,
    ask: (String, suspend () -> Result<*>) -> Unit, act: (String, suspend () -> Result<*>) -> Unit,
    read: (String, Collection<MtSection>) -> Unit, busy: String?,
) {
    val clip = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val nodes by mt.discoveredNodes.collectAsState()
    val myId by mt.myNodeId.collectAsState()
    val who = target ?: myId
    val self = nodes.firstOrNull { it.id == who }
    val hint = MaterialTheme.colorScheme.onSurfaceVariant
    when (id) {
        "overview" -> {
            val md = st.metadata
            val lora = st.lora
            val role = st.device?.role?.value?.toLong()?.let { r -> MtSpec.fields["device.role"]?.opts?.firstOrNull { it.first == r }?.second }
            val region = lora?.region?.value?.toLong()?.let { r -> MtSpec.fields["lora.region"]?.opts?.firstOrNull { it.first == r }?.second }
            val preset = lora?.let { l -> if (!l.use_preset) tr("Custom") else MtSpec.fields["lora.modem_preset"]?.opts?.firstOrNull { it.first == l.modem_preset.value.toLong() }?.second?.let { tr(it) } }
            Facts(listOfNotNull(
                tr("Node") to (who ?: "?"),
                st.owner?.let { tr("Name") to "${it.long_name} (${it.short_name})" },
                md?.let { tr("Board") to it.hw_model.name.replace('_', ' ') },
                md?.firmware_version?.takeIf { it.isNotBlank() }?.let { tr("Firmware") to it },
                role?.let { tr("Role") to tr(it) },
                region?.let { r -> tr("Region") to listOfNotNull(tr(r), preset).joinToString(" · ") },
                md?.let { m -> tr("Has") to listOfNotNull("Bluetooth".takeIf { m.hasBluetooth }, "Wi-Fi".takeIf { m.hasWifi }, "Ethernet".takeIf { m.hasEthernet }).joinToString(", ").ifBlank { "—" } },
                st.owner?.takeIf { it.is_licensed }?.let { tr("Licensed mode") to tr("On") },
                self?.batteryPct?.let { tr("Battery") to "$it %" },
                md?.ble_address?.takeIf { it.isNotBlank() }?.let { tr("Bluetooth address") to it },
                md?.bootloader_version?.takeIf { it > 0 }?.let { tr("Bootloader") to bootloaderText(it) },
                md?.display?.takeIf { it.width > 0 }?.let { d -> tr("Screen") to "${d.width} × ${d.height} " + tr(screenKind(d.panel_class)) },
            ))
            md?.bootloader_version?.takeIf { it in 1 until OTAFIX_BOOTLOADER }?.let {
                Text(tr("This radio's bootloader is older than 2.6.0. Updating it (Firmware updates › nRF52 bootloader) makes firmware updates and factory resets more reliable."),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
            }
            Line {
                who?.let { w -> OutlinedButton(onClick = { clip.setText(AnnotatedString(w)); notify(tr("Copied"), true) }) { Text(tr("Copy node ID")) } }
                st.security?.public_key?.takeIf { it.size > 0 }?.let { k ->
                    OutlinedButton(onClick = { clip.setText(AnnotatedString(k.base64())); notify(tr("Copied"), true) }) { Text(tr("Copy public key")) }
                }
                OutlinedButton(enabled = busy == null, onClick = { read("overview", listOf(MtSection.METADATA, MtSection.OWNER) + if (target == null) listOf(MtSection.CANNED_TEXT, MtSection.RINGTONE, MtSection.UI) else emptyList()) }) {
                    Text(tr(if (busy == "overview") "Reading…" else "Read again"))
                }
                OutlinedButton(onClick = { act("Clock set") { mt.syncClock(target) } }) { Text(tr("Set its clock")) }
            }
        }
        "fixedpos" -> {
            val fixed = st.position?.fixed_position == true
            var lat by remember(who) { mutableStateOf(self?.latitude?.let { "%.6f".format(java.util.Locale.US, it) } ?: "") }
            var lon by remember(who) { mutableStateOf(self?.longitude?.let { "%.6f".format(java.util.Locale.US, it) } ?: "") }
            var alt by remember(who) { mutableStateOf("") }
            Text(tr("Fixed position"), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text(tr(if (fixed) "On: it shares a stored spot instead of a GPS fix." else "Off: it shares its GPS fix, if it has one."), fontSize = 12.sp, color = hint)
            Line {
                OutlinedTextField(lat, { lat = it.take(12) }, Modifier.width(160.dp), singleLine = true, label = { Text(tr("Latitude")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedTextField(lon, { lon = it.take(12) }, Modifier.width(160.dp), singleLine = true, label = { Text(tr("Longitude")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedTextField(alt, { alt = it.filter { c -> c.isDigit() || c == '-' }.take(6) }, Modifier.width(140.dp), singleLine = true, label = { Text(tr("Altitude (m)")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
            val la = lat.replace(',', '.').trim().toDoubleOrNull(); val lo = lon.replace(',', '.').trim().toDoubleOrNull()
            Line {
                if (myLocation != null && target == null) OutlinedButton(onClick = {
                    myLocation()?.let { (a, b) -> lat = "%.6f".format(java.util.Locale.US, a); lon = "%.6f".format(java.util.Locale.US, b) } ?: notify(tr("This device doesn't know where it is yet"), false)
                }) { Text(tr("Use this device's location")) }
                Button(enabled = la != null && lo != null && la in -90.0..90.0 && lo in -180.0..180.0, onClick = {
                    act("Fixed position set") { mt.setFixedPosition(la!!, lo!!, alt.toIntOrNull(), target) }
                }) { Text(tr("Set fixed position")) }
                if (fixed) OutlinedButton(onClick = { act("Fixed position removed") { mt.removeFixedPosition(target) } }) { Text(tr("Remove it")) }
            }
        }
        "privkey" -> {
            if (target != null) { Text(tr("A radio never sends its private key over the mesh, so it can only be seen or changed over a direct connection."), fontSize = 12.sp, color = hint); return }
            val sec = st.security ?: return
            var shown by remember { mutableStateOf(false) }
            var paste by remember { mutableStateOf("") }
            Text(tr("Private key"), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text(tr("This key is who your radio is. Anyone holding it can read your direct messages and pretend to be you."), fontSize = 12.sp, color = hint)
            val pk = sec.private_key
            Line {
                if (pk.size == 32) OutlinedButton(onClick = { shown = !shown }) { Text(tr(if (shown) "Hide it" else "Show private key")) }
                if (shown && pk.size == 32) OutlinedButton(onClick = { clip.setText(AnnotatedString(pk.base64())); notify(tr("Copied. Keep it somewhere safe."), true) }) { Text(tr("Copy it")) }
            }
            if (shown && pk.size == 32) SelectionContainer { Text(pk.base64(), fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
            OutlinedTextField(paste, { paste = it.trim().take(90) }, Modifier.widthIn(max = 560.dp).fillMaxWidth(), singleLine = true,
                label = { Text(tr("Private key to load (Base64 or hex)")) }, isError = paste.isNotEmpty() && decodeKey(paste)?.size != 32)
            fun write(key: ByteArray, q: String) = ask(q) {
                // Leaving the public key out makes the radio work it out from the new private key.
                mt.saveSections(mapOf(MtSection.SECURITY to cur(MtSection.SECURITY).withBytes(2, key).without(1).encode()))
            }
            Line {
                OutlinedButton(enabled = decodeKey(paste)?.size == 32, onClick = {
                    write(decodeKey(paste)!!, tr("Load this private key? The radio takes on that identity, its node number can change, and other radios must hear it again before private messages work."))
                }) { Text(tr("Load key")) }
                OutlinedButton(onClick = {
                    val k = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
                    k[0] = (k[0].toInt() and 248).toByte(); k[31] = ((k[31].toInt() and 127) or 64).toByte()
                    write(k, tr("Make a new key pair? The radio gets a new identity and possibly a new node number. Save the current key first if you might want it back."))
                }) { Text(tr("New key pair")) }
            }
        }
        "tz" -> {
            val z = remember { runCatching { posixTz() }.getOrNull() }
            if (z != null) Line {
                OutlinedButton(onClick = { setDraft(MtSection.DEVICE, cur(MtSection.DEVICE).withString(11, z)) }) { Text(tr("Use this device's time zone")) }
                Text(z, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = hint)
            }
        }
        "settime" -> Line {
            OutlinedButton(onClick = { act("Clock set") { mt.syncClock(target) } }) { Text(tr("Set the radio's clock from this device")) }
            Text(tr("Radios without GPS or internet learn the time from a connected app."), fontSize = 12.sp, color = hint)
        }
        "ringtone" -> {
            val saved = st.ringtone
            var text by remember(saved) { mutableStateOf(saved ?: "") }
            Text(tr("Ringtone"), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            if (saved == null) {
                OutlinedButton(enabled = busy == null, onClick = { read("ringtone", listOf(MtSection.RINGTONE)) }) { Text(tr(if (busy == "ringtone") "Reading…" else "Read the ringtone")) }
            } else {
                val ok = text.isBlank() || Regex("^[^:]{0,20}:[^:]*:[^:]+$").matches(text.trim())
                OutlinedTextField(text, { text = it.take(230) }, Modifier.widthIn(max = 640.dp).fillMaxWidth(), isError = !ok, minLines = 2,
                    label = { Text(tr("Tune (RTTTL)")) }, supportingText = { Text(tr("Like name:d=4,o=5,b=120:c,e,g. Up to 230 characters.") + "  ${text.length} / 230") })
                Line {
                    Button(enabled = ok && text.trim() != saved, onClick = { act("Ringtone saved") { mt.setRingtone(text.trim(), target) } }) { Text(tr("Save ringtone")) }
                    OutlinedButton(onClick = { act("Playing it on the radio") { mt.adminTo(AdminMessage(play_ringtone_request = true), target) } }) { Text(tr("Play it on the radio")) }
                }
            }
        }
        "canned" -> {
            val saved = st.cannedText
            var text by remember(saved) { mutableStateOf(saved ?: "") }
            if (saved == null) {
                OutlinedButton(enabled = busy == null, onClick = { read("canned", listOf(MtSection.CANNED_TEXT)) }) { Text(tr(if (busy == "canned") "Reading…" else "Read the quick messages")) }
            } else {
                OutlinedTextField(text, { text = it.replace('\n', '|').take(200) }, Modifier.widthIn(max = 640.dp).fillMaxWidth(), minLines = 2,
                    label = { Text(tr("Quick messages, separated by |")) }, supportingText = { Text("${text.length} / 200") })
                val list = text.split('|').map { it.trim() }.filter { it.isNotEmpty() }
                if (list.isNotEmpty()) Line(gapDp = 6) { list.forEach { AssistChip(onClick = {}, label = { Text(it, fontSize = 12.sp) }) } }
                Button(enabled = text.trim() != saved, onClick = { act("Quick messages saved") { mt.setCannedMessages(list.joinToString("|"), target) } }) { Text(tr("Save quick messages")) }
            }
        }
        "channels" -> ChannelsPiece(mt, target, st, notify, read, busy)
        "mirror" -> RadioScreenMirrorPanel(mt, notify)
        "maint" -> {
            val name = if (target == null) tr("the radio") else (self?.longName ?: target)
            Line {
                OutlinedButton(onClick = { ask(tr("Restart %s?").format(name)) { mt.adminTo(AdminMessage(reboot_seconds = 5), target) } }) { Text(tr("Restart")) }
                if (st.metadata?.canShutdown != false) OutlinedButton(onClick = { ask(tr("Turn %s off? Someone has to press its button to turn it back on.").format(name)) { mt.adminTo(AdminMessage(shutdown_seconds = 5), target) } }) { Text(tr("Shut down")) }
                if (target == null) OutlinedButton(onClick = { ask(tr("Restart into the bootloader for a firmware update? nRF52 and RP2040 radios show up as a USB drive or for Bluetooth updates.")) { mt.enterDfuMode() } }) { Text(tr("Bootloader mode")) }
            }
            if (target != null) RemoteNodeLists(mt, target, name, act, hint)
            Text(tr("Backup on the radio"), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text(tr("Keeps a copy of the settings and channels in the radio's own memory, to put back after experiments. Not the same as saving a profile file."), fontSize = 12.sp, color = hint)
            Line {
                OutlinedButton(onClick = { act("Backup saved on the radio") { mt.adminTo(AdminMessage(backup_preferences = AdminMessage.BackupLocation.FLASH), target) } }) { Text(tr("Save a backup")) }
                OutlinedButton(onClick = { ask(tr("Put back the backup stored on %s? It restarts afterwards.").format(name)) { mt.adminTo(AdminMessage(restore_preferences = AdminMessage.BackupLocation.FLASH), target) } }) { Text(tr("Restore it")) }
                OutlinedButton(onClick = { ask(tr("Delete the backup stored on %s?").format(name)) { mt.adminTo(AdminMessage(remove_backup_preferences = AdminMessage.BackupLocation.FLASH), target) } }) { Text(tr("Delete it")) }
            }
            Text(tr("Resets"), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Line {
                OutlinedButton(onClick = { ask(tr("Forget every node %s knows? It relearns them as it hears them.").format(name)) { mt.adminTo(AdminMessage(nodedb_reset = true), target) } }) { Text(tr("Clear node list")) }
                OutlinedButton(onClick = { ask(tr("Erase all settings and channels on %s? Its keys and node list stay. This can't be undone.").format(name)) { mt.adminTo(AdminMessage(factory_reset_config = 1), target) } }) {
                    Text(tr("Reset settings"), color = MaterialTheme.colorScheme.error)
                }
                OutlinedButton(onClick = { ask(tr("Erase everything on %s, including its keys and node list? It comes back as a brand-new radio. This can't be undone.").format(name)) { mt.adminTo(AdminMessage(factory_reset_device = 1), target) } }) {
                    Text(tr("Reset everything"), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

/** Favourites and ignored nodes on another node, changed over the mesh (remote admin). */
@Composable
private fun RemoteNodeLists(mt: MeshtasticRadio, target: String, name: String, act: (String, suspend () -> Result<*>) -> Unit, hint: Color) {
    val known = mt.discoveredNodes.collectAsState().value.filter { it.id != target }.sortedBy { it.longName.lowercase() }
    var pick by remember(target) { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf(false) }
    val sent = "Sent. Read it again in a minute to check it took."
    Text(tr("Favorites and ignored nodes on %s").format(name), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
    Text(tr("Favorites stay in its node list and show first; ignored nodes are dropped. Pick a node, then what to do."), fontSize = 12.sp, color = hint)
    Box {
        OutlinedButton(onClick = { open = true }) {
            Text(known.firstOrNull { it.id == pick }?.let { "${it.longName.ifBlank { it.id }} · ${it.id}" } ?: tr("Choose a node"))
        }
        androidx.compose.material3.DropdownMenu(open, { open = false }) {
            known.take(300).forEach { n ->
                androidx.compose.material3.DropdownMenuItem(text = { Text("${n.longName.ifBlank { n.shortName }} · ${n.id}") }, onClick = { pick = n.id; open = false })
            }
        }
    }
    pick?.let { id ->
        Line {
            OutlinedButton(onClick = { act(sent) { mt.setFavoriteOnRadio(id, true, target) } }) { Text(tr("Make favorite")) }
            OutlinedButton(onClick = { act(sent) { mt.setFavoriteOnRadio(id, false, target) } }) { Text(tr("Remove favorite")) }
            OutlinedButton(onClick = { act(sent) { mt.setIgnoredOnRadio(id, true, target) } }) { Text(tr("Ignore")) }
            OutlinedButton(onClick = { act(sent) { mt.setIgnoredOnRadio(id, false, target) } }) { Text(tr("Stop ignoring")) }
        }
    }
}

@Composable
private fun ChannelsPiece(mt: MeshtasticRadio, target: String?, st: MeshtasticRadio.Settings, notify: (String, Boolean) -> Unit,
                          read: (String, Collection<MtSection>) -> Unit, busy: String?) {
    val scope = rememberCoroutineScope()
    val chans = st.channels.values.filter { it.role != org.meshtastic.proto.Channel.Role.DISABLED }.sortedBy { it.index }
    val drafts = remember(mt, target) { mutableStateMapOf<Int, ProtoFields>() }
    val bad = remember(mt, target) { mutableStateMapOf<String, Boolean>() }
    var adv by remember { mutableStateOf(false) }
    if (chans.isEmpty()) {
        if (target != null) OutlinedButton(enabled = busy == null, onClick = { read("channels", listOf(MtSection.CHANNELS)) }) { Text(tr(if (busy == "channels") "Reading…" else "Read the channels")) }
        else Text(tr("The radio hasn't sent its channels yet."), fontSize = 12.sp)
        return
    }
    Text(tr("To add or remove channels, use Channels in the menu."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    for (ch in chans) {
        val orig = remember(ch) { ProtoFields.parse(ch.settings?.encode()) }
        val cur = drafts[ch.index] ?: orig
        Column(Modifier.padding(top = 8.dp)) {
            val title = cur.string(3).ifBlank { if (ch.index == 0) "LongFast" else tr("Unnamed") }
            Text("${ch.index} · $title" + if (ch.role == org.meshtastic.proto.Channel.Role.PRIMARY) " (" + tr("primary") + ")" else "", fontWeight = FontWeight.SemiBold)
            MtSpec.channel.filter { !it.adv || adv }.forEach { f ->
                val parent = f.path.dropLast(1)
                MtFieldEditor(f, cur.at(parent), onBad = { b -> val k = "${ch.index}:${f.key}"; if (b) bad[k] = true else bad.remove(k) }) { e ->
                    drafts[ch.index] = cur.update(parent) { e }
                }
            }
            if (drafts[ch.index]?.let { it != orig } == true) {
                val invalid = bad.keys.any { it.startsWith("${ch.index}:") }
                Line {
                    Button(enabled = !invalid, onClick = {
                        val bytes = cur.encode()
                        scope.launch {
                            runCatching { ChannelSettings.ADAPTER.decode(bytes) }.mapCatching { mt.saveChannel(ch.index, it, target).getOrThrow() }
                                .fold({ drafts.remove(ch.index); notify(tr("Channel saved"), true) }, { notify(it.message ?: tr("Didn't work"), false) })
                        }
                    }) { Text(tr("Save this channel")) }
                    OutlinedButton(onClick = { drafts.remove(ch.index); bad.keys.removeAll { it.startsWith("${ch.index}:") } }) { Text(tr("Undo")) }
                }
                if (ch.index == 0 || cur.bytes(2).let { it.size > 1 }) Text(tr("Changing a name or key moves this radio to a different channel; others need the new channel link."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    TextButton(onClick = { adv = !adv }) { Text(tr(if (adv) "Fewer options" else "More options")) }
}

/** nRF52 bootloader versions arrive packed as major << 16 | minor << 8 | patch. */
internal fun bootloaderText(v: Int): String = "${(v shr 16) and 0xFF}.${(v shr 8) and 0xFF}.${v and 0xFF}"

/** The first Meshtastic nRF52 bootloader release (2.6.0); earlier ones report 0.9.2 like Adafruit's. */
internal const val OTAFIX_BOOTLOADER = (2 shl 16) or (6 shl 8)

internal fun screenKind(p: org.meshtastic.proto.DisplayInfo.PanelClass): String = when (p) {
    org.meshtastic.proto.DisplayInfo.PanelClass.OLED -> "OLED"
    org.meshtastic.proto.DisplayInfo.PanelClass.LCD -> "LCD"
    org.meshtastic.proto.DisplayInfo.PanelClass.TFT -> "color"
    org.meshtastic.proto.DisplayInfo.PanelClass.EINK -> "e-ink"
    org.meshtastic.proto.DisplayInfo.PanelClass.HUB75 -> "LED matrix"
    else -> ""
}
