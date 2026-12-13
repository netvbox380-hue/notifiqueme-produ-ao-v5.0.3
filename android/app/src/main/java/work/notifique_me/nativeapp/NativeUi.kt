@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package work.notifique_me.nativeapp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Design tokens copied from the PWA stylesheet (client/src/index.css, tailwind.css).
 * Every value here maps to a CSS variable or Tailwind utility used by the PWA.
 */
/** Square shape (CSS border-radius: 0). Compose 1.7 has no RectangleShape symbol. */
internal val PwaRect: androidx.compose.ui.graphics.Shape = androidx.compose.foundation.shape.RoundedCornerShape(0.dp)

internal object Pwa {
    // --background: oklch(0 0 0)
    val Background = Color(0xFF000000)
    // --foreground: oklch(1 0 0)
    val Foreground = Color(0xFFFFFFFF)
    // --card: oklch(0.15 0 0)
    val Card = Color(0xFF262626)
    // --border / --input: oklch(0.2 0 0)
    val Border = Color(0xFF333333)
    // --primary / --destructive / --ring: oklch(0.55 0.22 25)
    val Primary = Color(0xFFFF3A2D)
    val PrimaryHover = Color(0xFFFF665B)
    // --secondary: oklch(0.2 0 0)
    val Secondary = Color(0xFF333333)
    val SecondaryForeground = Color(0xFFD9D9D9)
    // --muted: oklch(0.25 0 0)
    val Muted = Color(0xFF404040)
    // --muted-foreground: oklch(0.65 0 0)
    val MutedForeground = Color(0xFFA6A6A6)
    // --sidebar: oklch(0.05 0 0)
    val Sidebar = Color(0xFF0D0D0D)
    // --sidebar-accent: oklch(0.15 0 0)
    val SidebarAccent = Color(0xFF262626)
    // chart-2 (green) and chart-3 (yellow) used by metric cards
    val Green = Color(0xFF00FF41)
    val Yellow = Color(0xFFFFD700)
    val Cyan = Color(0xFF7C5CFF)

    val Mono: FontFamily = FontFamily(
        androidx.compose.ui.text.font.Font(R.font.jetbrains_mono_regular, FontWeight.Normal),
        androidx.compose.ui.text.font.Font(R.font.jetbrains_mono_medium, FontWeight.Medium),
        androidx.compose.ui.text.font.Font(R.font.jetbrains_mono_bold, FontWeight.Bold),
    )

    val Sans: FontFamily = FontFamily(
        androidx.compose.ui.text.font.Font(
            R.font.inter_variable,
            FontWeight.Normal,
            variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(
                androidx.compose.ui.text.font.FontVariation.weight(400),
            ),
        ),
        androidx.compose.ui.text.font.Font(
            R.font.inter_variable,
            FontWeight.Medium,
            variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(
                androidx.compose.ui.text.font.FontVariation.weight(500),
            ),
        ),
        androidx.compose.ui.text.font.Font(
            R.font.inter_variable,
            FontWeight.SemiBold,
            variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(
                androidx.compose.ui.text.font.FontVariation.weight(600),
            ),
        ),
        androidx.compose.ui.text.font.Font(
            R.font.inter_variable,
            FontWeight.Bold,
            variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(
                androidx.compose.ui.text.font.FontVariation.weight(700),
            ),
        ),
    )

    // Tailwind: text-4xl / text-3xl / text-2xl / text-xl / text-sm / text-xs
    val H1 = TextStyle(fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 36.sp, lineHeight = 40.sp, letterSpacing = (-0.02).sp)
    val H1Compact = TextStyle(fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 34.sp, letterSpacing = (-0.02).sp)
    val H2 = TextStyle(fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 24.sp, lineHeight = 30.sp)
    val H3 = TextStyle(fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 26.sp)
    val Body = TextStyle(fontFamily = Sans, fontSize = 16.sp, lineHeight = 24.sp)
    val BodySm = TextStyle(fontFamily = Sans, fontSize = 14.sp, lineHeight = 20.sp)
    val BodyXs = TextStyle(fontFamily = Sans, fontSize = 12.sp, lineHeight = 16.sp)
    val Label = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp)
    val Caption = TextStyle(fontFamily = Sans, fontSize = 11.sp, lineHeight = 14.sp)
    val MonoValue = TextStyle(fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 36.sp)
}

/** PWA breakpoints: sm 640dp, md 768dp, lg 1024dp. */
internal object PwaBreakpoints {
    val Sm: Dp = 640.dp
    val Md: Dp = 768.dp
    val Lg: Dp = 1024.dp
}

internal data class PwaWindowInfo(val width: Dp) {
    val compact: Boolean get() = width < PwaBreakpoints.Md
    val medium: Boolean get() = width >= PwaBreakpoints.Md && width < PwaBreakpoints.Lg
    val expanded: Boolean get() = width >= PwaBreakpoints.Lg
}

