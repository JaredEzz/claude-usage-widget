package com.usage.claudewidget.widget

object TimeFmt {
    const val FIVE_HOUR_MS = 5L * 60 * 60 * 1000
    const val SEVEN_DAY_MS = 7L * 24 * 60 * 60 * 1000
    const val THIRTY_DAY_MS = 30L * 24 * 60 * 60 * 1000

    /**
     * How far into a rolling window we are, as a percent (0..100), or -1 when unknown.
     */
    fun elapsedPct(resetEpochMs: Long, windowMs: Long, now: Long = System.currentTimeMillis()): Int {
        if (resetEpochMs <= 0L || windowMs <= 0L) return -1
        val remainingMs = (resetEpochMs - now).coerceIn(0, windowMs)
        val elapsedMs = windowMs - remainingMs
        return ((elapsedMs.toDouble() / windowMs) * 100).roundToIntSafe()
    }

    private fun Double.roundToIntSafe(): Int = Math.round(this).toInt().coerceIn(0, 100)

    /** Compact relative reset countdown, e.g. "3h 12m", "5d 2h", "<1m", or "-" if unknown. */
    fun resetsIn(resetEpochMs: Long, now: Long = System.currentTimeMillis()): String {
        if (resetEpochMs <= 0L) return "-"
        var s = (resetEpochMs - now) / 1000
        if (s <= 0) return "now"
        val d = s / 86_400; s %= 86_400
        val h = s / 3_600; s %= 3_600
        val m = s / 60
        return when {
            d > 0 -> "${d}d ${h}h"
            h > 0 -> "${h}h ${m}m"
            m > 0 -> "${m}m"
            else -> "<1m"
        }
    }

    /** Snapshot is considered stale once older than ~2 refresh cycles. */
    fun isStale(fetchedAt: Long, now: Long = System.currentTimeMillis()): Boolean {
        if (fetchedAt <= 0L) return true
        return now - fetchedAt > 31 * 60 * 1000L
    }

    /** Wall-clock reset time in local timezone, e.g. "5:27p", or "" if unknown. */
    fun resetsAtClock(resetEpochMs: Long, shortMeridiem: Boolean = false): String {
        if (resetEpochMs <= 0L) return ""
        val zdt = java.time.Instant.ofEpochMilli(resetEpochMs).atZone(java.time.ZoneId.systemDefault())
        val hour12 = if (zdt.hour % 12 == 0) 12 else zdt.hour % 12
        val ampm = if (zdt.hour < 12) {
            if (shortMeridiem) "a" else "am"
        } else {
            if (shortMeridiem) "p" else "pm"
        }
        return "%d:%02d%s".format(hour12, zdt.minute, ampm)
    }

    /** Short day-of-week + clock for multi-day resets, e.g. "Sat 4:44p". */
    private fun resetsDayClock(resetEpochMs: Long): String {
        if (resetEpochMs <= 0L) return ""
        val zdt = java.time.Instant.ofEpochMilli(resetEpochMs).atZone(java.time.ZoneId.systemDefault())
        val day = zdt.dayOfWeek.getDisplayName(
            java.time.format.TextStyle.SHORT,
            java.util.Locale.US,
        )
        return "$day ${resetsAtClock(resetEpochMs, shortMeridiem = true)}"
    }

    /** Combined "5:27pm · 3h 52m" (or "Sat 4:44p · 5d 4h" for multi-day), or "-" if unknown. */
    fun resetsSummary(resetEpochMs: Long, now: Long = System.currentTimeMillis()): String {
        if (resetEpochMs <= 0L) return "-"
        val diffMs = resetEpochMs - now
        val relative = resetsIn(resetEpochMs, now)
        if (relative == "now") return "resets now"
        val stamp = if (diffMs >= 24L * 3600_000L) {
            resetsDayClock(resetEpochMs)
        } else {
            resetsAtClock(resetEpochMs, shortMeridiem = false)
        }
        return "$relative · $stamp"
    }

    /** Tight widget-friendly reset string, e.g. "4h 53m · 5:10p" or "5d 4h · Sat 4:44p". */
    fun resetsCompact(resetEpochMs: Long, now: Long = System.currentTimeMillis()): String {
        if (resetEpochMs <= 0L) return ""
        val diffMs = resetEpochMs - now
        val relative = resetsIn(resetEpochMs, now)
        if (relative == "now") return "resets now"
        val stamp = if (diffMs >= 24L * 3600_000L) {
            resetsDayClock(resetEpochMs)
        } else {
            resetsAtClock(resetEpochMs, shortMeridiem = true)
        }
        return "$relative · $stamp"
    }
}
