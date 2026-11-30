package com.lonng.carmusic.playback

internal object PlaybackWorkSignals {
    interface Listener {
        fun onWorkStarted()
        fun onWorkFinished(awaitingPlayer: Boolean)
        fun onUiDetached() {}
        fun onUiAttached() {}
    }

    private val listeners = mutableSetOf<Listener>()
    private var submitted = false
    fun add(listener: Listener) { listeners += listener }
    fun remove(listener: Listener) { listeners -= listener }
    fun begin() { submitted = false; listeners.toList().forEach { it.onWorkStarted() } }
    fun mediaSubmitted() { submitted = true }
    // long: 已入队不等于已播放，空队列、失败和取消必须显式结束转场，成功则继续等 READY。
    fun finish(awaitingPlayer: Boolean) { listeners.toList().forEach { it.onWorkFinished(awaitingPlayer && submitted) } }
    fun uiDetached() { listeners.toList().forEach { it.onUiDetached() } }
    fun uiAttached() { listeners.toList().forEach { it.onUiAttached() } }
}
