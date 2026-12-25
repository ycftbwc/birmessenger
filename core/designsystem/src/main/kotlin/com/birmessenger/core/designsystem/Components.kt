package com.birmessenger.core.designsystem

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Shield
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.birmessenger.core.model.ProtocolType
import com.birmessenger.core.model.SecurityLevel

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
fun ProtocolBadge(
    protocol: ProtocolType,
    modifier: Modifier = Modifier,
) {
    val accent = protocolAccentColor(protocol)
    Surface(
        modifier = modifier.semantics { contentDescription = "${protocol.displayName} protocol" },
        color = accent.copy(alpha = 0.16f),
        shape = RoundedCornerShape(6.dp),
    ) {
        Text(
            text = protocol.badgeCode,
            color = accent,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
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
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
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