/**
 * `brutalist-card`: 2px border, square corners and a hard 4px offset shadow.
 * The shadow is a second surface offset behind the card (CSS box-shadow has no blur).
 */
@Composable
internal fun BrutalistCard(
    modifier: Modifier = Modifier,
    borderWidth: Dp = 2.dp,
    shadow: Boolean = true,
    background: Color = Pwa.Card,
    padding: Dp = 24.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(modifier = modifier) {
        if (shadow) {
            Box(
                Modifier
                    .matchParentSize()
                    .offset(x = 4.dp, y = 4.dp)
                    .background(Pwa.Border),
            )
        }
        Column(
            Modifier
                .fillMaxWidth()
                .background(background)
                .border(borderWidth, Pwa.Border)
                .padding(padding),
            content = content,
        )
    }
}

/** Plain bordered surface (Tailwind `border-2 bg-card`) without the hard shadow. */
@Composable
internal fun PwaSurface(
    modifier: Modifier = Modifier,
    borderWidth: Dp = 2.dp,
    background: Color = Pwa.Card,
    borderColor: Color = Pwa.Border,
    padding: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .background(background)
            .border(borderWidth, borderColor)
            .padding(padding),
        content = content,
    )
}

/**
 * Page header used across the PWA: h1 mono uppercase, a 1dp accent bar
 * (`h-1 w-32 bg-primary`) and an optional muted subtitle.
 */
@Composable
internal fun PwaPageHeader(
    title: String,
    subtitle: String? = null,
    accentWidth: Dp = 128.dp,
    compact: Boolean = false,
    leadingIcon: ImageVector? = null,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (leadingIcon != null) {
                Icon(leadingIcon, contentDescription = null, tint = Pwa.Primary, modifier = Modifier.size(40.dp))
            }
            Text(
                text = title,
                style = if (compact) Pwa.H1Compact else Pwa.H1,
                color = Pwa.Foreground,
            )
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.height(4.dp).width(accentWidth).background(Pwa.Primary))
        if (!subtitle.isNullOrBlank()) {
            Spacer(Modifier.height(16.dp))
            PwaText(subtitle, style = Pwa.Body, color = Pwa.MutedForeground)
        }
    }
}

/** Section heading (`text-2xl font-bold mono`). */
@Composable
internal fun PwaSectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier, style = Pwa.H2, color = Pwa.Foreground)
}

/** Body text with explicit style/colour, avoids repeating MaterialTheme lookups. */
@Composable
internal fun PwaText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = Pwa.Body,
    color: Color = Pwa.Foreground,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    Text(text, modifier = modifier, style = style, color = color, maxLines = maxLines, overflow = overflow)
}

@Composable
internal fun PwaPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 44.dp),
        enabled = enabled,
        shape = PwaRect,
        colors = ButtonDefaults.buttonColors(
            containerColor = Pwa.Primary,
            contentColor = Color.White,
            disabledContainerColor = Pwa.Muted,
            disabledContentColor = Pwa.MutedForeground,
        ),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = Pwa.Label, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun PwaOutlineButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    danger: Boolean = false,
) {
    val content = if (danger) Pwa.Primary else Pwa.Foreground
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 44.dp),
        enabled = enabled,
        shape = PwaRect,
        colors = ButtonDefaults.outlinedButtonColors(contentColor = content, disabledContentColor = Pwa.MutedForeground),
        border = androidx.compose.foundation.BorderStroke(2.dp, if (danger) Pwa.Primary else Pwa.Border),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = Pwa.Label, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun PwaTextButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick = onClick, modifier = modifier, shape = PwaRect) {
        Text(text, style = Pwa.Label, color = Pwa.Primary, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}

/** Children move intact to a new line instead of being squeezed on narrow windows. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PwaFlowRow(
    modifier: Modifier = Modifier,
    horizontalGap: Dp = 8.dp,
    verticalGap: Dp = 8.dp,
    content: @Composable FlowRowScope.() -> Unit,
) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(horizontalGap),
        verticalArrangement = Arrangement.spacedBy(verticalGap),
        content = content,
    )
}

/** Square input matching the PWA `Input` (border-2, black background, red focus ring). */
@Composable
internal fun PwaTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    placeholder: String? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    enabled: Boolean = true,
    minLines: Int = 1,
    supportingText: String? = null,
    isError: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, style = Pwa.BodySm) },
        placeholder = placeholder?.let { { Text(it, style = Pwa.BodySm, color = Pwa.MutedForeground) } },
        modifier = modifier.fillMaxWidth(),
        singleLine = singleLine,
        minLines = minLines,
        enabled = enabled,
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        shape = PwaRect,
        textStyle = Pwa.Body,
        supportingText = supportingText?.let { { Text(it, style = Pwa.BodyXs, color = if (isError) Pwa.Primary else Pwa.MutedForeground) } },
        isError = isError,
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Pwa.Foreground,
            unfocusedTextColor = Pwa.Foreground,
            disabledTextColor = Pwa.MutedForeground,
            cursorColor = Pwa.Primary,
            focusedBorderColor = Pwa.Primary,
            unfocusedBorderColor = Pwa.Border,
            disabledBorderColor = Pwa.Border,
            errorBorderColor = Pwa.Primary,
            focusedLabelColor = Pwa.Primary,
            unfocusedLabelColor = Pwa.MutedForeground,
            focusedContainerColor = Pwa.Background,
            unfocusedContainerColor = Pwa.Background,
            disabledContainerColor = Pwa.Background,
        ),
    )
}

