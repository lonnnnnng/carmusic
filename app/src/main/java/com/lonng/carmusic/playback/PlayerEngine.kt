package com.lonng.carmusic.playback

import kotlinx.coroutines.flow.StateFlow

interface PlayerEngine {
    val state: StateFlow<PlayerState>
    fun setPlaybackRequestId(requestId: String) = Unit
    fun playUrl(
        url: String,
        metadata: PlaybackMetadata = PlaybackMetadata(),
        startPositionMs: Long = 0,
    )
    fun applySettings(settings: PlaybackSettings) = Unit
    fun play()
    fun pause()
    fun stop()
    fun seekTo(positionMs: Long)
    fun release()
}

data class PlaybackSettings(
    val volume: Float = 1f,
    val playbackRate: Float = 1f,
    val savePlayPosition: Boolean = true,
    val handleAudioFocus: Boolean = true,
    val showNotificationArtwork: Boolean = true,
    val fadePlayback: Boolean = false,
    val sleepTimerMinutes: Int = 0,
) {
    fun sanitized(): PlaybackSettings {
        return copy(
            volume = volume.coerceIn(MIN_VOLUME, MAX_VOLUME),
            playbackRate = playbackRate.coerceIn(MIN_PLAYBACK_RATE, MAX_PLAYBACK_RATE),
            sleepTimerMinutes = sleepTimerMinutes.coerceIn(MIN_SLEEP_TIMER_MINUTES, MAX_SLEEP_TIMER_MINUTES),
        )
    }

    companion object {
        const val MIN_VOLUME = 0f
        const val MAX_VOLUME = 1f
        const val MIN_PLAYBACK_RATE = 0.25f
        const val MAX_PLAYBACK_RATE = 4f
        const val MIN_SLEEP_TIMER_MINUTES = 0
        const val MAX_SLEEP_TIMER_MINUTES = 180
    }
}

data class PlaybackMetadata(
    val title: String = "音流",
    val artist: String? = null,
    val albumTitle: String? = null,
    val artworkUri: String? = null,
)

data class PlayerState(
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val currentUrl: String? = null,
    val currentPositionMs: Long = 0,
    val durationMs: Long? = null,
    val volume: Float = 1f,
    val playbackRate: Float = 1f,
    val savePlayPosition: Boolean = true,
    val handleAudioFocus: Boolean = true,
    val showNotificationArtwork: Boolean = true,
    val fadePlayback: Boolean = false,
    val sleepTimerMinutes: Int = 0,
    val message: String = "Idle",
    val playbackErrorEventId: Long = 0,
    val playbackErrorMessage: String? = null,
    val playbackErrorRequestId: String? = null,
    val playbackRequestId: String? = null,
)

val PlayerState.isPlaybackLoading: Boolean
    get() = isBuffering ||
        message == "Preparing" ||
        message == "Connecting player service"
