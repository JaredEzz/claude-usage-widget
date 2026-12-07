package com.usage.claudewidget.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.usage.claudewidget.R

val IbmPlexMono = FontFamily(
    Font(R.font.ibm_plex_mono_regular, FontWeight.Normal),
    Font(R.font.ibm_plex_mono_medium, FontWeight.Medium),
    Font(R.font.ibm_plex_mono_semibold, FontWeight.SemiBold),
    Font(R.font.ibm_plex_mono_bold, FontWeight.Bold),
)

object AppPalette {
    // Dark instrument palette — deep slate-obsidian, crisp contrast, zero purple haze
    val DarkBg = Color(0xFF0C0E12)
    val DarkSurface = Color(0xFF14171E)
    val DarkSurfaceHigh = Color(0xFF1B1F29)
    val DarkBorder = Color(0xFF252B37)
    val DarkInk = Color(0xFFF3F5F9)
    val DarkInkSecondary = Color(0xFFA0ABBE)
    val DarkInkMuted = Color(0xFF7B869B)
    val DarkTrack = Color(0xFF232834)

    // Light instrument palette — crisp neutral off-white (no warm/cream tint)
    val LightBg = Color(0xFFF3F5F8)
    val LightSurface = Color(0xFFFFFFFF)
    val LightSurfaceHigh = Color(0xFFEBEFF5)
    val LightBorder = Color(0xFFD8DEE8)
    val LightInk = Color(0xFF11141B)
    val LightInkSecondary = Color(0xFF4B5568)
    val LightInkMuted = Color(0xFF647084)
    val LightTrack = Color(0xFFE2E7F0)

    fun accent(key: String, dark: Boolean): Color = when (key) {
        "claude" -> if (dark) Color(0xFFFB923C) else Color(0xFFEA580C)
        "gemini", "agy" -> if (dark) Color(0xFF60A5FA) else Color(0xFF2563EB)
        "opencode" -> if (dark) Color(0xFF2DD4BF) else Color(0xFF0D9488)
        "codex" -> if (dark) Color(0xFF34D399) else Color(0xFF059669)
        "gpt" -> if (dark) Color(0xFF4ADE80) else Color(0xFF16A34A)
        else -> if (dark) Color(0xFFFB923C) else Color(0xFFEA580C)
    }

    fun warn(dark: Boolean): Color = if (dark) Color(0xFFFBBF24) else Color(0xFFD97706)
    fun critical(dark: Boolean): Color = if (dark) Color(0xFFF87171) else Color(0xFFDC2626)
}

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF60A5FA),
    onPrimary = Color(0xFF0B111C),
    primaryContainer = Color(0xFF1D283A),
    onPrimaryContainer = Color(0xFFDCEBFF),
    secondary = Color(0xFFFB923C),
    onSecondary = Color(0xFF1A0D04),
    secondaryContainer = Color(0xFF222733),
    onSecondaryContainer = Color(0xFFF3F5F9),
    background = AppPalette.DarkBg,
    onBackground = AppPalette.DarkInk,
    surface = AppPalette.DarkSurface,
    onSurface = AppPalette.DarkInk,
    surfaceVariant = AppPalette.DarkSurfaceHigh,
    onSurfaceVariant = AppPalette.DarkInkSecondary,
    outline = AppPalette.DarkBorder,
    outlineVariant = AppPalette.DarkBorder,
    error = Color(0xFFF87171),
    onError = Color(0xFF1E0A0A),
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFF2563EB),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE0ECFF),
    onPrimaryContainer = Color(0xFF0F295C),
    secondary = Color(0xFFEA580C),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE8EDF5),
    onSecondaryContainer = Color(0xFF11141B),
    background = AppPalette.LightBg,
    onBackground = AppPalette.LightInk,
    surface = AppPalette.LightSurface,
    onSurface = AppPalette.LightInk,
    surfaceVariant = AppPalette.LightSurfaceHigh,
    onSurfaceVariant = AppPalette.LightInkSecondary,
    outline = AppPalette.LightBorder,
    outlineVariant = AppPalette.LightBorder,
    error = Color(0xFFDC2626),
    onError = Color(0xFFFFFFFF),
)

private val AppTypography = Typography(
    headlineSmall = TextStyle(
        fontFamily = IbmPlexMono,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.3).sp,
    ),
    titleMedium = TextStyle(
        fontFamily = IbmPlexMono,
        fontWeight = FontWeight.Bold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.2.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = IbmPlexMono,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.5.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = IbmPlexMono,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 20.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = IbmPlexMono,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = IbmPlexMono,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = IbmPlexMono,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = IbmPlexMono,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 15.sp,
    ),
)

@Composable
fun UsageAppTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkScheme else LightScheme,
        typography = AppTypography,
        content = content,
    )
}

/**
 * Precision meter bar with a vertical pace-clock tick mark showing window elapsed%.
 * Matches the home screen widget bar 1:1.
 */
@Composable
fun PaceProgressBar(
    usedPct: Int,
    elapsedPct: Int,
    fillColor: Color,
    modifier: Modifier = Modifier,
    barHeight: Dp = 8.dp,
) {
    val dark = isSystemInDarkTheme()
    val trackColor = if (dark) AppPalette.DarkTrack else AppPalette.LightTrack
    val tickColor = if (dark) AppPalette.DarkInk else AppPalette.LightInk
    val haloColor = if (dark) AppPalette.DarkSurface else AppPalette.LightSurface

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(barHeight + 6.dp),
    ) {
        val barH = barHeight.toPx()
        val barTop = (size.height - barH) / 2f
        val radius = CornerRadius(barH / 2f, barH / 2f)

        // Track
        drawRoundRect(
            color = trackColor,
            topLeft = Offset(0f, barTop),
            size = Size(size.width, barH),
            cornerRadius = radius,
        )

        // Filled bar
        val clampedUsed = usedPct.coerceIn(0, 100) / 100f
        if (clampedUsed > 0f) {
            val fillW = (size.width * clampedUsed).coerceAtLeast(barH)
            drawRoundRect(
                color = fillColor,
                topLeft = Offset(0f, barTop),
                size = Size(fillW.coerceAtMost(size.width), barH),
                cornerRadius = radius,
            )
        }

        // Vertical pace tick showing elapsed% of window
        if (elapsedPct in 1..99) {
            val tickX = (size.width * (elapsedPct / 100f)).coerceIn(3.dp.toPx(), size.width - 3.dp.toPx())
            val pad = 2.5.dp.toPx()
            // Subtle halo so tick reads cleanly on both filled and unfilled regions
            drawLine(
                color = haloColor,
                start = Offset(tickX, barTop - pad),
                end = Offset(tickX, barTop + barH + pad),
                strokeWidth = 4.2.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawLine(
                color = tickColor,
                start = Offset(tickX, barTop - pad),
                end = Offset(tickX, barTop + barH + pad),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
    }
}
