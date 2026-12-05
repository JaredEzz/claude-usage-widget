package com.usage.claudewidget.data

import com.usage.claudewidget.widget.TimeFmt
import org.json.JSONArray
import org.json.JSONObject

/** Supported AI usage providers. */
enum class Provider(
    val displayName: String,
    val shortName: String,
    val accentKey: String,
) {
    CLAUDE("Claude", "Claude", "claude"),
    ANTIGRAVITY("Antigravity", "AGY", "gemini"),
    OPENCODE("OpenCode Go", "OpenCode", "opencode"),
    CODEX("ChatGPT / Codex", "Codex", "codex"),
    ;

    companion object {
        fun fromNameOrDefault(raw: String?, default: Provider = CLAUDE): Provider =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: default
    }
}

/** One usage window (5-hour, 7-day, monthly, etc.). */
data class Window(
    val utilization: Float,      // percent USED, 0..100
    val resetsAtEpochMs: Long,   // absolute reset time in epoch ms, 0 if unknown
)

/**
 * Provider-agnostic usage meter persisted to SharedPreferences and rendered uniformly on the
 * widget and in the app.
 */
data class UsageMeter(
    val label: String,           // e.g. "5H", "1W", "Fable", "Gem 1W", "Cld 5H", "1M"
    val usedPct: Float,          // 0..100 (% USED)
    val windowDurationMs: Long,  // e.g. 5h, 7d, 30d; 0 when unknown
    val resetsAtEpochMs: Long,   // absolute reset epoch ms; 0 when unknown
    val accentKey: String,       // "claude", "gemini", "opencode", "codex", "gpt"
) {
    fun toJson(): JSONObject = JSONObject()
        .put("label", label)
        .put("usedPct", usedPct.toDouble())
        .put("windowMs", windowDurationMs)
        .put("resetAt", resetsAtEpochMs)
        .put("accent", accentKey)

    companion object {
        fun fromJson(o: JSONObject): UsageMeter = UsageMeter(
            label = o.optString("label", ""),
            usedPct = o.optDouble("usedPct", 0.0).toFloat().coerceIn(0f, 100f),
            windowDurationMs = o.optLong("windowMs", 0L),
            resetsAtEpochMs = o.optLong("resetAt", 0L),
            accentKey = o.optString("accent", "claude"),
        )

        fun encodeList(meters: List<UsageMeter>): String {
            val arr = JSONArray()
            meters.forEach { arr.put(it.toJson()) }
            return arr.toString()
        }

        fun decodeList(raw: String): List<UsageMeter> {
            if (raw.isBlank()) return emptyList()
            val out = mutableListOf<UsageMeter>()
            try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    out.add(fromJson(o))
                }
            } catch (_: Exception) { /* corrupt cache */ }
            return out
        }
    }
}

/** A model-scoped weekly window for Claude, e.g. Fable. */
data class ScopedWindow(
    val label: String,
    val window: Window,
)

/** Parsed snapshot of Claude's /api/organizations/{id}/usage endpoint. */
data class ClaudeSnapshot(
    val fiveHour: Window,
    val sevenDay: Window,
    val scopedWeekly: ScopedWindow?,
    val fetchedAtEpochMs: Long,
) {
    fun toMeters(): List<UsageMeter> = buildList {
        add(UsageMeter("5H", fiveHour.utilization, TimeFmt.FIVE_HOUR_MS, fiveHour.resetsAtEpochMs, "claude"))
        add(UsageMeter("1W", sevenDay.utilization, TimeFmt.SEVEN_DAY_MS, sevenDay.resetsAtEpochMs, "claude"))
        scopedWeekly?.let { sc ->
            add(UsageMeter(sc.label, sc.window.utilization, TimeFmt.SEVEN_DAY_MS, sc.window.resetsAtEpochMs, "claude"))
        }
    }

    companion object {
        fun parse(body: String, now: Long): ClaudeSnapshot {
            val root = JSONObject(body)
            return ClaudeSnapshot(
                fiveHour = root.optJSONObject("five_hour")?.toWindow() ?: Window(0f, 0L),
                sevenDay = root.optJSONObject("seven_day")?.toWindow() ?: Window(0f, 0L),
                scopedWeekly = root.scopedWeekly(),
                fetchedAtEpochMs = now,
            )
        }

        private fun JSONObject.toWindow(): Window {
            val util = optDouble("utilization", 0.0).toFloat().coerceIn(0f, 100f)
            val reset = optString("resets_at", "")
            return Window(util, Iso8601.toEpochMs(reset))
        }

        private fun JSONObject.scopedWeekly(): ScopedWindow? {
            val limits = optJSONArray("limits") ?: return null
            for (i in 0 until limits.length()) {
                val entry = limits.optJSONObject(i) ?: continue
                if (entry.optString("kind") != "weekly_scoped") continue
                val label = entry.optJSONObject("scope")
                    ?.optJSONObject("model")
                    ?.optString("display_name")
                    ?.takeIf { it.isNotBlank() } ?: continue
                val window = Window(
                    entry.optDouble("percent", 0.0).toFloat().coerceIn(0f, 100f),
                    Iso8601.toEpochMs(entry.optString("resets_at", "")),
                )
                return ScopedWindow(label, window)
            }
            return null
        }
    }
}

