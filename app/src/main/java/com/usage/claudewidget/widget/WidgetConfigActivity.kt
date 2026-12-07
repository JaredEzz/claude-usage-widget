package com.usage.claudewidget.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.usage.claudewidget.auth.LoginActivity
import com.usage.claudewidget.data.AccountStorage
import com.usage.claudewidget.data.Const
import com.usage.claudewidget.data.Provider
import com.usage.claudewidget.work.RefreshScheduler
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

/**
 * Configures what a widget instance displays: either "All active providers (auto)" so toggling
 * providers in the app updates the widget automatically, or a single specific connected account.
 */
class WidgetConfigActivity : ComponentActivity() {

    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        appWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        setResult(
            RESULT_CANCELED,
            Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId),
        )

        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        setContent {
            com.usage.claudewidget.ui.UsageAppTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    ConfigScreen(onBind = ::bindAndFinish)
                }
            }
        }
    }

    private fun bindAndFinish(target: String) {
        val storage = AccountStorage.get(this)
        storage.bindWidget(appWidgetId, target)
        RefreshScheduler.ensurePeriodic(this)
        if (target == Const.WIDGET_BIND_ALL) {
            RefreshScheduler.refreshNow(this, null)
        } else {
            RefreshScheduler.refreshNow(this, target)
        }
        MainScope().launch { UsageWidget.updateAll(this@WidgetConfigActivity) }
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
        finish()
    }
}

@androidx.compose.runtime.Composable
private fun ConfigScreen(onBind: (String) -> Unit) {
    val context = LocalContext.current
    val storage = remember { AccountStorage.get(context) }
    var accounts by remember { mutableStateOf(storage.listAccounts()) }

    val loginLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val accountId = result.data?.getStringExtra(LoginActivity.EXTRA_ACCOUNT_ID)
        if (result.resultCode == android.app.Activity.RESULT_OK && accountId != null) {
            onBind(Const.WIDGET_BIND_ALL)
        } else {
            accounts = storage.listAccounts()
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Widget Display", style = MaterialTheme.typography.headlineSmall)

        Surface(
            tonalElevation = 3.dp,
            shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onBind(Const.WIDGET_BIND_ALL) },
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("All active providers (Recommended)", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Shows whichever connected providers you currently have toggled on in the app.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (accounts.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                "Or pin to a single account:",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            accounts.forEach { account ->
                Text(
                    "${account.provider.displayName} · ${account.label}",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onBind(account.id) }
                        .padding(vertical = 10.dp),
                )
            }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
        Text(
            "Connect a new provider:",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Provider.entries.forEach { provider ->
            Text(
                "+ ${provider.displayName}",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { loginLauncher.launch(LoginActivity.createIntent(context, provider)) }
                    .padding(vertical = 8.dp),
            )
        }
    }
}
