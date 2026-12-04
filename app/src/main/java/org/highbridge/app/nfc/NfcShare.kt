package org.highbridge.app.nfc

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.highbridge.app.ui.HbAlertDialog
import org.highbridge.app.ui.tr

/**
 * Share a channel or contact link by tapping an NFC tag (a sticker or card). The tag holds the same link as the
 * QR code; a phone that taps it opens Highbridge, which offers to add the channel or contact. Phones without NFC
 * never see the button. Nothing is sent over the internet.
 */
object NfcShare {
    fun available(ctx: Context): Boolean = NfcAdapter.getDefaultAdapter(ctx) != null

    /** True when the link is one Highbridge can read back from a tag (so the manifest's NDEF filter will match it). */
    fun isShareLink(link: String): Boolean =
        link.startsWith("highbridge://channel", true) || link.startsWith("meshcore://channel/add", true) || link.startsWith("meshcore://contact/add", true)

    /** Writes [link] as one URI record. Returns null on success, or a short reason. */
    fun write(tag: Tag, link: String): String? {
        val msg = NdefMessage(arrayOf(NdefRecord.createUri(link)))
        val size = msg.toByteArray().size
        Ndef.get(tag)?.let { ndef ->
            return runCatching {
                ndef.connect()
                try {
                    when {
                        !ndef.isWritable -> "This tag is locked"
                        ndef.maxSize < size -> "This tag is too small for this link"
                        else -> { ndef.writeNdefMessage(msg); null }
                    }
                } finally { runCatching { ndef.close() } }
            }.getOrElse { "Couldn't write the tag. Hold the phone still and try again." }
        }
        NdefFormatable.get(tag)?.let { f ->
            return runCatching {
                f.connect()
                try { f.format(msg); null } finally { runCatching { f.close() } }
            }.getOrElse { "Couldn't write the tag. Hold the phone still and try again." }
        }
        return "This tag can't hold a link"
    }
}

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

/** While open, the next tag held to the phone gets [link] written to it. */
@Composable
fun NfcWriteDialog(link: String, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var status by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf(false) }
    val adapter = remember { NfcAdapter.getDefaultAdapter(ctx) }
    val enabled = adapter?.isEnabled == true
    DisposableEffect(link, enabled) {
        val act = ctx.activity()
        if (adapter != null && enabled && act != null) {
            val flags = NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or NfcAdapter.FLAG_READER_NFC_F or
                NfcAdapter.FLAG_READER_NFC_V or NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK
            adapter.enableReaderMode(act, { tag ->
                val err = NfcShare.write(tag, link)
                act.runOnUiThread { if (err == null) { done = true; status = null } else status = err }
            }, flags, null)
        }
        onDispose { if (adapter != null && act != null) runCatching { adapter.disableReaderMode(act) } }
    }
    HbAlertDialog(onDismissRequest = onDismiss,
        title = { Text(tr("Write to an NFC tag")) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when {
                    !enabled -> Text(tr("NFC is off. Turn it on in your phone's settings, then try again."))
                    done -> Text(tr("Written. Anyone who taps this tag with Highbridge gets the same offer as scanning the QR code."))
                    else -> {
                        CircularProgressIndicator()
                        Text(tr("Hold a blank or rewritable NFC tag to the back of the phone."))
                    }
                }
                status?.let { Text(tr(it), color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
                if (!done) Text(tr("Anyone who taps the tag can use it, so keep private channel tags somewhere safe."), fontSize = 12.sp)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr(if (done) "Done" else "Cancel")) } })
}
