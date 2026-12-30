package dev.yomochi.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

private val light = lightColorScheme(
    primary = Color(0xFF0C7A5A), onPrimary = Color.White, primaryContainer = Color(0xFFB9EDD8), onPrimaryContainer = Color(0xFF00392A),
    inversePrimary = Color(0xFF3DBE97),
    secondary = Color(0xFF4C6358), onSecondary = Color.White, secondaryContainer = Color(0xFFCEE9DB), onSecondaryContainer = Color(0xFF0C2F22),
    tertiary = Color(0xFF8A5A00), onTertiary = Color.White, tertiaryContainer = Color(0xFFFFDEA6), onTertiaryContainer = Color(0xFF2C1A00),
    background = Color(0xFFF1F4F1), onBackground = Color(0xFF171D1A), surface = Color(0xFFF1F4F1), onSurface = Color(0xFF171D1A),
    surfaceVariant = Color(0xFFDBE5DE), onSurfaceVariant = Color(0xFF55605A), surfaceTint = Color(0xFF0C7A5A),
    inverseSurface = Color(0xFF2C322F), inverseOnSurface = Color(0xFFECF2EE),
    outline = Color(0xFF6F7973), outlineVariant = Color(0xFFCAD3CD),
    surfaceBright = Color(0xFFFAFDFA), surfaceDim = Color(0xFFD5DBD7), surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF7FAF7), surfaceContainer = Color(0xFFEBF0EC), surfaceContainerHigh = Color(0xFFE5EBE7),
    surfaceContainerHighest = Color(0xFFDFE6E1),
)

private val dark = darkColorScheme(
    primary = Color(0xFF35B48E), onPrimary = Color(0xFF00291D), primaryContainer = Color(0xFF0C5540), onPrimaryContainer = Color(0xFFB9EDD8),
    inversePrimary = Color(0xFF0C7A5A),
    secondary = Color(0xFFB2CCBF), onSecondary = Color(0xFF1E352B), secondaryContainer = Color(0xFF2B4B3E), onSecondaryContainer = Color(0xFFCEE9DB),
    tertiary = Color(0xFFF5BD59), onTertiary = Color(0xFF442B00), tertiaryContainer = Color(0xFF624000), onTertiaryContainer = Color(0xFFFFDEA6),
    background = Color(0xFF0E1512), onBackground = Color(0xFFDEE4E0), surface = Color(0xFF0E1512), onSurface = Color(0xFFDEE4E0),
    surfaceVariant = Color(0xFF3F4944), onSurfaceVariant = Color(0xFFA9B5AE), surfaceTint = Color(0xFF35B48E),
    inverseSurface = Color(0xFFDEE4E0), inverseOnSurface = Color(0xFF2C322F),
    outline = Color(0xFF88938C), outlineVariant = Color(0xFF3F4944),
    surfaceBright = Color(0xFF343B37), surfaceDim = Color(0xFF0E1512), surfaceContainerLowest = Color(0xFF09100D),
    surfaceContainerLow = Color(0xFF161D1A), surfaceContainer = Color(0xFF1B231F), surfaceContainerHigh = Color(0xFF252D29),
    surfaceContainerHighest = Color(0xFF303834),
)

/** Cards and list rows, a step brighter than what they're on. */
val ColorScheme.card get() = if (background.luminance() > 0.5f) surfaceContainerLowest else surfaceContainer

@Composable
fun YomochiTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) dark else light, content = content)
}
