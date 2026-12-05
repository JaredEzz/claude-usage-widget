package com.usage.claudewidget.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.usage.claudewidget.widget.TimeFmt
import java.util.UUID

/** A connected account for any supported provider. */
data class Account(
    val id: String,
    val provider: Provider,
    val label: String,
    val enabled: Boolean,
)

/**
 * Multi-provider, multi-account storage. Preserves existing SharedPreferences filenames and
 * legacy key names so in-place upgrades keep existing Claude sessions intact.
 */
class AccountStorage private constructor(
    private val secure: SharedPreferences,
    private val accounts: SharedPreferences,
    private val snapshot: SharedPreferences,
    private val bindings: SharedPreferences,
) {
    // ---- accounts registry (plain) ----

    fun listAccounts(): List<Account> {
        val ids = accounts.getStringSet(KEY_ACCOUNT_IDS, emptySet()).orEmpty()
        return ids.map { id ->
            Account(
                id = id,
                provider = provider(id),
                label = accounts.getString("$LABEL_PREFIX$id", null) ?: provider(id).displayName,
                enabled = isEnabled(id),
            )
        }.sortedWith(compareBy({ it.provider.ordinal }, { it.label.lowercase() }))
    }

    fun enabledAccounts(): List<Account> = listAccounts().filter { it.enabled }

    fun getAccount(accountId: String): Account? {
        if (!accountExists(accountId)) return null
        return Account(
            id = accountId,
            provider = provider(accountId),
            label = accounts.getString("$LABEL_PREFIX$accountId", null) ?: provider(accountId).displayName,
            enabled = isEnabled(accountId),
        )
    }

    /** Registers a new account for [provider] and returns its id. */
    fun createAccount(provider: Provider, label: String? = null): String {
        val id = UUID.randomUUID().toString().substring(0, 8)
        val ids = accounts.getStringSet(KEY_ACCOUNT_IDS, emptySet()).orEmpty().toMutableSet()
        ids.add(id)
        accounts.edit()
            .putStringSet(KEY_ACCOUNT_IDS, ids)
            .putString("$PROVIDER_PREFIX$id", provider.name)
            .putString("$LABEL_PREFIX$id", label ?: provider.displayName)
            .putBoolean("$ENABLED_PREFIX$id", true)
            .apply()
        return id
    }

    fun provider(accountId: String): Provider {
        val raw = accounts.getString("$PROVIDER_PREFIX$accountId", null)
        // Existing pre-unified accounts (e.g. abc8bac1) without a stored provider are Claude accounts.
        return Provider.fromNameOrDefault(raw, Provider.CLAUDE)
    }

    fun setProvider(accountId: String, provider: Provider) {
        accounts.edit().putString("$PROVIDER_PREFIX$accountId", provider.name).apply()
    }

    fun setLabel(accountId: String, label: String) {
        accounts.edit().putString("$LABEL_PREFIX$accountId", label).apply()
    }

    fun isEnabled(accountId: String): Boolean =
        accounts.getBoolean("$ENABLED_PREFIX$accountId", true)

    fun setEnabled(accountId: String, enabled: Boolean) {
        accounts.edit().putBoolean("$ENABLED_PREFIX$accountId", enabled).apply()
    }

    fun notifyOnReset(accountId: String): Boolean =
        accounts.getBoolean("$NOTIFY_PREFIX$accountId", false)

    fun setNotifyOnReset(accountId: String, enabled: Boolean) {
        accounts.edit().putBoolean("$NOTIFY_PREFIX$accountId", enabled).apply()
    }

    fun accountExists(accountId: String): Boolean =
        accounts.getStringSet(KEY_ACCOUNT_IDS, emptySet()).orEmpty().contains(accountId)

    /** Removes an account's secrets, snapshots, and registry entry. */
    fun removeAccount(accountId: String) {
        secure.edit()
            // Claude
            .remove("sessionKey:$accountId")
            .remove("cf_clearance:$accountId")
            .remove("user_agent:$accountId")
            .remove("org_id:$accountId")
            // Antigravity
            .remove("access_token:$accountId")
            .remove("refresh_token:$accountId")
            .remove("token_expires_at:$accountId")
            .remove("project_id:$accountId")
            .remove("email:$accountId")
            // OpenCode
            .remove("opencode_api_key:$accountId")
            // Codex
            .remove("codex_access_token:$accountId")
            .remove("codex_refresh_token:$accountId")
            .remove("codex_token_expires_at:$accountId")
            .remove("codex_account_id:$accountId")
            .remove("codex_email:$accountId")
            .apply()
        snapshot.edit()
            .remove("meters_json:$accountId")
            .remove("subtitle:$accountId")
            .remove("last_error:$accountId")
            .remove("models_json:$accountId")
            .remove("fh_util:$accountId")
            .remove("fh_reset:$accountId")
            .remove("wk_util:$accountId")
            .remove("wk_reset:$accountId")
            .remove("sc_label:$accountId")
            .remove("sc_util:$accountId")
            .remove("sc_reset:$accountId")
            .remove("g5h_util:$accountId")
            .remove("g5h_reset:$accountId")
            .remove("gwk_util:$accountId")
            .remove("gwk_reset:$accountId")
            .remove("c5h_util:$accountId")
            .remove("c5h_reset:$accountId")
            .remove("cwk_util:$accountId")
            .remove("cwk_reset:$accountId")
            .remove("fetched_at:$accountId")
            .remove("auth_state:$accountId")
            .apply()
        for ((widgetKey, boundId) in bindings.all) {
            if (boundId == accountId) bindings.edit().remove(widgetKey).apply()
        }
        val ids = accounts.getStringSet(KEY_ACCOUNT_IDS, emptySet()).orEmpty().toMutableSet()
        ids.remove(accountId)
        accounts.edit()
            .putStringSet(KEY_ACCOUNT_IDS, ids)
            .remove("$PROVIDER_PREFIX$accountId")
            .remove("$LABEL_PREFIX$accountId")
            .remove("$ENABLED_PREFIX$accountId")
            .remove("$NOTIFY_PREFIX$accountId")
            .apply()
    }

    // ---- Claude credentials (encrypted, per account) ----

    fun sessionKey(id: String): String? = secure.getString("sessionKey:$id", null)
    fun setSessionKey(id: String, v: String?) = secure.edit().putString("sessionKey:$id", v).apply()

    fun cfClearance(id: String): String? = secure.getString("cf_clearance:$id", null)
    fun setCfClearance(id: String, v: String?) = secure.edit().putString("cf_clearance:$id", v).apply()

    fun userAgent(id: String): String? = secure.getString("user_agent:$id", null)
    fun setUserAgent(id: String, v: String?) = secure.edit().putString("user_agent:$id", v).apply()

    fun orgId(id: String): String? = secure.getString("org_id:$id", null)
    fun setOrgId(id: String, v: String?) = secure.edit().putString("org_id:$id", v).apply()

    // ---- Antigravity credentials (encrypted, per account) ----

    fun agyAccessToken(id: String): String? = secure.getString("access_token:$id", null)
    fun setAgyAccessToken(id: String, v: String?) = secure.edit().putString("access_token:$id", v).apply()

    fun agyRefreshToken(id: String): String? = secure.getString("refresh_token:$id", null)
    fun setAgyRefreshToken(id: String, v: String?) = secure.edit().putString("refresh_token:$id", v).apply()

    fun agyTokenExpiresAt(id: String): Long = secure.getLong("token_expires_at:$id", 0L)
    fun setAgyTokenExpiresAt(id: String, v: Long) = secure.edit().putLong("token_expires_at:$id", v).apply()

    fun agyProjectId(id: String): String? = secure.getString("project_id:$id", null)
    fun setAgyProjectId(id: String, v: String?) = secure.edit().putString("project_id:$id", v).apply()

    fun agyEmail(id: String): String? = secure.getString("email:$id", null)
    fun setAgyEmail(id: String, v: String?) = secure.edit().putString("email:$id", v).apply()

    // ---- OpenCode Go credentials (encrypted, per account) ----

    fun openCodeApiKey(id: String): String? = secure.getString("opencode_api_key:$id", null)
    fun setOpenCodeApiKey(id: String, v: String?) = secure.edit().putString("opencode_api_key:$id", v).apply()

    // ---- ChatGPT / Codex credentials (encrypted, per account) ----

    fun codexAccessToken(id: String): String? = secure.getString("codex_access_token:$id", null)
    fun setCodexAccessToken(id: String, v: String?) = secure.edit().putString("codex_access_token:$id", v).apply()

    fun codexRefreshToken(id: String): String? = secure.getString("codex_refresh_token:$id", null)
    fun setCodexRefreshToken(id: String, v: String?) = secure.edit().putString("codex_refresh_token:$id", v).apply()

    fun codexTokenExpiresAt(id: String): Long = secure.getLong("codex_token_expires_at:$id", 0L)
    fun setCodexTokenExpiresAt(id: String, v: Long) = secure.edit().putLong("codex_token_expires_at:$id", v).apply()

    fun codexAccountId(id: String): String? = secure.getString("codex_account_id:$id", null)
    fun setCodexAccountId(id: String, v: String?) = secure.edit().putString("codex_account_id:$id", v).apply()

    fun codexEmail(id: String): String? = secure.getString("codex_email:$id", null)
    fun setCodexEmail(id: String, v: String?) = secure.edit().putString("codex_email:$id", v).apply()

    /** True when this account holds credentials for its provider. */
    fun isLoggedIn(id: String): Boolean = when (provider(id)) {
        Provider.CLAUDE -> !sessionKey(id).isNullOrBlank()
        Provider.ANTIGRAVITY -> !agyRefreshToken(id).isNullOrBlank() || !agyAccessToken(id).isNullOrBlank()
        Provider.OPENCODE -> !openCodeApiKey(id).isNullOrBlank()
        Provider.CODEX -> !codexRefreshToken(id).isNullOrBlank() || !codexAccessToken(id).isNullOrBlank()
    }

    // ---- unified usage snapshots (plain, read by widget + UI) ----

    fun fetchedAt(id: String): Long = snapshot.getLong("fetched_at:$id", 0L)
    fun fiveHourReset(id: String): Long = snapshot.getLong("fh_reset:$id", 0L)
    fun subtitle(id: String): String? = snapshot.getString("subtitle:$id", null)?.takeIf { it.isNotBlank() }
    fun lastError(id: String): String? = snapshot.getString("last_error:$id", null)?.takeIf { it.isNotBlank() }

    fun setLastError(id: String, err: String?) {
        val e = snapshot.edit()
        if (err.isNullOrBlank()) e.remove("last_error:$id") else e.putString("last_error:$id", err)
        e.apply()
    }

    fun authState(id: String): AuthState =
        AuthState.entries.getOrElse(snapshot.getInt("auth_state:$id", 0)) { AuthState.OK }

    fun setAuthState(id: String, v: AuthState) =
        snapshot.edit().putInt("auth_state:$id", v.ordinal).apply()

    fun saveMeters(
        id: String,
        meters: List<UsageMeter>,
        fetchedAtEpochMs: Long,
        fiveHourResetEpochMs: Long = 0L,
        subtitle: String? = null,
    ) {
        val e = snapshot.edit()
            .putString("meters_json:$id", UsageMeter.encodeList(meters))
            .putLong("fetched_at:$id", fetchedAtEpochMs)
            .putLong("fh_reset:$id", fiveHourResetEpochMs)
            .remove("last_error:$id")
        if (!subtitle.isNullOrBlank()) e.putString("subtitle:$id", subtitle)
        e.apply()
    }

    /**
     * Loads normalized meters for [id]. Falls back to legacy Claude keys (`fh_util`/`wk_util`)
     * on first upgrade before the first refresh finishes so existing widgets never go blank.
     */
    fun loadMeters(id: String): List<UsageMeter> {
        val raw = snapshot.getString("meters_json:$id", "").orEmpty()
        if (raw.isNotBlank()) {
            val decoded = UsageMeter.decodeList(raw)
            if (decoded.isNotEmpty()) return decoded
        }
        if (provider(id) == Provider.CLAUDE) {
            val fh = snapshot.getFloat("fh_util:$id", -1f)
            val wk = snapshot.getFloat("wk_util:$id", -1f)
            if (fh >= 0f || wk >= 0f) {
                return buildList {
                    if (fh >= 0f) add(UsageMeter("5H", fh, TimeFmt.FIVE_HOUR_MS, snapshot.getLong("fh_reset:$id", 0L), "claude"))
                    if (wk >= 0f) add(UsageMeter("1W", wk, TimeFmt.SEVEN_DAY_MS, snapshot.getLong("wk_reset:$id", 0L), "claude"))
                    val scLabel = snapshot.getString("sc_label:$id", "").orEmpty()
                    val scUtil = snapshot.getFloat("sc_util:$id", -1f)
                    if (scLabel.isNotBlank() && scUtil >= 0f) {
                        add(UsageMeter(scLabel, scUtil, TimeFmt.SEVEN_DAY_MS, snapshot.getLong("sc_reset:$id", 0L), "claude"))
                    }
                }
            }
        }
        return emptyList()
    }

    fun hasSnapshot(id: String): Boolean = loadMeters(id).isNotEmpty()

    /** Keep legacy Claude keys populated too for easy diagnostics / rollback safety. */
    fun saveClaudeSnapshot(id: String, s: ClaudeSnapshot) {
        val e = snapshot.edit()
            .putFloat("fh_util:$id", s.fiveHour.utilization)
            .putLong("fh_reset:$id", s.fiveHour.resetsAtEpochMs)
            .putFloat("wk_util:$id", s.sevenDay.utilization)
            .putLong("wk_reset:$id", s.sevenDay.resetsAtEpochMs)
        val sc = s.scopedWeekly
        if (sc != null) {
            e.putString("sc_label:$id", sc.label)
                .putFloat("sc_util:$id", sc.window.utilization)
                .putLong("sc_reset:$id", sc.window.resetsAtEpochMs)
        } else {
            e.remove("sc_label:$id").remove("sc_util:$id").remove("sc_reset:$id")
        }
        e.apply()
        saveMeters(id, s.toMeters(), s.fetchedAtEpochMs, s.fiveHour.resetsAtEpochMs)
    }

    // ---- Antigravity per-model quota cache ----

    fun saveModelQuotas(id: String, models: List<ModelQuota>) {
        val arr = org.json.JSONArray()
        for (m in models) {
            arr.put(
                org.json.JSONObject()
                    .put("modelId", m.modelId)
                    .put("label", m.label)
                    .put("short", m.short)
                    .put("family", m.family.name)
                    .put("remainingPct", m.remainingPct.toDouble())
                    .put("resetAt", m.resetsAtEpochMs)
                    .put("autocompleteOnly", m.autocompleteOnly)
            )
        }
        snapshot.edit().putString("models_json:$id", arr.toString()).apply()
    }

    fun loadModelQuotas(id: String): List<ModelQuota> {
        val raw = snapshot.getString("models_json:$id", "").orEmpty()
        if (raw.isBlank()) return emptyList()
        val out = mutableListOf<ModelQuota>()
        try {
            val arr = org.json.JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val family = try { ModelFamily.valueOf(o.optString("family", "OTHER")) }
                catch (_: Exception) { ModelFamily.OTHER }
                out.add(
                    ModelQuota(
                        modelId = o.optString("modelId"),
                        label = o.optString("label"),
                        short = o.optString("short").ifBlank { o.optString("modelId").take(6) },
                        family = family,
                        remainingPct = o.optDouble("remainingPct", 0.0).toFloat().coerceIn(0f, 100f),
                        resetsAtEpochMs = o.optLong("resetAt", 0L),
                        autocompleteOnly = o.optBoolean("autocompleteOnly", false),
                    )
                )
            }
        } catch (_: Exception) { /* corrupt cache */ }
        return out
    }

    // ---- widget bindings (plain) ----

    fun bindWidget(appWidgetId: Int, target: String) {
        bindings.edit().putString(appWidgetId.toString(), target).apply()
    }

    fun unbindWidget(appWidgetId: Int) {
        bindings.edit().remove(appWidgetId.toString()).apply()
    }

    /** Returns Const.WIDGET_BIND_ALL, a specific accountId, or null if unbound. */
    fun bindingFor(appWidgetId: Int): String? =
        bindings.getString(appWidgetId.toString(), null)

    fun allWidgetBindings(): Map<Int, String> =
        bindings.all.mapNotNull { (k, v) ->
            val id = k.toIntOrNull() ?: return@mapNotNull null
            val target = v as? String ?: return@mapNotNull null
            id to target
        }.toMap()

    /** Accounts that should be refreshed by periodic background sync (only enabled accounts). */
    fun refreshTargetAccountIds(): Set<String> =
        enabledAccounts().map { it.id }.toSet()

    companion object {
        private const val SECURE_PREFS = "claude_secure"
        private const val ACCOUNTS_PREFS = "claude_accounts"
        private const val SNAPSHOT_PREFS = "claude_usage"
        private const val BINDINGS_PREFS = "widget_bindings"

        private const val KEY_ACCOUNT_IDS = "account_ids"
        private const val PROVIDER_PREFIX = "provider:"
        private const val LABEL_PREFIX = "label:"
        private const val ENABLED_PREFIX = "enabled:"
        private const val NOTIFY_PREFIX = "notify:"

        @Volatile private var instance: AccountStorage? = null

        fun get(context: Context): AccountStorage =
            instance ?: synchronized(this) {
                instance ?: create(context.applicationContext).also { instance = it }
            }

        private fun create(appCtx: Context): AccountStorage {
            val masterKey = MasterKey.Builder(appCtx)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            val secure = EncryptedSharedPreferences.create(
                appCtx,
                SECURE_PREFS,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
            val accounts = appCtx.getSharedPreferences(ACCOUNTS_PREFS, Context.MODE_PRIVATE)
            val snapshot = appCtx.getSharedPreferences(SNAPSHOT_PREFS, Context.MODE_PRIVATE)
            val bindings = appCtx.getSharedPreferences(BINDINGS_PREFS, Context.MODE_PRIVATE)
            return AccountStorage(secure, accounts, snapshot, bindings)
        }
    }
}

enum class AuthState { OK, NEEDS_LOGIN }
