package com.usage.claudewidget.widget

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.usage.claudewidget.R
import com.usage.claudewidget.data.Provider
import com.usage.claudewidget.ui.MainActivity

data class WidgetMeterRow(
    val label: String,
    val usedPct: Int,
    val elapsedPct: Int,     // -1 when unknown
    val resets: String,      // short: "3h 12m"
    val resetsFull: String,  // full: "5:27pm · 3h 12m"
    val accentKey: String,
) {
    val overPace: Boolean get() = elapsedPct in 0..100 && usedPct > elapsedPct
}

data class ProviderSection(
    val accountId: String,
    val provider: Provider,
    val title: String,
    val subtitle: String?,
    val needsLogin: Boolean,
    val hasData: Boolean,
    val stale: Boolean,
    val meters: List<WidgetMeterRow>,
)

data class WidgetState(
    val isCombined: Boolean,
    val sections: List<ProviderSection>,
    val totalConnectedCount: Int,
    val anyStale: Boolean,
) {
    companion object {
        val EMPTY = WidgetState(
            isCombined = true,
            sections = emptyList(),
            totalConnectedCount = 0,
            anyStale = false,
        )
    }
}

private val COMPACT_MAX_WIDTH = 130.dp

private fun accentColor(key: String): ColorProvider = when (key) {
    "claude" -> ColorProvider(R.color.claude_accent)
    "gemini", "agy" -> ColorProvider(R.color.gemini_accent)
    "opencode" -> ColorProvider(R.color.opencode_accent)
    "codex" -> ColorProvider(R.color.codex_accent)
    "gpt" -> ColorProvider(R.color.gpt_accent)
    else -> ColorProvider(R.color.accent)
}

private fun barTrack() = ColorProvider(R.color.bar_track)

@Composable
fun UsageWidgetContent(state: WidgetState) {
    val size = LocalSize.current
    val compact = size.width < COMPACT_MAX_WIDTH
    val context = LocalContext.current
    val openApp = actionStartActivity(Intent(context, MainActivity::class.java))

    val bodyTap = when {
        state.sections.isEmpty() -> openApp
        state.sections.all { it.needsLogin } -> openApp
        else -> actionRunCallback<RefreshAction>()
    }

    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(GlanceTheme.colors.widgetBackground)
            .cornerRadius(20.dp)
            .padding(if (compact) 8.dp else 11.dp)
            .clickable(bodyTap),
    ) {
        when {
            state.totalConnectedCount == 0 -> EmptyPrompt("Tap to connect", compact)
            state.sections.isEmpty() -> EmptyPrompt("Paused · tap to toggle", compact)
            compact -> CompactMultiLayout(state)
            state.sections.size == 1 -> SingleProviderLayout(state.sections.first(), openApp)
            state.sections.size == 2 -> DualProviderLayout(state.sections, openApp)
            else -> MultiProviderLayout(state.sections, openApp)
        }
        if (state.anyStale && state.sections.any { it.hasData }) StaleDot()
    }
}

/** Single active provider (or dedicated widget): max 5 direct children in Column. */
@Composable
private fun SingleProviderLayout(s: ProviderSection, openApp: androidx.glance.action.Action) {
    val headerAccent = accentColor(s.provider.accentKey)
    Column(modifier = GlanceModifier.fillMaxSize()) {
        Row(
            modifier = GlanceModifier.fillMaxWidth().padding(bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ColorDot(headerAccent, 8.dp)
            Spacer(GlanceModifier.width(6.dp))
            Text(
                s.title,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurface,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                ),
            )
            if (!s.subtitle.isNullOrBlank()) {
                Spacer(GlanceModifier.width(5.dp))
                Text(
                    s.subtitle,
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurfaceVariant,
                        fontSize = 11.sp,
                    ),
                )
            }
            Spacer(GlanceModifier.defaultWeight())
            Text(
                "⚙",
                style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 13.sp),
                modifier = GlanceModifier.clickable(openApp).padding(horizontal = 4.dp),
            )
        }
        when {
            s.needsLogin -> Text(
                "Sign-in needed · tap to fix",
                style = TextStyle(color = ColorProvider(R.color.stale), fontSize = 12.sp),
            )
            !s.hasData -> Text(
                "Loading…",
                style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp),
            )
            else -> {
                s.meters.take(4).forEachIndexed { idx, m ->
                    FullMeterRow(m, topPad = if (idx > 0) 6.dp else 0.dp)
                }
            }
        }
    }
}

