package com.usage.claudewidget.widget

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import com.usage.claudewidget.R
import com.usage.claudewidget.data.Provider
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * High-DPI native Canvas renderer for the home screen widget.
 *
 * Renders true IBM Plex Mono typography, pace-clock bar ticks, and proportional layouts matched
 * to the widget's exact launcher bounds (SizeMode.Exact) so there is zero wasted space and zero
 * font fallback.
 */
object WidgetCanvasRenderer {

    private const val MAX_BITMAP_BYTES = 1_800_000f

    private class Fonts(
        val regular: Typeface,
        val medium: Typeface,
        val semibold: Typeface,
        val bold: Typeface,
    )

    private class Palette(val dark: Boolean) {
        val bg = if (dark) 0xFF12151B.toInt() else 0xFFF8F9FB.toInt()
        val border = if (dark) 0xFF262C38.toInt() else 0xFFD8DFE9.toInt()
        val divider = if (dark) 0xFF222834.toInt() else 0xFFE2E7F0.toInt()
        val track = if (dark) 0xFF232936.toInt() else 0xFFE2E7F0.toInt()
        val inkPrimary = if (dark) 0xFFF4F6FA.toInt() else 0xFF11141B.toInt()
        val inkSecondary = if (dark) 0xFFA2ADC0.toInt() else 0xFF4B566A.toInt()
        val inkMuted = if (dark) 0xFF7D889D.toInt() else 0xFF647085.toInt()
        val warn = if (dark) 0xFFFBBF24.toInt() else 0xFFD97706.toInt()
        val critical = if (dark) 0xFFF87171.toInt() else 0xFFDC2626.toInt()

        fun accent(key: String): Int = when (key) {
            "claude" -> if (dark) 0xFFFB923C.toInt() else 0xFFEA580C.toInt()
            "gemini", "agy" -> if (dark) 0xFF60A5FA.toInt() else 0xFF2563EB.toInt()
            "opencode" -> if (dark) 0xFF2DD4BF.toInt() else 0xFF0D9488.toInt()
            "codex" -> if (dark) 0xFF34D399.toInt() else 0xFF059669.toInt()
            "gpt" -> if (dark) 0xFF4ADE80.toInt() else 0xFF16A34A.toInt()
            else -> if (dark) 0xFFFB923C.toInt() else 0xFFEA580C.toInt()
        }

        fun pctInk(m: WidgetMeterRow): Int = when {
            m.usedPct >= 90 -> critical
            m.overPace -> warn
            else -> inkPrimary
        }

        fun barFill(m: WidgetMeterRow): Int = when {
            m.usedPct >= 90 -> critical
            else -> accent(m.accentKey)
        }
    }

    @Volatile
    private var cachedFonts: Fonts? = null

    private fun fonts(context: Context): Fonts {
        cachedFonts?.let { return it }
        val loaded = Fonts(
            regular = ResourcesCompat.getFont(context, R.font.ibm_plex_mono_regular) ?: Typeface.MONOSPACE,
            medium = ResourcesCompat.getFont(context, R.font.ibm_plex_mono_medium) ?: Typeface.MONOSPACE,
            semibold = ResourcesCompat.getFont(context, R.font.ibm_plex_mono_semibold) ?: Typeface.MONOSPACE,
            bold = ResourcesCompat.getFont(context, R.font.ibm_plex_mono_bold) ?: Typeface.MONOSPACE,
        )
        cachedFonts = loaded
        return loaded
    }

