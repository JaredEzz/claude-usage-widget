package com.usage.claudewidget.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.usage.claudewidget.data.AccountStorage
import com.usage.claudewidget.data.FetchResult
import com.usage.claudewidget.data.UsageRepository
import com.usage.claudewidget.widget.UsageWidget

/** Fetches usage in the background for enabled accounts and updates widgets. */
class RefreshWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val storage = AccountStorage.get(applicationContext)
        val single = inputData.getString(RefreshScheduler.KEY_ACCOUNT_ID)
        val accountIds = if (single != null) setOf(single) else storage.refreshTargetAccountIds()

        if (accountIds.isEmpty()) {
            UsageWidget.updateAll(applicationContext)
            return Result.success()
        }

        var anySoft = false
        for (accountId in accountIds) {
            // Skip accounts that were toggled off (unless explicitly requested as a single manual refresh).
            if (single == null && !storage.isEnabled(accountId)) continue
            val result = UsageRepository(applicationContext, accountId).refresh()
            if (result is FetchResult.Soft) anySoft = true
            if (result is FetchResult.Success && storage.notifyOnReset(accountId) && storage.isEnabled(accountId)) {
                val acct = storage.getAccount(accountId)
                val label = acct?.let { "${it.provider.shortName} (${it.label})" } ?: "AI Usage"
                val resetAt = storage.fiveHourReset(accountId)
                if (resetAt > 0L) {
                    ResetNotificationWorker.schedule(applicationContext, accountId, label, resetAt)
                }
            }
        }
        UsageWidget.updateAll(applicationContext)
        return if (anySoft) Result.retry() else Result.success()
    }
}
