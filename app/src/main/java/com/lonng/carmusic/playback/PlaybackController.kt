package com.lonng.carmusic.playback

import com.lonng.carmusic.model.MusicItem
import com.lonng.carmusic.model.PlaybackPositionInfo
import com.lonng.carmusic.model.Quality
import com.lonng.carmusic.model.ResolvedMusicUrl
import com.lonng.carmusic.resolver.MusicResolver
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed interface PlaybackUiState {
    data object Idle : PlaybackUiState
    data class ResolvingUrl(val request: ResolveRequest) : PlaybackUiState
    data class Playing(
        val music: MusicItem,
        val quality: Quality,
        val fromCache: Boolean,
        val displayMusic: MusicItem = music,
        val resolverSourceId: String? = null,
        // long: 实际音质可能降级，失败兜底仍须按用户原始请求查询，不能拿降级后的音质当请求身份。
        val requestedQuality: Quality = quality,
    ) : PlaybackUiState
    data class Error(
        val music: MusicItem?,
        val message: String,
    ) : PlaybackUiState
}

data class ResolveRequest(
    val requestId: String,
    val music: MusicItem,
    val preferredQuality: Quality,
    val refresh: Boolean,
    val restoreSavedPosition: Boolean = true,
    val preserveCurrentMediaDuringResolve: Boolean = false,
)

data class LocalPlaybackFallback(
    val music: MusicItem,
    val url: String,
    val quality: Quality,
)

sealed interface PlaybackRequestResult {
    val request: ResolveRequest

    data class Played(
        override val request: ResolveRequest,
        val resolved: ResolvedMusicUrl,
        val recordError: Throwable? = null,
    ) : PlaybackRequestResult

    data class Ignored(
        override val request: ResolveRequest,
    ) : PlaybackRequestResult

    data class Failed(
        override val request: ResolveRequest,
        val error: Throwable,
    ) : PlaybackRequestResult
}

