package com.lonng.carmusic.playback

import android.content.Context
import com.lonng.carmusic.lyric.LrcParser
import com.lonng.carmusic.model.*
import com.lonng.carmusic.persistence.PlaybackStore
import com.lonng.carmusic.platform.MusicPlatforms
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** long: 播放和断点存储属于应用会话，界面离开或重建不能销毁正在播放的队列。 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlaybackSession(context:Context,val platforms:MusicPlatforms) {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    val player=Media3PlayerEngine(context.applicationContext)
    val queue=PlaybackQueue()
    private val store=PlaybackStore(context.applicationContext)
    val controller=PlaybackController(platforms,player,getPlaybackPosition=store::position,savePlaybackPosition=store::savePosition)
    private val mutableMessage=MutableStateFlow("")
    val message=mutableMessage.asStateFlow()
    private val mutableLyric=MutableStateFlow(ParsedLyric(emptyMap(),emptyList()))
    val lyric=mutableLyric.asStateFlow()
    private val mutableAutoPlay=MutableStateFlow(store.autoPlay)
    val autoPlay=mutableAutoPlay.asStateFlow()
    private var active:Job?=null
    private var lyricJob:Job?=null
    private var generation=0L
    private var attached=0
    private var initialResumeChecked=false
    val hasUi get()=attached>0
    val isResolving get()=active?.isActive==true
    val transitionTimeoutMs get()=35000L
    private var chosenQuality=Quality.K128
    private val mutableRestoredPosition=MutableStateFlow(0L)
    val restoredPosition=mutableRestoredPosition.asStateFlow()
    private val mutableIntentVersion=MutableStateFlow(0L)
    val intentVersion=mutableIntentVersion.asStateFlow()
    private var submittedPlatform:String?=null
    val ready=scope.async {
        platforms.accounts.load()
        val snapshot=store.loadQueue()
        if(queue.state.value.items.isEmpty()) {
            val restored=queue.restore(snapshot)
            if(restored!=null)mutableRestoredPosition.value=store.position(restored)?.let {PlaybackPositionPolicy.restorePositionMs(it.positionMs,it.durationMs ?: restored.durationMs)} ?: 0
        }
    }
    init {
        player.applySettings(PlaybackSettings(showNotificationArtwork=false))
        scope.launch {
            ready.await()
            queue.state.collect { state ->
                MediaSessionQueueCommandBus.updateAvailability(state.hasPrevious,state.hasNext)
                store.saveQueue(queue.snapshot())
            }
        }
        scope.launch {
            MediaSessionQueueCommandBus.commands.collect { command ->
                when(command) {
                    MediaSessionQueueCommand.NEXT -> next()
                    MediaSessionQueueCommand.PREVIOUS -> previous()
                    MediaSessionQueueCommand.AUTO_NEXT -> if(!isResolving)next(false)
                }
            }
        }
        scope.launch {
            var savedSecond=-1L
            player.state.collect { state ->
                val playing=controller.state.value as? PlaybackUiState.Playing
                if(playing!=null && state.currentUrl!=null && state.playbackRequestId==controller.currentPlaybackRequestId) {
                    mutableRestoredPosition.value=state.currentPositionMs
                }
                if(playing!=null && state.currentPositionMs/5000 != savedSecond && state.currentPositionMs>0) {
                    savedSecond=state.currentPositionMs/5000
                    controller.saveCurrentPlaybackPosition()
                }
                val expected=playing?.music?.durationMs ?: 0
                val duration=state.durationMs ?: 0
                if(expected>75000 && duration>0 && duration+5000<expected*0.85 && state.isPlaying) {
                    player.pause();mutableMessage.value="平台返回的音频明显短于整曲，已暂停；可手动换平台"
                }
                if(state.playbackErrorMessage!=null && state.playbackErrorRequestId==controller.currentPlaybackRequestId) {
                    mutableMessage.value="播放失败，请重试或手动换平台"
                }
            }
        }
    }
    fun attach() {
        attached++;PlaybackWorkSignals.uiAttached()
        if(!initialResumeChecked) scope.launch {
            ready.await()
            if(!initialResumeChecked){initialResumeChecked=true;if(mutableAutoPlay.value && player.state.value.currentUrl==null && queue.state.value.current!=null && !isResolving)playCurrent(true)}
        }
    }
    fun detach() { attached=(attached-1).coerceAtLeast(0);PlaybackWorkSignals.uiDetached();scope.launch { controller.saveCurrentPlaybackPosition() } }
    fun setAutoPlay(value:Boolean){mutableAutoPlay.value=value;store.autoPlay=value}
    fun setQuality(value:Quality){chosenQuality=value}
    fun play(items:List<MusicItem>,index:Int=0) {
        if(items.isEmpty())return
        mutableIntentVersion.value++
        scope.launch { ready.await(); queue.replaceAll(items,index); playCurrent(false) }
    }
    fun select(index:Int){mutableIntentVersion.value++;queue.select(index)?.let { playCurrent(false) }}
    fun next(userInitiated:Boolean=true) { if(userInitiated)mutableIntentVersion.value++;queue.next(userInitiated)?.let { playCurrent(false) } ?: run { cancelPendingPlayback();player.pause() } }
    fun previous(){mutableIntentVersion.value++;queue.previous()?.let { playCurrent(false) }}
    fun toggle() {
        mutableIntentVersion.value++
        if(isResolving || player.state.value.isPlaying)pause()
        else if(player.state.value.currentUrl!=null && controller.state.value is PlaybackUiState.Playing)player.play()
        else playCurrent(true)
    }
    fun retry(){mutableIntentVersion.value++;playCurrent(true)}
    fun removeQueueItem(index:Int) {
        mutableIntentVersion.value++
        if(index==queue.state.value.currentIndex)stopCurrent()
        queue.removeAt(index)
    }
    fun clearQueue(){mutableIntentVersion.value++;stopCurrent();queue.clear()}
    private fun stopCurrent() {
        val stamp=++generation
        val music=(controller.state.value as? PlaybackUiState.Playing)?.music
        val state=player.state.value
        active?.cancel();active=null;lyricJob?.cancel()
        player.stop();submittedPlatform=null;mutableRestoredPosition.value=0
        PlaybackWorkSignals.finish(false)
        // long: 队列变更先完成；旧断点的磁盘写入不能在返回后删除或停止用户刚选的新歌。
        scope.launch {
            controller.clearCurrentPlayback {generation==stamp}
            if(music!=null)store.savePosition(music,state.currentPositionMs,state.durationMs)
        }
    }
    suspend fun logout(id:String) {
        mutableIntentVersion.value++
        if(queue.state.value.current?.source?.value==id || submittedPlatform==id)stopCurrent()
        platforms.accounts.remove(id)
        com.lonng.carmusic.account.clearPlatformWebCookies(com.lonng.carmusic.account.Platform.of(id))
    }
    suspend fun saveAccount(account:com.lonng.carmusic.account.Account) {
        if(platforms.accounts.accounts.value[account.platform]?.cookie!=account.cookie &&
            (queue.state.value.current?.source?.value==account.platform || submittedPlatform==account.platform))stopCurrent()
        platforms.accounts.save(account)
    }
    fun pause() { mutableIntentVersion.value++;cancelPendingPlayback();player.pause();scope.launch { controller.saveCurrentPlaybackPosition() } }
    fun cancelPendingPlayback() {
        if(active?.isActive!=true)return
        generation++;val cancelledAt=generation;active?.cancel();active=null
        PlaybackWorkSignals.finish(false)
        scope.launch {
            if(controller.clearCurrentPlayback { generation==cancelledAt } && generation==cancelledAt)player.stop()
        }
    }
    private fun playCurrent(restore:Boolean) {
        val music=queue.state.value.current ?: return
        if(!restore)mutableRestoredPosition.value=0
        active?.cancel();val request=++generation
        mutableMessage.value="正在获取播放地址…"
        lyricJob?.cancel();mutableLyric.value=ParsedLyric(emptyMap(),emptyList())
        lyricJob=scope.launch {
            try { val text=withContext(Dispatchers.IO){platforms.lyric(music)};if(request==generation)mutableLyric.value=LrcParser.parse(text.orEmpty()) }
            catch(e:CancellationException){throw e}catch(_:Exception){ }
        }
        active=scope.launch {
            PlaybackWorkSignals.begin()
            var submitted=false
            try {
                val result=withTimeout(30000) { controller.resolveAndPlay(music,chosenQuality,allowToggleSource=false,restoreSavedPosition=restore,preserveCurrentMediaDuringResolve=true) }
                if(request!=generation)return@launch
                when(result){
                    is PlaybackRequestResult.Played->{submitted=true;submittedPlatform=music.source.value;mutableRestoredPosition.value=0;mutableMessage.value=""}
                    is PlaybackRequestResult.Failed->{active=null;player.stop();submittedPlatform=null;mutableMessage.value=safeMessage(result.error)}
                    is PlaybackRequestResult.Ignored->Unit
                }
            } catch(_:TimeoutCancellationException){if(request==generation){active=null;player.stop();submittedPlatform=null;controller.clearCurrentPlayback();mutableMessage.value="平台响应超时，请重试或手动换平台"}}
            catch(e:CancellationException){throw e}
            catch(e:Exception){if(request==generation){active=null;player.stop();submittedPlatform=null;mutableMessage.value=safeMessage(e)}}
            finally {if(request==generation)PlaybackWorkSignals.finish(submitted)}
        }
    }
    companion object {
        fun safeMessage(error:Throwable):String {
            val message=error.message.orEmpty()
            // long: 异常可能含签名 URL 或凭据，界面只展示无 URL、无账号字段的业务提示。
            return if(message.any { it in '\u4e00'..'\u9fff' } && !Regex("(?i)https?://|cookie|token|music_u|password").containsMatchIn(message)) message.take(180) else "请求未完成，请检查网络或重新登录后重试"
        }
    }
}
