package com.usage.claudewidget.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

sealed interface FetchResult {
    data class Success(val meters: List<UsageMeter>) : FetchResult
    /** Credentials missing or rejected; user needs to re-authenticate. */
    data object NeedsLogin : FetchResult
    /** Transient error (no network, Cloudflare, rate limit, HTTP 5xx). Keep last snapshot. */
    data class Soft(val reason: String) : FetchResult
}

/**
 * Multi-provider usage fetcher. Dispatches on the account's [Provider] and persists normalized
 * meters + auth state back into [AccountStorage].
 */
class UsageRepository(private val context: Context, private val accountId: String) {

    private val storage = AccountStorage.get(context)
    private val client = OkHttpClient.Builder()
        .callTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    suspend fun refresh(): FetchResult = withContext(Dispatchers.IO) {
        if (!storage.accountExists(accountId)) return@withContext FetchResult.Soft("deleted")
        if (!storage.isLoggedIn(accountId)) {
            storage.setAuthState(accountId, AuthState.NEEDS_LOGIN)
            return@withContext FetchResult.NeedsLogin
        }

        val result = when (storage.provider(accountId)) {
            Provider.CLAUDE -> refreshClaude()
            Provider.ANTIGRAVITY -> refreshAntigravity()
            Provider.OPENCODE -> refreshOpenCode()
            Provider.CODEX -> refreshCodex()
        }

        if (storage.accountExists(accountId)) {
            when (result) {
                is FetchResult.Success -> {
                    storage.setAuthState(accountId, AuthState.OK)
                    storage.setLastError(accountId, null)
                }
                is FetchResult.NeedsLogin -> {
                    storage.setAuthState(accountId, AuthState.NEEDS_LOGIN)
                }
                is FetchResult.Soft -> {
                    storage.setAuthState(accountId, AuthState.OK)
                    storage.setLastError(accountId, result.reason)
                }
            }
        }
        result
    }

    // =========================================================================
    // 1. CLAUDE (claude.ai web session)
    // =========================================================================

    private suspend fun refreshClaude(): FetchResult {
        val org = storage.orgId(accountId) ?: when (val discovered = discoverClaudeOrg()) {
            null -> return FetchResult.Soft("org-unknown")
            else -> discovered.also { storage.setOrgId(accountId, it) }
        }

        val first = getClaudeUsage(org)
        return if (first is FetchResult.Soft && first.reason == "cloudflare") {
            val resolved = CloudflareResolver.resolve(context, storage, accountId)
            if (resolved) getClaudeUsage(org) else FetchResult.Soft("cloudflare-unresolved")
        } else {
            first
        }
    }