/** Role badge from the sidebar (OWNER / REVENDA / ADMIN / USER). */
@Composable
internal fun PwaBadge(
    text: String,
    modifier: Modifier = Modifier,
    background: Color = Pwa.Secondary,
    foreground: Color = Pwa.SecondaryForeground,
    bordered: Boolean = true,
    icon: ImageVector? = null,
) {
    Row(
        modifier
            .background(background)
            .then(if (bordered) Modifier.border(1.dp, Pwa.Border) else Modifier)
            .padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = foreground, modifier = Modifier.size(12.dp))
        Text(text, style = Pwa.BodyXs.copy(fontWeight = FontWeight.Bold), color = foreground)
    }
}

/** Dashboard stat card (`brutalist-card p-6` with icon tile, label, value and subtitle). */
@Composable
internal fun PwaStatCard(
    title: String,
    value: String,
    subtitle: String,
    icon: ImageVector,
    iconColor: Color,
    modifier: Modifier = Modifier,
) {
    BrutalistCard(modifier = modifier) {
        Box(
            Modifier
                .background(Pwa.Background)
                .border(2.dp, Pwa.Border)
                .padding(12.dp),
        ) {
            Icon(icon, contentDescription = null, tint = iconColor, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text(title, style = Pwa.BodySm, color = Pwa.MutedForeground)
        Spacer(Modifier.height(4.dp))
        Text(value, style = Pwa.MonoValue, color = Pwa.Foreground)
        Spacer(Modifier.height(8.dp))
        Text(subtitle, style = Pwa.BodyXs, color = Pwa.MutedForeground)
    }
}

/** Inline loading row used by every page while a query is in flight. */
@Composable
internal fun PwaLoadingRow(text: String = "Carregando...", modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Pwa.Primary)
        Text(text, style = Pwa.BodySm, color = Pwa.MutedForeground)
    }
}

/** Error panel with the PWA retry affordance. */
@Composable
internal fun PwaErrorPanel(message: String, onRetry: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(message, style = Pwa.BodySm, color = Pwa.Primary)
        onRetry?.let { PwaOutlineButton("Tentar novamente", it) }
    }
}

/** Empty-state text (`text-sm text-muted-foreground`). */
@Composable
internal fun PwaEmptyState(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier.fillMaxWidth(), style = Pwa.BodySm, color = Pwa.MutedForeground)
}

/** A single label/value pair, used by the account card and detail rows. */
@Composable
internal fun PwaField(label: String, value: String, modifier: Modifier = Modifier, valueColor: Color = Pwa.Foreground) {
    Column(modifier) {
        Text(label, style = Pwa.BodyXs, color = Pwa.MutedForeground)
        Spacer(Modifier.height(2.dp))
        Text(value, style = Pwa.BodySm.copy(fontWeight = FontWeight.Bold), color = valueColor)
    }
}

/**
 * Responsive grid that mirrors `grid-cols-1 md:grid-cols-2 lg:grid-cols-4` (or 3).
 * Compose has no CSS grid, so items are chunked into rows.
 */
@Composable
internal fun <T> PwaGrid(
    items: List<T>,
    columns: Int,
    modifier: Modifier = Modifier,
    gap: Dp = 24.dp,
    item: @Composable (T) -> Unit,
) {
    val safeColumns = columns.coerceAtLeast(1)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap)) {
        items.chunked(safeColumns).forEach { rowItems ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                rowItems.forEach { entry ->
                    Box(Modifier.weight(1f)) { item(entry) }
                }
                repeat(safeColumns - rowItems.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/** Row helper used by list pages. */
@Composable
internal fun PwaRow(
    modifier: Modifier = Modifier,
    verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    content: @Composable RowScope.() -> Unit,
) {
    Row(modifier.fillMaxWidth(), verticalAlignment = verticalAlignment, content = content)
}

/** Divider with the PWA border colour. */
@Composable
internal fun PwaDivider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(2.dp).background(Pwa.Border))
}

/** Constrains content width on very large windows without breaking the fluid PWA layout. */
internal fun Modifier.pwaContentWidth(width: Dp): Modifier = this.widthIn(max = width)