/**
 * Snapshot of Antigravity usage combined from /v1internal:retrieveUserQuotaSummary
 * and /v1internal:fetchAvailableModels.
 */
data class AntigravitySnapshot(
    val gemini5h: Window?,
    val geminiWeekly: Window?,
    val claude5h: Window?,
    val claudeWeekly: Window?,
    val fetchedAtEpochMs: Long,
) {
    /** Primary 5h reset time (for optional reset notifications). */
    val primaryFiveHourReset: Long
        get() = listOfNotNull(claude5h?.resetsAtEpochMs, gemini5h?.resetsAtEpochMs)
            .firstOrNull { it > 0L } ?: 0L

    fun toMeters(): List<UsageMeter> = buildList {
        gemini5h?.let {
            add(UsageMeter("Gem 5H", it.utilization, TimeFmt.FIVE_HOUR_MS, it.resetsAtEpochMs, "gemini"))
        }
        geminiWeekly?.let {
            add(UsageMeter("Gem 1W", it.utilization, TimeFmt.SEVEN_DAY_MS, it.resetsAtEpochMs, "gemini"))
        }
        claude5h?.let {
            add(UsageMeter("Cld 5H", it.utilization, TimeFmt.FIVE_HOUR_MS, it.resetsAtEpochMs, "claude"))
        }
        claudeWeekly?.let {
            add(UsageMeter("Cld 1W", it.utilization, TimeFmt.SEVEN_DAY_MS, it.resetsAtEpochMs, "claude"))
        }
    }

    /**
     * Google's retrieveUserQuotaSummary sometimes omits Gemini buckets (returning only 3p/Claude)
     * or omits resetTime on unused 100%-remaining buckets. Backfill missing windows from
     * fetchAvailableModels so Gemini quota is always shown accurately.
     */
    fun mergeWithModels(models: List<ModelQuota>, now: Long): AntigravitySnapshot {
        if (models.isEmpty()) return this

        var g5h = gemini5h
        var gwk = geminiWeekly
        var c5h = claude5h
        var cwk = claudeWeekly

        if (g5h == null && gwk == null) {
            val geminiModels = models.filter { it.family == ModelFamily.GEMINI && !it.autocompleteOnly }
                .ifEmpty { models.filter { it.family == ModelFamily.GEMINI } }
            val worst = geminiModels.minByOrNull { it.remainingPct }
            if (worst != null) {
                val used = (100f - worst.remainingPct).coerceIn(0f, 100f)
                val win = Window(used, worst.resetsAtEpochMs)
                val untilResetMs = worst.resetsAtEpochMs - now
                if (untilResetMs > 6L * 3600_000L) {
                    gwk = win
                } else {
                    g5h = win
                }
            }
        }

        val claudeModels = models.filter { it.family == ModelFamily.CLAUDE }
        val worstClaude = claudeModels.minByOrNull { it.remainingPct }
        if (c5h == null && cwk == null && worstClaude != null) {
            val used = (100f - worstClaude.remainingPct).coerceIn(0f, 100f)
            val win = Window(used, worstClaude.resetsAtEpochMs)
            if (worstClaude.resetsAtEpochMs - now > 6L * 3600_000L) {
                cwk = win
            } else {
                c5h = win
            }
        } else if (c5h != null && c5h.resetsAtEpochMs <= 0L && worstClaude != null && worstClaude.resetsAtEpochMs > 0L) {
            if (worstClaude.resetsAtEpochMs - now <= 6L * 3600_000L) {
                c5h = c5h.copy(resetsAtEpochMs = worstClaude.resetsAtEpochMs)
            }
        }

        return copy(gemini5h = g5h, geminiWeekly = gwk, claude5h = c5h, claudeWeekly = cwk)
    }

    companion object {
        fun parseQuotaSummary(body: String, now: Long): AntigravitySnapshot {
            val root = JSONObject(body)
            val groups = root.optJSONArray("groups") ?: JSONArray()
            var gemini5h: Window? = null
            var geminiWeekly: Window? = null
            var claude5h: Window? = null
            var claudeWeekly: Window? = null

            for (i in 0 until groups.length()) {
                val group = groups.optJSONObject(i) ?: continue
                val displayName = group.optString("displayName", "")
                val isGemini = displayName.contains("Gemini", ignoreCase = true)
                val isClaude = displayName.contains("Claude", ignoreCase = true) ||
                    displayName.contains("GPT", ignoreCase = true) ||
                    displayName.contains("3p", ignoreCase = true)

                val buckets = group.optJSONArray("buckets") ?: JSONArray()
                for (j in 0 until buckets.length()) {
                    val bucket = buckets.optJSONObject(j) ?: continue
                    val windowType = bucket.optString("window", "")
                    val bucketId = bucket.optString("bucketId", "")
                    val remFrac = bucket.optDouble("remainingFraction", 1.0).toFloat()
                    val util = ((1.0f - remFrac) * 100f).coerceIn(0f, 100f)
                    val resetTime = bucket.optString("resetTime", "")
                    val resetEpochMs = if (resetTime.isNotBlank()) Iso8601.toEpochMs(resetTime) else 0L
                    val win = Window(util, resetEpochMs)

                    if (isGemini) {
                        if (windowType == "5h" || bucketId.contains("5h")) {
                            gemini5h = win
                        } else if (windowType == "weekly" || bucketId.contains("weekly")) {
                            geminiWeekly = win
                        }
                    } else if (isClaude) {
                        if (windowType == "5h" || bucketId.contains("5h")) {
                            claude5h = win
                        } else if (windowType == "weekly" || bucketId.contains("weekly")) {
                            claudeWeekly = win
                        }
                    }
                }
            }

            return AntigravitySnapshot(
                gemini5h = gemini5h,
                geminiWeekly = geminiWeekly,
                claude5h = claude5h,
                claudeWeekly = claudeWeekly,
                fetchedAtEpochMs = now,
            )
        }
    }
}