/**
 * Two active providers (e.g. Claude + Antigravity): outer Column has 2 child Columns
 * (each inner Column has <= 4 children), well below Glance's 10-child container limit.
 */
@Composable
private fun DualProviderLayout(
    sections: List<ProviderSection>,
    openApp: androidx.glance.action.Action,
) {
    Column(modifier = GlanceModifier.fillMaxSize()) {
        sections.take(2).forEachIndexed { sIdx, sec ->
            Column(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .padding(top = if (sIdx > 0) 6.dp else 0.dp),
            ) {
                Row(
                    modifier = GlanceModifier.fillMaxWidth().padding(bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ColorDot(accentColor(sec.provider.accentKey), 7.dp)
                    Spacer(GlanceModifier.width(5.dp))
                    Text(
                        sec.title,
                        style = TextStyle(
                            color = accentColor(sec.provider.accentKey),
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                        ),
                    )
                    if (!sec.subtitle.isNullOrBlank()) {
                        Spacer(GlanceModifier.width(4.dp))
                        Text(
                            sec.subtitle,
                            style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 10.sp),
                        )
                    }
                    Spacer(GlanceModifier.defaultWeight())
                    if (sIdx == 0) {
                        Text(
                            "⚙",
                            style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp),
                            modifier = GlanceModifier.clickable(openApp).padding(horizontal = 4.dp),
                        )
                    }
                }
                when {
                    sec.needsLogin -> Text(
                        "Sign in needed",
                        style = TextStyle(color = ColorProvider(R.color.stale), fontSize = 11.sp),
                    )
                    !sec.hasData -> Text(
                        "Loading…",
                        style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 11.sp),
                    )
                    else -> {
                        sec.meters.take(3).forEachIndexed { mIdx, m ->
                            CompactMeterRow(m, topPad = if (mIdx > 0) 3.dp else 0.dp)
                        }
                    }
                }
            }
        }
    }
}

/** Three or four active providers: outer Column has 1 header + up to 4 section Columns (max 5 children). */
@Composable
private fun MultiProviderLayout(
    sections: List<ProviderSection>,
    openApp: androidx.glance.action.Action,
) {
    Column(modifier = GlanceModifier.fillMaxSize()) {
        Row(
            modifier = GlanceModifier.fillMaxWidth().padding(bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "AI Usage",
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                ),
            )
            Spacer(GlanceModifier.defaultWeight())
            Text(
                "⚙",
                style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp),
                modifier = GlanceModifier.clickable(openApp).padding(horizontal = 4.dp),
            )
        }
        sections.take(4).forEachIndexed { idx, sec ->
            val color = accentColor(sec.provider.accentKey)
            Column(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .padding(top = if (idx > 0) 5.dp else 0.dp),
            ) {
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ColorDot(color, 6.dp)
                    Spacer(GlanceModifier.width(4.dp))
                    Text(
                        sec.provider.shortName,
                        style = TextStyle(color = color, fontWeight = FontWeight.Bold, fontSize = 11.sp),
                        modifier = GlanceModifier.width(56.dp),
                    )
                    when {
                        sec.needsLogin -> Text(
                            "Sign in",
                            style = TextStyle(color = ColorProvider(R.color.stale), fontSize = 11.sp),
                        )
                        !sec.hasData -> Text(
                            "…",
                            style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 11.sp),
                        )
                        else -> {
                            val summary = sec.meters.take(3).joinToString(" · ") { m ->
                                "${m.label} ${m.usedPct}%"
                            }
                            Text(
                                summary,
                                style = TextStyle(
                                    color = if (sec.meters.any { it.overPace }) ColorProvider(R.color.stale)
                                    else GlanceTheme.colors.onSurface,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 11.sp,
                                ),
                                maxLines = 1,
                            )
                        }
                    }
                }
                if (sec.hasData) {
                    val peak = sec.meters.maxByOrNull { it.usedPct } ?: sec.meters.first()
                    Bar(peak.usedPct, accentColor(peak.accentKey), height = 4.dp, topPad = 2.dp)
                }
            }
        }
    }
}

