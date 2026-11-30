package com.lonng.carmusic.playback

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

internal class PlaybackStartException(message: String) : IllegalStateException(message)

internal suspend fun awaitPlaybackStart(states: StateFlow<PlayerState>, requestId: String, timeoutMs: Long) {
    // long: Preparing 是提交状态；必须等属于本次媒体的真实播放回调，旧曲的进度和错误都不能算数。
    val state = withTimeoutOrNull(timeoutMs) {
        states.first {
            (it.playbackErrorRequestId == requestId && it.playbackErrorMessage != null) ||
                (it.playbackRequestId == requestId && it.message == "Playing" && it.isPlaying && it.currentPositionMs > 0)
        }
    } ?: throw PlaybackStartException("播放地址在 ${timeoutMs / 1000} 秒内未能开始播放")
    if (state.playbackErrorRequestId == requestId && state.playbackErrorMessage != null) {
        throw PlaybackStartException(state.playbackErrorMessage)
    }
}
