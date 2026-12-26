package com.birmessenger.core.designsystem

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChangeHistory
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.HeadsetMic
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.PhoneInTalk
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.birmessenger.core.model.MessageStatus
import com.birmessenger.core.model.ProtocolType
import com.birmessenger.core.model.SecurityLevel
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val IDENTITY_PALETTE =
    listOf(
        Color(0xFF1A5E63),
        Color(0xFF3E6990),
        Color(0xFF6B4E71),
        Color(0xFF8C5346),
        Color(0xFF456D4C),
        Color(0xFF7A6331),
    )

fun protocolAccentColor(protocol: ProtocolType): Color =
    when (protocol) {
        ProtocolType.MATRIX -> Color(0xFF0DBD8B)
        ProtocolType.XMPP -> Color(0xFF2B6CB0)
        ProtocolType.IRC -> Color(0xFF805AD5)
        ProtocolType.DELTA_CHAT -> Color(0xFF3182CE)
        ProtocolType.EMAIL -> Color(0xFFC05621)
        ProtocolType.SIP -> Color(0xFF2F855A)
        ProtocolType.SMS -> Color(0xFFB7791F)
        ProtocolType.MUMBLE -> Color(0xFFB83280)
    }

fun protocolIcon(protocol: ProtocolType): ImageVector =
    when (protocol) {
        ProtocolType.MATRIX -> Icons.Outlined.GridView
        ProtocolType.XMPP -> Icons.Outlined.Hub
        ProtocolType.IRC -> Icons.Outlined.Tag
        ProtocolType.DELTA_CHAT -> Icons.Outlined.ChangeHistory
        ProtocolType.EMAIL -> Icons.Outlined.MailOutline
        ProtocolType.SIP -> Icons.Outlined.PhoneInTalk
        ProtocolType.SMS -> Icons.Outlined.Sms
        ProtocolType.MUMBLE -> Icons.Outlined.HeadsetMic
    }

fun protocolShortName(protocol: ProtocolType): String =
    when (protocol) {
        ProtocolType.MATRIX -> "Matrix"
        ProtocolType.XMPP -> "XMPP"
        ProtocolType.IRC -> "IRC"
        ProtocolType.DELTA_CHAT -> "Delta"
        ProtocolType.EMAIL -> "Email"
        ProtocolType.SIP -> "SIP"
        ProtocolType.SMS -> "SMS"
        ProtocolType.MUMBLE -> "Mumble"
    }

