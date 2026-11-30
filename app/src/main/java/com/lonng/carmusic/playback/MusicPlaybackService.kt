package com.lonng.carmusic.playback

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.lonng.carmusic.MainActivity
import com.lonng.carmusic.R
import com.lonng.carmusic.MusicApplication

@UnstableApi
class MusicPlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null
    private var sessionPlayer: QueueAwareMediaSessionPlayer? = null
    private var player: ExoPlayer? = null
    private var transitionWakeLock: PowerManager.WakeLock? = null
    private var transitionWifiLock: WifiManager.WifiLock? = null
    private var transitionCoordinator: PlaybackTransitionCoordinator? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var waitingForNewReady = false
    private var newMediaObserved = false
    private var taskRemoved = false
    private val idleRelease = Runnable {
        val active = player
        if ((!playbackSession.hasUi || taskRemoved) && !playbackSession.isResolving &&
            transitionCoordinator?.isTransitionActive != true && active?.isPlaying != true &&
            !expectsPlayback(active?.playWhenReady == true, active?.playbackState)) {
            PlaybackDiagnostics.event("idle_service_released")
            playbackSession.player.disconnect()
            pauseAllPlayersAndStopSelf()
        }
    }
    private fun scheduleIdleRelease() {
        mainHandler.removeCallbacks(idleRelease)
        mainHandler.postDelayed(idleRelease, 1_000)
    }
    private val transitionLockTimeout = Runnable {
        PlaybackDiagnostics.event("transition_timeout")
        playbackSession.cancelPendingPlayback()
        transitionCoordinator?.onTransitionTimedOut()
        releasePlaybackTransitionLocks()
        triggerNotificationUpdate()
    }
    private val playbackSession get() = (application as MusicApplication).playbackSession
    private val workListener = object : PlaybackWorkSignals.Listener {
        override fun onWorkStarted() {
            waitingForNewReady = true
            newMediaObserved = false
            mainHandler.removeCallbacks(idleRelease)
            transitionCoordinator?.onRequestStarted()
        }
        override fun onWorkFinished(awaitingPlayer: Boolean) {
            if (!awaitingPlayer || (newMediaObserved && player?.playbackState == Player.STATE_READY)) {
                waitingForNewReady = false
                transitionCoordinator?.onRequestTerminated()
                // long: 失败或空队列不再产生播放器状态回调，必须主动刷新通知以退出转场前台保护。
                mainHandler.post { if (mediaSession != null) triggerNotificationUpdate() }
                scheduleIdleRelease()
            }
        }
        override fun onUiDetached() { scheduleIdleRelease() }
        override fun onUiAttached() {
            taskRemoved = false
            mainHandler.removeCallbacks(idleRelease)
        }
    }
    private val playbackTransitionListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            PlaybackDiagnostics.event("service_player_state", "state" to playbackState, "play_when_ready" to player?.playWhenReady)
            if (playbackState != Player.STATE_READY || !waitingForNewReady || newMediaObserved) {
                transitionCoordinator?.onPlaybackStateChanged(playbackState)
                if (playbackState == Player.STATE_READY) waitingForNewReady = false
            }
            if (playbackState == Player.STATE_ENDED || playbackState == Player.STATE_IDLE) scheduleIdleRelease()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (mediaItem != null) newMediaObserved = true
        }

        override fun onPlayerError(error: PlaybackException) {
            PlaybackDiagnostics.event("service_player_error", "error_code" to error.errorCode,
                "cause_types" to PlaybackDiagnostics.causeTypes(error))
            transitionCoordinator?.onPlayerError()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            PlaybackDiagnostics.event("service_play_intent", "play_when_ready" to playWhenReady, "reason" to reason)
            if (!playWhenReady) playbackSession.cancelPendingPlayback()
            if (!playWhenReady) scheduleIdleRelease()
        }

        override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
            if (playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) return
            val activePlayer = player ?: return
            // long 2026-09-06: 部分厂商 ROM 音频焦点恢复后只解除抑制而不恢复播放,锁屏续播需要主动补一次播放;用户主动暂停时 playWhenReady 已为 false,不会误触(参考 biu 项目同款修复)。
            if (activePlayer.playWhenReady && activePlayer.playbackState != Player.STATE_ENDED) {
                activePlayer.play()
            }
        }
    }

    private val sessionCallback = object : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            // long 2026-09-06: 锁屏控件、蓝牙等系统可信控制器放行;第三方应用不得借媒体会话操控播放队列。
            val trustPolicy = ControllerTrustPolicy(packageName, applicationInfo.uid)
            val isAllowed = trustPolicy.isAllowed(
                controllerPackage = controller.packageName,
                controllerUid = controller.uid,
                isSystemTrusted = controller.isTrusted,
            )
            if (!isAllowed) return MediaSession.ConnectionResult.reject()
            return super.onConnect(session, controller)
        }
    }

    override fun onCreate() {
        super.onCreate()
        PlaybackDiagnostics.initialize(applicationContext)
        PlaybackDiagnostics.event("service_created")
        playbackSession
        PlaybackWorkSignals.add(workListener)
        val notificationProvider = DefaultMediaNotificationProvider(this).apply {
            setSmallIcon(R.drawable.ic_notification_music)
        }
        setMediaNotificationProvider(notificationProvider)
        setShowNotificationForIdlePlayer(SHOW_NOTIFICATION_FOR_IDLE_PLAYER_AFTER_STOP_OR_ERROR)
        // long: 禁用暂停后的默认前台宽限期，真正的解析/缓冲由显式转场状态保护。
        setForegroundServiceTimeoutMs(0L)
        transitionWakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:PlaybackTransition")
            .apply { setReferenceCounted(false) }
        transitionWifiLock = createPlaybackTransitionWifiLock()
        transitionCoordinator = PlaybackTransitionCoordinator(
            dispatchAutoNext = {
                MediaSessionQueueCommandBus.dispatch(MediaSessionQueueCommand.AUTO_NEXT).also {
                    PlaybackDiagnostics.event("auto_next_dispatched", "accepted" to it)
                }
            },
            keepTransitionAwake = ::keepPlaybackTransitionLocks,
            releaseTransitionAwake = ::releasePlaybackTransitionLocks,
        )
        val exoPlayer = ExoPlayer.Builder(this).build().apply {
            setHandleAudioBecomingNoisy(true)
            setWakeMode(C.WAKE_MODE_NETWORK)
            addListener(playbackTransitionListener)
        }
        val queueAwarePlayer = QueueAwareMediaSessionPlayer(
            player = exoPlayer,
            commandSink = MediaSessionQueueCommandBus,
            onCancelPending = { playbackSession.cancelPendingPlayback() },
        )
        player = exoPlayer
        sessionPlayer = queueAwarePlayer
        // long: 复用已有主界面，让通知返回应用时继续使用当前播放会话，避免重复打开页面。
        val openAppIntent = Intent.makeMainActivity(ComponentName(this, MainActivity::class.java))
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        mediaSession = MediaSession.Builder(this, queueAwarePlayer)
            // long: 旧版通知与 Android 13 起的系统媒体卡都从会话取得点击入口，否则只能控制播放而不能回到应用。
            .setSessionActivity(sessionActivity)
            .setCallback(sessionCallback)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        // long 2026-07-12 13:34:46: 自动下一曲解析和缓冲期间必须继续以前台服务更新通知，防止锁屏后台被 Android 14 禁止重新拉起前台服务。
        // long: 仅桥接 ENDED 回调前的窗口；暂停且队列有歌不能无限保持前台。
        val queueMayContinue = awaitingQueueTransition()
        val keepForeground = transitionCoordinator?.isTransitionActive == true || queueMayContinue
        super.onUpdateNotification(session, startInForegroundRequired || keepForeground)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        taskRemoved = true
        val transitionActive = transitionCoordinator?.isTransitionActive == true || awaitingQueueTransition()
        PlaybackDiagnostics.event("service_task_removed", "transition" to transitionActive, "playing" to player?.isPlaying)
        if (!expectsPlayback(player?.playWhenReady == true, player?.playbackState) && !transitionActive) {
            playbackSession.player.disconnect()
            super.onTaskRemoved(rootIntent)
        }
    }

    private fun awaitingQueueTransition(): Boolean = player?.playWhenReady == true &&
        player?.playbackState == Player.STATE_ENDED &&
        transitionCoordinator?.awaitingEndedDispatch == true &&
        MediaSessionQueueCommandBus.availability.value.hasNext

    override fun onDestroy() {
        PlaybackDiagnostics.event("service_destroyed")
        PlaybackWorkSignals.remove(workListener)
        mainHandler.removeCallbacks(transitionLockTimeout)
        mainHandler.removeCallbacks(idleRelease)
        player?.removeListener(playbackTransitionListener)
        transitionCoordinator?.release()
        mediaSession?.release()
        sessionPlayer?.release()
        mediaSession = null
        sessionPlayer = null
        player = null
        transitionCoordinator = null
        transitionWifiLock = null
        transitionWakeLock = null
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun createPlaybackTransitionWifiLock(): WifiManager.WifiLock {
        return getSystemService(WifiManager::class.java)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "$packageName:PlaybackTransition")
            .apply { setReferenceCounted(false) }
    }

    private fun keepPlaybackTransitionLocks() {
        val wakeLock = transitionWakeLock ?: return
        val wifiLock = transitionWifiLock ?: return
        // long: 后台联网期限跟随当前任务预算；固定三分钟会截断长预算，续锁也不能重置整轮期限。
        val timeoutMs = playbackSession.transitionTimeoutMs
        // long 2026-07-12 12:55:41: 未缓存歌曲可能连续尝试多个解析源，过渡期间同时保持 CPU 与 Wi-Fi，直到新媒体真正 READY 或达到安全超时。
        runCatching {
            if (wakeLock.isHeld) wakeLock.release()
            wakeLock.acquire(timeoutMs)
        }.onFailure { PlaybackDiagnostics.event("wake_acquire_failed", "cause_types" to PlaybackDiagnostics.causeTypes(it)) }
        runCatching {
            if (!wifiLock.isHeld) wifiLock.acquire()
        }.onFailure { PlaybackDiagnostics.event("wifi_acquire_failed", "cause_types" to PlaybackDiagnostics.causeTypes(it)) }
        PlaybackDiagnostics.event("transition_awake", "cpu" to wakeLock.isHeld, "wifi" to wifiLock.isHeld)
        mainHandler.removeCallbacks(transitionLockTimeout)
        mainHandler.postDelayed(transitionLockTimeout, timeoutMs)
    }

    private fun releasePlaybackTransitionLocks() {
        mainHandler.removeCallbacks(transitionLockTimeout)
        val wakeLock = transitionWakeLock
        val wifiLock = transitionWifiLock
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock.release()
        }
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock.release()
        }
        PlaybackDiagnostics.event("transition_released", "cpu" to (wakeLock?.isHeld == true), "wifi" to (wifiLock?.isHeld == true))
    }

}

// long: 音频焦点暂时丢失时 READY 但 isPlaying=false，仍有播放意图，不属于可以释放服务的主动暂停。
internal fun expectsPlayback(playWhenReady: Boolean, state: Int?): Boolean =
    playWhenReady && (state == Player.STATE_READY || state == Player.STATE_BUFFERING)
