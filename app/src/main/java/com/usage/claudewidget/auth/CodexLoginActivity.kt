package com.usage.claudewidget.auth

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.usage.claudewidget.data.AccountStorage
import com.usage.claudewidget.data.AuthState
import com.usage.claudewidget.data.Const
import com.usage.claudewidget.data.JwtUtil
import com.usage.claudewidget.data.Provider
import com.usage.claudewidget.widget.UsageWidget
import com.usage.claudewidget.work.RefreshScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID

/**
 * OpenAI ChatGPT / Codex OAuth 2.0 PKCE login using the Codex CLI loopback flow
 * (`http://localhost:1455/auth/callback`), plus manual callback URL / `~/.codex/auth.json` paste
 * and ADB seed support.
 */
class CodexLoginActivity : ComponentActivity() {

    private val storage by lazy { AccountStorage.get(this) }
    private lateinit var accountId: String
    private var createdHere = false
    private var completed = false
    private val scope = MainScope()

    private var serverSocket: ServerSocket? = null
    private var currentAuthUrl: String = ""
    private var codeVerifier: String = ""
    private var expectedState: String = ""

    private var isAuthenticatingState = mutableStateOf(false)
    private var statusMessageState = mutableStateOf("Opening browser for ChatGPT / Codex sign-in...")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val existing = intent.getStringExtra(LoginActivity.EXTRA_ACCOUNT_ID)
        if (existing != null && storage.accountExists(existing)) {
            accountId = existing
        } else {
            accountId = storage.createAccount(Provider.CODEX, "ChatGPT / Codex")
            createdHere = true
        }