enum class ChatThemePreset(
    val displayName: String,
    val previewColor: Color,
    private val lightBg: Color,
    private val darkBg: Color,
    private val lightOut: Color,
    private val darkOut: Color,
    private val lightIn: Color,
    private val darkIn: Color,
) {
    TEAL(
        displayName = "Bir Teal",
        previewColor = Color(0xFF146B6E),
        lightBg = Color(0xFFEDF4F4),
        darkBg = Color(0xFF0B1314),
        lightOut = Color(0xFFD0F0EE),
        darkOut = Color(0xFF0C4F4C),
        lightIn = Color(0xFFFFFFFF),
        darkIn = Color(0xFF1C292A),
    ),
    WHATSAPP_GREEN(
        displayName = "Classic Green",
        previewColor = Color(0xFF008069),
        lightBg = Color(0xFFEFEAE2),
        darkBg = Color(0xFF0B141A),
        lightOut = Color(0xFFD9FDD3),
        darkOut = Color(0xFF005C4B),
        lightIn = Color(0xFFFFFFFF),
        darkIn = Color(0xFF202C33),
    ),
    OCEAN(
        displayName = "Ocean Blue",
        previewColor = Color(0xFF2B6CB0),
        lightBg = Color(0xFFEBF2F9),
        darkBg = Color(0xFF0C1520),
        lightOut = Color(0xFFCCE5FF),
        darkOut = Color(0xFF1B4B72),
        lightIn = Color(0xFFFFFFFF),
        darkIn = Color(0xFF1E2936),
    ),
    ROSE(
        displayName = "Soft Rose",
        previewColor = Color(0xFFB83280),
        lightBg = Color(0xFFF9EEF4),
        darkBg = Color(0xFF180F14),
        lightOut = Color(0xFFFAD8E8),
        darkOut = Color(0xFF5D2143),
        lightIn = Color(0xFFFFFFFF),
        darkIn = Color(0xFF2C1F27),
    ),
    AMBER(
        displayName = "Warm Amber",
        previewColor = Color(0xFFB7791F),
        lightBg = Color(0xFFF8F3E8),
        darkBg = Color(0xFF17130C),
        lightOut = Color(0xFFFCEAC2),
        darkOut = Color(0xFF594214),
        lightIn = Color(0xFFFFFFFF),
        darkIn = Color(0xFF2B2418),
    ),
    MINIMAL(
        displayName = "Minimal Gray",
        previewColor = Color(0xFF52606D),
        lightBg = Color(0xFFF2F4F7),
        darkBg = Color(0xFF111315),
        lightOut = Color(0xFFE2E8F0),
        darkOut = Color(0xFF2D3748),
        lightIn = Color(0xFFFFFFFF),
        darkIn = Color(0xFF1E2227),
    ),
    ;

    fun chatBackground(dark: Boolean): Color = if (dark) darkBg else lightBg

    fun outgoingBubble(dark: Boolean): Color = if (dark) darkOut else lightOut

    fun incomingBubble(dark: Boolean): Color = if (dark) darkIn else lightIn

    companion object {
        fun fromId(id: String?): ChatThemePreset = entries.firstOrNull { it.name == id } ?: TEAL
    }
}

fun formatRelativeTime(
    timestampMs: Long,
    nowMs: Long = System.currentTimeMillis(),
): String {
    if (timestampMs <= 0L) return ""
    val target = Calendar.getInstance().apply { timeInMillis = timestampMs }
    val today = Calendar.getInstance().apply { timeInMillis = nowMs }
    val sameYear = target.get(Calendar.YEAR) == today.get(Calendar.YEAR)
    val sameDay = sameYear && target.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR)
    val yesterday = Calendar.getInstance().apply { timeInMillis = nowMs - DAY_MS }
    val isYesterday =
        target.get(Calendar.YEAR) == yesterday.get(Calendar.YEAR) &&
            target.get(Calendar.DAY_OF_YEAR) == yesterday.get(Calendar.DAY_OF_YEAR)
    return when {
        sameDay -> SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestampMs))
        isYesterday -> "Yesterday"
        sameYear -> SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(timestampMs))
        else -> SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(timestampMs))
    }
}

fun formatDateHeader(
    timestampMs: Long,
    nowMs: Long = System.currentTimeMillis(),
): String {
    val target = Calendar.getInstance().apply { timeInMillis = timestampMs }
    val today = Calendar.getInstance().apply { timeInMillis = nowMs }
    val sameDay =
        target.get(Calendar.YEAR) == today.get(Calendar.YEAR) &&
            target.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR)
    val yesterday = Calendar.getInstance().apply { timeInMillis = nowMs - DAY_MS }
    val isYesterday =
        target.get(Calendar.YEAR) == yesterday.get(Calendar.YEAR) &&
            target.get(Calendar.DAY_OF_YEAR) == yesterday.get(Calendar.DAY_OF_YEAR)
    return when {
        sameDay -> "Today"
        isYesterday -> "Yesterday"
        else -> SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(timestampMs))
    }
}