    fun render(
        context: Context,
        state: WidgetState,
        widthDp: Float,
        heightDp: Float,
    ): Bitmap {
        val safeW = widthDp.coerceIn(60f, 720f)
        val safeH = heightDp.coerceIn(56f, 720f)
        val rawDensity = context.resources.displayMetrics.density.coerceIn(1.5f, 4f)
        val estBytes = safeW * safeH * rawDensity * rawDensity * 4f
        val scale = if (estBytes > MAX_BITMAP_BYTES) {
            rawDensity * sqrt(MAX_BITMAP_BYTES / estBytes)
        } else {
            rawDensity
        }

        val wPx = max(1, (safeW * scale).roundToInt())
        val hPx = max(1, (safeH * scale).roundToInt())
        val bmp = Bitmap.createBitmap(wPx, hPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.scale(scale, scale)

        val isDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val p = Palette(isDark)
        val f = fonts(context)

        drawCardFrame(canvas, safeW, safeH, p)

        when {
            state.totalConnectedCount == 0 -> drawCenteredMessage(canvas, safeW, safeH, "Tap to connect", "Add Claude, AGY, or Codex", p, f)
            state.sections.isEmpty() -> drawCenteredMessage(canvas, safeW, safeH, "Paused", "Tap to enable providers", p, f)
            safeW < 130f -> drawCompact(canvas, safeW, safeH, state, p, f)
            state.sections.size == 1 -> drawSingleProvider(canvas, safeW, safeH, state.sections.first(), state.anyStale, p, f)
            state.sections.size == 2 && safeW >= 245f -> drawDualColumns(canvas, safeW, safeH, state.sections, state.anyStale, p, f)
            state.sections.size == 2 -> drawDualStacked(canvas, safeW, safeH, state.sections, state.anyStale, p, f)
            safeW >= 255f && safeH >= 155f -> drawMultiGrid(canvas, safeW, safeH, state.sections, state.anyStale, p, f)
            else -> drawMultiRows(canvas, safeW, safeH, state.sections, state.anyStale, p, f)
        }

        return bmp
    }

    private fun drawCardFrame(canvas: Canvas, w: Float, h: Float, p: Palette) {
        val radius = 22f
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = p.bg
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(RectF(0f, 0f, w, h), radius, radius, bgPaint)

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = p.border
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }
        canvas.drawRoundRect(RectF(0.5f, 0.5f, w - 0.5f, h - 0.5f), radius - 0.5f, radius - 0.5f, borderPaint)
    }

