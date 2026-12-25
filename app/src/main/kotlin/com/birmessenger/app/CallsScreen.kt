package com.birmessenger.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.CallEnd
import androidx.compose.material.icons.outlined.Cameraswitch
import androidx.compose.material.icons.outlined.Dialpad
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.birmessenger.core.designsystem.BirSpacing
import com.birmessenger.core.designsystem.EmptyStateCard
import com.birmessenger.core.designsystem.EncryptionBadge
import com.birmessenger.core.designsystem.ProtocolBadge
import com.birmessenger.core.model.Account
import com.birmessenger.core.model.CallRecord
import com.birmessenger.core.model.ProtocolType
import com.birmessenger.core.protocol.ActiveCallState

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CallsScreen(
    activeCall: ActiveCallState?,
    callHistory: List<CallRecord>,
    callableAccounts: List<Account>,
    onPlaceCall: (Account, String, Boolean) -> Unit,
    onAnswer: () -> Unit,
    onHangup: () -> Unit,
    onCallControl: (String, Map<String, String>) -> Unit,
) {
    var selectedAccount by remember(callableAccounts) { mutableStateOf(callableAccounts.firstOrNull()) }
    var targetUri by remember { mutableStateOf("") }
    var showDialpad by remember { mutableStateOf(false) }
    var showTransfer by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(BirSpacing.Large),
        verticalArrangement = Arrangement.spacedBy(BirSpacing.Medium),
    ) {
        activeCall?.let { call ->
            item {
                ActiveCallCard(
                    call = call,
                    onAnswer = onAnswer,
                    onHangup = onHangup,
                    onCallControl = onCallControl,
                    onOpenDialpad = { showDialpad = true },
                    onOpenTransfer = { showTransfer = true },
                )
            }
        }
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(BirSpacing.Large),
                    verticalArrangement = Arrangement.spacedBy(BirSpacing.Small),
                ) {
                    Text("Start in-app call", style = MaterialTheme.typography.titleMedium)
                    if (callableAccounts.isEmpty()) {
                        Text(
                            "Add a SIP, Matrix, or XMPP account to place encrypted calls in-app.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    } else {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
                            verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
                        ) {
                            callableAccounts.forEach { acc ->
                                FilterChip(
                                    selected = selectedAccount?.id == acc.id,
                                    onClick = { selectedAccount = acc },
                                    label = { Text(acc.protocol.badgeCode, maxLines = 1, softWrap = false) },
                                )
                            }
                        }
                        OutlinedTextField(
                            value = targetUri,
                            onValueChange = { targetUri = it },
                            label = { Text("SIP URI, JID, or Matrix room ID") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
                            verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
                        ) {
                            Button(
                                onClick = { selectedAccount?.let { onPlaceCall(it, targetUri.trim(), false) } },
                                enabled = selectedAccount != null && targetUri.isNotBlank(),
                            ) {
                                Icon(Icons.Outlined.Call, contentDescription = null)
                                Text(" Audio", maxLines = 1, softWrap = false)
                            }
                            OutlinedButton(
                                onClick = { selectedAccount?.let { onPlaceCall(it, targetUri.trim(), true) } },
                                enabled = selectedAccount != null && targetUri.isNotBlank(),
                            ) {
                                Icon(Icons.Outlined.Videocam, contentDescription = null)
                                Text(" Video", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }
        }
        if (callHistory.isEmpty()) {
            item {
                EmptyStateCard(
                    title = "No recent calls",
                    body = "SIP, MatrixRTC, and XMPP Jingle calls appear here with Telecom integration.",
                )
            }
        } else {
            items(callHistory, key = { it.id.value }) { rec ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(BirSpacing.Medium),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall)) {
                                ProtocolBadge(rec.protocol)
                                EncryptionBadge(rec.securityLevel)
                            }
                            val kind = if (rec.isVideo) "Video" else "Audio"
                            Text(
                                "${rec.direction.name.lowercase()} · $kind · ${rec.state}",
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        val matching = callableAccounts.firstOrNull { it.protocol == rec.protocol }
                        val convId = rec.conversationId
                        if (matching != null && convId != null) {
                            IconButton(onClick = { onPlaceCall(matching, convId.value, rec.isVideo) }) {
                                Icon(Icons.Outlined.Call, contentDescription = "Redial")
                            }
                        }
                    }
                }
            }
        }
    }

    if (showDialpad) {
        DtmfDialpadDialog(
            onDismiss = { showDialpad = false },
            onDigit = { digit -> onCallControl("dtmf", mapOf("digit" to digit)) },
        )
    }
    if (showTransfer) {
        TransferCallDialog(
            onDismiss = { showTransfer = false },
            onTransfer = { uri ->
                onCallControl("transfer", mapOf("uri" to uri))
                showTransfer = false
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActiveCallCard(
    call: ActiveCallState,
    onAnswer: () -> Unit,
    onHangup: () -> Unit,
    onCallControl: (String, Map<String, String>) -> Unit,
    onOpenDialpad: () -> Unit,
    onOpenTransfer: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(BirSpacing.Large),
            verticalArrangement = Arrangement.spacedBy(BirSpacing.Small),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
            ) {
                ProtocolBadge(call.protocol)
                Text(
                    call.peerLabel,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Text("Status: ${call.status}", style = MaterialTheme.typography.bodySmall)
            call.zrtpSasToken?.let { sas ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
                ) {
                    Icon(Icons.Outlined.VerifiedUser, contentDescription = "ZRTP SAS")
                    Text(
                        "SAS: $sas ${if (call.sasVerified) "(Verified)" else "(Unverified)"}",
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { onCallControl("verify_sas", mapOf("verified" to "true")) }) {
                        Text("Match", maxLines = 1, softWrap = false)
                    }
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
                verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
            ) {
                IconButton(onClick = { onCallControl("mute", mapOf("enabled" to (!call.isMuted).toString())) }) {
                    Icon(Icons.Outlined.MicOff, contentDescription = "Toggle mute")
                }
                IconButton(onClick = { onCallControl("speaker", mapOf("enabled" to (!call.isSpeakerOn).toString())) }) {
                    Icon(Icons.Outlined.VolumeUp, contentDescription = "Toggle speaker")
                }
                IconButton(onClick = { onCallControl("hold", mapOf("enabled" to (!call.isHeld).toString())) }) {
                    Icon(Icons.Outlined.Pause, contentDescription = "Hold / resume")
                }
                IconButton(
                    onClick = { onCallControl("toggle_video", mapOf("enabled" to (!call.isVideo).toString())) },
                ) {
                    Icon(Icons.Outlined.Videocam, contentDescription = "Toggle video")
                }
                if (call.protocol == ProtocolType.SIP) {
                    IconButton(onClick = { onCallControl("switch_camera", emptyMap()) }) {
                        Icon(Icons.Outlined.Cameraswitch, contentDescription = "Switch camera")
                    }
                    IconButton(onClick = onOpenDialpad) {
                        Icon(Icons.Outlined.Dialpad, contentDescription = "DTMF dialpad")
                    }
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
                verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
            ) {
                if (call.isIncoming && call.status == "RINGING") {
                    Button(onClick = onAnswer) { Text("Answer", maxLines = 1, softWrap = false) }
                }
                if (call.protocol == ProtocolType.SIP) {
                    OutlinedButton(onClick = onOpenTransfer) { Text("Transfer", maxLines = 1, softWrap = false) }
                }
                Button(
                    onClick = onHangup,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Icon(Icons.Outlined.CallEnd, contentDescription = "Hang up")
                    Text(" End", maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun DtmfDialpadDialog(
    onDismiss: () -> Unit,
    onDigit: (String) -> Unit,
) {
    val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("*", "0", "#"))
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("DTMF Dialpad") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall)) {
                rows.forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small)) {
                        row.forEach { d ->
                            OutlinedButton(
                                onClick = { onDigit(d) },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(d, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

@Composable
private fun TransferCallDialog(
    onDismiss: () -> Unit,
    onTransfer: (String) -> Unit,
) {
    var uri by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Transfer SIP call") },
        text = {
            OutlinedTextField(
                value = uri,
                onValueChange = { uri = it },
                label = { Text("Target SIP URI") },
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(onClick = { onTransfer(uri.trim()) }, enabled = uri.isNotBlank()) { Text("Transfer") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
