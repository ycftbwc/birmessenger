package com.birmessenger.core.designsystem

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

object BirSpacing {
    val XSmall = 4.dp
    val Small = 8.dp
    val Medium = 12.dp
    val Large = 16.dp
    val XLarge = 24.dp
    val XXLarge = 32.dp
    val MinTouchTarget = 48.dp
}

private val BirLightColors =
    lightColorScheme(
        primary = Color(0xFF1A5E63),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFB5EBF0),
        onPrimaryContainer = Color(0xFF002022),
        secondary = Color(0xFF4A6365),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFCCE8EA),
        onSecondaryContainer = Color(0xFF051F21),
        tertiary = Color(0xFF4F5E7D),
        background = Color(0xFFF6FAFA),
        onBackground = Color(0xFF171D1E),
        surface = Color(0xFFF6FAFA),
        onSurface = Color(0xFF171D1E),
        surfaceContainer = Color(0xFFEEF5F5),
        surfaceContainerHigh = Color(0xFFE7F0F0),
        surfaceVariant = Color(0xFFDAE5E5),
        onSurfaceVariant = Color(0xFF3F4949),
        error = Color(0xFFBA1A1A),
    )

private val BirDarkColors =
    darkColorScheme(
        primary = Color(0xFF83D2DA),
        onPrimary = Color(0xFF00363A),
        primaryContainer = Color(0xFF004F54),
        onPrimaryContainer = Color(0xFFB5EBF0),
        secondary = Color(0xFFB0CCCE),
        onSecondary = Color(0xFF1B3437),
        secondaryContainer = Color(0xFF324B4D),
        onSecondaryContainer = Color(0xFFCCE8EA),
        tertiary = Color(0xFFB7C7EA),
        background = Color(0xFF0E1415),
        onBackground = Color(0xFFE2EAEB),
        surface = Color(0xFF0E1415),
        onSurface = Color(0xFFE2EAEB),
        surfaceContainer = Color(0xFF182223),
        surfaceContainerHigh = Color(0xFF1F2A2B),
        surfaceVariant = Color(0xFF3F4949),
        onSurfaceVariant = Color(0xFFBEC9C9),
        error = Color(0xFFFFB4AB),
    )

@Composable
fun BirMessengerTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme =
        when {
            dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            }
            darkTheme -> BirDarkColors
            else -> BirLightColors
        }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography(),
        content = {
            CompositionLocalProvider(LocalContentColor provides colorScheme.onSurface) {
                content()
            }
        },
    )
}
