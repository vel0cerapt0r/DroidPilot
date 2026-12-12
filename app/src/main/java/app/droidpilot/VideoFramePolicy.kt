package app.droidpilot

import kotlin.math.roundToLong

object VideoFramePolicy {
    const val MAX_FRAMES = 5

    fun formatTimestamp(milliseconds: Long): String {
        val totalSeconds = (milliseconds / 1_000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3_600L
        val minutes = (totalSeconds % 3_600L) / 60L
        val seconds = totalSeconds % 60L
        val mm = minutes.toString().padStart(2, '0')
        val ss = seconds.toString().padStart(2, '0')
        return if (hours > 0) "$hours:$mm:$ss" else "$mm:$ss"
    }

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
