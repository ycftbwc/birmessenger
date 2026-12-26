package com.birmessenger.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CallMade
import androidx.compose.material.icons.automirrored.outlined.CallMissed
import androidx.compose.material.icons.automirrored.outlined.CallReceived
import androidx.compose.material.icons.outlined.AddIcCall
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.birmessenger.core.designsystem.AvatarWithProtocolBadge
import com.birmessenger.core.designsystem.BirSpacing
import com.birmessenger.core.designsystem.EmptyStateCard
import com.birmessenger.core.designsystem.EncryptionBadge
import com.birmessenger.core.designsystem.ProtocolIconBadge
import com.birmessenger.core.designsystem.formatRelativeTime
import com.birmessenger.core.designsystem.protocolShortName
import com.birmessenger.core.model.Account
import com.birmessenger.core.model.CallRecord
import com.birmessenger.core.model.MessageDirection
import com.birmessenger.core.model.ProtocolType
import com.birmessenger.core.protocol.ActiveCallState

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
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
    var showDialerSheet by remember { mutableStateOf(false) }
    var showDialpad by remember { mutableStateOf(false) }
    var showTransfer by remember { mutableStateOf(false) }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showDialerSheet = true },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) {
                Icon(Icons.Outlined.AddIcCall, contentDescription = "New call")
            }
        },
    ) { fabPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(fabPadding),
            verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
        ) {
            activeCall?.let { call ->
                item {
                    Column(modifier = Modifier.padding(BirSpacing.Large)) {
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
            }
            if (callHistory.isEmpty()) {
                item {
                    Column(modifier = Modifier.padding(BirSpacing.Large)) {
                        EmptyStateCard(
                            title = "No recent calls",
                            body = "Tap the call button to place encrypted SIP, Matrix, or XMPP calls.",
                        )
                    }
                }
            } else {
                item {
                    Text(
                        "Recent",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = BirSpacing.Large, vertical = BirSpacing.Small),
                    )
                }
                items(callHistory, key = { it.id.value }) { rec ->
                    CallLogRow(rec, callableAccounts, onPlaceCall)
                    HorizontalDivider(modifier = Modifier.padding(start = CALL_DIVIDER_INSET_DP.dp))
                }
            }
        }
    }

    if (showDialerSheet) {
        NewCallBottomSheet(
            callableAccounts = callableAccounts,
            onDismiss = { showDialerSheet = false },
            onPlaceCall = { acc, target, video ->
                onPlaceCall(acc, target, video)
                showDialerSheet = false
            },
        )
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

@Composable
private fun CallLogRow(
    rec: CallRecord,
    callableAccounts: List<Account>,
    onPlaceCall: (Account, String, Boolean) -> Unit,
) {
    val label = rec.conversationId?.value ?: protocolShortName(rec.protocol)
    val isMissed = rec.state.contains("MISSED", ignoreCase = true)
    val dirIcon =
        when {
            isMissed -> Icons.AutoMirrored.Outlined.CallMissed
            rec.direction == MessageDirection.INCOMING -> Icons.AutoMirrored.Outlined.CallReceived
            else -> Icons.AutoMirrored.Outlined.CallMade
        }
    val dirColor = if (isMissed) MaterialTheme.colorScheme.error else Color(CALL_GREEN_ARGB)
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = BirSpacing.Large, vertical = BirSpacing.Medium),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AvatarWithProtocolBadge(
            displayName = label,
            colorSeed = label.hashCode(),
            protocol = rec.protocol,
            size = 46.dp,
        )
        Spacer(modifier = Modifier.width(BirSpacing.Medium))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.titleSmall,
                color = if (isMissed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
            ) {
                Icon(dirIcon, contentDescription = null, tint = dirColor)
                EncryptionBadge(rec.securityLevel)
                Text(
                    formatRelativeTime(rec.startedAtMs),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        val matching = callableAccounts.firstOrNull { it.protocol == rec.protocol }
        val convId = rec.conversationId
        if (matching != null && convId != null) {
            IconButton(onClick = { onPlaceCall(matching, convId.value, rec.isVideo) }) {
                Icon(
                    if (rec.isVideo) Icons.Outlined.Videocam else Icons.Outlined.Call,
                    contentDescription = "Redial",
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun NewCallBottomSheet(
    callableAccounts: List<Account>,
    onDismiss: () -> Unit,
    onPlaceCall: (Account, String, Boolean) -> Unit,
) {
    var selectedAccount by remember(callableAccounts) { mutableStateOf(callableAccounts.firstOrNull()) }
    var targetUri by remember { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(BirSpacing.Large)
                    .padding(bottom = BirSpacing.Large),
            verticalArrangement = Arrangement.spacedBy(BirSpacing.Small),
        ) {
            Text("Start encrypted call", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (callableAccounts.isEmpty()) {
                Text(
                    "Connect a SIP, Matrix, or XMPP account in Settings → Connected Accounts first.",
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
                            leadingIcon = { ProtocolIconBadge(acc.protocol, size = 18.dp) },
                            label = { Text(protocolShortName(acc.protocol), maxLines = 1, softWrap = false) },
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
                ProtocolIconBadge(call.protocol, size = 28.dp)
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

private const val CALL_DIVIDER_INSET_DP = 76
private const val CALL_GREEN_ARGB = 0xFF00A884