/** Model family for color-coding Antigravity per-model meters. */
enum class ModelFamily { CLAUDE, GEMINI, GPT, OTHER }

/**
 * One row of per-model quota from Google Cloud Code API's /v1internal:fetchAvailableModels.
 * [remainingPct] is 0..100 REMAINING (matching `antigravity-usage`).
 */
data class ModelQuota(
    val modelId: String,
    val label: String,
    val short: String,
    val family: ModelFamily,
    val remainingPct: Float,
    val resetsAtEpochMs: Long,
    val autocompleteOnly: Boolean,
) {
    companion object {
        fun parseAvailableModels(body: String): List<ModelQuota> {
            val out = mutableListOf<ModelQuota>()
            val root = try { JSONObject(body) } catch (_: Exception) { return out }
            val modelsObj = root.optJSONObject("models") ?: root
            val keys = modelsObj.keys()
            while (keys.hasNext()) {
                val modelId = keys.next()
                if (modelId.startsWith("chat_") || modelId.startsWith("tab_")) continue
                if ("image" in modelId) continue
                if (modelId.startsWith("rev")) continue
                if ("mquery" in modelId || "lite" in modelId) continue
                val model = modelsObj.optJSONObject(modelId) ?: continue
                val quota = model.optJSONObject("quotaInfo") ?: continue
                val label = model.optString("displayName", "").ifBlank {
                    model.optString("label", "").ifBlank { modelId }
                }
                val remFrac = quota.optDouble("remainingFraction", Double.NaN)
                if (remFrac.isNaN()) continue
                val remaining = (remFrac.toFloat() * 100f).coerceIn(0f, 100f)
                val resetTime = quota.optString("resetTime", "")
                val resetEpochMs = if (resetTime.isNotBlank()) Iso8601.toEpochMs(resetTime) else 0L
                out.add(
                    ModelQuota(
                        modelId = modelId,
                        label = label,
                        short = shortCode(modelId, label),
                        family = familyOf(modelId, label),
                        remainingPct = remaining,
                        resetsAtEpochMs = resetEpochMs,
                        autocompleteOnly = modelId.contains("gemini-2.5") || "Gemini 2.5" in label,
                    )
                )
            }
            val familyRank = mapOf(
                ModelFamily.GEMINI to 0,
                ModelFamily.CLAUDE to 1,
                ModelFamily.GPT to 2,
                ModelFamily.OTHER to 3,
            )
            return out.sortedWith(compareBy({ familyRank[it.family] ?: 9 }, { it.remainingPct }, { it.short }))
        }

        private fun familyOf(modelId: String, label: String): ModelFamily {
            val hay = "$modelId $label".lowercase()
            return when {
                "claude" in hay -> ModelFamily.CLAUDE
                "gpt" in hay || "oss" in hay -> ModelFamily.GPT
                "gemini" in hay -> ModelFamily.GEMINI
                else -> ModelFamily.OTHER
            }
        }

        fun shortCode(modelId: String, label: String): String {
            val id = modelId.lowercase()
            Regex("""claude-(opus|sonnet)-(\d+)(?:[.\-](\d+))?(?:-(high|medium|low|thinking))?""").find(id)?.let { m ->
                val gen = if (m.groupValues[1] == "opus") "OP" else "SN"
                val ver = m.groupValues[2] + m.groupValues[3].takeIf { it.isNotEmpty() }?.let { ".$it" }.orEmpty()
                val suffix = when (m.groupValues[4]) {
                    "high" -> "·H"
                    "medium" -> "·M"
                    "low" -> "·L"
                    "thinking" -> "T"
                    else -> if ("thinking" in label.lowercase()) "T" else ""
                }
                return "$gen $ver$suffix"
            }
            if ("gpt-oss" in id || "gpt_oss" in id) return "GOSS"
            Regex("""gpt-(\d+(?:\.\d+)?)""").find(id)?.let { return "GPT ${it.groupValues[1]}" }
            Regex("""gemini-(\d+(?:\.\d+)?)(?:-([a-z]+))?(?:-([a-z]+))?""").find(id)?.let { m ->
                val ver = m.groupValues[1]
                val tier = m.groupValues[2].takeIf { it.isNotEmpty() }?.first()?.uppercase() ?: ""
                val level = m.groupValues[3].takeIf { it.isNotEmpty() }?.first()?.uppercase()?.let { "·$it" } ?: ""
                return "G$ver$tier$level"
            }
            return label.split(Regex("""[\s\-_/]+""")).filter { it.isNotEmpty() }
                .take(3).joinToString("") { it.take(1).uppercase() }.take(6).ifBlank { modelId.take(6).uppercase() }
        }
    }
}

