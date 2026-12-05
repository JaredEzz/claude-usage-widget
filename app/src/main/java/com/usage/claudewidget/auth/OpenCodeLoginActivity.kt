package com.usage.claudewidget.auth

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.usage.claudewidget.data.AccountStorage
import com.usage.claudewidget.data.AuthState
import com.usage.claudewidget.data.FetchResult
import com.usage.claudewidget.data.Provider
import com.usage.claudewidget.data.UsageRepository
import com.usage.claudewidget.widget.UsageWidget
import com.usage.claudewidget.work.RefreshScheduler
import kotlinx.coroutines.launch

/** API key entry (and ADB seed support) for OpenCode Go. */
class OpenCodeLoginActivity : ComponentActivity() {

    private val storage by lazy { AccountStorage.get(this) }
    private lateinit var accountId: String
    private var createdHere = false
    private var completed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val existing = intent.getStringExtra(LoginActivity.EXTRA_ACCOUNT_ID)
        if (existing != null && storage.accountExists(existing)) {
            accountId = existing
        } else {
            accountId = storage.createAccount(Provider.OPENCODE, "OpenCode Go")
            createdHere = true
        }

        val seedKey = intent.getStringExtra(LoginActivity.EXTRA_SEED_API_KEY)
        if (!seedKey.isNullOrBlank()) {
            storage.setOpenCodeApiKey(accountId, seedKey.trim())
            storage.setAuthState(accountId, AuthState.OK)
            if (intent.hasExtra(LoginActivity.EXTRA_ENABLED)) {
                storage.setEnabled(accountId, intent.getBooleanExtra(LoginActivity.EXTRA_ENABLED, true))
            }
            completed = true
            RefreshScheduler.ensurePeriodic(this)
            if (storage.isEnabled(accountId)) {
                RefreshScheduler.refreshNow(this, accountId)
            }
            Toast.makeText(this, "OpenCode Go key saved", Toast.LENGTH_SHORT).show()
            setResult(Activity.RESULT_OK, Intent().putExtra(LoginActivity.EXTRA_ACCOUNT_ID, accountId))
            finish()
            return
        }

        val initialKey = storage.openCodeApiKey(accountId).orEmpty()

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    var apiKey by remember { mutableStateOf(initialKey) }
                    var label by remember {
                        mutableStateOf(storage.getAccount(accountId)?.label ?: "OpenCode Go")
                    }
                    var busy by remember { mutableStateOf(false) }
                    var error by remember { mutableStateOf<String?>(null) }
                    val scope = rememberCoroutineScope()

                    Column(
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Spacer(Modifier.height(16.dp))
                        Text("Connect OpenCode Go", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            "Paste your OpenCode Go API key (from opencode.ai Console → API Keys).",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        OutlinedTextField(
                            value = label,
                            onValueChange = { label = it },
                            label = { Text("Label") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        OutlinedTextField(
                            value = apiKey,
                            onValueChange = { apiKey = it; error = null },
                            label = { Text("API Key (sk-...)") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )

                        error?.let {
                            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }

                        if (busy) {
                            CircularProgressIndicator()
                        } else {
                            Button(
                                onClick = {
                                    val trimmed = apiKey.trim()
                                    if (trimmed.isBlank()) return@Button
                                    busy = true
                                    error = null
                                    storage.setOpenCodeApiKey(accountId, trimmed)
                                    storage.setLabel(accountId, label.trim().ifBlank { "OpenCode Go" })
                                    scope.launch {
                                        when (val r = UsageRepository(this@OpenCodeLoginActivity, accountId).refresh()) {
                                            is FetchResult.Success -> {
                                                completed = true
                                                RefreshScheduler.ensurePeriodic(this@OpenCodeLoginActivity)
                                                UsageWidget.updateAll(this@OpenCodeLoginActivity)
                                                setResult(Activity.RESULT_OK, Intent().putExtra(LoginActivity.EXTRA_ACCOUNT_ID, accountId))
                                                finish()
                                            }
                                            is FetchResult.NeedsLogin -> {
                                                busy = false
                                                error = "Key rejected (401/403). Check the key or tap Save paused."
                                            }
                                            is FetchResult.Soft -> {
                                                busy = false
                                                error = "Could not verify (${r.reason}). You can still Save paused."
                                            }
                                        }
                                    }
                                },
                                enabled = apiKey.isNotBlank(),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Save & Verify")
                            }

                            OutlinedButton(
                                onClick = {
                                    val trimmed = apiKey.trim()
                                    if (trimmed.isBlank()) return@OutlinedButton
                                    storage.setOpenCodeApiKey(accountId, trimmed)
                                    storage.setLabel(accountId, label.trim().ifBlank { "OpenCode Go" })
                                    storage.setEnabled(accountId, false)
                                    storage.setAuthState(accountId, AuthState.OK)
                                    completed = true
                                    setResult(Activity.RESULT_OK, Intent().putExtra(LoginActivity.EXTRA_ACCOUNT_ID, accountId))
                                    finish()
                                },
                                enabled = apiKey.isNotBlank(),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Save paused (keep connected, toggle off)")
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        if (!completed && createdHere && !storage.isLoggedIn(accountId)) {
            storage.removeAccount(accountId)
        }
        super.onDestroy()
    }
}
