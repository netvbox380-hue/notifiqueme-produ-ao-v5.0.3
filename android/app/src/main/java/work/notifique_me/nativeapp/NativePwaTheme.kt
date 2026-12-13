package work.notifique_me.nativeapp

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape

private val PwaBlack = Color(0xFF000000)
private val PwaCard = Color(0xFF262626)
private val PwaPrimary = Color(0xFFFF3A2D)
private val PwaPrimaryHover = Color(0xFFFF665B)
private val PwaMuted = Color(0xFF404040)
private val PwaMutedText = Color(0xFFA6A6A6)
private val PwaBorder = Color(0xFF333333)
private val PwaWhite = Color(0xFFFFFFFF)

internal val NotifiqueMePwaColorScheme = darkColorScheme(
    primary = PwaPrimary,
    onPrimary = PwaWhite,
    primaryContainer = PwaPrimary,
    onPrimaryContainer = PwaWhite,
    secondary = PwaPrimaryHover,
    onSecondary = PwaWhite,
    background = PwaBlack,
    onBackground = PwaWhite,
    surface = PwaBlack,
    onSurface = PwaWhite,
    surfaceVariant = PwaCard,
    onSurfaceVariant = Color(0xFFE0E0E0),
    outline = PwaBorder,
    outlineVariant = PwaMuted,
    error = PwaPrimary,
    onError = PwaWhite,
)

private val PwaTypography = Typography().let { base ->
    base.copy(
        headlineLarge = base.headlineLarge.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold),
        headlineMedium = base.headlineMedium.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold),
        headlineSmall = base.headlineSmall.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold),
        titleLarge = base.titleLarge.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold),
        titleMedium = base.titleMedium.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold),
    )
}

@Composable
internal fun NotifiqueMePwaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = NotifiqueMePwaColorScheme,
        typography = PwaTypography,
        shapes = Shapes(
            extraSmall = RoundedCornerShape(0.dp),
            small = RoundedCornerShape(0.dp),
            medium = RoundedCornerShape(0.dp),
            large = RoundedCornerShape(0.dp),
            extraLarge = RoundedCornerShape(0.dp),
        ),
        content = content,
    )
}
