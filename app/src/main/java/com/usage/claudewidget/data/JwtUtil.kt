package com.usage.claudewidget.data

import android.util.Base64
import org.json.JSONObject

/** Lightweight JWT payload decoder (no signature verification; used only to read OpenAI claims). */
object JwtUtil {
    fun decodePayload(jwt: String?): JSONObject? {
        if (jwt.isNullOrBlank()) return null
        val parts = jwt.split('.')
        if (parts.size < 2) return null
        return try {
            val padded = when (parts[1].length % 4) {
                2 -> parts[1] + "=="
                3 -> parts[1] + "="
                else -> parts[1]
            }
            val bytes = Base64.decode(padded, Base64.URL_SAFE or Base64.NO_WRAP)
            JSONObject(String(bytes, Charsets.UTF_8))
        } catch (_: Exception) {
            null
        }
    }

    fun extractCodexAccountId(idToken: String?, accessToken: String?): String? {
        for (tok in listOf(idToken, accessToken)) {
            val payload = decodePayload(tok) ?: continue
            val authObj = payload.optJSONObject("https://api.openai.com/auth")
            val fromAuth = authObj?.optString("chatgpt_account_id", "")?.takeIf { it.isNotBlank() }
            if (fromAuth != null) return fromAuth
            val direct = payload.optString("chatgpt_account_id", "").takeIf { it.isNotBlank() }
            if (direct != null) return direct
        }
        return null
    }

    fun extractEmail(idToken: String?, accessToken: String?): String? {
        for (tok in listOf(idToken, accessToken)) {
            val payload = decodePayload(tok) ?: continue
            val email = payload.optString("email", "").takeIf { it.isNotBlank() }
            if (email != null) return email
            val profile = payload.optJSONObject("https://api.openai.com/profile")
            val pEmail = profile?.optString("email", "")?.takeIf { it.isNotBlank() }
            if (pEmail != null) return pEmail
        }
        return null
    }
}
