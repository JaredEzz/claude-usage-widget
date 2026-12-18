package com.usage.claudewidget.widget

import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.action.ActionCallback
import com.usage.claudewidget.data.AccountStorage
import com.usage.claudewidget.data.Const
import com.usage.claudewidget.work.RefreshScheduler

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

        // The callback is short-lived; let WorkManager own the network requests and retries.
        targets.forEach { RefreshScheduler.refreshNow(context, it) }
    }
}
