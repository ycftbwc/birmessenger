package com.birmessenger.feature.conversation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.birmessenger.core.designsystem.BirSpacing
import com.birmessenger.core.designsystem.EncryptionBadge
import com.birmessenger.core.designsystem.ProtocolBadge
import com.birmessenger.core.model.Attachment
import com.birmessenger.core.model.Conversation
import com.birmessenger.core.model.Message
import com.birmessenger.core.model.MessageDirection
import com.birmessenger.core.model.Reaction

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MessageBubble(
    message: Message,
    reactions: List<Reaction>,
    attachments: List<Attachment>,
    onClick: () -> Unit,
) {
    val isOutgoing = message.direction == MessageDirection.OUTGOING
    val alignment = if (isOutgoing) Alignment.End else Alignment.Start
    val container =
        if (isOutgoing) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        }
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = alignment) {
        Surface(
            color = container,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.clickable(onClick = onClick),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = BirSpacing.Medium, vertical = BirSpacing.Small),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
                ) {
                    ProtocolBadge(message.protocol)
                    EncryptionBadge(message.encryptionLevel)
                    if (!isOutgoing) {
                        Text(
                            text = message.senderDisplayName,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (message.isRetracted) {
                    Text("Message deleted", style = MaterialTheme.typography.bodySmall, fontStyle = FontStyle.Italic)
                } else {
                    Text(text = message.bodyText, style = MaterialTheme.typography.bodyMedium)
                }
                attachments.forEach { att ->
                    Text(
                        text = "📎 ${att.fileName} (${att.sizeBytes} B)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small)) {
                    if (message.isEdited) {
                        Text("(edited)", style = MaterialTheme.typography.labelSmall, fontStyle = FontStyle.Italic)
                    }
                    if (isOutgoing) {
                        Text(
                            text = message.status.name.lowercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        if (reactions.isNotEmpty()) {
            val grouped = reactions.groupBy { it.emoji }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall)) {
                grouped.forEach { (emoji, list) ->
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text(
                            text = "$emoji ${list.size}",
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MessageActionDialog(
    message: Message,
    onDismiss: () -> Unit,
    onReply: () -> Unit,
    onReact: (String) -> Unit,
    onEdit: () -> Unit,
    onRetract: () -> Unit,
) {
    val isOutgoing = message.direction == MessageDirection.OUTGOING
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Message actions") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(BirSpacing.Small)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
                    verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
                ) {
                    listOf("👍", "❤️", "😂", "😮", "😢", "🙏").forEach { emoji ->
                        TextButton(onClick = { onReact(emoji) }) { Text(emoji, maxLines = 1, softWrap = false) }
                    }
                }
                OutlinedButton(onClick = onReply, modifier = Modifier.fillMaxWidth()) { Text("Reply") }
                if (isOutgoing && !message.isRetracted) {
                    OutlinedButton(onClick = onEdit, modifier = Modifier.fillMaxWidth()) { Text("Edit message") }
                    OutlinedButton(onClick = onRetract, modifier = Modifier.fillMaxWidth()) { Text("Delete / retract") }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ConversationSettingsDialog(
    conversation: Conversation,
    onDismiss: () -> Unit,
    onTogglePin: () -> Unit,
    onSetMute: (Long?) -> Unit,
    onOpenExtensions: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Conversation settings") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(BirSpacing.Small)) {
                Text("${conversation.protocol.displayName} · ${conversation.encryptionLevel.label}")
                OutlinedButton(onClick = onTogglePin, modifier = Modifier.fillMaxWidth()) {
                    Text(if (conversation.pinned) "Unpin conversation" else "Pin conversation")
                }
                Text("Mute notifications", style = MaterialTheme.typography.labelMedium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
                    verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
                ) {
                    FilterChip(
                        selected = false,
                        onClick = { onSetMute(ONE_HOUR_MS) },
                        label = { Text("1h", maxLines = 1, softWrap = false) },
                    )
                    FilterChip(
                        selected = false,
                        onClick = { onSetMute(EIGHT_HOURS_MS) },
                        label = { Text("8h", maxLines = 1, softWrap = false) },
                    )
                    FilterChip(
                        selected = false,
                        onClick = { onSetMute(-1L) },
                        label = { Text("Always", maxLines = 1, softWrap = false) },
                    )
                    FilterChip(
                        selected = false,
                        onClick = { onSetMute(null) },
                        label = { Text("Off", maxLines = 1, softWrap = false) },
                    )
                }
                OutlinedButton(onClick = onOpenExtensions, modifier = Modifier.fillMaxWidth()) {
                    Text("${conversation.protocol.badgeCode} protocol tools")
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

private const val ONE_HOUR_MS = 3_600_000L
private const val EIGHT_HOURS_MS = 8 * ONE_HOUR_MS