@Composable
fun BirLogoMark(
    size: Dp = 56.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val bgBrush =
            Brush.linearGradient(
                colors = listOf(Color(0xFF0B3D46), Color(0xFF146B6E), Color(0xFF1B998B)),
                start = Offset.Zero,
                end = Offset(w, h),
            )
        drawRoundRect(
            brush = bgBrush,
            cornerRadius = CornerRadius(w * 0.24f, h * 0.24f),
        )
        // Minimalist rounded chat bubble
        val bx = w * 0.18f
        val by = h * 0.20f
        val bw = w * 0.64f
        val bh = h * 0.48f
        drawRoundRect(
            color = Color.White,
            topLeft = Offset(bx, by),
            size = Size(bw, bh),
            cornerRadius = CornerRadius(w * 0.14f, h * 0.14f),
        )
        val tail =
            Path().apply {
                moveTo(w * 0.28f, by + bh * 0.85f)
                lineTo(w * 0.24f, h * 0.81f)
                lineTo(w * 0.46f, by + bh * 0.92f)
                close()
            }
        drawPath(path = tail, color = Color.White)
        // 3 protocol nodes converging into 1 unified center core
        val center = Offset(w * 0.50f, h * 0.45f)
        val p1 = Offset(w * 0.35f, h * 0.35f)
        val p2 = Offset(w * 0.65f, h * 0.35f)
        val p3 = Offset(w * 0.50f, h * 0.57f)
        val strokeW = w * 0.036f
        val lineColor = Color(0xFF146B6E)
        drawLine(lineColor, p1, center, strokeWidth = strokeW, cap = StrokeCap.Round)
        drawLine(lineColor, p2, center, strokeWidth = strokeW, cap = StrokeCap.Round)
        drawLine(lineColor, p3, center, strokeWidth = strokeW, cap = StrokeCap.Round)
        val nodeR = w * 0.044f
        drawCircle(Color(0xFF1B998B), radius = nodeR, center = p1)
        drawCircle(Color(0xFF1B998B), radius = nodeR, center = p2)
        drawCircle(Color(0xFF1B998B), radius = nodeR, center = p3)
        drawCircle(Color(0xFF0B3D46), radius = w * 0.062f, center = center)
    }
}

