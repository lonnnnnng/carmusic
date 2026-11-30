package com.lonng.carmusic.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerStateTest {
    @Test
    fun playbackLoadingIncludesPreparingConnectingAndBuffering() {
        assertTrue(PlayerState(message = "Preparing").isPlaybackLoading)
        assertTrue(PlayerState(message = "Connecting player service").isPlaybackLoading)
        assertTrue(PlayerState(isBuffering = true, message = "Paused").isPlaybackLoading)
    }

    @Test
    fun bufferingOnlyTracksRealPlayerBuffering() {
        assertFalse(PlayerState(message = "Preparing").isBuffering)
        assertFalse(PlayerState(message = "Connecting player service").isBuffering)
        assertFalse(PlayerState(message = "Playing").isPlaybackLoading)
    }
}
