package app.droidpilot

import kotlin.math.roundToLong

object VideoFramePolicy {
    const val MAX_FRAMES = 5

    fun timestamps(durationMs: Long): List<Long> {
        if (durationMs <= 0L) return emptyList()
        val frameCount = minOf(MAX_FRAMES.toLong(), (durationMs / 500L + 1L).coerceAtLeast(1L)).toInt()
        if (frameCount == 1) return listOf(0L)
        val lastTimestamp = durationMs - 1L
        return (0 until frameCount).map { index ->
            (durationMs.toDouble() * index / (frameCount - 1)).roundToLong().coerceIn(0L, lastTimestamp)
        }.distinct()
    }
}
