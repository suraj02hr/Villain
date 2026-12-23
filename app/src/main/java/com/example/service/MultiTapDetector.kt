package com.example.service

/**
 * Pure-Kotlin multi-tap state machine distinguishing single, double, and triple taps
 * within a configurable timeout window so floating mic shortcuts feel crisp and predictable.
 */
class MultiTapDetector(
    private val multiTapWindowMs: Long = 260L,
    private val maxTaps: Int = 3
) {
    private var tapCount: Int = 0
    private var lastTapMs: Long = 0L

    /**
     * Records a tap at [nowMs].
     * Returns the immediate resolved tap count if [maxTaps] is reached (so triple-tap fires
     * without waiting for timeout), or `null` if waiting for the timeout window to flush.
     */
    fun recordTap(nowMs: Long): Int? {
        if (tapCount > 0 && (nowMs - lastTapMs) > multiTapWindowMs) {
            tapCount = 0
        }
        tapCount += 1
        lastTapMs = nowMs
        if (tapCount >= maxTaps) {
            val resolved = maxTaps
            reset()
            return resolved
        }
        return null
    }

    /**
     * Flushes any pending tap count once the timeout fires.
     */
    fun flush(): Int? {
        if (tapCount <= 0) return null
        val resolved = tapCount.coerceIn(1, maxTaps)
        reset()
        return resolved
    }

    fun reset() {
        tapCount = 0
        lastTapMs = 0L
    }
}