    private fun getClaudeUsage(org: String): FetchResult {
        val req = buildClaudeRequest(Const.usageUrl(org)) ?: return FetchResult.NeedsLogin
        return try {
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                when {
                    resp.code == 200 -> {
                        val snap = ClaudeSnapshot.parse(body, System.currentTimeMillis())
                        if (storage.accountExists(accountId)) {
                            storage.saveClaudeSnapshot(accountId, snap)
                        }
                        FetchResult.Success(snap.toMeters())
                    }
                    resp.code == 401 || resp.isRedirect -> {
                        storage.setLastError(accountId, "Session expired (HTTP ${resp.code})")
                        FetchResult.NeedsLogin
                    }
                    resp.code == 403 || resp.code == 503 || body.contains("Just a moment") ->
                        FetchResult.Soft("cloudflare")
                    else -> FetchResult.Soft("HTTP ${resp.code}")
                }
            }
        } catch (e: Exception) {
            FetchResult.Soft(e.message ?: "network error")
        }
    }

    private fun discoverClaudeOrg(): String? {
        val req = buildClaudeRequest(Const.ORGS_URL) ?: return null
        return try {
            client.newCall(req).execute().use { resp ->
                if (resp.code != 200) return null
                val arr = JSONArray(resp.body?.string().orEmpty())
                if (arr.length() == 0) return null
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val caps = o.optJSONArray("capabilities")
                    val isChat = caps != null && (0 until caps.length()).any {
                        caps.optString(it).contains("chat", true) ||
                            caps.optString(it).contains("claude_ai", true)
                    }
                    if (isChat) {
                        val name = o.optString("name")
                        if (name.isNotBlank()) storage.setLabel(accountId, name)
                        return o.optString("uuid").ifBlank { o.optString("id") }
                    }
                }
                arr.getJSONObject(0).let { o ->
                    val name = o.optString("name")
                    if (name.isNotBlank()) storage.setLabel(accountId, name)
                    o.optString("uuid").ifBlank { o.optString("id") }
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun buildClaudeRequest(url: String): Request? {
        val session = storage.sessionKey(accountId) ?: return null
        val cf = storage.cfClearance(accountId)
        val cookie = buildString {
            append("${Const.COOKIE_SESSION}=$session")
            if (!cf.isNullOrBlank()) append("; ${Const.COOKIE_CF}=$cf")
        }
        val b = Request.Builder()
            .url(url)
            .header("Cookie", cookie)
            .header("Accept", "application/json")
        storage.userAgent(accountId)?.takeIf { it.isNotBlank() }?.let { b.header("User-Agent", it) }
        return b.build()
    }

    // =========================================================================
    // 2. ANTIGRAVITY (Google Cloud Code OAuth)
    // =========================================================================

    private sealed interface TokenResult {
        data class Ok(val token: String) : TokenResult
        data class Expired(val reason: String) : TokenResult
        data class Transient(val reason: String) : TokenResult
    }

    private fun refreshAntigravity(): FetchResult {
        var token = when (val tr = getValidAgyAccessToken()) {
            is TokenResult.Ok -> tr.token
            is TokenResult.Expired -> {
                storage.setLastError(accountId, tr.reason)
                return FetchResult.NeedsLogin
            }
            is TokenResult.Transient -> {
                storage.setLastError(accountId, tr.reason)
                return FetchResult.Soft(tr.reason)
            }
        }

        var projectId = storage.agyProjectId(accountId)
        if (projectId.isNullOrBlank()) {
            projectId = resolveAgyProjectId(token)
            if (!projectId.isNullOrBlank()) storage.setAgyProjectId(accountId, projectId)
        }

        val now = System.currentTimeMillis()
        var summaryResult = fetchAgyQuotaSummary(token, projectId, now)
        if (summaryResult is AgySummaryResult.Unauthorized) {
            val refreshTok = storage.agyRefreshToken(accountId)
            if (refreshTok.isNullOrBlank()) {
                storage.setLastError(accountId, "Google token missing — tap Re-auth")
                return FetchResult.NeedsLogin
            }
            when (val tr = refreshAgyAccessToken(refreshTok)) {
                is TokenResult.Ok -> {
                    token = tr.token
                    summaryResult = fetchAgyQuotaSummary(token, projectId, now)
                }
                is TokenResult.Expired -> {
                    storage.setLastError(accountId, tr.reason)
                    return FetchResult.NeedsLogin
                }
                is TokenResult.Transient -> {
                    storage.setLastError(accountId, tr.reason)
                    return FetchResult.Soft(tr.reason)
                }
            }
        }

        // Fetch per-model quotas as well (also backfills Gemini bucket when quotaSummary omits it!).
        val models = fetchAgyAvailableModels(token, projectId)
        if (models.isNotEmpty() && storage.accountExists(accountId)) {
            storage.saveModelQuotas(accountId, models)
        }

        return when (val r = summaryResult) {
            is AgySummaryResult.Ok -> {
                val merged = r.snapshot.mergeWithModels(models, now)
                val meters = merged.toMeters()
                if (storage.accountExists(accountId) && meters.isNotEmpty()) {
                    storage.saveMeters(accountId, meters, now, merged.primaryFiveHourReset)
                }
                FetchResult.Success(meters)
            }
            is AgySummaryResult.Unauthorized -> {
                storage.setLastError(accountId, "Google auth rejected")
                FetchResult.NeedsLogin
            }
            is AgySummaryResult.Soft -> {
                // If quotaSummary failed transiently but fetchAvailableModels succeeded, still surface models!
                if (models.isNotEmpty()) {
                    val merged = AntigravitySnapshot(null, null, null, null, now).mergeWithModels(models, now)
                    val meters = merged.toMeters()
                    if (meters.isNotEmpty()) {
                        storage.saveMeters(accountId, meters, now, merged.primaryFiveHourReset)
                        return FetchResult.Success(meters)
                    }
                }
                FetchResult.Soft(r.reason)
            }
        }
    }

    private sealed interface AgySummaryResult {
        data class Ok(val snapshot: AntigravitySnapshot) : AgySummaryResult
        data object Unauthorized : AgySummaryResult
        data class Soft(val reason: String) : AgySummaryResult
    }

    private fun getValidAgyAccessToken(): TokenResult {
        val current = storage.agyAccessToken(accountId)
        val expiresAt = storage.agyTokenExpiresAt(accountId)
        if (!current.isNullOrBlank() && expiresAt > System.currentTimeMillis() + 60_000L) {
            return TokenResult.Ok(current)
        }
        val refreshToken = storage.agyRefreshToken(accountId)
        if (refreshToken.isNullOrBlank()) {
            // If we have a seeded access token without a refresh token, try using it directly.
            return if (!current.isNullOrBlank()) TokenResult.Ok(current)
            else TokenResult.Expired("Google token missing — tap Re-auth")
        }
        return refreshAgyAccessToken(refreshToken)
    }

    private fun refreshAgyAccessToken(refreshToken: String): TokenResult {
        val form = FormBody.Builder()
            .add("client_id", Const.GOOGLE_CLIENT_ID)
            .add("client_secret", Const.GOOGLE_CLIENT_SECRET)
            .add("refresh_token", refreshToken)
            .add("grant_type", "refresh_token")
            .build()
        val req = Request.Builder().url(Const.GOOGLE_TOKEN_URL).post(form).build()
        return try {
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                when (resp.code) {
                    200 -> {
                        val json = JSONObject(body)
                        val newTok = json.optString("access_token")
                        val expiresIn = json.optLong("expires_in", 3600L)
                        if (newTok.isNotBlank()) {
                            storage.setAgyAccessToken(accountId, newTok)
                            storage.setAgyTokenExpiresAt(accountId, System.currentTimeMillis() + expiresIn * 1000L)
                            TokenResult.Ok(newTok)
                        } else {
                            TokenResult.Transient("Google OAuth empty token")
                        }
                    }
                    400, 401, 403 -> {
                        val err = try { JSONObject(body).optString("error", "") } catch (_: Exception) { "" }
                        if (err == "invalid_grant" || err == "invalid_client" || err == "unauthorized_client" || resp.code == 401) {
                            TokenResult.Expired("Google session revoked ($err) — tap Re-auth")
                        } else {
                            TokenResult.Transient("Google OAuth HTTP ${resp.code}")
                        }
                    }
                    429 -> TokenResult.Transient("rate-limit")
                    else -> TokenResult.Transient("Google OAuth HTTP ${resp.code}")
                }
            }
        } catch (e: Exception) {
            TokenResult.Transient(e.message ?: "network error")
        }
    }

    private fun resolveAgyProjectId(accessToken: String): String? {
        val bodyJson = JSONObject().put(
            "metadata",
            JSONObject()
                .put("ideType", "ANTIGRAVITY")
                .put("platform", "PLATFORM_UNSPECIFIED")
                .put("pluginType", "GEMINI")
        )
        val req = Request.Builder()
            .url(Const.LOAD_CODE_ASSIST_URL)
            .header("Authorization", "Bearer $accessToken")
            .header("User-Agent", Const.AGY_USER_AGENT)
            .header("Content-Type", "application/json")
            .post(bodyJson.toString().toRequestBody("application/json".toMediaType()))
            .build()
        return try {
            client.newCall(req).execute().use { resp ->
                if (resp.code != 200) return null
                val json = JSONObject(resp.body?.string().orEmpty())
                when (val comp = json.opt("cloudaicompanionProject")) {
                    is String -> comp.takeIf { it.isNotBlank() }
                    is JSONObject -> comp.optString("id").takeIf { it.isNotBlank() }
                    else -> null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchAgyQuotaSummary(accessToken: String, projectId: String?, now: Long): AgySummaryResult {
        val bodyJson = JSONObject().apply {
            if (!projectId.isNullOrBlank()) put("project", projectId)
        }
        val req = Request.Builder()
            .url(Const.QUOTA_SUMMARY_URL)
            .header("Authorization", "Bearer $accessToken")
            .header("User-Agent", Const.AGY_USER_AGENT)
            .header("Content-Type", "application/json")
            .post(bodyJson.toString().toRequestBody("application/json".toMediaType()))
            .build()
        return try {
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                when (resp.code) {
                    200 -> AgySummaryResult.Ok(AntigravitySnapshot.parseQuotaSummary(body, now))
                    401, 403 -> AgySummaryResult.Unauthorized
                    429 -> AgySummaryResult.Soft("rate-limit")
                    else -> AgySummaryResult.Soft("HTTP ${resp.code}")
                }
            }
        } catch (e: Exception) {
            AgySummaryResult.Soft(e.message ?: "network error")
        }
    }

    private fun fetchAgyAvailableModels(accessToken: String, projectId: String?): List<ModelQuota> {
        val bodyJson = JSONObject().apply {
            if (!projectId.isNullOrBlank()) put("project", projectId)
        }
        val bigClient = OkHttpClient.Builder().callTimeout(45, TimeUnit.SECONDS).build()
        val req = Request.Builder()
            .url(Const.MODELS_URL)
            .header("Authorization", "Bearer $accessToken")
            .header("User-Agent", Const.AGY_USER_AGENT)
            .header("Content-Type", "application/json")
            .post(bodyJson.toString().toRequestBody("application/json".toMediaType()))
            .build()
        return try {
            bigClient.newCall(req).execute().use { resp ->
                if (resp.code != 200) {
                    Log.w("UsageWidget", "fetchAvailableModels HTTP ${resp.code}")
                    return emptyList()
                }
                ModelQuota.parseAvailableModels(resp.body?.string().orEmpty())
            }
        } catch (e: Exception) {
            Log.w("UsageWidget", "fetchAvailableModels failed: ${e.message}")
            emptyList()
        }
    }

    // =========================================================================
    // 3. OPENCODE GO
    // =========================================================================

    private fun refreshOpenCode(): FetchResult {
        val key = storage.openCodeApiKey(accountId) ?: return FetchResult.NeedsLogin
        val req = Request.Builder()
            .url(Const.OPENCODE_USAGE_URL)
            .header("Authorization", "Bearer $key")
            .header("User-Agent", Const.OPENCODE_USER_AGENT)
            .header("Accept", "application/json")
            .get()
            .build()
        return try {
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                when (resp.code) {
                    200 -> {
                        val now = System.currentTimeMillis()
                        val snap = OpenCodeSnapshot.parse(body, now)
                        val meters = snap.toMeters()
                        if (storage.accountExists(accountId)) {
                            storage.saveMeters(accountId, meters, now, snap.rolling.resetsAtEpochMs)
                        }
                        FetchResult.Success(meters)
                    }
                    401, 403 -> {
                        storage.setLastError(accountId, "API key rejected (HTTP ${resp.code})")
                        FetchResult.NeedsLogin
                    }
                    429 -> FetchResult.Soft("rate-limit")
                    else -> FetchResult.Soft("HTTP ${resp.code}")
                }
            }
        } catch (e: Exception) {
            FetchResult.Soft(e.message ?: "network error")
        }
    }

    // =========================================================================
    // 4. CHATGPT / CODEX (OpenAI OAuth PKCE + wham/usage)
    // =========================================================================

    private fun refreshCodex(): FetchResult {
        val token = when (val tr = getValidCodexAccessToken()) {
            is TokenResult.Ok -> tr.token
            is TokenResult.Expired -> {
                storage.setLastError(accountId, tr.reason)
                return FetchResult.NeedsLogin
            }
            is TokenResult.Transient -> {
                storage.setLastError(accountId, tr.reason)
                return FetchResult.Soft(tr.reason)
            }
        }
        val first = fetchCodexUsage(token)
        if (first is FetchResult.NeedsLogin) {
            val refreshTok = storage.codexRefreshToken(accountId)
            if (refreshTok.isNullOrBlank()) return first
            return when (val tr = refreshCodexAccessToken(refreshTok)) {
                is TokenResult.Ok -> fetchCodexUsage(tr.token)
                is TokenResult.Expired -> {
                    storage.setLastError(accountId, tr.reason)
                    FetchResult.NeedsLogin
                }
                is TokenResult.Transient -> {
                    storage.setLastError(accountId, tr.reason)
                    FetchResult.Soft(tr.reason)
                }
            }
        }
        return first
    }

    private fun getValidCodexAccessToken(): TokenResult {
        val current = storage.codexAccessToken(accountId)
        val expiresAt = storage.codexTokenExpiresAt(accountId)
        if (!current.isNullOrBlank() && (expiresAt <= 0L || expiresAt > System.currentTimeMillis() + 60_000L)) {
            return TokenResult.Ok(current)
        }
        val refreshToken = storage.codexRefreshToken(accountId)
        if (refreshToken.isNullOrBlank()) {
            return if (!current.isNullOrBlank()) TokenResult.Ok(current)
            else TokenResult.Expired("ChatGPT token missing — tap Re-auth")
        }
        return refreshCodexAccessToken(refreshToken)
    }

    private fun refreshCodexAccessToken(refreshToken: String): TokenResult {
        val form = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("refresh_token", refreshToken)
            .add("client_id", Const.CODEX_CLIENT_ID)
            .build()
        val req = Request.Builder()
            .url(Const.CODEX_TOKEN_URL)
            .header("Accept", "application/json")
            .post(form)
            .build()
        return try {
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                when (resp.code) {
                    200 -> {
                        val json = JSONObject(body)
                        val newAccess = json.optString("access_token")
                        val newRefresh = json.optString("refresh_token")
                        val idToken = json.optString("id_token")
                        val expiresIn = json.optLong("expires_in", 3600L)
                        if (newAccess.isBlank()) return TokenResult.Transient("ChatGPT OAuth empty token")
                        storage.setCodexAccessToken(accountId, newAccess)
                        // OpenAI rotates refresh tokens — always persist the new one if present!
                        if (newRefresh.isNotBlank()) storage.setCodexRefreshToken(accountId, newRefresh)
                        storage.setCodexTokenExpiresAt(accountId, System.currentTimeMillis() + expiresIn * 1000L)
                        JwtUtil.extractCodexAccountId(idToken, newAccess)?.let { storage.setCodexAccountId(accountId, it) }
                        JwtUtil.extractEmail(idToken, newAccess)?.let {
                            storage.setCodexEmail(accountId, it)
                            storage.setLabel(accountId, it)
                        }
                        TokenResult.Ok(newAccess)
                    }
                    400, 401, 403 -> {
                        val err = try { JSONObject(body).optString("error", "") } catch (_: Exception) { "" }
                        if (err == "invalid_grant" || resp.code == 401) {
                            TokenResult.Expired("ChatGPT session expired ($err) — tap Re-auth")
                        } else {
                            TokenResult.Transient("ChatGPT OAuth HTTP ${resp.code}")
                        }
                    }
                    429 -> TokenResult.Transient("rate-limit")
                    else -> TokenResult.Transient("ChatGPT OAuth HTTP ${resp.code}")
                }
            }
        } catch (e: Exception) {
            TokenResult.Transient(e.message ?: "network error")
        }
    }

    private fun fetchCodexUsage(accessToken: String): FetchResult {
        val b = Request.Builder()
            .url(Const.CODEX_USAGE_URL)
            .header("Authorization", "Bearer $accessToken")
            .header("User-Agent", Const.CODEX_USER_AGENT)
            .header("Accept", "application/json")
            .get()
        storage.codexAccountId(accountId)?.takeIf { it.isNotBlank() }?.let {
            b.header("ChatGPT-Account-Id", it)
        }
        return try {
            client.newCall(b.build()).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                when (resp.code) {
                    200 -> {
                        val now = System.currentTimeMillis()
                        val snap = CodexSnapshot.parse(body, now)
                        if (storage.accountExists(accountId)) {
                            snap.accountId?.let { storage.setCodexAccountId(accountId, it) }
                            snap.email?.let {
                                storage.setCodexEmail(accountId, it)
                                storage.setLabel(accountId, it)
                            }
                            val planLabel = snap.planType?.replaceFirstChar { it.uppercase() }
                            storage.saveMeters(
                                id = accountId,
                                meters = snap.meters,
                                fetchedAtEpochMs = now,
                                fiveHourResetEpochMs = snap.primaryFiveHourReset,
                                subtitle = planLabel,
                            )
                        }
                        FetchResult.Success(snap.meters)
                    }
                    401 -> {
                        storage.setLastError(accountId, "ChatGPT auth expired (HTTP 401)")
                        FetchResult.NeedsLogin
                    }
                    403 -> FetchResult.Soft("HTTP 403")
                    429 -> FetchResult.Soft("rate-limit")
                    else -> FetchResult.Soft("HTTP ${resp.code}")
                }
            }
        } catch (e: Exception) {
            FetchResult.Soft(e.message ?: "network error")
        }
    }
}
