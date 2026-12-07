package com.tosho.gofilebot

import java.util.Calendar

/** Daily hours during which the bot may post. Minutes are counted from midnight. */
data class PostWindow(
    val enabled: Boolean = false,
    val startMin: Int = 8 * 60,
    val endMin: Int = 23 * 60
)

/** Pure helpers for the bot's check interval and posting hours. */
object ScanSchedule {
    val INTERVALS_HOURS = listOf(1, 2, 3, 6, 12, 24)
    const val DEFAULT_HOURS = 1

    fun intervalLabel(hours: Int): String = if (hours == 1) "1 hour" else hours.toString() + " hours"

    fun formatMinutes(min: Int): String =
        String.format(java.util.Locale.US, "%02d:%02d", (min / 60) % 24, min % 60)

    fun formatRange(w: PostWindow): String = formatMinutes(w.startMin) + "–" + formatMinutes(w.endMin)

    /** How many feed pages one scan may read. Longer gaps between scans need more pages. */
    fun pagesFor(hours: Int): Int = when {
        hours <= 1 -> 2
        hours <= 3 -> 3
        hours <= 6 -> 5
        hours <= 12 -> 8
        else -> 12
    }

    fun isInWindow(w: PostWindow, timeMs: Long): Boolean {
        if (!w.enabled || w.startMin == w.endMin) return true
        val c = Calendar.getInstance().apply { timeInMillis = timeMs }
        val m = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        return if (w.startMin < w.endMin) {
            m >= w.startMin && m < w.endMin
        } else {
            m >= w.startMin || m < w.endMin // overnight window, e.g. 22:00 to 06:00
        }
    }

    /** Next moment at or after [fromMs] when the window opens. */
    private fun nextWindowStart(w: PostWindow, fromMs: Long): Long {
        val c = Calendar.getInstance().apply {
            timeInMillis = fromMs
            set(Calendar.HOUR_OF_DAY, w.startMin / 60)
            set(Calendar.MINUTE, w.startMin % 60)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (c.timeInMillis <= fromMs) c.add(Calendar.DAY_OF_MONTH, 1)
        return c.timeInMillis
    }

    /** Delay until the next check: one interval from now, pushed to the window opening if needed. */
    fun nextDelayMs(nowMs: Long, hours: Int, w: PostWindow): Long {
        var target = nowMs + hours * 3_600_000L
        if (w.enabled && !isInWindow(w, target)) target = nextWindowStart(w, target)
        return (target - nowMs).coerceAtLeast(60_000L)
    }
}
