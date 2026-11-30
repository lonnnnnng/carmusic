package com.lonng.carmusic.playback

import androidx.media3.common.Player

internal class PlaybackTransitionCoordinator(
    private val dispatchAutoNext: () -> Boolean,
    private val keepTransitionAwake: () -> Unit,
    private val releaseTransitionAwake: () -> Unit,
) {
    private var handledEndedState = false
    var isTransitionActive: Boolean = false
        private set
    val awaitingEndedDispatch: Boolean get() = !handledEndedState

    fun onRequestStarted() {
        isTransitionActive = true
        keepTransitionAwake()
    }

    fun onRequestTerminated() {
        // long: 队列末尾或解析失败已经处理过 ENDED，保持防重标记，避免通知刷新再次跳歌。
        isTransitionActive = false
        releaseTransitionAwake()
    }

    fun onPlaybackStateChanged(playbackState: Int) {
        when (playbackState) {
            Player.STATE_ENDED -> handlePlaybackEnded()
            Player.STATE_READY -> finishTransition()
        }
    }

    fun onPlayerError() {
        isTransitionActive = true
        keepTransitionAwake()
    }

    fun release() {
        isTransitionActive = false
        releaseTransitionAwake()
    }

    fun onTransitionTimedOut() {
        // long: 超时已经终止这次 ENDED，不能重新打开通知的待派发窗口。
        isTransitionActive = false
    }

    private fun handlePlaybackEnded() {
        // long 2026-07-12 00:38:25: ExoPlayer 可能重复回调结束状态，同一首歌只允许派发一次自动下一曲，避免连续跳过多首。
        if (handledEndedState) return
        handledEndedState = true
        isTransitionActive = true
        keepTransitionAwake()
        if (!dispatchAutoNext()) {
            isTransitionActive = false
            releaseTransitionAwake()
        }
    }

    private fun finishTransition() {
        handledEndedState = false
        isTransitionActive = false
        releaseTransitionAwake()
    }
}
