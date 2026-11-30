package com.lonng.carmusic.persistence

import android.content.Context
import com.lonng.carmusic.model.*
import com.lonng.carmusic.playback.PlaybackQueueSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** long: 首版只持久化队列和播放位置，浏览平台列表不整页写库，减少低内存设备的磁盘和状态刷新。 */
class PlaybackStore(context:Context) {
    private val prefs=context.getSharedPreferences("playback",Context.MODE_PRIVATE)
    private val json=Json { ignoreUnknownKeys=true }
    private val mutex=Mutex()
    suspend fun loadQueue():PlaybackQueueSnapshot=withContext(Dispatchers.IO) {
        runCatching { json.decodeFromString<PlaybackQueueSnapshot>(prefs.getString("queue",null) ?: return@withContext PlaybackQueueSnapshot()) }.getOrDefault(PlaybackQueueSnapshot())
    }
    suspend fun saveQueue(value:PlaybackQueueSnapshot)=withContext(Dispatchers.IO) {
        mutex.withLock { prefs.edit().putString("queue",json.encodeToString(value)).commit() }
    }
    suspend fun position(music:MusicItem):PlaybackPositionInfo?=withContext(Dispatchers.IO) {
        prefs.getString("position:${music.playbackIdentityKey()}",null)?.let { runCatching { json.decodeFromString<PlaybackPositionInfo>(it) }.getOrNull() }
    }
    suspend fun savePosition(music:MusicItem,ms:Long,duration:Long?)=withContext(Dispatchers.IO) {
        if(ms<0)return@withContext
        mutex.withLock {
            // long: 只保留最近 200 首断点；播放历史不能随使用时间无限增长。
            val editor=prefs.edit()
            val positions=prefs.all.filterKeys { it.startsWith("position:") }
            if(positions.size>=200) positions.entries.mapNotNull { (key,value)->runCatching { key to json.decodeFromString<PlaybackPositionInfo>(value as String).updatedAt }.getOrNull() }
                .sortedBy { it.second }.take(positions.size-199).forEach { editor.remove(it.first) }
            editor.putString("position:${music.playbackIdentityKey()}",json.encodeToString(PlaybackPositionInfo(music.playbackIdentityKey(),ms,duration,System.currentTimeMillis()))).commit()
        }
    }
    var autoPlay:Boolean
        get()=prefs.getBoolean("autoPlay",false)
        set(value){prefs.edit().putBoolean("autoPlay",value).apply()}
}
