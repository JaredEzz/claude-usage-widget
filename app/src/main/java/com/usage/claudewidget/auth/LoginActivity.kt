package com.usage.claudewidget.auth

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.usage.claudewidget.data.AccountStorage
import com.usage.claudewidget.data.Provider

/**
 * Dispatcher activity that routes sign-in/seed intents to the provider-specific auth flow.
 * Keeps `LoginActivity` as the stable entry point for both UI launchers and `adb shell am start`.
 */
class LoginActivity : ComponentActivity() {

    private val forwarder = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        setResult(res.resultCode, res.data)
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val storage = AccountStorage.get(this)
        val existingId = intent.getStringExtra(EXTRA_ACCOUNT_ID)
        val providerName = intent.getStringExtra(EXTRA_PROVIDER)
        val provider = when {
            !providerName.isNullOrBlank() -> Provider.fromNameOrDefault(providerName, Provider.CLAUDE)
            existingId != null && storage.accountExists(existingId) -> storage.provider(existingId)
            // Infer from seed extras when launched via adb without explicit provider.
            !intent.getStringExtra(EXTRA_SEED_API_KEY).isNullOrBlank() -> Provider.OPENCODE
            !intent.getStringExtra(EXTRA_SEED_CODEX_ACCOUNT_ID).isNullOrBlank() -> Provider.CODEX
            !intent.getStringExtra(EXTRA_SEED_REFRESH_TOKEN).isNullOrBlank() -> Provider.ANTIGRAVITY
            else -> Provider.CLAUDE
        }

        val targetClass = when (provider) {
            Provider.CLAUDE -> ClaudeLoginActivity::class.java
            Provider.ANTIGRAVITY -> AntigravityLoginActivity::class.java
            Provider.OPENCODE -> OpenCodeLoginActivity::class.java
            Provider.CODEX -> CodexLoginActivity::class.java
        }

        val forwarded = Intent(this, targetClass).apply {
            intent.extras?.let { putExtras(it) }
            putExtra(EXTRA_PROVIDER, provider.name)
        }
        forwarder.launch(forwarded)
    }

    companion object {
        const val EXTRA_ACCOUNT_ID = "account_id"
        const val EXTRA_PROVIDER = "provider"
        const val EXTRA_ENABLED = "enabled"

        // Claude WebView / cookie seeding
        const val EXTRA_START_URL = "start_url"
        const val EXTRA_SEED_SESSION_KEY = "seed_session_key"
        const val EXTRA_SEED_CF_CLEARANCE = "seed_cf_clearance"

        // OAuth token seeding (Antigravity & Codex)
        const val EXTRA_SEED_REFRESH_TOKEN = "seed_refresh_token"
        const val EXTRA_SEED_ACCESS_TOKEN = "seed_access_token"
        const val EXTRA_SEED_PROJECT_ID = "seed_project_id"
        const val EXTRA_SEED_EMAIL = "seed_email"
        const val EXTRA_SEED_CODEX_ACCOUNT_ID = "seed_codex_account_id"

        // OpenCode API key seeding
        const val EXTRA_SEED_API_KEY = "seed_api_key"

        fun createIntent(context: Context, provider: Provider, accountId: String? = null): Intent =
            Intent(context, LoginActivity::class.java).apply {
                putExtra(EXTRA_PROVIDER, provider.name)
                if (accountId != null) putExtra(EXTRA_ACCOUNT_ID, accountId)
            }
    }
}