    /** Clean vector settings sliders icon in top-right (aligned inside 44x44dp tap target). */
    private fun drawSettingsIcon(canvas: Canvas, w: Float, centerY: Float, padRight: Float, stale: Boolean, p: Palette) {
        val iconW = 13f
        val right = w - padRight
        val left = right - iconW

        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = p.inkMuted
            style = Paint.Style.STROKE
            strokeWidth = 1.4f
            strokeCap = Paint.Cap.ROUND
        }
        val dotFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = p.bg
            style = Paint.Style.FILL
        }

        val ys = floatArrayOf(centerY - 4f, centerY, centerY + 4f)
        val knX = floatArrayOf(left + iconW * 0.30f, left + iconW * 0.72f, left + iconW * 0.44f)
        for (i in 0..2) {
            canvas.drawLine(left, ys[i], right, ys[i], linePaint)
            canvas.drawCircle(knX[i], ys[i], 2.0f, dotFill)
            canvas.drawCircle(knX[i], ys[i], 2.0f, linePaint)
        }

        if (stale) {
            val stalePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = p.warn
                style = Paint.Style.FILL
            }
            canvas.drawCircle(left - 8f, centerY, 3.2f, stalePaint)
        }
    }

    /**
     * Primary layout for 2 active providers in a wide slot (e.g. 5x2 on Pixel ~376x184dp).
     * Two balanced side-by-side instrument columns separated by a crisp hairline divider.
     */
    private fun drawDualColumns(
        canvas: Canvas,
        w: Float,
        h: Float,
        sections: List<ProviderSection>,
        anyStale: Boolean,
        p: Palette,
        f: Fonts,
    ) {
        val padX = if (w >= 320f) 16f else 12f
        val padY = if (h >= 155f) 14f else 10f
        val gutterHalf = if (w >= 320f) 12f else 9f
        val midX = w / 2f

        // Center vertical hairline
        val divPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = p.divider
            strokeWidth = 1f
        }
        canvas.drawLine(midX, padY + 2f, midX, h - padY - 2f, divPaint)

        val col0Left = padX
        val col0Right = midX - gutterHalf
        val col1Left = midX + gutterHalf
        val col1Right = w - padX

        drawColumnSection(
            canvas = canvas,
            sec = sections[0],
            left = col0Left,
            top = padY,
            right = col0Right,
            bottom = h - padY,
            reserveSettingsRight = 0f,
            p = p,
            f = f,
        )
        drawColumnSection(
            canvas = canvas,
            sec = sections[1],
            left = col1Left,
            top = padY,
            right = col1Right,
            bottom = h - padY,
            reserveSettingsRight = if (anyStale) 30f else 20f,
            p = p,
            f = f,
        )

        val headerCenterY = padY + 9f
        drawSettingsIcon(canvas, w, headerCenterY, padX, anyStale, p)
    }

    private fun drawColumnSection(
        canvas: Canvas,
        sec: ProviderSection,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        reserveSettingsRight: Float,
        p: Palette,
        f: Fonts,
    ) {
        val colW = right - left
        val colH = bottom - top
        val accent = p.accent(sec.provider.accentKey)

        // Header
        val headerH = 19f
        val headerCenterY = top + headerH / 2f
        val dotR = 3.8f
        canvas.drawCircle(
            left + dotR,
            headerCenterY,
            dotR,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent },
        )

        val titlePaint = textPaint(f.bold, 13.5f, accent).apply { letterSpacing = 0.06f }
        val titleText = sec.provider.shortName.uppercase()
        val titleX = left + dotR * 2f + 6.5f
        drawTextCenteredY(canvas, titleText, titleX, headerCenterY, titlePaint)

        // Subtle disambiguating tag (e.g. "GEMINI" on AGY, or plan/account subtitle)
        val tag = when {
            !sec.subtitle.isNullOrBlank() -> sec.subtitle.uppercase()
            sec.provider == Provider.ANTIGRAVITY -> "GEMINI"
            else -> null
        }
        if (tag != null) {
            val tagPaint = textPaint(f.medium, 10f, p.inkMuted).apply { letterSpacing = 0.05f }
            val tagX = titleX + titlePaint.measureText(titleText) + 7f
            val maxRight = right - reserveSettingsRight
            if (tagX + tagPaint.measureText(tag) <= maxRight) {
                drawTextCenteredY(canvas, tag, tagX, headerCenterY + 0.5f, tagPaint)
            }
        }

        val bodyTop = top + headerH + if (colH >= 140f) 10f else 6f
        val bodyH = bottom - bodyTop

        when {
            sec.needsLogin -> {
                val msgPaint = textPaint(f.semibold, 12.5f, p.warn)
                drawTextCenteredY(canvas, "Sign in needed", left, bodyTop + bodyH * 0.42f, msgPaint)
                val subPaint = textPaint(f.regular, 11f, p.inkMuted)
                drawTextCenteredY(canvas, "Tap ⚙ to re-auth", left, bodyTop + bodyH * 0.62f, subPaint)
            }
            !sec.hasData -> {
                val msgPaint = textPaint(f.medium, 12.5f, p.inkMuted)
                drawTextCenteredY(canvas, "Loading…", left, bodyTop + bodyH * 0.48f, msgPaint)
            }
            else -> {
                val meters = sec.meters.take(3)
                val count = meters.size
                val slotGap = if (count <= 2) (bodyH * 0.08f).coerceIn(8f, 14f) else 6f
                val slotH = (bodyH - slotGap * (count - 1)) / count
                meters.forEachIndexed { idx, m ->
                    val sTop = bodyTop + idx * (slotH + slotGap)
                    drawColumnMeterBlock(
                        canvas = canvas,
                        m = m,
                        displayLabel = cleanLabel(sec.provider, m.label),
                        left = left,
                        top = sTop,
                        width = colW,
                        height = slotH,
                        dense = count >= 3 || slotH < 46f,
                        p = p,
                        f = f,
                    )
                }
            }
        }
    }

    private fun drawColumnMeterBlock(
        canvas: Canvas,
        m: WidgetMeterRow,
        displayLabel: String,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        dense: Boolean,
        p: Palette,
        f: Fonts,
    ) {
        val pctSize = when {
            dense -> 15.5f
            height >= 58f && width >= 145f -> 20.5f
            height >= 50f -> 18.5f
            else -> 17f
        }
        val labelSize = if (dense) 11f else 12.5f
        val denomSize = if (dense) 10.5f else 12f
        val resetSize = if (dense) 10f else 11.5f
        val barH = if (dense) 6f else 8f
        val gapTopToBar = if (dense) 5f else 7.5f
        val gapBarToReset = if (dense) 4.5f else 6.5f

        val labelPaint = textPaint(f.semibold, labelSize, p.inkSecondary)
        val pctPaint = textPaint(f.bold, pctSize, p.pctInk(m))
        val denomPaint = textPaint(f.medium, denomSize, p.inkMuted)
        val resetPaint = textPaint(f.medium, resetSize, p.inkMuted)

        // Optical cap height for numbers/uppercase labels (no descenders on "5H 18% /77%")
        val capH = -pctPaint.fontMetrics.ascent * 0.78f
        val resetCapH = if (m.resetsCompact.isNotEmpty()) -resetPaint.fontMetrics.ascent * 0.80f else 0f
        val resetDesc = if (m.resetsCompact.isNotEmpty()) resetPaint.fontMetrics.descent * 0.5f else 0f
        val totalBlockH = capH + gapTopToBar + barH + (if (resetCapH > 0f) gapBarToReset + resetCapH + resetDesc else 0f)
        val startY = top + max(0f, (height - totalBlockH) / 2f)

        // Baseline for top row (label + bold pct + right-aligned /elapsed%)
        val topBaseline = startY + capH

        // Left: window label (e.g. "5H", "1W")
        canvas.drawText(displayLabel, left, topBaseline, labelPaint)

        // Fixed tabular rail for percentage so 5H and 1W align vertically
        val labelW = max(labelPaint.measureText("1W"), labelPaint.measureText(displayLabel))
        val pctX = left + labelW + 8f
        val pctText = "${m.usedPct}%"
        canvas.drawText(pctText, pctX, topBaseline, pctPaint)

        // Right-aligned elapsed% denominator (if it fits cleanly without touching pct)
        if (m.elapsedPct >= 0) {
            val denomText = "/${m.elapsedPct}%"
            val denomW = denomPaint.measureText(denomText)
            val denomX = left + width - denomW
            if (denomX >= pctX + pctPaint.measureText(pctText) + 5f) {
                canvas.drawText(denomText, denomX, topBaseline, denomPaint)
            }
        }

        // Precision progress bar with vertical pace-clock tick
        val barTop = topBaseline + gapTopToBar
        drawMeterBar(
            canvas = canvas,
            left = left,
            top = barTop,
            width = width,
            barH = barH,
            usedPct = m.usedPct,
            elapsedPct = m.elapsedPct,
            fillColor = p.barFill(m),
            p = p,
        )

        // Reset line underneath (automatically trims if column is extra narrow)
        if (resetCapH > 0f) {
            val resetBaseline = barTop + barH + gapBarToReset + resetCapH
            val resetText = fitResetText(m.resetsCompact, m.resets, width, resetPaint)
            canvas.drawText(resetText, left, resetBaseline, resetPaint)
        }
    }

    /** Single active provider (or pinned widget): generous full-width instrument card. */
    private fun drawSingleProvider(
        canvas: Canvas,
        w: Float,
        h: Float,
        sec: ProviderSection,
        anyStale: Boolean,
        p: Palette,
        f: Fonts,
    ) {
        val padX = if (w >= 260f) 18f else 14f
        val padY = if (h >= 150f) 15f else 11f
        val contentW = w - padX * 2f
        val accent = p.accent(sec.provider.accentKey)

        val headerH = 22f
        val headerCenterY = padY + headerH / 2f
        val dotR = 4.2f
        canvas.drawCircle(
            padX + dotR,
            headerCenterY,
            dotR,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent },
        )
        val titlePaint = textPaint(f.bold, 15f, accent).apply { letterSpacing = 0.05f }
        val titleText = sec.provider.displayName.uppercase()
        val titleX = padX + dotR * 2f + 8f
        drawTextCenteredY(canvas, titleText, titleX, headerCenterY, titlePaint)

        val tag = when {
            !sec.subtitle.isNullOrBlank() -> sec.subtitle.uppercase()
            sec.provider == Provider.ANTIGRAVITY -> "GEMINI"
            else -> null
        }
        if (tag != null) {
            val tagPaint = textPaint(f.medium, 11f, p.inkMuted).apply { letterSpacing = 0.05f }
            val tagX = titleX + titlePaint.measureText(titleText) + 9f
            if (tagX + tagPaint.measureText(tag) < w - padX - 28f) {
                drawTextCenteredY(canvas, tag, tagX, headerCenterY + 0.5f, tagPaint)
            }
        }
        drawSettingsIcon(canvas, w, headerCenterY, padX, anyStale, p)

        val bodyTop = padY + headerH + 10f
        val bodyH = h - padY - bodyTop

        when {
            sec.needsLogin -> {
                val msg = textPaint(f.semibold, 14f, p.warn)
                drawTextCenteredY(canvas, "Sign-in needed · tap to fix", padX, bodyTop + bodyH * 0.45f, msg)
            }
            !sec.hasData -> {
                val msg = textPaint(f.medium, 13.5f, p.inkMuted)
                drawTextCenteredY(canvas, "Loading…", padX, bodyTop + bodyH * 0.45f, msg)
            }
            else -> {
                val meters = sec.meters.take(4)
                val count = meters.size
                val gap = if (count <= 2) 14f else 8f
                val slotH = (bodyH - gap * (count - 1)) / count
                meters.forEachIndexed { idx, m ->
                    val sTop = bodyTop + idx * (slotH + gap)
                    drawWideSingleMeter(
                        canvas = canvas,
                        m = m,
                        displayLabel = cleanLabel(sec.provider, m.label),
                        left = padX,
                        top = sTop,
                        width = contentW,
                        height = slotH,
                        dense = count >= 3 || slotH < 44f,
                        p = p,
                        f = f,
                    )
                }
            }
        }
    }

    private fun drawWideSingleMeter(
        canvas: Canvas,
        m: WidgetMeterRow,
        displayLabel: String,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        dense: Boolean,
        p: Palette,
        f: Fonts,
    ) {
        val pctSize = if (dense) 17f else if (height >= 58f) 23f else 20f
        val labelSize = if (dense) 12f else 13.5f
        val metaSize = if (dense) 11f else 12.5f
        val barH = if (dense) 7f else 9.5f
        val gap = if (dense) 5f else 8f

        val labelPaint = textPaint(f.semibold, labelSize, p.inkSecondary)
        val pctPaint = textPaint(f.bold, pctSize, p.pctInk(m))
        val denomPaint = textPaint(f.medium, metaSize, p.inkMuted)
        val resetPaint = textPaint(f.medium, metaSize, p.inkSecondary)

        val lineH = textHeight(pctPaint)
        val blockH = lineH + gap + barH
        val startY = top + max(0f, (height - blockH) / 2f)
        val baseline = startY - pctPaint.fontMetrics.ascent

        canvas.drawText(displayLabel, left, baseline, labelPaint)
        val pctX = left + max(labelPaint.measureText("1W"), labelPaint.measureText(displayLabel)) + 12f
        val pctText = "${m.usedPct}%"
        canvas.drawText(pctText, pctX, baseline, pctPaint)

        var afterPctX = pctX + pctPaint.measureText(pctText) + 4f
        if (m.elapsedPct >= 0) {
            val denomText = "/${m.elapsedPct}%"
            canvas.drawText(denomText, afterPctX, baseline, denomPaint)
            afterPctX += denomPaint.measureText(denomText) + 8f
        }

        val maxResetW = left + width - afterPctX
        if (maxResetW > 36f && m.resetsCompact.isNotEmpty()) {
            val resetText = fitResetText(m.resetsCompact, m.resets, maxResetW, resetPaint)
            val rx = left + width - resetPaint.measureText(resetText)
            canvas.drawText(resetText, rx, baseline, resetPaint)
        }

        drawMeterBar(
            canvas = canvas,
            left = left,
            top = startY + lineH + gap,
            width = width,
            barH = barH,
            usedPct = m.usedPct,
            elapsedPct = m.elapsedPct,
            fillColor = p.barFill(m),
            p = p,
        )
    }

    /** Narrow 2-provider stacked layout (e.g. 2x2 or 3x2 slot). */
    private fun drawDualStacked(
        canvas: Canvas,
        w: Float,
        h: Float,
        sections: List<ProviderSection>,
        anyStale: Boolean,
        p: Palette,
        f: Fonts,
    ) {
        val padX = 12f
        val padY = 10f
        val midY = h / 2f

        val divPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = p.divider
            strokeWidth = 1f
        }
        canvas.drawLine(padX, midY, w - padX, midY, divPaint)

        drawStackedBand(canvas, sections[0], padX, padY, w - padX, midY - 6f, reserveRight = 22f, p = p, f = f)
        drawStackedBand(canvas, sections[1], padX, midY + 6f, w - padX, h - padY, reserveRight = 0f, p = p, f = f)
        drawSettingsIcon(canvas, w, padY + 8f, padX, anyStale, p)
    }

    private fun drawStackedBand(
        canvas: Canvas,
        sec: ProviderSection,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        reserveRight: Float,
        p: Palette,
        f: Fonts,
    ) {
        val width = right - left
        val accent = p.accent(sec.provider.accentKey)
        val headerH = 16f
        val headerCY = top + headerH / 2f

        canvas.drawCircle(left + 3.2f, headerCY, 3.2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent })
        val titlePaint = textPaint(f.bold, 12f, accent).apply { letterSpacing = 0.05f }
        drawTextCenteredY(canvas, sec.provider.shortName.uppercase(), left + 12f, headerCY, titlePaint)

        val bodyTop = top + headerH + 4f
        val bodyH = max(12f, bottom - bodyTop)
        if (sec.needsLogin || !sec.hasData) {
            val txt = if (sec.needsLogin) "Sign in needed" else "Loading…"
            drawTextCenteredY(canvas, txt, left, bodyTop + bodyH / 2f, textPaint(f.medium, 11.5f, if (sec.needsLogin) p.warn else p.inkMuted))
            return
        }

        val meters = sec.meters.take(2)
        val gap = 4f
        val slotH = (bodyH - gap * (meters.size - 1)) / meters.size
        meters.forEachIndexed { idx, m ->
            val sTop = bodyTop + idx * (slotH + gap)
            drawWideSingleMeter(
                canvas = canvas,
                m = m,
                displayLabel = cleanLabel(sec.provider, m.label),
                left = left,
                top = sTop,
                width = width - if (idx == 0 && reserveRight > 0f) 0f else 0f,
                height = slotH,
                dense = true,
                p = p,
                f = f,
            )
        }
    }

    /** 2x2 grid for 3-4 active providers in a wide slot. */
    private fun drawMultiGrid(
        canvas: Canvas,
        w: Float,
        h: Float,
        sections: List<ProviderSection>,
        anyStale: Boolean,
        p: Palette,
        f: Fonts,
    ) {
        val padX = 14f
        val padY = 12f
        val midX = w / 2f
        val midY = h / 2f

        val divPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = p.divider
            strokeWidth = 1f
        }
        canvas.drawLine(midX, padY, midX, h - padY, divPaint)
        canvas.drawLine(padX, midY, w - padX, midY, divPaint)

        val cells = listOf(
            RectF(padX, padY, midX - 10f, midY - 8f),
            RectF(midX + 10f, padY, w - padX, midY - 8f),
            RectF(padX, midY + 8f, midX - 10f, h - padY),
            RectF(midX + 10f, midY + 8f, w - padX, h - padY),
        )
        sections.take(4).forEachIndexed { idx, sec ->
            val r = cells[idx]
            drawStackedBand(canvas, sec, r.left, r.top, r.right, r.bottom, reserveRight = if (idx == 1) 20f else 0f, p = p, f = f)
        }
        drawSettingsIcon(canvas, w, padY + 8f, padX, anyStale, p)
    }

    /** Stacked summary rows for 3-4 providers in narrow/short slots. */
    private fun drawMultiRows(
        canvas: Canvas,
        w: Float,
        h: Float,
        sections: List<ProviderSection>,
        anyStale: Boolean,
        p: Palette,
        f: Fonts,
    ) {
        val padX = 12f
        val padY = 10f
        val contentW = w - padX * 2f
        val list = sections.take(4)
        val rowH = (h - padY * 2f) / list.size

        list.forEachIndexed { idx, sec ->
            val rTop = padY + idx * rowH
            val accent = p.accent(sec.provider.accentKey)
            val titlePaint = textPaint(f.bold, 11.5f, accent)
            val metricPaint = textPaint(f.semibold, 12f, if (sec.meters.any { it.overPace }) p.warn else p.inkPrimary)

            val textCY = rTop + rowH * 0.38f
            canvas.drawCircle(padX + 3f, textCY, 3f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent })
            drawTextCenteredY(canvas, sec.provider.shortName.uppercase(), padX + 11f, textCY, titlePaint)

            val summary = when {
                sec.needsLogin -> "Sign in"
                !sec.hasData -> "…"
                else -> sec.meters.take(2).joinToString("  ") { m ->
                    "${cleanLabel(sec.provider, m.label)} ${m.usedPct}%"
                }
            }
            val rightLimit = if (idx == 0) w - padX - 24f else w - padX
            drawTextCenteredY(canvas, summary, rightLimit - metricPaint.measureText(summary), textCY, metricPaint)

            if (sec.hasData) {
                val peak = sec.meters.maxByOrNull { it.usedPct } ?: sec.meters.first()
                drawMeterBar(
                    canvas = canvas,
                    left = padX,
                    top = rTop + rowH * 0.68f,
                    width = contentW,
                    barH = 5.5f,
                    usedPct = peak.usedPct,
                    elapsedPct = peak.elapsedPct,
                    fillColor = p.barFill(peak),
                    p = p,
                )
            }
        }
        drawSettingsIcon(canvas, w, padY + rowH * 0.38f, padX, anyStale, p)
    }

    /** 1x1 compact widget readout in crisp IBM Plex Mono. */
    private fun drawCompact(
        canvas: Canvas,
        w: Float,
        h: Float,
        state: WidgetState,
        p: Palette,
        f: Fonts,
    ) {
        val pad = 9f
        val list = state.sections.take(3)
        val slotH = (h - pad * 2f) / list.size
        list.forEachIndexed { idx, sec ->
            val top = pad + idx * slotH
            val primary = sec.meters.firstOrNull()
            val accent = p.accent(primary?.accentKey ?: sec.provider.accentKey)
            val namePaint = textPaint(f.bold, 10.5f, accent)
            val pctPaint = textPaint(
                f.bold,
                13f,
                when {
                    sec.needsLogin -> p.warn
                    primary == null -> p.inkMuted
                    else -> p.pctInk(primary)
                },
            )
            val labelCY = top + slotH * 0.36f
            drawTextCenteredY(canvas, sec.provider.shortName.take(3).uppercase(), pad, labelCY, namePaint)
            val pctText = when {
                sec.needsLogin -> "!"
                primary == null -> "…"
                else -> "${primary.usedPct}%"
            }
            drawTextCenteredY(canvas, pctText, w - pad - pctPaint.measureText(pctText), labelCY, pctPaint)

            if (primary != null) {
                drawMeterBar(
                    canvas = canvas,
                    left = pad,
                    top = top + slotH * 0.66f,
                    width = w - pad * 2f,
                    barH = 4.5f,
                    usedPct = primary.usedPct,
                    elapsedPct = primary.elapsedPct,
                    fillColor = p.barFill(primary),
                    p = p,
                )
            }
        }
    }

    private fun drawCenteredMessage(
        canvas: Canvas,
        w: Float,
        h: Float,
        title: String,
        sub: String,
        p: Palette,
        f: Fonts,
    ) {
        val tPaint = textPaint(f.bold, 15f, p.inkPrimary).apply { textAlign = Paint.Align.CENTER }
        val sPaint = textPaint(f.regular, 11.5f, p.inkMuted).apply { textAlign = Paint.Align.CENTER }
        if (w < 130f) {
            drawTextCenteredY(canvas, "AI", w / 2f, h / 2f, tPaint)
        } else {
            drawTextCenteredY(canvas, title, w / 2f, h / 2f - 9f, tPaint)
            drawTextCenteredY(canvas, sub, w / 2f, h / 2f + 11f, sPaint)
        }
    }

    /**
     * Rounded track + rounded fill + crisp vertical pace-clock notch at elapsed%.
     */
    private fun drawMeterBar(
        canvas: Canvas,
        left: Float,
        top: Float,
        width: Float,
        barH: Float,
        usedPct: Int,
        elapsedPct: Int,
        fillColor: Int,
        p: Palette,
    ) {
        val r = barH / 2f
        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = p.track }
        canvas.drawRoundRect(RectF(left, top, left + width, top + barH), r, r, trackPaint)

        val frac = usedPct.coerceIn(0, 100) / 100f
        if (frac > 0f) {
            val fillW = min(width, max(barH, width * frac))
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fillColor }
            canvas.drawRoundRect(RectF(left, top, left + fillW, top + barH), r, r, fillPaint)
        }

        // Physical pace tick mark showing where the window clock is right now
        if (elapsedPct in 1..99) {
            val tickX = (left + width * (elapsedPct / 100f)).coerceIn(left + 2.5f, left + width - 2.5f)
            val ext = 2.2f
            val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = p.bg
                strokeWidth = 4.0f
                strokeCap = Paint.Cap.ROUND
            }
            val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = p.inkPrimary
                strokeWidth = 1.9f
                strokeCap = Paint.Cap.ROUND
            }
            canvas.drawLine(tickX, top - ext, tickX, top + barH + ext, haloPaint)
            canvas.drawLine(tickX, top - ext, tickX, top + barH + ext, tickPaint)
        }
    }

    private fun cleanLabel(provider: Provider, raw: String): String =
        if (provider == Provider.ANTIGRAVITY) raw.removePrefix("Gem ").trim() else raw

    private fun fitResetText(compact: String, shortRel: String, maxWidth: Float, paint: Paint): String {
        if (paint.measureText(compact) <= maxWidth) return compact
        // Strip clock part ("5d 4h · Sat 4:44p" -> "5d 4h · Sat")
        val parts = compact.split(" · ")
        if (parts.size == 2) {
            val dayOnly = parts[1].substringBefore(" ")
            val mid = "${parts[0]} · $dayOnly"
            if (dayOnly != parts[1] && paint.measureText(mid) <= maxWidth) return mid
        }
        return if (shortRel != "-" && paint.measureText(shortRel) <= maxWidth) shortRel else shortRel
    }

    private fun textPaint(tf: Typeface, sizeDp: Float, colorInt: Int): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = tf
            textSize = sizeDp
            color = colorInt
        }

    private fun textHeight(paint: Paint): Float {
        val fm = paint.fontMetrics
        return fm.descent - fm.ascent
    }

    private fun drawTextCenteredY(canvas: Canvas, text: String, x: Float, centerY: Float, paint: Paint) {
        val fm = paint.fontMetrics
        val baseline = centerY - (fm.ascent + fm.descent) / 2f
        canvas.drawText(text, x, baseline, paint)
    }
}
