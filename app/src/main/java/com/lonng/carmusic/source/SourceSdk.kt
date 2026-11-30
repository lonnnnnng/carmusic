package com.lonng.carmusic.source

import com.lonng.carmusic.model.MusicItem
import com.lonng.carmusic.model.SourceId

interface SourceSdk {
    val source: SourceId

    suspend fun searchMusic(
        keyword: String,
        page: Int = 1,
        limit: Int = 20,
    ): SourceSearchResult

    fun supportsOnlineList(type: OnlineListType): Boolean = false

    suspend fun getOnlineLists(type: OnlineListType): List<OnlineListInfo> = emptyList()

    suspend fun getOnlineListMusic(
        listId: String,
        page: Int = 1,
        limit: Int = 100,
    ): OnlineMusicListResult {
        error("Online list is not supported for ${source.value}: $listId")
    }

    fun supportsPublicPlaylistImport(): Boolean = false

    suspend fun getPublicPlaylistMusic(
        providerId: String,
        page: Int = 1,
        limit: Int = 100,
    ): OnlineMusicListResult {
        error("Public playlist import is not supported for ${source.value}: $providerId")
    }

    fun supportsLyric(music: MusicItem): Boolean = false

    suspend fun getLyric(music: MusicItem): String? = null
}

data class SourceSearchResult(
    val source: SourceId,
    val page: Int,
    val limit: Int,
    val total: Int,
    val allPage: Int,
    val list: List<MusicItem>,
)

data class SourceSearchFailure(
    val source: SourceId,
    val message: String,
)

data class MultiSourceSearchResult(
    val sources: List<SourceId>,
    val page: Int,
    val limit: Int,
    val total: Int,
    val allPage: Int,
    val list: List<MusicItem>,
    val results: List<SourceSearchResult>,
    val failures: List<SourceSearchFailure>,
)

enum class OnlineListType {
    LEADERBOARD,
    SONG_LIST,
}

data class OnlineListInfo(
    val id: String,
    val source: SourceId,
    val type: OnlineListType,
    val title: String,
    val providerId: String,
    val description: String? = null,
    val artworkUrl: String? = null,
    val sourceExtra: Map<String, String> = emptyMap(),
)

data class OnlineMusicListResult(
    val info: OnlineListInfo,
    val source: SourceId,
    val page: Int,
    val limit: Int,
    val total: Int,
    val allPage: Int,
    val list: List<MusicItem>,
)
