package app.versecards.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val Accent = Color(0xFFFFB45C)
private val AccentDark = Color(0xFF8A4B00)

private val DarkColors = darkColorScheme(
    primary = Accent,
    onPrimary = Color(0xFF2B1700),
    primaryContainer = Color(0xFF4A2C00),
    onPrimaryContainer = Color(0xFFFFDDB8),
    secondary = Color(0xFFD8C4B0),
    onSecondary = Color(0xFF3A2E22),
    secondaryContainer = Color(0xFF4A3B2C),
    onSecondaryContainer = Color(0xFFF6DEC6),
    tertiary = Color(0xFFB9CFA8),
    background = Color(0xFF121113),
    onBackground = Color(0xFFEDE6E1),
    surface = Color(0xFF121113),
    onSurface = Color(0xFFEDE6E1),
    surfaceVariant = Color(0xFF2A2729),
    onSurfaceVariant = Color(0xFFCFC5BD),
    surfaceContainer = Color(0xFF1D1B1D),
    surfaceContainerHigh = Color(0xFF262326),
    surfaceContainerHighest = Color(0xFF312D30),
    surfaceContainerLow = Color(0xFF191719),
    outline = Color(0xFF9A8F87),
    outlineVariant = Color(0xFF4E453E),
    surfaceContainerLowest = Color(0xFF0D0C0D),
    error = Color(0xFFFFB4AB),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
)

private val LightColors = lightColorScheme(
    primary = AccentDark,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDDB8),
    onPrimaryContainer = Color(0xFF2B1700),
    secondary = Color(0xFF735A42),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFF3E0CC),
    onSecondaryContainer = Color(0xFF2A1A0B),
    tertiary = Color(0xFF52643F),
    background = Color(0xFFFFFBF8),
    onBackground = Color(0xFF201A16),
    surface = Color(0xFFFFFBF8),
    onSurface = Color(0xFF201A16),
    surfaceVariant = Color(0xFFF1E4D9),
    onSurfaceVariant = Color(0xFF51443A),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFBF3EE),
    surfaceContainer = Color(0xFFF6EDE7),
    surfaceContainerHigh = Color(0xFFF0E7E1),
    surfaceContainerHighest = Color(0xFFEAE1DB),
    outline = Color(0xFF84746A),
    outlineVariant = Color(0xFFD7C3B6),
)

private val AppTypography = Typography().let { t ->
    t.copy(
        headlineSmall = t.headlineSmall.copy(fontWeight = FontWeight.Bold),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.Bold),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, letterSpacing = 0.1.sp),
    )
}

@Composable
fun VerseCardsTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = AppTypography,
        content = content,
    )
}