/** 1x1 / narrow widget layout: outer Column has <= 4 section Columns. */
@Composable
private fun CompactMultiLayout(state: WidgetState) {
    Column(
        modifier = GlanceModifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        state.sections.take(4).forEachIndexed { idx, sec ->
            val primary = sec.meters.firstOrNull()
            val color = accentColor(primary?.accentKey ?: sec.provider.accentKey)
            Column(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .padding(top = if (idx > 0) 4.dp else 0.dp),
            ) {
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        sec.provider.shortName.take(3).uppercase(),
                        style = TextStyle(color = color, fontWeight = FontWeight.Bold, fontSize = 10.sp),
                        modifier = GlanceModifier.width(30.dp),
                    )
                    Spacer(GlanceModifier.defaultWeight())
                    Text(
                        when {
                            sec.needsLogin -> "!"
                            primary == null -> "…"
                            else -> "${primary.usedPct}%"
                        },
                        style = TextStyle(
                            color = if (primary?.overPace == true || sec.needsLogin) ColorProvider(R.color.stale)
                            else GlanceTheme.colors.onSurface,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                        ),
                    )
                }
                if (primary != null) {
                    Bar(primary.usedPct, color, height = 4.dp, topPad = 1.dp)
                }
            }
        }
    }
}

@Composable
private fun FullMeterRow(m: WidgetMeterRow, topPad: Dp = 0.dp) {
    val color = accentColor(m.accentKey)
    Column(modifier = GlanceModifier.fillMaxWidth().padding(top = topPad)) {
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                m.label,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                ),
                modifier = GlanceModifier.width(52.dp),
            )
            Text(
                "${m.usedPct}%",
                style = TextStyle(
                    color = if (m.overPace) ColorProvider(R.color.stale) else GlanceTheme.colors.onSurface,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                ),
            )
            if (m.elapsedPct >= 0) {
                Text(
                    "/${m.elapsedPct}%",
                    style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 11.sp),
                )
            }
            Spacer(GlanceModifier.defaultWeight())
            Text(
                m.resetsFull,
                style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 11.sp),
                maxLines = 1,
            )
        }
        Bar(m.usedPct, color, height = 6.dp, topPad = 3.dp)
    }
}

@Composable
private fun CompactMeterRow(m: WidgetMeterRow, topPad: Dp = 0.dp) {
    val color = accentColor(m.accentKey)
    Column(modifier = GlanceModifier.fillMaxWidth().padding(top = topPad)) {
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                m.label,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                ),
                modifier = GlanceModifier.width(46.dp),
            )
            Text(
                "${m.usedPct}%",
                style = TextStyle(
                    color = if (m.overPace) ColorProvider(R.color.stale) else GlanceTheme.colors.onSurface,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                ),
            )
            if (m.elapsedPct >= 0) {
                Text(
                    "/${m.elapsedPct}%",
                    style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 10.sp),
                )
            }
            Spacer(GlanceModifier.defaultWeight())
            if (m.resets != "-") {
                Text(
                    m.resets,
                    style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 10.sp),
                    maxLines = 1,
                )
            }
        }
        Bar(m.usedPct, color, height = 4.dp, topPad = 2.dp)
    }
}

@Composable
private fun Bar(pct: Int, color: ColorProvider, height: Dp = 5.dp, topPad: Dp = 0.dp) {
    Box(modifier = GlanceModifier.fillMaxWidth().padding(top = topPad)) {
        LinearProgressIndicator(
            progress = pct.coerceIn(0, 100) / 100f,
            modifier = GlanceModifier.fillMaxWidth().height(height).cornerRadius(3.dp),
            color = color,
            backgroundColor = barTrack(),
        )
    }
}

@Composable
private fun ColorDot(color: ColorProvider, size: Dp) {
    Box(
        modifier = GlanceModifier
            .size(size)
            .cornerRadius(size / 2)
            .background(color),
    ) {}
}

@Composable
private fun EmptyPrompt(message: String, compact: Boolean) {
    Column(
        modifier = GlanceModifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            if (compact) "AI" else message,
            style = TextStyle(
                color = GlanceTheme.colors.onSurface,
                fontWeight = FontWeight.Medium,
                fontSize = 13.sp,
            ),
        )
    }
}

@Composable
private fun StaleDot() {
    Box(
        modifier = GlanceModifier.fillMaxSize().padding(2.dp),
        contentAlignment = Alignment.TopEnd,
    ) {
        Box(
            modifier = GlanceModifier
                .size(6.dp)
                .cornerRadius(3.dp)
                .background(ColorProvider(R.color.stale)),
        ) {}
    }
}