        val seedRefresh = intent.getStringExtra(LoginActivity.EXTRA_SEED_REFRESH_TOKEN)
        val seedAccess = intent.getStringExtra(LoginActivity.EXTRA_SEED_ACCESS_TOKEN)
        if (!seedRefresh.isNullOrBlank() || !seedAccess.isNullOrBlank()) {
            handleSeedLogin(seedRefresh, seedAccess)
            return
        }

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    val isAuth by remember { isAuthenticatingState }
                    val status by remember { statusMessageState }
                    OAuthLoginScreen(
                        title = "Sign in to ChatGPT / Codex",
                        buttonLabel = "Open ChatGPT Sign-In in Browser",
                        isAuthenticating = isAuth,
                        statusMessage = status,
                        onOpenBrowser = { openBrowser(currentAuthUrl) },
                        onSubmitCode = { submitManual(it) },
                        manualHint = "Callback URL, auth code, or ~/.codex/auth.json",
                    )
                }
            }
        }

        startPkceOAuthServer()
    }

    private fun handleSeedLogin(seedRefresh: String?, seedAccess: String?) {
        if (!seedRefresh.isNullOrBlank()) storage.setCodexRefreshToken(accountId, seedRefresh)
        if (!seedAccess.isNullOrBlank()) storage.setCodexAccessToken(accountId, seedAccess)
        val acct = intent.getStringExtra(LoginActivity.EXTRA_SEED_CODEX_ACCOUNT_ID)
            ?: JwtUtil.extractCodexAccountId(null, seedAccess)
        if (!acct.isNullOrBlank()) storage.setCodexAccountId(accountId, acct)
        val email = intent.getStringExtra(LoginActivity.EXTRA_SEED_EMAIL)
            ?: JwtUtil.extractEmail(null, seedAccess)
        if (!email.isNullOrBlank()) {
            storage.setCodexEmail(accountId, email)
            storage.setLabel(accountId, email)
        }
        if (intent.hasExtra(LoginActivity.EXTRA_ENABLED)) {
            storage.setEnabled(accountId, intent.getBooleanExtra(LoginActivity.EXTRA_ENABLED, true))
        }
        storage.setAuthState(accountId, AuthState.OK)
        completed = true
        onLoginComplete("ChatGPT / Codex connected")
    }

    private fun generatePkce(): Pair<String, String> {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        val verifier = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        val challenge = Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        return verifier to challenge
    }

    private fun buildAuthUrl(challenge: String, state: String): String {
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        return "${Const.CODEX_AUTH_URL}?" + listOf(
            "response_type=code",
            "client_id=${enc(Const.CODEX_CLIENT_ID)}",
            "redirect_uri=${enc(Const.CODEX_REDIRECT_URI)}",
            "scope=${enc(Const.CODEX_SCOPES)}",
            "code_challenge=${enc(challenge)}",
            "code_challenge_method=S256",
            "id_token_add_organizations=true",
            "codex_cli_simplified_flow=true",
            "originator=codex_cli_rs",
            "state=${enc(state)}",
        ).joinToString("&")
    }

    private fun startPkceOAuthServer() {
        val (verifier, challenge) = generatePkce()
        codeVerifier = verifier
        expectedState = UUID.randomUUID().toString().replace("-", "")
        currentAuthUrl = buildAuthUrl(challenge, expectedState)

        scope.launch(Dispatchers.IO) {
            try {
                val server = ServerSocket(Const.CODEX_REDIRECT_PORT, 1, InetAddress.getByName("127.0.0.1"))
                serverSocket = server

                withContext(Dispatchers.Main) { openBrowser(currentAuthUrl) }

                val socket = server.accept()
                val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                val firstLine = reader.readLine().orEmpty()
                val path = firstLine.substringAfter("GET ", "").substringBefore(" HTTP")
                val callbackUri = Uri.parse("http://localhost$path")
                val code = callbackUri.getQueryParameter("code")
                val err = callbackUri.getQueryParameter("error")

                val html = if (!code.isNullOrBlank()) {
                    """
                    <!DOCTYPE html>
                    <html><head><meta name="viewport" content="width=device-width, initial-scale=1.0"></head>
                    <body style="font-family: -apple-system, Roboto, sans-serif; text-align: center; padding: 40px 20px; background: #0f172a; color: #f8fafc;">
                      <h2 style="color: #10b981;">✓ ChatGPT / Codex Connected</h2>
                      <p>You can close this tab and return to AI Usage.</p>
                    </body></html>
                    """.trimIndent()
                } else {
                    """
                    <!DOCTYPE html>
                    <html><body style="font-family: sans-serif; text-align: center; padding: 40px;">
                      <h2>Sign-in error: ${err ?: "missing code"}</h2>
                    </body></html>
                    """.trimIndent()
                }
                val bytes = html.toByteArray(Charsets.UTF_8)
                val resp = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=UTF-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                socket.getOutputStream().apply {
                    write(resp.toByteArray(Charsets.UTF_8))
                    write(bytes)
                    flush()
                }
                socket.close()
                server.close()

                if (!code.isNullOrBlank()) {
                    withContext(Dispatchers.Main) {
                        isAuthenticatingState.value = true
                        statusMessageState.value = "Exchanging token with OpenAI..."
                    }
                    val ok = exchangeCodeAndSave(code)
                    withContext(Dispatchers.Main) {
                        isAuthenticatingState.value = false
                        if (ok) {
                            completed = true
                            onLoginComplete("ChatGPT / Codex connected")
                        } else {
                            statusMessageState.value = "Token exchange failed. Please try again."
                        }
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    if (!completed) {
                        statusMessageState.value =
                            "Browser sign-in ready (if callback doesn't auto-return, paste the redirect URL or ~/.codex/auth.json below)."
                        openBrowser(currentAuthUrl)
                    }
                }
            }
        }
    }

    private fun openBrowser(url: String) {
        if (url.isBlank()) return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            statusMessageState.value = "Open the sign-in link in your browser or paste ~/.codex/auth.json below."
        }
    }

    private fun submitManual(raw: String) {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return

        // Support pasting ~/.codex/auth.json directly!
        if (trimmed.startsWith("{")) {
            if (importAuthJson(trimmed)) {
                completed = true
                onLoginComplete("ChatGPT / Codex imported")
                return
            } else {
                statusMessageState.value = "Could not parse auth.json (expected tokens.refresh_token or access_token)."
                return
            }
        }

        val code = if (trimmed.contains("code=")) {
            Uri.parse(if (trimmed.startsWith("http")) trimmed else "http://dummy?$trimmed")
                .getQueryParameter("code") ?: trimmed
        } else trimmed

        scope.launch {
            isAuthenticatingState.value = true
            statusMessageState.value = "Exchanging authorization code..."
            val ok = exchangeCodeAndSave(code)
            isAuthenticatingState.value = false
            if (ok) {
                completed = true
                onLoginComplete("ChatGPT / Codex connected")
            } else {
                statusMessageState.value = "Token exchange failed. Check the code/URL and try again."
            }
        }
    }

    private fun importAuthJson(jsonStr: String): Boolean = try {
        val root = JSONObject(jsonStr)
        val tokens = root.optJSONObject("tokens") ?: root
        val access = tokens.optString("access_token", "")
        val refresh = tokens.optString("refresh_token", "")
        val idToken = tokens.optString("id_token", "")
        val acct = tokens.optString("account_id", "").takeIf { it.isNotBlank() }
            ?: JwtUtil.extractCodexAccountId(idToken, access)
        val email = JwtUtil.extractEmail(idToken, access)
        if (access.isBlank() && refresh.isBlank()) {
            false
        } else {
            if (access.isNotBlank()) storage.setCodexAccessToken(accountId, access)
            if (refresh.isNotBlank()) storage.setCodexRefreshToken(accountId, refresh)
            if (!acct.isNullOrBlank()) storage.setCodexAccountId(accountId, acct)
            if (!email.isNullOrBlank()) {
                storage.setCodexEmail(accountId, email)
                storage.setLabel(accountId, email)
            }
            storage.setAuthState(accountId, AuthState.OK)
            true
        }
    } catch (_: Exception) {
        false
    }

    private suspend fun exchangeCodeAndSave(code: String): Boolean = withContext(Dispatchers.IO) {
        val client = OkHttpClient()
        val form = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("redirect_uri", Const.CODEX_REDIRECT_URI)
            .add("client_id", Const.CODEX_CLIENT_ID)
            .add("code_verifier", codeVerifier)
            .build()
        val req = Request.Builder()
            .url(Const.CODEX_TOKEN_URL)
            .header("Accept", "application/json")
            .post(form)
            .build()
        try {
            val tokenResp = client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext false
                JSONObject(resp.body?.string().orEmpty())
            }
            val accessToken = tokenResp.optString("access_token")
            val refreshToken = tokenResp.optString("refresh_token")
            val idToken = tokenResp.optString("id_token")
            val expiresIn = tokenResp.optLong("expires_in", 3600L)
            if (accessToken.isBlank()) return@withContext false

            storage.setCodexAccessToken(accountId, accessToken)
            if (refreshToken.isNotBlank()) storage.setCodexRefreshToken(accountId, refreshToken)
            storage.setCodexTokenExpiresAt(accountId, System.currentTimeMillis() + expiresIn * 1000L)
            JwtUtil.extractCodexAccountId(idToken, accessToken)?.let { storage.setCodexAccountId(accountId, it) }
            JwtUtil.extractEmail(idToken, accessToken)?.let {
                storage.setCodexEmail(accountId, it)
                storage.setLabel(accountId, it)
            }
            storage.setAuthState(accountId, AuthState.OK)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun onLoginComplete(message: String) {
        scope.launch(Dispatchers.Main) {
            RefreshScheduler.ensurePeriodic(this@CodexLoginActivity)
            if (storage.isEnabled(accountId)) {
                RefreshScheduler.refreshNow(this@CodexLoginActivity, accountId)
            }
            UsageWidget.updateAll(this@CodexLoginActivity)
            Toast.makeText(this@CodexLoginActivity, message, Toast.LENGTH_SHORT).show()
            setResult(Activity.RESULT_OK, Intent().putExtra(LoginActivity.EXTRA_ACCOUNT_ID, accountId))
            finish()
        }
    }

    override fun onDestroy() {
        try { serverSocket?.close() } catch (_: Exception) {}
        scope.cancel()
        if (!completed && createdHere && !storage.isLoggedIn(accountId)) {
            storage.removeAccount(accountId)
        }
        super.onDestroy()
    }
}
