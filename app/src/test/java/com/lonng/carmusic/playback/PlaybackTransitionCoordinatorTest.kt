package com.lonng.carmusic.playback

import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackTransitionCoordinatorTest {
    @Test fun temporaryFocusSuppressionDoesNotMakeReadyPlayerIdle() {
        assertEquals(true, expectsPlayback(true, Player.STATE_READY))
        assertEquals(true, expectsPlayback(true, Player.STATE_BUFFERING))
        assertEquals(false, expectsPlayback(false, Player.STATE_READY))
        assertEquals(false, expectsPlayback(true, Player.STATE_ENDED))
        assertEquals(false, expectsPlayback(true, Player.STATE_IDLE))
    }
    @Test
    fun terminalFailureOrEmptyQueueReleasesLocksWithoutRedispatchingEnded() {
        val events = mutableListOf<String>()
        val coordinator = coordinator(events, true)
        coordinator.onPlaybackStateChanged(Player.STATE_ENDED)
        coordinator.onRequestTerminated()
        coordinator.onPlaybackStateChanged(Player.STATE_ENDED)
        assertEquals(listOf("awake", "auto-next", "release"), events)
        assertEquals(false, coordinator.isTransitionActive)
        assertEquals(false, coordinator.awaitingEndedDispatch)
    }

    @Test
    fun manualTransitionCanBeCancelledBeforeReady() {
        val events = mutableListOf<String>()
        val coordinator = coordinator(events, true)
        coordinator.onRequestStarted()
        coordinator.onPlaybackStateChanged(Player.STATE_BUFFERING)
        coordinator.onRequestTerminated()
        assertEquals(listOf("awake", "release"), events)
        assertEquals(false, coordinator.isTransitionActive)
    }

    @Test
    fun playbackEndedDispatchesAutoNextOnceAndKeepsTransitionAwake() {
        val events = mutableListOf<String>()
        val coordinator = coordinator(
            events = events,
            dispatchResult = true,
        )

        coordinator.onPlaybackStateChanged(Player.STATE_ENDED)
        coordinator.onPlaybackStateChanged(Player.STATE_ENDED)

        assertEquals(listOf("awake", "auto-next"), events)
        assertEquals(true, coordinator.isTransitionActive)

        coordinator.onPlaybackStateChanged(Player.STATE_BUFFERING)

        assertEquals(listOf("awake", "auto-next"), events)

        coordinator.onPlaybackStateChanged(Player.STATE_READY)

        assertEquals(listOf("awake", "auto-next", "release"), events)
        assertEquals(false, coordinator.isTransitionActive)
    }

    @Test
    fun playbackEndedReleasesTransitionWakeLockWhenQueueHasNoNextTrack() {
        val events = mutableListOf<String>()
        val coordinator = coordinator(
            events = events,
            dispatchResult = false,
        )

        coordinator.onPlaybackStateChanged(Player.STATE_ENDED)

        assertEquals(listOf("awake", "auto-next", "release"), events)
        assertEquals(false, coordinator.isTransitionActive)
    }

    @Test
    fun playbackErrorKeepsProcessAwakeUntilRetryBecomesReady() {
        val events = mutableListOf<String>()
        val coordinator = coordinator(
            events = events,
            dispatchResult = true,
        )

        coordinator.onPlayerError()
        coordinator.onPlaybackStateChanged(Player.STATE_BUFFERING)

        assertEquals(listOf("awake"), events)
        assertEquals(true, coordinator.isTransitionActive)

        coordinator.onPlaybackStateChanged(Player.STATE_READY)

        assertEquals(listOf("awake", "release"), events)
        assertEquals(false, coordinator.isTransitionActive)
    }

    @Test
    fun timeoutClearsTransitionStateWithoutReleasingLocksTwice() {
        val events = mutableListOf<String>()
        val coordinator = coordinator(
            events = events,
            dispatchResult = true,
        )

        coordinator.onPlaybackStateChanged(Player.STATE_ENDED)
        coordinator.onTransitionTimedOut()

        assertEquals(listOf("awake", "auto-next"), events)
        assertEquals(false, coordinator.isTransitionActive)
    }

    @Test
    fun dispatchesAutoNextAgainAfterTheNextTrackBecomesReady() {
        val events = mutableListOf<String>()
        val coordinator = coordinator(
            events = events,
            dispatchResult = true,
        )

        // long 2026-07-25 02:24:00: 两次完整的 END -> 自动下一曲 -> READY 必须各自产生一次切歌信号，覆盖锁屏连续播放多首歌的场景。
        coordinator.onPlaybackStateChanged(Player.STATE_ENDED)
        coordinator.onPlaybackStateChanged(Player.STATE_READY)
        coordinator.onPlaybackStateChanged(Player.STATE_ENDED)

        assertEquals(
            listOf("awake", "auto-next", "release", "awake", "auto-next"),
            events,
        )
    }

    private fun coordinator(
        events: MutableList<String>,
        dispatchResult: Boolean,
    ): PlaybackTransitionCoordinator {
        return PlaybackTransitionCoordinator(
            dispatchAutoNext = {
                events += "auto-next"
                dispatchResult
            },
            keepTransitionAwake = { events += "awake" },
            releaseTransitionAwake = { events += "release" },
        )
    }
}
