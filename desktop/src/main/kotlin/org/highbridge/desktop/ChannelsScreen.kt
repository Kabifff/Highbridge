// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.launch
import org.highbridge.app.ui.theme.protocolColor
import org.highbridge.core.protocol.EncryptedChannel
import org.highbridge.core.protocol.MeshChannel
import org.highbridge.core.protocol.ProtocolType

/** A channel to show in the share dialog. */
private data class ShareInfo(val protocol: ProtocolType, val name: String, val key: ByteArray, val link: String)

@Composable
fun ChannelsScreen(hub: Hub) {
    val radios by hub.radios.collectAsState()
    val scope = rememberCoroutineScope()
    val mt = radios[ProtocolType.MESHTASTIC]
    val mc = radios[ProtocolType.MESHCORE]
    val mesh = listOfNotNull(mt?.let { ProtocolType.MESHTASTIC }, mc?.let { ProtocolType.MESHCORE })
    var results by remember { mutableStateOf<List<Pair<Boolean, String>>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var share by remember { mutableStateOf<ShareInfo?>(null) }
    var confirmRemove by remember { mutableStateOf<MeshChannel?>(null) }

    fun run(block: suspend () -> List<Pair<Boolean, String>>) {
        busy = true; results = emptyList()
        scope.launch { results = runCatching { block() }.getOrElse { listOf(false to (it.message ?: "Something went wrong")) }; busy = false }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenTitle("Channels", "Join a channel someone shared, or make a private one, on your Meshtastic and MeshCore radios.")
        if (mesh.isEmpty()) {
            EmptyState(Icons.Default.Tag, "No radio connected", "Connect a Meshtastic or MeshCore radio on the Radios screen, then come back here to join or create channels.")
            return
        }
        ScrollPage {
            if (busy) Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)); Text("Talking to the radio…")
            }
            if (results.isNotEmpty()) ResultLines(results)

            mesh.forEach { p ->
                val chans by radios.getValue(p).channels.collectAsState()
                SectionCard("${Hub.label(p)} channels on this radio",
                    if (p == ProtocolType.MESHTASTIC) "Slot 0 is the primary channel. Slots 1 to 7 hold extra channels." else "Slot 0 is the Public channel. Other slots hold extra channels.") {
                    if (chans.isEmpty()) Text("No channels reported yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    chans.sortedBy { it.index }.forEach { c ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(30.dp).background(protocolColor(p).copy(alpha = 0.15f), RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
                                Text("${c.index}", fontWeight = FontWeight.Bold, color = protocolColor(p))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(c.name.ifBlank { if (c.index == 0) "Primary (default name)" else "Channel ${c.index}" }, fontWeight = FontWeight.Medium)
                                val key = hub.channelKey(p, c.index)
                                Text(when {
                                    key == null -> "Key not reported"
                                    key.isEmpty() -> "Not encrypted"
                                    p == ProtocolType.MESHTASTIC && key.contentEquals(ChannelLinks.MESHTASTIC_DEFAULT_KEY) -> "Default public key"
                                    p == ProtocolType.MESHCORE && runCatching { EncryptedChannel.isHashtag(EncryptedChannel(protocol = p, slotIndex = c.index, name = c.name, keyBase64Url = ChannelLinks.keyToB64(key))) }.getOrDefault(false) -> "Hashtag channel: anyone who knows the name can join"
                                    else -> "Private key"
                                }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TextButton(onClick = {
                                val key = hub.channelKey(p, c.index); val link = hub.channelLink(p, c.index)
                                if (key != null && link != null) share = ShareInfo(p, c.name, key, link)
                                else results = listOf(false to "The radio didn't report this channel's key, so it can't be shared from here.")
                            }) { Icon(Icons.Default.Share, null); Spacer(Modifier.width(4.dp)); Text("Share") }
                            if (c.index > 0) TextButton(onClick = { confirmRemove = c }) { Icon(Icons.Default.Delete, null); Spacer(Modifier.width(4.dp)); Text("Remove") }
                        }
                    }
                }
            }

            JoinByLinkCard(busy, replace = { link -> run { hub.replaceMeshtasticChannels(ChannelLinks.parse(link)) } }) { link ->
                run {
                    val added = ChannelLinks.parse(link).map { c -> hub.addChannel(c).fold({ true to it }, { false to "${c.name.ifBlank { "Channel" }}: ${it.message}" }) }
                    // A Meshtastic channel only works between radios on the same LoRa preset.
                    val theirs = ChannelLinks.meshtasticLora(link)?.takeIf { it.use_preset }
                    val ours = (hub.radio(ProtocolType.MESHTASTIC) as? org.highbridge.protocol.meshtastic.MeshtasticRadio)?.currentLora
                    val note = if (theirs != null && ours != null && (!ours.use_preset || ours.modem_preset != theirs.modem_preset))
                        listOf(false to "Heads up: this link was made on a radio using ${ChannelLinks.presetName(theirs)}, and yours uses ${ChannelLinks.presetName(ours)}. You'll only hear the channel if both radios use the same preset.")
                    else emptyList()
                    added + note
                }
            }
            JoinByNameCard(mesh, busy) { c -> run { listOf(hub.addChannel(c).fold({ true to it }, { false to (it.message ?: "Couldn't add it") })) } }
            CreateCard(mesh, busy) { p, name ->
                run {
                    val c = EncryptedChannel.createRandom(p, EncryptedChannel.AUTO_SLOT, name)
                    val msg = hub.addChannel(c).getOrThrow()
                    val radio = hub.radio(p)
                    val link = if (p == ProtocolType.MESHTASTIC) ChannelLinks.meshtasticUrl(c.name, c.rawKeyBytes(), (radio as? org.highbridge.protocol.meshtastic.MeshtasticRadio)?.currentLora)
                        else ChannelLinks.meshCoreUri(c.name, c.rawKeyBytes())
                    share = ShareInfo(p, c.name, c.rawKeyBytes(), link)
                    listOf(true to "$msg. Share it with the people you want on it.")
                }
            }
        }
    }

    confirmRemove?.let { c ->
        val p = c.protocol
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text("Remove ${c.name.ifBlank { "this channel" }}?") },
            text = { Text("This empties slot ${c.index} on your ${Hub.label(p)} radio. You'll stop getting its messages until you add it again, and you'd need its link or key to do that.") },
            confirmButton = { TextButton(onClick = { confirmRemove = null; run { listOf(hub.removeChannel(p, c.index).fold({ true to "${Hub.label(p)}: removed ${c.name.ifBlank { "channel" }} from slot ${c.index}" }, { false to (it.message ?: "Couldn't remove it") })) } }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text("Cancel") } },
        )
    }
    share?.let { ShareDialog(it) { share = null } }
}

