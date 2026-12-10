package com.relay.automation.service

import android.app.Activity
import android.nfc.NdefMessage
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.os.Bundle
import android.widget.Toast
import androidx.core.content.IntentCompat
import com.relay.automation.RelayApplication
import com.relay.automation.model.TriggerSpec
import com.relay.automation.model.TypedValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class NfcEntryActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val action = intent?.action
        if (action != NfcAdapter.ACTION_NDEF_DISCOVERED && action != NfcAdapter.ACTION_TAG_DISCOVERED) {
            finish()
            return
        }
        val tag = IntentCompat.getParcelableExtra(intent, NfcAdapter.EXTRA_TAG, Tag::class.java)
        if (tag == null) {
            finish()
            return
        }
        val uidBytes = tag.id ?: intent?.getByteArrayExtra(NfcAdapter.EXTRA_ID)
        val tagUid = uidBytes?.joinToString("") { "%02X".format(it) }.orEmpty()

        val rawMsgs = IntentCompat.getParcelableArrayExtra(intent, NfcAdapter.EXTRA_NDEF_MESSAGES, NdefMessage::class.java)
        val ndefText = rawMsgs
            ?.filterIsInstance<NdefMessage>()
            ?.flatMap { it.records.toList() }
            ?.mapNotNull { rec ->
                val payload = rec.payload ?: return@mapNotNull null
                if (payload.size > 3 && rec.tnf == android.nfc.NdefRecord.TNF_WELL_KNOWN &&
                    rec.type.contentEquals(android.nfc.NdefRecord.RTD_TEXT)
                ) {
                    val langLen = payload[0].toInt() and 0x3F
                    String(payload, 1 + langLen, (payload.size - 1 - langLen).coerceAtLeast(0), Charsets.UTF_8)
                } else {
                    String(payload, Charsets.UTF_8)
                }
            }
            ?.joinToString("\n")
            .orEmpty()

        val app = RelayApplication.instance
        val matched = app.repository.workflows.value.filter { wf ->
            wf.enabled && wf.triggers.any { trig ->
                trig is TriggerSpec.NfcTag &&
                    (trig.tagId.isBlank() || trig.tagId.equals(tagUid, ignoreCase = true))
            }
        }

        if (matched.isNotEmpty()) {
            val inputVal = ndefText.ifBlank { tagUid }
            CoroutineScope(Dispatchers.IO).launch {
                matched.forEach { wf ->
                    app.runner.run(
                        workflow = wf,
                        triggerSource = "NFC Tag${if (tagUid.isNotBlank()) " ($tagUid)" else ""}",
                        initialInput = if (inputVal.isBlank()) TypedValue.Empty else TypedValue.Text(inputVal),
                        isUntrustedExternal = !wf.allowExternalTrigger
                    )
                }
            }
            Toast.makeText(this, "Relay: ${matched.size} NFC automation(s) triggered", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Relay: NFC tag $tagUid (no matching workflow)", Toast.LENGTH_SHORT).show()
        }
        finish()
    }
}
