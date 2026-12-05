package com.usage.claudewidget.widget

import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.action.ActionCallback
import com.usage.claudewidget.data.AccountStorage
import com.usage.claudewidget.data.Const
import com.usage.claudewidget.data.FetchResult
import com.usage.claudewidget.data.UsageRepository
import com.usage.claudewidget.work.ResetNotificationWorker

/** Tap action on the widget body: refreshes all accounts displayed by this widget. */
class RefreshAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        val storage = AccountStorage.get(context)
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(glanceId)
        val binding = storage.bindingFor(appWidgetId)

        val targets = if (binding == null || binding == Const.WIDGET_BIND_ALL) {
            storage.enabledAccounts().map { it.id }
        } else {
            listOf(binding).filter { storage.accountExists(it) }
        }

        for (accountId in targets) {
            val result = UsageRepository(context, accountId).refresh()
            if (result is FetchResult.Success && storage.notifyOnReset(accountId) && storage.isEnabled(accountId)) {
                val acct = storage.getAccount(accountId)
                val label = acct?.let { "${it.provider.shortName} (${it.label})" } ?: "AI Usage"
                val resetAt = storage.fiveHourReset(accountId)
                if (resetAt > 0L) {
                    ResetNotificationWorker.schedule(context, accountId, label, resetAt)
                }
            }
        }
        UsageWidget.updateAll(context)
    }
}
