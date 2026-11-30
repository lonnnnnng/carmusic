package com.lonng.carmusic.playback

object PlaybackPositionPolicy {
    const val MIN_RESTORABLE_POSITION_MS = 3_000L
    const val END_POSITION_TOLERANCE_MS = 5_000L

    fun restorePositionMs(
        positionMs: Long,
        durationMs: Long?,
    ): Long {
        val safePosition = positionMs.coerceAtLeast(0)
        return if (isRestorable(safePosition, durationMs)) safePosition else 0
    }

    fun isRestorable(
        positionMs: Long,
        durationMs: Long?,
    ): Boolean {
        val safePosition = positionMs.coerceAtLeast(0)
        if (safePosition < MIN_RESTORABLE_POSITION_MS) return false
        val safeDuration = durationMs?.takeIf { it > 0 } ?: return true
        return safeDuration - safePosition > END_POSITION_TOLERANCE_MS
    }
}
