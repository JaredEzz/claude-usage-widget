package com.usage.claudewidget.auth

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import com.usage.claudewidget.data.AccountStorage
import com.usage.claudewidget.data.AuthState
import com.usage.claudewidget.data.Const
import com.usage.claudewidget.data.CookieHarvester
import com.usage.claudewidget.data.CookieJarLock
import com.usage.claudewidget.data.Provider
import com.usage.claudewidget.widget.UsageWidget
import com.usage.claudewidget.work.RefreshScheduler
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

/**
 * Interactive WebView login for Claude (claude.ai). Harvests sessionKey + cf_clearance cookies
 * and the exact WebView User-Agent into an account slot.
 */
class ClaudeLoginActivity : Activity() {

    private var webView: WebView? = null
    private val storage by lazy { AccountStorage.get(this) }
    private lateinit var accountId: String
    private var createdHere = false
    private var captured = false

    private val scope = MainScope()
    private val loginDone = CompletableDeferred<Unit>()

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val existing = intent.getStringExtra(LoginActivity.EXTRA_ACCOUNT_ID)
        if (existing != null && storage.accountExists(existing)) {
            accountId = existing
        } else {
            accountId = storage.createAccount(Provider.CLAUDE, "Claude")
            createdHere = true
        }

        scope.launch {
            CookieJarLock.mutex.withLock {
                startLogin()
                loginDone.await()
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun startLogin() {
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        val startUrl = intent.getStringExtra(LoginActivity.EXTRA_START_URL)
        val seedSession = intent.getStringExtra(LoginActivity.EXTRA_SEED_SESSION_KEY)
        val seedCf = intent.getStringExtra(LoginActivity.EXTRA_SEED_CF_CLEARANCE)

        if (startUrl == null && seedSession == null) {
            cm.removeAllCookies(null)
            cm.flush()
        }
        if (seedSession != null) {
            cm.setCookie(Const.BASE, "${Const.COOKIE_SESSION}=$seedSession; Domain=.claude.ai; Path=/")
            seedCf?.let { cm.setCookie(Const.BASE, "${Const.COOKIE_CF}=$it; Domain=.claude.ai; Path=/") }
        }

        val wv = WebView(this).apply {
            cm.setAcceptThirdPartyCookies(this, true)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            storage.setUserAgent(accountId, settings.userAgentString)

            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    tryCapture()
                }
            }
            loadUrl(startUrl ?: (if (seedSession != null) Const.BASE else Const.LOGIN_URL))
        }
        webView = wv
        setContentView(wv)
        pollForSessionCookie()
    }

    private fun pollForSessionCookie(attemptsLeft: Int = 60) {
        if (captured || attemptsLeft <= 0) return
        Handler(Looper.getMainLooper()).postDelayed({
            tryCapture()
            if (!captured) pollForSessionCookie(attemptsLeft - 1)
        }, 1500)
    }

    private fun tryCapture() {
        if (captured) return
        val cookies = CookieManager.getInstance().getCookie(Const.BASE) ?: return
        if (!cookies.contains("${Const.COOKIE_SESSION}=")) return

        captured = true
        CookieManager.getInstance().flush()
        CookieHarvester.harvest(storage, accountId)
        storage.setAuthState(accountId, AuthState.OK)
        if (intent.hasExtra(LoginActivity.EXTRA_ENABLED)) {
            storage.setEnabled(accountId, intent.getBooleanExtra(LoginActivity.EXTRA_ENABLED, true))
        }
        loginDone.complete(Unit)

        CoroutineScope(Dispatchers.Main).launch {
            RefreshScheduler.ensurePeriodic(this@ClaudeLoginActivity)
            if (storage.isEnabled(accountId)) {
                RefreshScheduler.refreshNow(this@ClaudeLoginActivity, accountId)
            }
            UsageWidget.updateAll(this@ClaudeLoginActivity)
            Toast.makeText(this@ClaudeLoginActivity, "Claude connected", Toast.LENGTH_SHORT).show()
            setResult(RESULT_OK, Intent().putExtra(LoginActivity.EXTRA_ACCOUNT_ID, accountId))
            finish()
        }
    }

    override fun onResume() {
        super.onResume()
        webView?.onResume()
        webView?.resumeTimers()
        tryCapture()
    }

    override fun onDestroy() {
        loginDone.complete(Unit)
        scope.cancel()
        if (!captured && createdHere && !storage.isLoggedIn(accountId)) {
            storage.removeAccount(accountId)
        }
        webView?.destroy()
        super.onDestroy()
    }
}
