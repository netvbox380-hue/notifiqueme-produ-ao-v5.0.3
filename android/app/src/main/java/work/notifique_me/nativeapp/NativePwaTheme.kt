package work.notifique_me.nativeapp

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Material colour scheme derived from the PWA CSS variables (Pwa object).
 * Keeping this mapping central guarantees that every Material component
 * (dialogs, text fields, progress indicators) uses the same palette.
 */
internal val NotifiqueMePwaColorScheme = darkColorScheme(
    primary = Pwa.Primary,
    onPrimary = Pwa.Foreground,
    primaryContainer = Pwa.Primary,
    onPrimaryContainer = Pwa.Foreground,
    secondary = Pwa.PrimaryHover,
    onSecondary = Pwa.Foreground,
    secondaryContainer = Pwa.Secondary,
    onSecondaryContainer = Pwa.SecondaryForeground,
    background = Pwa.Background,
    onBackground = Pwa.Foreground,
    surface = Pwa.Background,
    onSurface = Pwa.Foreground,
    surfaceVariant = Pwa.Card,
    onSurfaceVariant = Pwa.Foreground,
    outline = Pwa.Border,
    outlineVariant = Pwa.Muted,
    error = Pwa.Primary,
    onError = Pwa.Foreground,
)

private val PwaTypography = Typography(
    headlineLarge = TextStyle(fontFamily = Pwa.Mono, fontWeight = FontWeight.Bold, fontSize = 36.sp, lineHeight = 40.sp),
    headlineMedium = TextStyle(fontFamily = Pwa.Mono, fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 36.sp),
    headlineSmall = TextStyle(fontFamily = Pwa.Mono, fontWeight = FontWeight.Bold, fontSize = 24.sp, lineHeight = 30.sp),
    titleLarge = TextStyle(fontFamily = Pwa.Mono, fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 26.sp),
    titleMedium = TextStyle(fontFamily = Pwa.Mono, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 22.sp),
    titleSmall = TextStyle(fontFamily = Pwa.Sans, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontFamily = Pwa.Sans, fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontFamily = Pwa.Sans, fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontFamily = Pwa.Sans, fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontFamily = Pwa.Sans, fontWeight = FontWeight.Medium, fontSize = 14.sp),
    labelMedium = TextStyle(fontFamily = Pwa.Sans, fontWeight = FontWeight.Medium, fontSize = 12.sp),
    labelSmall = TextStyle(fontFamily = Pwa.Sans, fontWeight = FontWeight.Medium, fontSize = 11.sp),
)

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
