package com.usage.claudewidget.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.usage.claudewidget.auth.LoginActivity
import com.usage.claudewidget.data.Account
import com.usage.claudewidget.data.AccountStorage
import com.usage.claudewidget.data.AuthState
import com.usage.claudewidget.data.Const
import com.usage.claudewidget.data.ModelFamily
import com.usage.claudewidget.data.Provider
import com.usage.claudewidget.data.UsageRepository
import com.usage.claudewidget.widget.TimeFmt
import com.usage.claudewidget.widget.UsageWidget
import com.usage.claudewidget.work.RefreshScheduler
import com.usage.claudewidget.work.ResetNotificationWorker
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val reAuthId = intent?.getStringExtra(LoginActivity.EXTRA_ACCOUNT_ID)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    DashboardScreen(reAuthAccountId = reAuthId)
                }
            }
        }
    }
}

private fun providerColor(accentKey: String): Color = when (accentKey) {
    "claude" -> Color(0xFFF97316)
    "gemini", "agy" -> Color(0xFF3B82F6)
    "opencode" -> Color(0xFF14B8A6)
    "codex" -> Color(0xFF10B981)
    "gpt" -> Color(0xFF22C55E)
    else -> Color(0xFFD97757)
}

@Composable
private fun DashboardScreen(reAuthAccountId: String?) {
    val context = LocalContext.current
    val storage = remember { AccountStorage.get(context) }
    val scope = rememberCoroutineScope()

    var tick by remember { mutableIntStateOf(0) }
    var refreshingAll by remember { mutableStateOf(false) }
    var confirmDisconnect by remember { mutableStateOf<Account?>(null) }

    val accounts = remember(tick) { storage.listAccounts() }
    val widgetBindings = remember(tick) { storage.allWidgetBindings() }
    val hasPinnedWidget = widgetBindings.values.any { it != Const.WIDGET_BIND_ALL }

    val loginLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        tick++
    }

    val notifyPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {}

    fun connectProvider(provider: Provider, accountId: String? = null) {
        loginLauncher.launch(LoginActivity.createIntent(context, provider, accountId))
    }

    fun setNotifyOnReset(account: Account, enabled: Boolean) {
        storage.setNotifyOnReset(account.id, enabled)
        if (enabled) {
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED
            ) {
                notifyPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            val resetAt = storage.fiveHourReset(account.id)
            if (resetAt > 0L && account.enabled) {
                ResetNotificationWorker.schedule(
                    context, account.id, "${account.provider.shortName} (${account.label})", resetAt
                )
            }
        } else {
            ResetNotificationWorker.cancel(context, account.id)
        }
        tick++
    }

    fun setAccountEnabled(account: Account, enabled: Boolean) {
        storage.setEnabled(account.id, enabled)
        if (!enabled) {
            ResetNotificationWorker.cancel(context, account.id)
        }
        tick++
        scope.launch {
            if (enabled) {
                RefreshScheduler.ensurePeriodic(context)
                UsageRepository(context, account.id).refresh()
            }
            UsageWidget.updateAll(context)
            tick++
        }
    }

    LaunchedEffect(reAuthAccountId) {
        if (reAuthAccountId != null && storage.accountExists(reAuthAccountId)) {
            connectProvider(storage.provider(reAuthAccountId), reAuthAccountId)
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                tick++
                // If any enabled account had a transient warning or is stale, silently refresh it on open.
                scope.launch {
                    val staleOrErrored = storage.enabledAccounts().filter { acct ->
                        storage.lastError(acct.id) != null || TimeFmt.isStale(storage.fetchedAt(acct.id))
                    }
                    if (staleOrErrored.isNotEmpty()) {
                        for (acct in staleOrErrored) {
                            UsageRepository(context, acct.id).refresh()
                        }
                        UsageWidget.updateAll(context)
                        tick++
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    confirmDisconnect?.let { acct ->
        AlertDialog(
            onDismissRequest = { confirmDisconnect = null },
            title = { Text("Disconnect ${acct.provider.displayName}?") },
            text = {
                Text("This deletes saved credentials for ${acct.label}. To pause it without signing out, use the toggle switch instead.")
            },
            confirmButton = {
                TextButton(onClick = {
                    ResetNotificationWorker.cancel(context, acct.id)
                    storage.removeAccount(acct.id)
                    confirmDisconnect = null
                    tick++
                    scope.launch { UsageWidget.updateAll(context) }
                }) { Text("Disconnect", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDisconnect = null }) { Text("Cancel") }
            },
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text("AI Usage", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(
                        "Keep providers connected · toggle active ones on",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FilledTonalButton(
                    enabled = !refreshingAll && accounts.any { it.enabled },
                    onClick = {
                        scope.launch {
                            refreshingAll = true
                            for (a in storage.enabledAccounts()) {
                                UsageRepository(context, a.id).refresh()
                            }
                            UsageWidget.updateAll(context)
                            refreshingAll = false
                            tick++
                        }
                    },
                ) {
                    Text(if (refreshingAll) "…" else "Refresh")
                }
            }
        }

        if (hasPinnedWidget) {
            item {
                Surface(
                    tonalElevation = 2.dp,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            "Home widget is pinned to 1 account",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = {
                            widgetBindings.keys.forEach { widgetId ->
                                storage.bindWidget(widgetId, Const.WIDGET_BIND_ALL)
                            }
                            tick++
                            scope.launch { UsageWidget.updateAll(context) }
                        }) {
                            Text("Show all active")
                        }
                    }
                }
            }
        }

        if (accounts.isEmpty()) {
            item {
                Text(
                    "No providers connected yet. Connect Claude, Antigravity, OpenCode Go, or ChatGPT / Codex below.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        items(accounts, key = { it.id }) { account ->
            AccountCard(
                account = account,
                refreshGen = tick,
                storage = storage,
                onToggleEnabled = { setAccountEnabled(account, it) },
                onRefresh = {
                    scope.launch {
                        UsageRepository(context, account.id).refresh()
                        UsageWidget.updateAll(context)
                        tick++
                    }
                },
                onReauth = { connectProvider(account.provider, account.id) },
                onToggleNotify = { setNotifyOnReset(account, it) },
                onDisconnect = { confirmDisconnect = account },
            )
        }

        item {
            Spacer(Modifier.height(4.dp))
            Text(
                "Connect provider",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ProviderConnectButton(Provider.CLAUDE, Modifier.weight(1f)) { connectProvider(Provider.CLAUDE) }
                    ProviderConnectButton(Provider.ANTIGRAVITY, Modifier.weight(1f)) { connectProvider(Provider.ANTIGRAVITY) }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ProviderConnectButton(Provider.OPENCODE, Modifier.weight(1f)) { connectProvider(Provider.OPENCODE) }
                    ProviderConnectButton(Provider.CODEX, Modifier.weight(1f)) { connectProvider(Provider.CODEX) }
                }
            }
        }

        item {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            if (!pm.isIgnoringBatteryOptimizations(context.packageName)) {
                OutlinedButton(
                    onClick = { requestBatteryExemption(context) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Disable battery optimization (keeps widget fresh)")
                }
            }
        }
    }
}

@Composable
private fun ProviderConnectButton(provider: Provider, modifier: Modifier, onClick: () -> Unit) {
    val accent = providerColor(provider.accentKey)
    OutlinedButton(onClick = onClick, modifier = modifier) {
        Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(accent))
        Spacer(Modifier.width(6.dp))
        Text("+ ${provider.shortName}", maxLines = 1)
    }
}

@Composable
private fun AccountCard(
    account: Account,
    refreshGen: Int,
    storage: AccountStorage,
    onToggleEnabled: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    onReauth: () -> Unit,
    onToggleNotify: (Boolean) -> Unit,
    onDisconnect: () -> Unit,
) {
    val now = System.currentTimeMillis()
    val accent = providerColor(account.provider.accentKey)
    val needsLogin = remember(refreshGen, account.id) {
        !storage.isLoggedIn(account.id) || storage.authState(account.id) == AuthState.NEEDS_LOGIN
    }
    val meters = remember(refreshGen, account.id) { storage.loadMeters(account.id) }
    val subtitle = remember(refreshGen, account.id) { storage.subtitle(account.id) }
    val lastError = remember(refreshGen, account.id) { storage.lastError(account.id) }
    val notifyEnabled = remember(refreshGen, account.id) { storage.notifyOnReset(account.id) }
    val agyModels = remember(refreshGen, account.id) {
        if (account.provider == Provider.ANTIGRAVITY) {
            storage.loadModelQuotas(account.id).filter { it.family == ModelFamily.GEMINI }
        } else emptyList()
    }
    var showModels by remember { mutableStateOf(false) }

    Surface(
        tonalElevation = if (account.enabled) 3.dp else 1.dp,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (account.enabled) 1f else 0.65f),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(accent))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            account.provider.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = accent,
                        )
                        if (!subtitle.isNullOrBlank()) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                subtitle,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Text(
                        account.label,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = account.enabled, onCheckedChange = onToggleEnabled)
            }

            // Status / error hint
            val statusText = when {
                !account.enabled -> "Paused · credentials saved"
                needsLogin -> lastError ?: "Sign-in expired — tap Re-auth"
                lastError != null -> "Warning: $lastError"
                else -> null
            }
            if (statusText != null) {
                Text(
                    statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (needsLogin && account.enabled) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            // Usage meters
            if (meters.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                meters.forEach { m ->
                    val usedInt = m.usedPct.roundToInt().coerceIn(0, 100)
                    val elapsed = TimeFmt.elapsedPct(m.resetsAtEpochMs, m.windowDurationMs, now)
                    val overPace = elapsed in 0..100 && usedInt > elapsed
                    val mColor = providerColor(m.accentKey)
                    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                m.label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.width(54.dp),
                            )
                            Text(
                                "$usedInt%" + if (elapsed >= 0) " / $elapsed%" else "",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (overPace) Color(0xFFE0A000) else MaterialTheme.colorScheme.onSurface,
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                TimeFmt.resetsSummary(m.resetsAtEpochMs, now),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.height(3.dp))
                        LinearProgressIndicator(
                            progress = { usedInt / 100f },
                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                            color = mColor,
                        )
                    }
                }
            }

            // Collapsible per-model list for Antigravity
            if (agyModels.isNotEmpty()) {
                Text(
                    if (showModels) "Hide per-model quotas (${agyModels.size}) ▲"
                    else "Show per-model quotas (${agyModels.size}) ▼",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .clickable { showModels = !showModels },
                )
                if (showModels) {
                    Spacer(Modifier.height(4.dp))
                    agyModels.forEach { mq ->
                        val famColor = when (mq.family) {
                            ModelFamily.CLAUDE -> providerColor("claude")
                            ModelFamily.GEMINI -> providerColor("gemini")
                            ModelFamily.GPT -> providerColor("gpt")
                            ModelFamily.OTHER -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                mq.short,
                                style = MaterialTheme.typography.labelSmall,
                                color = famColor,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.width(68.dp),
                            )
                            Text(
                                "${mq.remainingPct.roundToInt()}% left",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                TimeFmt.resetsIn(mq.resetsAtEpochMs, now),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // Actions row
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    TextButton(onClick = onRefresh) { Text("Refresh") }
                    TextButton(onClick = onReauth) {
                        Text(if (account.provider == Provider.OPENCODE) "Edit key" else "Re-auth")
                    }
                    TextButton(onClick = onDisconnect) {
                        Text("Remove", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "5H alert",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(4.dp))
                    Switch(checked = notifyEnabled, onCheckedChange = onToggleNotify)
                }
            }
        }
    }
}

private fun requestBatteryExemption(context: Context) {
    val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    if (!pm.isIgnoringBatteryOptimizations(context.packageName)) {
        val intent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}")
        )
        context.startActivity(intent)
    }
}
