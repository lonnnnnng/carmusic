package com.lonng.carmusic.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackSettingsTest {
    @Test
    fun sanitizedClampsVolumeAndPlaybackRateButKeepsToggles() {
        val settings = PlaybackSettings(
            volume = 2f,
            playbackRate = 0.1f,
            handleAudioFocus = false,
            showNotificationArtwork = false,
        )

        assertEquals(
            PlaybackSettings(
                volume = 1f,
                playbackRate = 0.25f,
                handleAudioFocus = false,
                showNotificationArtwork = false,
            ),
            settings.sanitized(),
        )
    }

    @Test
    fun sanitizedAllowsUpperPlaybackRateLimit() {
        val settings = PlaybackSettings(
            volume = -1f,
            playbackRate = 8f,
        )

        assertEquals(
            PlaybackSettings(
                volume = 0f,
                playbackRate = 4f,
            ),
            settings.sanitized(),
        )
    }
}