@Composable
fun IdentityAvatar(
    displayName: String,
    colorSeed: Int,
    size: Dp = 40.dp,
    modifier: Modifier = Modifier,
) {
    val bg = IDENTITY_PALETTE[Math.floorMod(colorSeed, IDENTITY_PALETTE.size)]
    val initials =
        displayName
            .trim()
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
            .take(2)
            .joinToString("") { it.first().uppercase() }
            .ifEmpty { "?" }

    Box(
        modifier =
            modifier
                .size(size)
                .clip(CircleShape)
                .background(bg)
                .semantics { contentDescription = "Identity $displayName" },
        contentAlignment = Alignment.Center,
    ) {
        val density = LocalDensity.current
        val clampedDensity = Density(density.density, fontScale = density.fontScale.coerceAtMost(MAX_AVATAR_FONT_SCALE))
        CompositionLocalProvider(LocalDensity provides clampedDensity) {
            Text(
                text = initials,
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
fun ProtocolIconBadge(
    protocol: ProtocolType,
    size: Dp = 18.dp,
    modifier: Modifier = Modifier,
) {
    val accent = protocolAccentColor(protocol)
    Box(
        modifier =
            modifier
                .size(size)
                .clip(CircleShape)
                .background(accent)
                .border(1.5.dp, MaterialTheme.colorScheme.surface, CircleShape)
                .semantics { contentDescription = "${protocol.displayName} icon" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = protocolIcon(protocol),
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(size * 0.62f),
        )
    }
}

@Composable
fun AvatarWithProtocolBadge(
    displayName: String,
    colorSeed: Int,
    protocol: ProtocolType?,
    size: Dp = 48.dp,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.size(size)) {
        IdentityAvatar(
            displayName = displayName,
            colorSeed = colorSeed,
            size = size,
        )
        if (protocol != null) {
            ProtocolIconBadge(
                protocol = protocol,
                size = (size * 0.42f).coerceIn(16.dp, 22.dp),
                modifier = Modifier.align(Alignment.BottomEnd),
            )
        }
    }
}

@Composable
fun ProtocolBadge(
    protocol: ProtocolType,
    modifier: Modifier = Modifier,
    showName: Boolean = false,
) {
    val accent = protocolAccentColor(protocol)
    Surface(
        modifier = modifier.semantics { contentDescription = "${protocol.displayName} protocol" },
        color = accent.copy(alpha = 0.14f),
        shape = RoundedCornerShape(6.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(
                imageVector = protocolIcon(protocol),
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(12.dp),
            )
            Text(
                text = if (showName) protocolShortName(protocol) else protocol.badgeCode,
                color = accent,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
fun MessageStatusTicks(
    status: MessageStatus,
    modifier: Modifier = Modifier,
) {
    val (icon, tint, desc) =
        when (status) {
            MessageStatus.SENDING ->
                Triple(Icons.Outlined.Schedule, MaterialTheme.colorScheme.onSurfaceVariant, "Sending")
            MessageStatus.SENT ->
                Triple(Icons.Outlined.Check, MaterialTheme.colorScheme.onSurfaceVariant, "Sent")
            MessageStatus.DELIVERED ->
                Triple(Icons.Outlined.DoneAll, MaterialTheme.colorScheme.onSurfaceVariant, "Delivered")
            MessageStatus.READ ->
                Triple(Icons.Outlined.DoneAll, Color(0xFF34B7F1), "Read")
            MessageStatus.FAILED ->
                Triple(Icons.Outlined.ErrorOutline, MaterialTheme.colorScheme.error, "Failed")
        }
    Icon(
        imageVector = icon,
        contentDescription = desc,
        tint = tint,
        modifier = modifier.size(15.dp),
    )
}

@Composable
fun EncryptionBadge(
    level: SecurityLevel,
    modifier: Modifier = Modifier,
) {
    val (icon, tint) =
        when (level) {
            SecurityLevel.E2EE_VERIFIED -> Icons.Outlined.VerifiedUser to Color(0xFF2E7D32)
            SecurityLevel.E2EE_UNVERIFIED -> Icons.Outlined.Lock to MaterialTheme.colorScheme.primary
            SecurityLevel.TRANSPORT_TLS -> Icons.Outlined.Shield to MaterialTheme.colorScheme.secondary
            SecurityLevel.PLAINTEXT -> Icons.Outlined.LockOpen to MaterialTheme.colorScheme.error
        }
    Icon(
        imageVector = icon,
        contentDescription = level.label,
        tint = tint,
        modifier = modifier.size(16.dp),
    )
}

@Composable
fun OfflineStatusBanner(
    text: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.secondaryContainer,
        onClick = { onClick?.invoke() },
        enabled = onClick != null,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = BirSpacing.Large, vertical = BirSpacing.Small),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
        ) {
            Icon(
                imageVector = Icons.Outlined.WarningAmber,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
fun EmptyStateCard(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                contentColor = MaterialTheme.colorScheme.onSurface,
            ),
    ) {
        Column(
            modifier = Modifier.padding(BirSpacing.XLarge),
            verticalArrangement = Arrangement.spacedBy(BirSpacing.Small),
            horizontalAlignment = Alignment.Start,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (action != null) {
                Spacer(modifier = Modifier.height(BirSpacing.Small))
                action()
            }
        }
    }
}

@Composable
fun SkeletonConversationList(
    count: Int = 5,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "skeleton")
    val alpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.75f,
        animationSpec =
            infiniteRepeatable(
                animation = tween(durationMillis = 850),
                repeatMode = RepeatMode.Reverse,
            ),
        label = "skeleton_alpha",
    )
    val barColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = alpha)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(BirSpacing.Medium),
    ) {
        repeat(count) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = BirSpacing.Large, vertical = BirSpacing.XSmall),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier =
                        Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(barColor),
                )
                Spacer(modifier = Modifier.width(BirSpacing.Medium))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(BirSpacing.Small),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth(0.55f)
                                .height(14.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(barColor),
                    )
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth(0.85f)
                                .height(12.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(barColor),
                    )
                }
            }
        }
    }
}

private const val MAX_AVATAR_FONT_SCALE = 1.2f
private const val DAY_MS = 24L * 60L * 60L * 1000L