/** Snapshot of OpenCode Go usage from GET https://opencode.ai/zen/go/v1/usage. */
data class OpenCodeSnapshot(
    val rolling: Window,
    val weekly: Window,
    val monthly: Window,
    val fetchedAtEpochMs: Long,
) {
    fun toMeters(): List<UsageMeter> = listOf(
        UsageMeter("5H", rolling.utilization, TimeFmt.FIVE_HOUR_MS, rolling.resetsAtEpochMs, "opencode"),
        UsageMeter("1W", weekly.utilization, TimeFmt.SEVEN_DAY_MS, weekly.resetsAtEpochMs, "opencode"),
        UsageMeter("1M", monthly.utilization, TimeFmt.THIRTY_DAY_MS, monthly.resetsAtEpochMs, "opencode"),
    )

    companion object {
        fun parse(body: String, now: Long): OpenCodeSnapshot {
            val usage = JSONObject(body).optJSONObject("usage") ?: JSONObject()
            return OpenCodeSnapshot(
                rolling = window(usage, "rolling"),
                weekly = window(usage, "weekly"),
                monthly = window(usage, "monthly"),
                fetchedAtEpochMs = now,
            )
        }

        private fun window(usage: JSONObject, name: String): Window {
            val o = usage.optJSONObject(name) ?: JSONObject()
            val pct = o.optDouble("percent", 0.0).toFloat().coerceIn(0f, 100f)
            val reset = Iso8601.toEpochMs(o.optString("resetsAt", ""))
            return Window(pct, reset)
        }
    }
}