@Composable
private fun JoinByLinkCard(busy: Boolean, replace: (String) -> Unit, join: (String) -> Unit) {
    var link by remember { mutableStateOf("") }
    SectionCard("Join with a link", "Paste a channel link from the Meshtastic app (meshtastic.org/e/…), the MeshCore app (meshcore://channel/…) or Highbridge.") {
        OutlinedTextField(link, { link = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("https://meshtastic.org/e/#…  or  meshcore://channel/add?…") })
        val meshtastic = org.highbridge.protocol.meshtastic.MeshtasticChannelLink.isLink(link)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { join(link) }, enabled = !busy && link.isNotBlank()) { Text(if (meshtastic) "Add to my channels" else "Join") }
            // A Meshtastic link can also replace your channels, as the official apps offer.
            if (meshtastic) OutlinedButton(onClick = { replace(link) }, enabled = !busy) { Text("Replace my channels") }
        }
        if (meshtastic) Text("Replacing makes the first one your primary channel and empties the slots after the last one.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun JoinByNameCard(mesh: List<ProtocolType>, busy: Boolean, join: (EncryptedChannel) -> Unit) {
    var p by remember(mesh) { mutableStateOf(mesh.first()) }
    var name by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    SectionCard("Join by name and key", "For a channel someone told you about instead of sending a link.") {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (mesh.size > 1) Picker("Radio", mesh.map { it to Hub.label(it) }, p) { p = it; error = null }
            OutlinedTextField(name, { name = it; error = null }, Modifier.width(220.dp), singleLine = true,
                label = { Text(if (p == ProtocolType.MESHCORE) "Name (or #hashtag)" else "Channel name") })
            OutlinedTextField(key, { key = it; error = null }, Modifier.weight(1f), singleLine = true,
                label = { Text(if (p == ProtocolType.MESHCORE) "Secret (32 characters)" else "Key (Base64)") })
        }
        Text(if (p == ProtocolType.MESHCORE) "A name starting with # is a hashtag channel: anyone who knows the name can join, so leave the secret empty."
            else "Leave the key empty for Meshtastic's default public key (AQ==).", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(onClick = {
            runCatching { if (p == ProtocolType.MESHCORE) ChannelLinks.meshCoreByName(name, key) else ChannelLinks.meshtasticByName(name, key) }
                .onSuccess { join(it); name = ""; key = "" }.onFailure { error = it.message }
        }, enabled = !busy && name.isNotBlank()) { Text("Join") }
    }
}

