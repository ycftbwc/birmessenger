package com.birmessenger.feature.conversation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import com.birmessenger.core.designsystem.BirSpacing
import com.birmessenger.core.model.ProtocolType

/**
 * Protocol-native extension dialogs so zero protocol capabilities are flattened away
 * by the unified conversation view.
 */
@Composable
internal fun ProtocolExtensionDialog(
    protocol: ProtocolType,
    onDismiss: () -> Unit,
    onAction: (String, Map<String, String>) -> Unit,
    onScheduleSms: (String, Long) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${protocol.displayName} Tools") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(BirSpacing.Small),
            ) {
                when (protocol) {
                    ProtocolType.SMS -> SmsExtensionTools(onAction, onScheduleSms)
                    ProtocolType.EMAIL -> EmailExtensionTools(onAction)
                    ProtocolType.IRC -> IrcExtensionTools(onAction)
                    ProtocolType.MATRIX -> MatrixExtensionTools(onAction)
                    ProtocolType.XMPP -> XmppExtensionTools(onAction)
                    ProtocolType.DELTA_CHAT -> DeltaChatExtensionTools(onAction)
                    ProtocolType.MUMBLE -> MumbleExtensionTools(onAction)
                    ProtocolType.SIP -> SipExtensionTools(onAction)
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SmsExtensionTools(
    onAction: (String, Map<String, String>) -> Unit,
    onScheduleSms: (String, Long) -> Unit,
) {
    var scheduledText by remember { mutableStateOf("") }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
        verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
    ) {
        OutlinedButton(onClick = { onAction("set_format", mapOf("format" to "SMSECURE_V3")) }) {
            CompactLabel("SMSecure v3")
        }
        OutlinedButton(onClick = { onAction("set_format", mapOf("format" to "DEKUSMS")) }) {
            CompactLabel("DekuSMS")
        }
    }
    OutlinedButton(onClick = { onAction("initiate_key_exchange", emptyMap()) }, modifier = Modifier.fillMaxWidth()) {
        Text("Initiate Signal Key Exchange")
    }
    OutlinedButton(onClick = { onAction("get_safety_number", emptyMap()) }, modifier = Modifier.fillMaxWidth()) {
        Text("View 60-digit Safety Number")
    }
    OutlinedButton(onClick = { onAction("end_session", emptyMap()) }, modifier = Modifier.fillMaxWidth()) {
        Text("End Encrypted Session")
    }
    OutlinedButton(onClick = { onAction("block_number", emptyMap()) }, modifier = Modifier.fillMaxWidth()) {
        Text("Block Number Locally")
    }
    OutlinedTextField(
        value = scheduledText,
        onValueChange = { scheduledText = it },
        label = { Text("Scheduled SMS text (+60m)") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedButton(
        onClick = { if (scheduledText.isNotBlank()) onScheduleSms(scheduledText, 60L) },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text("Schedule SMS (+1 hour)")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmailExtensionTools(onAction: (String, Map<String, String>) -> Unit) {
    var lookupEmail by remember { mutableStateOf("") }
    OutlinedButton(onClick = { onAction("list_folders", emptyMap()) }, modifier = Modifier.fillMaxWidth()) {
        Text("List Folders (IMAP/JMAP)")
    }
    OutlinedButton(onClick = { onAction("capabilities", emptyMap()) }, modifier = Modifier.fillMaxWidth()) {
        Text("Inspect IDLE/CONDSTORE/QRESYNC")
    }
    OutlinedButton(onClick = { onAction("export_pgp_key", emptyMap()) }, modifier = Modifier.fillMaxWidth()) {
        Text("Export Own OpenPGP Key")
    }
    OutlinedTextField(
        value = lookupEmail,
        onValueChange = { lookupEmail = it },
        label = { Text("Email for WKD / HKP lookup") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
        verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
    ) {
        OutlinedButton(onClick = { onAction("wkd_lookup", mapOf("email" to lookupEmail)) }) {
            CompactLabel("WKD Lookup")
        }
        OutlinedButton(onClick = { onAction("hkp_lookup", mapOf("email" to lookupEmail)) }) {
            CompactLabel("HKP Lookup")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IrcExtensionTools(onAction: (String, Map<String, String>) -> Unit) {
    var nickPrefix by remember { mutableStateOf("") }
    var topic by remember { mutableStateOf("") }
    OutlinedButton(onClick = { onAction("channel_info", emptyMap()) }, modifier = Modifier.fillMaxWidth()) {
        Text("Channel Topic / Modes / Members")
    }
    OutlinedButton(onClick = { onAction("list_bouncer_networks", emptyMap()) }, modifier = Modifier.fillMaxWidth()) {
        Text("List soju Bouncer Networks")
    }
    OutlinedButton(
        onClick = { onAction("chathistory", mapOf("mode" to "LATEST")) },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text("Fetch CHATHISTORY LATEST")
    }
    OutlinedTextField(
        value = nickPrefix,
        onValueChange = { nickPrefix = it },
        label = { Text("Nick prefix / WHOIS") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
        verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
    ) {
        OutlinedButton(onClick = { onAction("complete_nick", mapOf("prefix" to nickPrefix)) }) {
            CompactLabel("Complete")
        }
        OutlinedButton(onClick = { onAction("whois", mapOf("nick" to nickPrefix)) }) {
            CompactLabel("WHOIS")
        }
    }
    OutlinedTextField(
        value = topic,
        onValueChange = { topic = it },
        label = { Text("New channel topic") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedButton(
        onClick = { onAction("slash", mapOf("cmd" to "/topic $topic")) },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text("Set Topic")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MatrixExtensionTools(onAction: (String, Map<String, String>) -> Unit) {
    var recoveryKey by remember { mutableStateOf("") }
    var pollQuestion by remember { mutableStateOf("") }
    var pollOptions by remember { mutableStateOf("Yes|No") }
    OutlinedButton(onClick = { onAction("encryption_status", emptyMap()) }, modifier = Modifier.fillMaxWidth()) {
        Text("E2EE / Backup Status")
    }
    OutlinedButton(onClick = { onAction("enable_recovery", emptyMap()) }, modifier = Modifier.fillMaxWidth()) {
        Text("Enable SSSS Key Backup")
    }
    OutlinedTextField(
        value = recoveryKey,
        onValueChange = { recoveryKey = it },
        label = { Text("Recovery key") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedButton(
        onClick = { onAction("recover", mapOf("recovery_key" to recoveryKey)) },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text("Restore Key Backup")
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
        verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
    ) {
        OutlinedButton(onClick = { onAction("start_sas_verification", emptyMap()) }) { CompactLabel("SAS Verify") }
        OutlinedButton(onClick = { onAction("get_sas_emojis", emptyMap()) }) { CompactLabel("Show Emoji") }
        OutlinedButton(onClick = { onAction("approve_sas", emptyMap()) }) { CompactLabel("Approve") }
    }
    OutlinedButton(onClick = { onAction("list_spaces", emptyMap()) }, modifier = Modifier.fillMaxWidth()) {
        Text("List Spaces")
    }
    OutlinedTextField(
        value = pollQuestion,
        onValueChange = { pollQuestion = it },
        label = { Text("Poll question") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = pollOptions,
        onValueChange = { pollOptions = it },
        label = { Text("Options (pipe-separated)") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedButton(
        onClick = { onAction("create_poll", mapOf("question" to pollQuestion, "answers" to pollOptions)) },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text("Create Poll")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun XmppExtensionTools(onAction: (String, Map<String, String>) -> Unit) {
    var mucRoom by remember { mutableStateOf("") }
    OutlinedButton(onClick = { onAction("get_omemo_fingerprints", emptyMap()) }, modifier = Modifier.fillMaxWidth()) {
        Text("OMEMO Device Fingerprints")
    }
    OutlinedButton(onClick = { onAction("list_bookmarks", emptyMap()) }, modifier = Modifier.fillMaxWidth()) {
        Text("List Bookmarks")
    }
    OutlinedTextField(
        value = mucRoom,
        onValueChange = { mucRoom = it },
        label = { Text("MUC room JID") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
        verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
    ) {
        OutlinedButton(onClick = { onAction("join_muc", mapOf("room" to mucRoom)) }) { CompactLabel("Join MUC") }
        OutlinedButton(onClick = { onAction("leave_muc", mapOf("room" to mucRoom)) }) { CompactLabel("Leave") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeltaChatExtensionTools(onAction: (String, Map<String, String>) -> Unit) {
    var groupName by remember { mutableStateOf("") }
    var qrUri by remember { mutableStateOf("") }
    OutlinedButton(onClick = { onAction("get_securejoin_qr", emptyMap()) }, modifier = Modifier.fillMaxWidth()) {
        Text("Get SecureJoin QR")
    }
    OutlinedButton(onClick = { onAction("provide_second_device_qr", emptyMap()) }, modifier = Modifier.fillMaxWidth()) {
        Text("Multi-Device Transfer QR")
    }
    OutlinedTextField(
        value = qrUri,
        onValueChange = { qrUri = it },
        label = { Text("SecureJoin OPENPGP4FPR URI") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedButton(onClick = { onAction("secure_join", mapOf("qr" to qrUri)) }, modifier = Modifier.fillMaxWidth()) {
        Text("Verify via SecureJoin")
    }
    OutlinedTextField(
        value = groupName,
        onValueChange = { groupName = it },
        label = { Text("Verified group name") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
        verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
    ) {
        OutlinedButton(onClick = { onAction("create_verified_group", mapOf("name" to groupName)) }) {
            CompactLabel("Verified Grp")
        }
        OutlinedButton(onClick = { onAction("create_broadcast", emptyMap()) }) { CompactLabel("Broadcast") }
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
        verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
    ) {
        OutlinedButton(onClick = { onAction("set_disappearing_timer", mapOf("seconds" to "3600")) }) {
            CompactLabel("Disapp 1h")
        }
        OutlinedButton(onClick = { onAction("set_disappearing_timer", mapOf("seconds" to "0")) }) {
            CompactLabel("Off")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MumbleExtensionTools(onAction: (String, Map<String, String>) -> Unit) {
    var posX by remember { mutableFloatStateOf(0f) }
    var channelId by remember { mutableStateOf("0") }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
        verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
    ) {
        OutlinedButton(onClick = { onAction("set_voice_mode", mapOf("mode" to "PTT")) }) { CompactLabel("PTT") }
        OutlinedButton(onClick = { onAction("set_voice_mode", mapOf("mode" to "VAD")) }) { CompactLabel("VAD") }
        OutlinedButton(onClick = { onAction("set_muted", mapOf("enabled" to "true")) }) { CompactLabel("Mute") }
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
        verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
    ) {
        OutlinedButton(onClick = { onAction("ptt_pressed", mapOf("pressed" to "true")) }) { CompactLabel("PTT ON") }
        OutlinedButton(onClick = { onAction("ptt_pressed", mapOf("pressed" to "false")) }) { CompactLabel("PTT OFF") }
        OutlinedButton(onClick = { onAction("set_deafened", mapOf("enabled" to "true")) }) { CompactLabel("Deafen") }
    }
    OutlinedTextField(
        value = channelId,
        onValueChange = { channelId = it },
        label = { Text("Channel ID") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedButton(
        onClick = { onAction("join_channel", mapOf("channel_id" to channelId)) },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text("Join Channel")
    }
    Text("Positional Audio X pan: ${"%.1f".format(posX)}")
    Slider(
        value = posX,
        onValueChange = {
            posX = it
            onAction("set_position", mapOf("x" to it.toString(), "y" to "0", "z" to "0"))
        },
        valueRange = -1f..1f,
    )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
        verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
    ) {
        OutlinedButton(onClick = { onAction("get_state_summary", emptyMap()) }) { CompactLabel("Channels") }
        OutlinedButton(onClick = { onAction("export_cert_p12", emptyMap()) }) { CompactLabel("Client Cert") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SipExtensionTools(onAction: (String, Map<String, String>) -> Unit) {
    OutlinedButton(onClick = { onAction("call_history", emptyMap()) }, modifier = Modifier.fillMaxWidth()) {
        Text("SIP Call Logs")
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
        verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
    ) {
        OutlinedButton(onClick = { onAction("verify_sas", mapOf("verified" to "true")) }) {
            CompactLabel("Verify SAS")
        }
        OutlinedButton(onClick = { onAction("hangup", emptyMap()) }) { CompactLabel("Hang Up") }
    }
}

@Composable
private fun CompactLabel(text: String) {
    Text(text, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
}