/** Snapshot of ChatGPT / Codex usage from GET https://chatgpt.com/backend-api/wham/usage. */
data class CodexSnapshot(
    val planType: String?,
    val email: String?,
    val accountId: String?,
    val meters: List<UsageMeter>,
    val primaryFiveHourReset: Long,
    val fetchedAtEpochMs: Long,
) {
    companion object {
        fun parse(body: String, now: Long): CodexSnapshot {
            val root = JSONObject(body)
            val planType = root.optString("plan_type", "").takeIf { it.isNotBlank() }
            val email = root.optString("email", "").takeIf { it.isNotBlank() }
            val acctId = root.optString("account_id", "").takeIf { it.isNotBlank() }

            val meters = mutableListOf<UsageMeter>()
            var fiveHourReset = 0L

            val rateLimit = root.optJSONObject("rate_limit")
            if (rateLimit != null) {
                parseWindow(rateLimit.optJSONObject("primary_window"), null, now)?.let { (m, is5h) ->
                    meters.add(m)
                    if (is5h) fiveHourReset = m.resetsAtEpochMs
                }
                parseWindow(rateLimit.optJSONObject("secondary_window"), null, now)?.let { (m, is5h) ->
                    meters.add(m)
                    if (is5h && fiveHourReset == 0L) fiveHourReset = m.resetsAtEpochMs
                }
            }

            // Optional extra model/feature buckets (e.g. Codex Spark) — include when non-zero used.
            val extras = root.optJSONArray("additional_rate_limits")
            if (extras != null) {
                for (i in 0 until extras.length()) {
                    val item = extras.optJSONObject(i) ?: continue
                    val title = item.optString("title", "").ifBlank { item.optString("id", "") }
                    val shortTitle = title.split(" ").take(2).joinToString(" ").take(8)
                    val p = parseWindow(item.optJSONObject("primary_window"), shortTitle, now)?.first
                    if (p != null && p.usedPct > 0f && meters.size < 3) {
                        meters.add(p)
                    }
                }
            }

            return CodexSnapshot(
                planType = planType,
                email = email,
                accountId = acctId,
                meters = meters,
                primaryFiveHourReset = fiveHourReset,
                fetchedAtEpochMs = now,
            )
        }

        private fun parseWindow(obj: JSONObject?, prefix: String?, now: Long): Pair<UsageMeter, Boolean>? {
            if (obj == null) return null
            val usedPct = obj.optDouble("used_percent", Double.NaN)
            if (usedPct.isNaN()) return null
            val limitSec = obj.optLong("limit_window_seconds", 0L)
            val resetAtRaw = obj.optLong("reset_at", 0L)
            val resetAfterSec = obj.optLong("reset_after_seconds", 0L)
            val resetMs = when {
                resetAtRaw > 1_000_000_000_000L -> resetAtRaw
                resetAtRaw > 0L -> resetAtRaw * 1000L
                resetAfterSec > 0L -> now + resetAfterSec * 1000L
                else -> 0L
            }
            val windowMs = if (limitSec > 0L) limitSec * 1000L else 0L
            val is5h = limitSec in 14_400L..21_600L
            val baseLabel = when {
                limitSec <= 0L -> "Use"
                is5h -> "5H"
                limitSec in 518_400L..691_200L -> "1W"
                limitSec >= 2_419_200L -> "1M"
                limitSec >= 86_400L -> "${(limitSec / 86_400L)}D"
                else -> "${(limitSec / 3_600L).coerceAtLeast(1)}H"
            }
            val label = if (!prefix.isNullOrBlank()) prefix else baseLabel
            return UsageMeter(
                label = label,
                usedPct = usedPct.toFloat().coerceIn(0f, 100f),
                windowDurationMs = windowMs,
                resetsAtEpochMs = resetMs,
                accentKey = "codex",
            ) to is5h
        }
    }
}