class PlaybackController(
    private val resolver: MusicResolver,
    private val player: PlayerEngine,
    private val recordPlay: suspend (MusicItem, Quality) -> Unit = { _, _ -> },
    private val getPlaybackPosition: suspend (MusicItem) -> PlaybackPositionInfo? = { null },
    private val savePlaybackPosition: suspend (MusicItem, Long, Long?) -> Unit = { _, _, _ -> },
    private val requestIdProvider: () -> String = { UUID.randomUUID().toString() },
) {
    private val mutex = Mutex()
    private val mutableState = MutableStateFlow<PlaybackUiState>(PlaybackUiState.Idle)
    private var activeRequestId: String? = null
    private var currentMusic: MusicItem? = null

    val state: StateFlow<PlaybackUiState> = mutableState
    val currentPlaybackRequestId: String?
        get() = activeRequestId.takeIf { mutableState.value is PlaybackUiState.Playing }

    suspend fun saveCurrentPlaybackPosition(): Throwable? {
        val snapshot = mutex.withLock {
            currentPlaybackSnapshot()
        } ?: return null
        return runCatching {
            savePlaybackPosition(snapshot.music, snapshot.positionMs, snapshot.durationMs)
        }.exceptionOrNull()
    }

    suspend fun clearCurrentPlayback(shouldClear: () -> Boolean = { true }): Boolean {
        return mutex.withLock {
            if (!shouldClear()) return@withLock false
            // long: 停止/清空队列后迟到的解析结果不得重新启动已取消的播放。
            activeRequestId = null
            currentMusic = null
            mutableState.value = PlaybackUiState.Idle
            true
        }
    }

    suspend fun markPlaybackFailed(music: MusicItem?, message: String) = mutex.withLock {
        // long: 队列全部失败后保留最后一首和原因，但撤销媒体请求身份，迟到错误不能再启动恢复。
        activeRequestId = null
        currentMusic = null
        mutableState.value = PlaybackUiState.Error(music, message)
    }

    suspend fun resolveAndPlay(
        music: MusicItem,
        preferredQuality: Quality,
        refresh: Boolean = false,
        allowToggleSource: Boolean = true,
        restoreSavedPosition: Boolean = true,
        preserveCurrentMediaDuringResolve: Boolean = false,
        fallbackProvider: (suspend () -> LocalPlaybackFallback?)? = null,
    ): PlaybackRequestResult {
        val request = ResolveRequest(
            requestId = requestIdProvider(),
            music = music,
            preferredQuality = preferredQuality,
            refresh = refresh,
            restoreSavedPosition = restoreSavedPosition,
            preserveCurrentMediaDuringResolve = preserveCurrentMediaDuringResolve,
        )
        beginPlaybackRequest(request)

        return try {
            val resolved = resolver.resolve(
                music = music,
                preferredQuality = preferredQuality,
                refresh = refresh,
                allowToggleSource = allowToggleSource,
            )
            publishResolvedRequest(request, resolved)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            val fallback = fallbackProvider?.invoke()
            if (fallback != null) {
                publishResolvedRequest(
                    request = request,
                    resolved = ResolvedMusicUrl(
                        music = fallback.music,
                        url = fallback.url,
                        quality = fallback.quality,
                        fromCache = true,
                        toggled = false,
                    ),
                )
            } else {
                publishFailedRequest(request, error)
            }
        }
    }

    suspend fun playDirectUrl(
        music: MusicItem,
        url: String,
        quality: Quality = Quality.K320,
        restoreSavedPosition: Boolean = true,
        fromCache: Boolean = false,
        preserveCurrentMediaDuringResolve: Boolean = false,
    ): PlaybackRequestResult {
        require(url.isNotBlank()) { "Playback URL is required" }
        val request = ResolveRequest(
            requestId = requestIdProvider(),
            music = music,
            preferredQuality = quality,
            refresh = false,
            restoreSavedPosition = restoreSavedPosition,
            preserveCurrentMediaDuringResolve = preserveCurrentMediaDuringResolve,
        )
        beginPlaybackRequest(request)

        return publishResolvedRequest(
            request = request,
            resolved = ResolvedMusicUrl(
                music = music,
                url = url,
                quality = quality,
                fromCache = fromCache,
                toggled = false,
            ),
        )
    }

    private suspend fun publishResolvedRequest(
        request: ResolveRequest,
        resolved: ResolvedMusicUrl,
    ): PlaybackRequestResult {
        val restoredPositionMs = restoreStartPosition(
            music = resolved.music,
            restoreSavedPosition = request.restoreSavedPosition,
        )
        return mutex.withLock {
            if (activeRequestId != request.requestId) {
                PlaybackRequestResult.Ignored(request)
            } else {
                currentMusic = resolved.music
                mutableState.value = PlaybackUiState.Playing(
                    music = resolved.music,
                    quality = resolved.quality,
                    fromCache = resolved.fromCache,
                    displayMusic = request.music,
                    resolverSourceId = resolved.resolverSourceId,
                    requestedQuality = request.preferredQuality,
                )
                // long: 先发布媒体所属请求，再启动播放器；快速返回的 404 也必须找到自己的原曲和音质。
                player.setPlaybackRequestId(request.requestId)
                player.playUrl(
                    url = resolved.url,
                    metadata = resolved.music.toPlaybackMetadata(),
                    startPositionMs = restoredPositionMs,
                )
                val recordError = recordPlaybackHistory(resolved.music, resolved.quality)
                PlaybackRequestResult.Played(
                    request = request,
                    resolved = resolved,
                    recordError = recordError,
                )
            }
        }
    }

    private suspend fun beginPlaybackRequest(request: ResolveRequest) {
        val positionSnapshot = mutex.withLock {
            val snapshot = currentPlaybackSnapshot()
            activeRequestId = request.requestId
            currentMusic = null
            mutableState.value = PlaybackUiState.ResolvingUrl(request)
            // long 2026-07-12 13:34:46: 锁屏自动续播解析新地址时保留已结束的 MediaItem，让 Media3 前台通知持续存在，避免后台重新启动前台服务被系统拒绝。
            if (!request.preserveCurrentMediaDuringResolve &&
                (snapshot != null || player.state.value.hasActivePlayback)
            ) {
                player.stop()
            }
            snapshot
        }
        positionSnapshot?.let { snapshot ->
            runCatching {
                savePlaybackPosition(snapshot.music, snapshot.positionMs, snapshot.durationMs)
            }
        }
    }

    private suspend fun recordPlaybackHistory(
        music: MusicItem,
        quality: Quality,
    ): Throwable? {
        return runCatching {
            withContext(NonCancellable) {
                recordPlay(music, quality)
            }
        }.exceptionOrNull()
            ?.takeUnless { it is CancellationException }
    }

    private suspend fun publishFailedRequest(
        request: ResolveRequest,
        error: Throwable,
    ): PlaybackRequestResult {
        return mutex.withLock {
            if (activeRequestId != request.requestId) {
                PlaybackRequestResult.Ignored(request)
            } else {
                mutableState.value = PlaybackUiState.Error(
                    music = request.music,
                    message = error.message ?: error::class.java.simpleName,
                )
                PlaybackRequestResult.Failed(request, error)
            }
        }
    }

    private fun MusicItem.toPlaybackMetadata(): PlaybackMetadata {
        return PlaybackMetadata(
            title = name.ifBlank { "Unknown title" },
            artist = singers.joinToString(" / ").takeIf { it.isNotBlank() },
            albumTitle = albumName?.takeIf { it.isNotBlank() },
            artworkUri = artworkUrl?.takeIf { it.isNotBlank() },
        )
    }

    private suspend fun restoreStartPosition(
        music: MusicItem,
        restoreSavedPosition: Boolean,
    ): Long {
        if (!restoreSavedPosition) return 0
        if (!player.state.value.savePlayPosition) return 0
        val savedPosition = runCatching {
            getPlaybackPosition(music)
        }.getOrNull() ?: return 0
        return PlaybackPositionPolicy.restorePositionMs(
            positionMs = savedPosition.positionMs,
            durationMs = savedPosition.durationMs ?: music.durationMs,
        )
    }

    private fun currentPlaybackSnapshot(): PlaybackPositionSnapshot? {
        val music = currentMusic ?: return null
        val playbackState = player.state.value
        if (!playbackState.savePlayPosition) return null
        // long: 用户拖回开头也要覆盖旧断点，不能让先前的中段位置在下次启动时复活。
        if (playbackState.currentPositionMs < 0L || playbackState.currentUrl == null) return null
        return PlaybackPositionSnapshot(
            music = music,
            positionMs = playbackState.currentPositionMs,
            durationMs = playbackState.durationMs ?: music.durationMs,
        )
    }

    private data class PlaybackPositionSnapshot(
        val music: MusicItem,
        val positionMs: Long,
        val durationMs: Long?,
    )
}

private val PlayerState.hasActivePlayback: Boolean
    get() = isPlaying || currentUrl != null || currentPositionMs > 0L
