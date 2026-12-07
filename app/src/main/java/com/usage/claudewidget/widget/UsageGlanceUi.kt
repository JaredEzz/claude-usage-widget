package com.usage.claudewidget.widget

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.ContentScale
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.size
import com.usage.claudewidget.data.Provider
import com.usage.claudewidget.ui.MainActivity

data class WidgetMeterRow(
    val label: String,
    val usedPct: Int,
    val elapsedPct: Int,      // -1 when unknown
    val resets: String,       // short: "3h 12m"
    val resetsFull: String,   // full: "3h 12m · 5:27pm"
    val resetsCompact: String,// widget: "3h 12m · 5:27p" or "5d 4h · Sat 4:44p"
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

@Composable
fun UsageWidgetContent(state: WidgetState) {
    val size = LocalSize.current
    val context = LocalContext.current
    val openApp = actionStartActivity(Intent(context, MainActivity::class.java))

    val bodyTap = when {
        state.sections.isEmpty() -> openApp
        state.sections.all { it.needsLogin } -> openApp
        else -> actionRunCallback<RefreshAction>()
    }

    val widthDp = size.width.value.takeIf { it > 1f } ?: 360f
    val heightDp = size.height.value.takeIf { it > 1f } ?: 180f
    val bitmap = WidgetCanvasRenderer.render(context, state, widthDp, heightDp)

    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(22.dp)
            .clickable(bodyTap),
        contentAlignment = Alignment.TopEnd,
    ) {
        Image(
            provider = ImageProvider(bitmap),
            contentDescription = "AI Usage",
            contentScale = ContentScale.FillBounds,
            modifier = GlanceModifier.fillMaxSize(),
        )
        // Dedicated 44x44dp touch target over the canvas-drawn settings sliders icon
        if (widthDp >= 130f && state.sections.isNotEmpty()) {
            Box(
                modifier = GlanceModifier
                    .size(44.dp)
                    .clickable(openApp),
            ) {}
        }
    }
}
