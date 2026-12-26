package com.birmessenger.feature.conversation

import android.media.MediaPlayer
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Forward
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.birmessenger.core.designsystem.BirSpacing
import com.birmessenger.core.designsystem.ChatThemePreset
import com.birmessenger.core.designsystem.EncryptionBadge
import com.birmessenger.core.designsystem.MessageStatusTicks
import com.birmessenger.core.designsystem.ProtocolIconBadge
import com.birmessenger.core.designsystem.formatRelativeTime
import com.birmessenger.core.designsystem.protocolAccentColor
import com.birmessenger.core.designsystem.protocolIcon
import com.birmessenger.core.designsystem.protocolShortName
import com.birmessenger.core.model.Attachment
import com.birmessenger.core.model.AttachmentKind
import com.birmessenger.core.model.Conversation
import com.birmessenger.core.model.Message
import com.birmessenger.core.model.MessageDirection
import com.birmessenger.core.model.Reaction
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal enum class BubbleGroupPosition {
    SINGLE,
    TOP,
    MIDDLE,
    BOTTOM,
}

internal data class MessageBubbleStyle(
    val chatTheme: ChatThemePreset,
    val darkTheme: Boolean,
    val isStarred: Boolean,
    val groupPosition: BubbleGroupPosition = BubbleGroupPosition.SINGLE,
)

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun MessageBubble(
    message: Message,
    quotedMessage: Message?,
    reactions: List<Reaction>,
    attachments: List<Attachment>,
    style: MessageBubbleStyle,
    onClick: () -> Unit,
    onSwipeReply: () -> Unit,
) {
    val isOutgoing = message.direction == MessageDirection.OUTGOING
    val alignment = if (isOutgoing) Alignment.End else Alignment.Start
    val container =
        if (isOutgoing) {
            style.chatTheme.outgoingBubble(style.darkTheme)
        } else {
            style.chatTheme.incomingBubble(style.darkTheme)
        }
    val bubbleShape = groupedBubbleShape(isOutgoing = isOutgoing, position = style.groupPosition)
    val topGap =
        if (style.groupPosition == BubbleGroupPosition.MIDDLE || style.groupPosition == BubbleGroupPosition.BOTTOM) {
            GROUP_INNER_GAP_DP.dp
        } else {
            GROUP_OUTER_GAP_DP.dp
        }
    val showSender =
        !isOutgoing &&
            (style.groupPosition == BubbleGroupPosition.SINGLE || style.groupPosition == BubbleGroupPosition.TOP)
    var dragAccum by remember(message.id) { mutableFloatStateOf(0f) }

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(top = topGap)
                .pointerInput(message.id) {
                    detectHorizontalDragGestures(
                        onDragEnd = { dragAccum = 0f },
                        onDragCancel = { dragAccum = 0f },
                    ) { _, delta ->
                        dragAccum += delta
                        if (dragAccum > SWIPE_REPLY_THRESHOLD_PX) {
                            onSwipeReply()
                            dragAccum = 0f
                        }
                    }
                },
        horizontalAlignment = alignment,
    ) {
        Surface(
            color = container,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shape = bubbleShape,
            tonalElevation = 1.dp,
            modifier =
                Modifier
                    .widthIn(max = BUBBLE_MAX_WIDTH_DP.dp)
                    .combinedClickable(onClick = onClick, onLongClick = onClick),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = BirSpacing.Medium, vertical = BirSpacing.Small),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (showSender) {
                    Text(
                        text = message.senderDisplayName,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = protocolAccentColor(message.protocol),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (quotedMessage != null) {
                    QuotedReplyPreview(quotedMessage)
                }
                attachments.forEach { att ->
                    if (att.kind == AttachmentKind.VOICE || att.kind == AttachmentKind.AUDIO) {
                        VoiceNotePlayer(att)
                    } else {
                        Text(
                            text = "📎 ${att.fileName} (${att.sizeBytes} B)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (message.isRetracted) {
                    Text(
                        "Message deleted",
                        style = MaterialTheme.typography.bodySmall,
                        fontStyle = FontStyle.Italic,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else if (message.bodyText.isNotBlank()) {
                    Text(text = message.bodyText, style = MaterialTheme.typography.bodyMedium)
                }
                MessageMetaRow(message = message, isOutgoing = isOutgoing, isStarred = style.isStarred)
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

@Composable
private fun QuotedReplyPreview(quoted: Message) {
    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.55f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(modifier = Modifier.padding(horizontal = BirSpacing.Small, vertical = 4.dp)) {
            Box(
                modifier =
                    Modifier
                        .width(3.dp)
                        .height(30.dp)
                        .background(protocolAccentColor(quoted.protocol)),
            )
            Spacer(modifier = Modifier.width(BirSpacing.Small))
            Column {
                Text(
                    quoted.senderDisplayName,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = protocolAccentColor(quoted.protocol),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    quoted.bodyText,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun VoiceNotePlayer(att: Attachment) {
    var playing by remember { mutableStateOf(false) }
    val player = remember(att.localUri) { MediaPlayer() }
    DisposableEffect(att.localUri) {
        onDispose {
            runCatching {
                if (player.isPlaying) player.stop()
                player.release()
            }
        }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
        modifier = Modifier.padding(vertical = 2.dp),
    ) {
        IconButton(
            onClick = {
                runCatching {
                    if (playing) {
                        player.pause()
                        playing = false
                    } else {
                        player.reset()
                        player.setDataSource(att.localUri)
                        player.setOnCompletionListener { playing = false }
                        player.prepare()
                        player.start()
                        playing = true
                    }
                }.onFailure { playing = false }
            },
            modifier = Modifier.size(34.dp),
        ) {
            Icon(
                if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                contentDescription = if (playing) "Pause voice note" else "Play voice note",
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WAVE_BARS_DP.forEach { barH ->
                Box(
                    modifier =
                        Modifier
                            .width(3.dp)
                            .height(barH.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)),
                )
            }
        }
        Spacer(modifier = Modifier.width(BirSpacing.XSmall))
        val secs = ((att.durationMs ?: 0L) / MS_PER_SEC).coerceAtLeast(1L)
        Text("${secs}s", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun MessageMetaRow(
    message: Message,
    isOutgoing: Boolean,
    isStarred: Boolean,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = protocolIcon(message.protocol),
            contentDescription = message.protocol.displayName,
            tint = protocolAccentColor(message.protocol),
            modifier = Modifier.size(12.dp),
        )
        Spacer(modifier = Modifier.width(3.dp))
        if (isStarred) {
            Icon(
                Icons.Outlined.Star,
                contentDescription = "Starred",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(12.dp),
            )
            Spacer(modifier = Modifier.width(3.dp))
        }
        if (message.isEdited) {
            Text(
                "edited · ",
                style = MaterialTheme.typography.labelSmall,
                fontStyle = FontStyle.Italic,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = formatRelativeTime(message.timestampMs),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
        )
        if (isOutgoing) {
            Spacer(modifier = Modifier.width(3.dp))
            MessageStatusTicks(message.status)
        }
    }
}

internal data class MessageActionCallbacks(
    val onDismiss: () -> Unit,
    val onReply: () -> Unit,
    val onCopy: () -> Unit,
    val onForward: () -> Unit,
    val onToggleStar: () -> Unit,
    val onInfo: () -> Unit,
    val onReact: (String) -> Unit,
    val onEdit: () -> Unit,
    val onRetract: () -> Unit,
)

private fun groupedBubbleShape(
    isOutgoing: Boolean,
    position: BubbleGroupPosition,
): RoundedCornerShape {
    val large = BUBBLE_LARGE_DP.dp
    val small = BUBBLE_SMALL_DP.dp
    return when {
        position == BubbleGroupPosition.SINGLE -> RoundedCornerShape(large)
        isOutgoing && position == BubbleGroupPosition.TOP -> RoundedCornerShape(large, large, small, large)
        isOutgoing && position == BubbleGroupPosition.MIDDLE -> RoundedCornerShape(large, small, small, large)
        isOutgoing -> RoundedCornerShape(large, small, large, large)
        position == BubbleGroupPosition.TOP -> RoundedCornerShape(large, large, large, small)
        position == BubbleGroupPosition.MIDDLE -> RoundedCornerShape(small, large, large, small)
        else -> RoundedCornerShape(small, large, large, large)
    }
}

@Composable
internal fun MessageActionDialog(
    message: Message,
    isStarred: Boolean,
    actions: MessageActionCallbacks,
) {
    val isOutgoing = message.direction == MessageDirection.OUTGOING
    Dialog(onDismissRequest = actions.onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(
                shape = RoundedCornerShape(REACTION_PILL_DP.dp),
                shadowElevation = 4.dp,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = BirSpacing.Small, vertical = BirSpacing.XSmall),
                    horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    QUICK_ACTION_REACTIONS.forEach { emoji ->
                        Box(
                            modifier =
                                Modifier
                                    .clip(CircleShape)
                                    .clickable { actions.onReact(emoji) }
                                    .padding(horizontal = REACTION_PAD_DP.dp, vertical = BirSpacing.XSmall),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(emoji, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(BirSpacing.Small))
            Surface(
                shape = RoundedCornerShape(ACTION_CARD_RADIUS_DP.dp),
                shadowElevation = 4.dp,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(vertical = BirSpacing.XSmall)) {
                    MessageActionRow(Icons.AutoMirrored.Outlined.Reply, "Reply", onClick = actions.onReply)
                    MessageActionRow(Icons.Outlined.ContentCopy, "Copy text", onClick = actions.onCopy)
                    MessageActionRow(Icons.AutoMirrored.Outlined.Forward, "Forward", onClick = actions.onForward)
                    MessageActionRow(
                        if (isStarred) Icons.Outlined.Star else Icons.Outlined.StarOutline,
                        if (isStarred) "Unstar message" else "Star message",
                        onClick = actions.onToggleStar,
                    )
                    MessageActionRow(Icons.Outlined.Info, "Message info", onClick = actions.onInfo)
                    if (isOutgoing && !message.isRetracted) {
                        HorizontalDivider(modifier = Modifier.padding(vertical = BirSpacing.XSmall))
                        MessageActionRow(Icons.Outlined.Edit, "Edit message", onClick = actions.onEdit)
                        MessageActionRow(
                            Icons.Outlined.DeleteOutline,
                            "Delete / retract",
                            tint = MaterialTheme.colorScheme.error,
                            onClick = actions.onRetract,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageActionRow(
    icon: ImageVector,
    label: String,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = BirSpacing.Large, vertical = BirSpacing.Medium),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(BirSpacing.Large),
    ) {
        Icon(icon, contentDescription = null, tint = tint)
        Text(
            text = label,
            color = tint,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun MessageInfoDialog(
    message: Message,
    onDismiss: () -> Unit,
) {
    val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(message.timestampMs))
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Message info") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(BirSpacing.Small)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
                ) {
                    ProtocolIconBadge(message.protocol, size = 24.dp)
                    Text(protocolShortName(message.protocol), fontWeight = FontWeight.SemiBold)
                    EncryptionBadge(message.encryptionLevel)
                }
                Text("Security: ${message.encryptionLevel.label}")
                Text("Status: ${message.status.name}")
                Text("Sent at: $ts")
                Text("ID: ${message.nativeMessageId}", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } },
    )
}

@Composable
internal fun ForwardMessageDialog(
    conversations: List<Conversation>,
    onDismiss: () -> Unit,
    onSelect: (Conversation) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Forward to…") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall)) {
                if (conversations.isEmpty()) {
                    Text("No conversations available.")
                } else {
                    conversations.take(MAX_FORWARD_TARGETS).forEach { conv ->
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelect(conv) }
                                    .padding(vertical = BirSpacing.Small),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
                        ) {
                            ProtocolIconBadge(conv.protocol, size = 24.dp)
                            Text(conv.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChatThemeDialog(
    selectedThemeId: String,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Chat theme") },
        text = {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
                verticalArrangement = Arrangement.spacedBy(BirSpacing.Small),
            ) {
                ChatThemePreset.entries.forEach { preset ->
                    FilterChip(
                        selected = preset.name == selectedThemeId,
                        onClick = { onSelect(preset.name) },
                        leadingIcon = {
                            Box(
                                modifier =
                                    Modifier
                                        .size(14.dp)
                                        .clip(CircleShape)
                                        .background(preset.previewColor),
                            )
                        },
                        label = { Text(preset.displayName, maxLines = 1, softWrap = false) },
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DisappearingTimerDialog(
    currentSeconds: Long,
    onDismiss: () -> Unit,
    onSelect: (Long) -> Unit,
) {
    val options =
        listOf(
            0L to "Off",
            DAY_SECONDS to "24 hours",
            WEEK_SECONDS to "7 days",
            NINETY_DAYS_SECONDS to "90 days",
        )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Disappearing messages") },
        text = {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
                verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
            ) {
                options.forEach { (secs, label) ->
                    FilterChip(
                        selected = currentSeconds == secs,
                        onClick = { onSelect(secs) },
                        label = { Text(label, maxLines = 1, softWrap = false) },
                    )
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
                    Text("${protocolShortName(conversation.protocol)} protocol tools")
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

private const val ONE_HOUR_MS = 3_600_000L
private const val EIGHT_HOURS_MS = 8 * ONE_HOUR_MS
private const val DAY_SECONDS = 86_400L
private const val WEEK_SECONDS = 7 * DAY_SECONDS
private const val NINETY_DAYS_SECONDS = 90 * DAY_SECONDS
private const val MS_PER_SEC = 1000L
private const val BUBBLE_MAX_WIDTH_DP = 300
private const val BUBBLE_LARGE_DP = 16
private const val BUBBLE_SMALL_DP = 6
private const val GROUP_INNER_GAP_DP = 2
private const val GROUP_OUTER_GAP_DP = 8
private const val REACTION_PILL_DP = 32
private const val REACTION_PAD_DP = 6
private const val ACTION_CARD_RADIUS_DP = 18
private const val SWIPE_REPLY_THRESHOLD_PX = 56f
private const val MAX_FORWARD_TARGETS = 12
private val WAVE_BARS_DP = listOf(8, 16, 12, 22, 14, 18, 10, 20, 12, 16, 8, 14)
private val QUICK_ACTION_REACTIONS = listOf("👍", "❤️", "😂", "😮", "😢", "🙏")
