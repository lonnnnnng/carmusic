package com.lonng.carmusic.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

@UnstableApi
class Media3PlayerEngine(context: Context) : PlayerEngine {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val mutableState = MutableStateFlow(PlayerState(message = "Connecting player service"))
    override val state: StateFlow<PlayerState> = mutableState

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var currentUrl: String? = null
    private var playbackRequestId: String = ""
    private var pendingPlayback: PendingPlayback? = null
    private var currentSettings = PlaybackSettings()
    private var released = false
    private var fadeStep = 0
    private var autoPlayRetry: Runnable? = null

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val playbackState = controller?.playbackState
            val ended = playbackState == Player.STATE_ENDED
            val buffering = playbackState == Player.STATE_BUFFERING
            val url = controller?.currentMediaItem?.localConfiguration?.uri?.toString() ?: currentUrl
            currentUrl = url
            val message = when {
                buffering -> "Buffering"
                isPlaying -> "Playing"
                ended -> "Ended"
                else -> "Paused"
            }
            mutableState.value = mutableState.value.copy(
                isPlaying = isPlaying,
                playbackRequestId = controller?.currentMediaItem?.mediaId,
                isBuffering = buffering,
                currentUrl = url,
                message = message,
            )
            if (isPlaying) scheduleProgressUpdates() else publishState()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val mediaController = controller
            val message = when (playbackState) {
                Player.STATE_BUFFERING -> "Buffering"
                Player.STATE_READY -> if (mediaController?.isPlaying == true) "Playing" else "Ready"
                Player.STATE_ENDED -> "Ended"
                Player.STATE_IDLE -> "Idle"
                else -> "Unknown"
            }
            publishState(
                message = message,
                isBuffering = playbackState == Player.STATE_BUFFERING,
            )
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            currentUrl = mediaItem?.localConfiguration?.uri?.toString() ?: currentUrl
            publishState()
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            publishState()
        }

        override fun onPlayerError(error: PlaybackException) {
            publishPlaybackError(error.message ?: error.errorCodeName)
        }
    }

    private val connectionListener = object : MediaController.Listener {
        override fun onDisconnected(controller: MediaController) {
            if (this@Media3PlayerEngine.controller !== controller) return
            disconnect()
        }
    }

    private val progressUpdate = object : Runnable {
        override fun run() {
            publishState()
            if (!released && controller?.isPlaying == true) {
                mainHandler.postDelayed(this, PROGRESS_UPDATE_INTERVAL_MS)
            }
        }
    }

    init {
        connect()
    }

    private fun connect() {
        if (released || controllerFuture != null) return
        val sessionToken = SessionToken(appContext, ComponentName(appContext, MusicPlaybackService::class.java))
        val future = MediaController.Builder(appContext, sessionToken).setListener(connectionListener).buildAsync()
        controllerFuture = future
        future.addListener(
            {
                if (released || controllerFuture !== future) return@addListener
                runCatching {
                    future.get()
                }.onSuccess { mediaController ->
                    controller = mediaController
                    mediaController.addListener(playerListener)
                    applySettingsToController(mediaController, currentSettings)
                    val pending = pendingPlayback
                    if (pending == null) {
                        publishState(message = "Ready")
                    } else {
                        pendingPlayback = null
                        playUrl(pending.url, pending.metadata, pending.startPositionMs)
                    }
                }.onFailure { error ->
                    controllerFuture = null
                    mutableState.value = mutableState.value.copy(
                        message = "Player service connection failed: ${error.message ?: error::class.java.simpleName}",
                    )
                }
            },
            ContextCompat.getMainExecutor(appContext),
        )
    }

    override fun applySettings(settings: PlaybackSettings) {
        currentSettings = settings.sanitized()
        controller?.let { mediaController ->
            applySettingsToController(mediaController, currentSettings)
        }
        mutableState.value = mutableState.value.withSettings(currentSettings)
    }

    override fun playUrl(
        url: String,
        metadata: PlaybackMetadata,
        startPositionMs: Long,
    ) {
        PlaybackWorkSignals.mediaSubmitted()
        val mediaController = controller
        val safeStartPositionMs = startPositionMs.coerceAtLeast(0)
        currentUrl = url
        if (mediaController == null) {
            pendingPlayback = PendingPlayback(url, metadata, safeStartPositionMs)
            mutableState.value = mutableState.value.copy(
                isPlaying = false,
                currentUrl = url,
                currentPositionMs = safeStartPositionMs,
                durationMs = null,
                isBuffering = false,
                message = "Connecting player service",
                playbackErrorMessage = null,
            ).withSettings(currentSettings)
            connect()
            return
        }

        val mediaItem = MediaItem.Builder()
            .setMediaId(playbackRequestId)
            .setUri(url)
            .setMediaMetadata(metadata.toMedia3Metadata(currentSettings.showNotificationArtwork))
            .build()
        mediaController.setMediaItem(mediaItem, safeStartPositionMs)
        mediaController.prepare()
        if (currentSettings.fadePlayback) {
            mediaController.volume = 0f
        }
        mediaController.play()
        if (currentSettings.fadePlayback) {
            fadeVolumeTo(currentSettings.volume)
        }
        scheduleAutoPlayRetry(url)
        mutableState.value = mutableState.value.copy(
            isPlaying = true,
            currentUrl = url,
            currentPositionMs = safeStartPositionMs,
            durationMs = null,
            isBuffering = false,
            message = "Preparing",
            playbackErrorMessage = null,
        ).withSettings(currentSettings)
        scheduleProgressUpdates()
    }

    override fun setPlaybackRequestId(requestId: String) { playbackRequestId = requestId }

    override fun play() {
        val mediaController = controller ?: return markControllerUnavailable()
        if (currentSettings.fadePlayback) {
            mediaController.volume = 0f
        }
        mediaController.play()
        if (currentSettings.fadePlayback) {
            fadeVolumeTo(currentSettings.volume)
        }
        scheduleProgressUpdates()
    }

    override fun pause() {
        // long: 尚未连上服务时也必须撤销待播放项，否则用户暂停后连接完成会反而开始播放。
        pendingPlayback = null
        val mediaController = controller ?: return markControllerUnavailable()
        if (currentSettings.fadePlayback) {
            fadeVolumeTo(0f) {
                mediaController.pause()
                mediaController.volume = currentSettings.volume
                publishState(message = "Paused")
            }
            return
        }
        mediaController.pause()
        publishState(message = "Paused")
    }

    override fun stop() {
        pendingPlayback = null
        val mediaController = controller ?: return markControllerUnavailable()
        if (currentSettings.fadePlayback && mediaController.isPlaying) {
            fadeVolumeTo(0f) {
                stopImmediately(mediaController)
            }
            return
        }
        stopImmediately(mediaController)
    }

    private fun stopImmediately(mediaController: MediaController) {
        cancelAutoPlayRetry()
        mediaController.stop()
        mediaController.clearMediaItems()
        mainHandler.removeCallbacks(progressUpdate)
        currentUrl = null
        mutableState.value = mutableState.value.copy(
            isPlaying = false,
            isBuffering = false,
            currentUrl = null,
            currentPositionMs = 0,
            durationMs = null,
            message = "Stopped",
            playbackErrorMessage = null,
        ).withSettings(currentSettings)
    }

    override fun seekTo(positionMs: Long) {
        val mediaController = controller ?: return markControllerUnavailable()
        mediaController.seekTo(positionMs.coerceAtLeast(0))
        publishState()
    }

    override fun release() {
        released = true
        disconnect()
    }

    fun disconnect() {
        pendingPlayback = null
        fadeStep += 1
        cancelAutoPlayRetry()
        mainHandler.removeCallbacks(progressUpdate)
        controller?.removeListener(playerListener)
        controller = null
        controllerFuture?.let(MediaController::releaseFuture)
        controllerFuture = null
        currentUrl = null
        mutableState.value = mutableState.value.copy(isPlaying = false, isBuffering = false,
            currentUrl = null, message = "Disconnected")
    }

    private fun publishState(
        message: String = mutableState.value.message,
        isBuffering: Boolean = mutableState.value.isBuffering,
    ) {
        val mediaController = controller ?: return
        val duration = mediaController.duration.takeIf { it >= 0 }
        currentUrl = mediaController.currentMediaItem?.localConfiguration?.uri?.toString() ?: currentUrl
        mutableState.value = mutableState.value.copy(
            isPlaying = mediaController.isPlaying,
            playbackRequestId = mediaController.currentMediaItem?.mediaId,
            isBuffering = isBuffering,
            currentUrl = currentUrl,
            currentPositionMs = mediaController.currentPosition.coerceAtLeast(0),
            durationMs = duration,
            message = message,
        ).withSettings(currentSettings)
    }

    private fun publishPlaybackError(message: String) {
        val mediaController = controller
        currentUrl = mediaController?.currentMediaItem?.localConfiguration?.uri?.toString() ?: currentUrl
        val duration = mediaController?.duration?.takeIf { it >= 0 }
        val nextEventId = mutableState.value.playbackErrorEventId + 1
        mutableState.value = mutableState.value.copy(
            isPlaying = mediaController?.isPlaying == true,
            isBuffering = false,
            currentUrl = currentUrl,
            currentPositionMs = mediaController?.currentPosition?.coerceAtLeast(0)
                ?: mutableState.value.currentPositionMs,
            durationMs = duration ?: mutableState.value.durationMs,
            message = "Playback error: $message",
            playbackErrorEventId = nextEventId,
            playbackErrorMessage = message,
            playbackErrorRequestId = mediaController?.currentMediaItem?.mediaId,
            playbackRequestId = mediaController?.currentMediaItem?.mediaId,
        ).withSettings(currentSettings)
    }

    private fun scheduleProgressUpdates() {
        mainHandler.removeCallbacks(progressUpdate)
        if (!released && controller?.isPlaying == true) {
            mainHandler.postDelayed(progressUpdate, PROGRESS_UPDATE_INTERVAL_MS)
        }
    }

    // long 2026-09-06: 锁屏自动切歌后的首次 play() 可能被厂商 ROM 在缓冲窗口吞掉;220ms 后仍在该媒体项但未播放则补一次(参考 biu 项目 ensurePlaybackAfterTransition)。
    private fun scheduleAutoPlayRetry(url: String) {
        cancelAutoPlayRetry()
        val retry = Runnable {
            val mediaController = controller ?: return@Runnable
            if (mediaController.isPlaying) return@Runnable
            if (mediaController.playbackState == Player.STATE_ENDED) return@Runnable
            // 期间用户可能已主动暂停,playWhenReady 为 false 时不得替用户恢复播放。
            if (!mediaController.playWhenReady) return@Runnable
            if (mediaController.currentMediaItem?.localConfiguration?.uri?.toString() != url) return@Runnable
            mediaController.play()
        }
        autoPlayRetry = retry
        mainHandler.postDelayed(retry, AUTO_PLAY_RETRY_DELAY_MS)
    }

    private fun cancelAutoPlayRetry() {
        autoPlayRetry?.let(mainHandler::removeCallbacks)
        autoPlayRetry = null
    }

    private fun markControllerUnavailable() {
        mutableState.value = mutableState.value.copy(message = "Player service is not connected")
    }

    private fun applySettingsToController(
        mediaController: MediaController,
        settings: PlaybackSettings,
    ) {
        mediaController.setAudioAttributes(mediaAudioAttributes, settings.handleAudioFocus)
        mediaController.setVolume(settings.volume)
        mediaController.setPlaybackSpeed(settings.playbackRate)
    }

    private fun fadeVolumeTo(targetVolume: Float, onComplete: (() -> Unit)? = null) {
        val mediaController = controller ?: return
        fadeStep += 1
        val stepId = fadeStep
        val startVolume = mediaController.volume
        val safeTarget = targetVolume.coerceIn(PlaybackSettings.MIN_VOLUME, PlaybackSettings.MAX_VOLUME)
        val totalSteps = FADE_TOTAL_STEPS
        fun runStep(step: Int) {
            if (released || stepId != fadeStep || controller !== mediaController) return
            val fraction = step.toFloat() / totalSteps.toFloat()
            mediaController.volume = startVolume + (safeTarget - startVolume) * fraction
            if (step >= totalSteps) {
                onComplete?.invoke()
            } else {
                mainHandler.postDelayed({ runStep(step + 1) }, FADE_STEP_DELAY_MS)
            }
        }
        runStep(1)
    }

    private fun PlayerState.withSettings(settings: PlaybackSettings): PlayerState {
        return copy(
            volume = settings.volume,
            playbackRate = settings.playbackRate,
            savePlayPosition = settings.savePlayPosition,
            handleAudioFocus = settings.handleAudioFocus,
            showNotificationArtwork = settings.showNotificationArtwork,
            fadePlayback = settings.fadePlayback,
            sleepTimerMinutes = settings.sleepTimerMinutes,
        )
    }

    private data class PendingPlayback(
        val url: String,
        val metadata: PlaybackMetadata,
        val startPositionMs: Long,
    )

    private fun PlaybackMetadata.toMedia3Metadata(showArtwork: Boolean): MediaMetadata {
        val builder = MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist)
            .setAlbumTitle(albumTitle)
        if (showArtwork) {
            builder.setArtworkUri(artworkUri?.let(Uri::parse))
        }
        return builder.build()
    }

    private companion object {
        const val PROGRESS_UPDATE_INTERVAL_MS = 1_000L
        const val FADE_TOTAL_STEPS = 10
        const val FADE_STEP_DELAY_MS = 45L
        const val AUTO_PLAY_RETRY_DELAY_MS = 220L

        val mediaAudioAttributes: AudioAttributes = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setUsage(C.USAGE_MEDIA)
            .build()
    }
}