@Composable
private fun CreateCard(mesh: List<ProtocolType>, busy: Boolean, create: (ProtocolType, String) -> Unit) {
    var p by remember(mesh) { mutableStateOf(mesh.first()) }
    var name by remember { mutableStateOf("") }
    val err = name.trim().takeIf { it.isNotEmpty() }?.let { EncryptedChannel.validate(p, EncryptedChannel.AUTO_SLOT, it) }
    SectionCard("Create a private channel", "Highbridge makes a strong random key. Only people you share the link or QR code with can read it.") {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (mesh.size > 1) Picker("Radio", mesh.map { it to Hub.label(it) }, p) { p = it }
            OutlinedTextField(name, { name = it }, Modifier.width(260.dp), singleLine = true, label = { Text("Channel name") }, isError = err != null,
                supportingText = { Text(err ?: "Up to ${EncryptedChannel.maxNameBytes(p)} letters") })
            Button(onClick = { create(p, name.trim()); name = "" }, enabled = !busy && name.isNotBlank() && err == null) { Text("Create") }
        }
    }
}

@Composable
private fun ShareDialog(s: ShareInfo, close: () -> Unit) {
    val clip = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Share ${s.name.ifBlank { "this channel" }}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (s.protocol == ProtocolType.MESHTASTIC) "Scan the code with the Meshtastic app or Highbridge, or send the link. Anyone with it can read the channel."
                    else "Scan the code with the MeshCore app or Highbridge, or send the link. Anyone with it can read the channel.")
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { QrCode(s.link, Modifier.size(240.dp)) }
                SaveQrButton(s.link, s.name)
                SelectionContainer { Text(s.link, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
                SelectionContainer { Text("Key: " + ChannelLinks.keyText(s.protocol, s.key), fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        },
        confirmButton = { TextButton(onClick = { clip.setText(AnnotatedString(s.link)); copied = true }) { Text(if (copied) "Copied" else "Copy link") } },
        dismissButton = { TextButton(onClick = close) { Text("Close") } },
        modifier = Modifier.widthIn(max = 560.dp),
    )
}

/** A QR code drawn as black squares on white, with a quiet border so phones read it easily. */
@Composable
fun QrCode(text: String, modifier: Modifier = Modifier) {
    val matrix = remember(text) {
        runCatching { QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 2)) }.getOrNull()
    } ?: return
    Canvas(modifier.background(Color.White)) {
        val cell = minOf(size.width, size.height) / matrix.width
        for (y in 0 until matrix.height) for (x in 0 until matrix.width)
            if (matrix.get(x, y)) drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
    }
}

internal fun qrPng(text: String): ByteArray {
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 720, 720, mapOf(EncodeHintType.MARGIN to 4))
    val image = java.awt.image.BufferedImage(matrix.width, matrix.height, java.awt.image.BufferedImage.TYPE_BYTE_BINARY)
    for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
        image.raster.setSample(x, y, 0, if (matrix.get(x, y)) 0 else 1)
    }
    return java.io.ByteArrayOutputStream().use {
        check(javax.imageio.ImageIO.write(image, "png", it))
        it.toByteArray()
    }
}

@Composable
internal fun SaveQrButton(link: String, caption: String = "MeshCore contact") {
    var message by remember(link) { mutableStateOf("") }
    TextButton(onClick = {
        val file = saveFile("Save private QR code", "Highbridge-QR.png") ?: return@TextButton
        message = runCatching {
            java.nio.file.Files.write(file.toPath(), qrPng(link), java.nio.file.StandardOpenOption.CREATE_NEW)
            "Saved QR code"
        }.getOrElse { "Cannot save QR code. Choose a new file name." }
    }) { Text("Save QR as PNG") }
    TextButton(onClick = {
        val file = saveFile("Save private QR label", "Highbridge-label.pdf") ?: return@TextButton
        message = runCatching {
            val pdf = org.highbridge.app.pro.field.QrLabel.pdf(link, caption)
            java.nio.file.Files.write(file.toPath(), pdf, java.nio.file.StandardOpenOption.CREATE_NEW)
            "Saved 30 mm label. Print at actual size."
        }.getOrElse { "Cannot save label. Choose a new file name." }
    }) { Text("Save 30 mm label (PDF)") }
    if (message.isNotEmpty()) Text(message)
}
