package com.usage.claudewidget.widget

import android.content.Context
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceTheme
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import com.usage.claudewidget.data.Account
import com.usage.claudewidget.data.AccountStorage
import com.usage.claudewidget.data.AuthState
import com.usage.claudewidget.data.Const
import kotlin.math.roundToInt

class UsageWidget : GlanceAppWidget() {

    override val sizeMode = SizeMode.Responsive(
        setOf(
            DpSize(60.dp, 60.dp),    // Compact (~1x1)
            DpSize(180.dp, 110.dp),  // Standard
            DpSize(250.dp, 180.dp),  // Large / Multi-provider
        )
    )

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        // Always read purely from local storage (never do network I/O inside provideGlance).
        val state = try {
            readState(context, id)
        } catch (_: Exception) {
            WidgetState.EMPTY
        }
        provideContent {
            GlanceTheme {
                UsageWidgetContent(state)
            }
        }
    }

    private suspend fun readState(context: Context, id: GlanceId): WidgetState {
        val storage = AccountStorage.get(context)
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        val binding = storage.bindingFor(appWidgetId)
        val allAccounts = storage.listAccounts()
        val now = System.currentTimeMillis()

        val isCombined = binding == null || binding == Const.WIDGET_BIND_ALL
        val selectedAccounts: List<Account> = if (isCombined) {
            allAccounts.filter { it.enabled }
        } else {
            listOfNotNull(storage.getAccount(binding))
        }

        // Count accounts per provider so we show a disambiguating subtitle if e.g. 2 Claude accounts are active.
        val providerCounts = selectedAccounts.groupingBy { it.provider }.eachCount()

        val sections = selectedAccounts.map { acct ->
            val rawMeters = storage.loadMeters(acct.id)
            val rows = rawMeters.map { m ->
                WidgetMeterRow(
                    label = m.label,
                    usedPct = m.usedPct.roundToInt().coerceIn(0, 100),
                    elapsedPct = TimeFmt.elapsedPct(m.resetsAtEpochMs, m.windowDurationMs, now),
                    resets = TimeFmt.resetsIn(m.resetsAtEpochMs, now),
                    resetsFull = TimeFmt.resetsSummary(m.resetsAtEpochMs, now),
                    accentKey = m.accentKey,
                )
            }
            val needsLogin = !storage.isLoggedIn(acct.id) ||
                storage.authState(acct.id) == AuthState.NEEDS_LOGIN
            val sub = storage.subtitle(acct.id) ?: if ((providerCounts[acct.provider] ?: 0) > 1) {
                acct.label.substringBefore("@")
            } else {
                null
            }
            ProviderSection(
                accountId = acct.id,
                provider = acct.provider,
                title = if (selectedAccounts.size == 1) acct.provider.displayName else acct.provider.shortName,
                subtitle = sub,
                needsLogin = needsLogin,
                hasData = rows.isNotEmpty(),
                stale = rows.isNotEmpty() && TimeFmt.isStale(storage.fetchedAt(acct.id), now),
                meters = rows,
            )
        }

        return WidgetState(
            isCombined = isCombined,
            sections = sections,
            totalConnectedCount = allAccounts.size,
            anyStale = sections.any { it.stale },
        )
    }

    companion object {
        suspend fun updateAll(context: Context) = UsageWidget().updateAll(context)
    }
}
