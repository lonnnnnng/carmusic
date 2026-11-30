package com.lonng.carmusic.source

import com.lonng.carmusic.model.MusicItem
import com.lonng.carmusic.model.Quality
import com.lonng.carmusic.model.SourceId
import java.util.Locale
import kotlin.math.ceil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

class NeteaseSourceSdk(
    private val client: OkHttpClient = defaultSourceHttpClient(),
    private val searchEndpoint: String = "https://music.163.com/api/search/get/web",
    private val toplistEndpoint: String = "https://music.163.com/api/toplist/detail",
    private val playlistEndpoint: String = "https://music.163.com/api/playlist/list",
    private val playlistDetailEndpoint: String = "https://music.163.com/api/v6/playlist/detail",
    private val songDetailEndpoint: String = "https://music.163.com/api/song/detail",
    private val lyricEndpoint: String = "https://music.163.com/api/song/lyric",
) : SourceSdk {
    override val source: SourceId = SourceId("wy")

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun searchMusic(
        keyword: String,
        page: Int,
        limit: Int,
    ): SourceSearchResult = withContext(Dispatchers.IO) {
        val trimmedKeyword = keyword.trim()
        require(trimmedKeyword.isNotBlank()) { "Search keyword is required" }
        require(page > 0) { "Search page must be positive" }
        require(limit in 1..50) { "Search limit must be 1..50" }

        val url = searchEndpoint.toHttpUrl().newBuilder()
            .addQueryParameter("s", trimmedKeyword)
            .addQueryParameter("type", "1")
            .addQueryParameter("offset", ((page - 1) * limit).toString())
            .addQueryParameter("limit", limit.toString())
            .build()

        client.readSourceBody(
            request = Request.Builder().neteaseGet(url.toString()),
            failureLabel = "Netease search failed",
        ) { body ->
            val root = json.parseToJsonElement(body).jsonObject
            require(root.int("code") == 200) {
                "Netease search failed: code=${root.int("code")}"
            }
            val result = root.obj("result") ?: root
            val total = result.int("songCount") ?: 0
            val list = result.array("songs")
                .orEmpty()
                .mapNotNull(::parseMusicItem)
            SourceSearchResult(
                source = source,
                page = page,
                limit = limit,
                total = total,
                allPage = ceil(total.toDouble() / limit).toInt().coerceAtLeast(1),
                list = list,
            )
        }
    }

    override fun supportsOnlineList(type: OnlineListType): Boolean {
        return type == OnlineListType.LEADERBOARD || type == OnlineListType.SONG_LIST
    }

    override suspend fun getOnlineLists(type: OnlineListType): List<OnlineListInfo> {
        return when (type) {
            OnlineListType.LEADERBOARD -> withContext(Dispatchers.IO) { loadLeaderboards() }
            OnlineListType.SONG_LIST -> withContext(Dispatchers.IO) { loadSongLists() }
        }
    }

    override suspend fun getOnlineListMusic(
        listId: String,
        page: Int,
        limit: Int,
    ): OnlineMusicListResult = withContext(Dispatchers.IO) {
        require(page > 0) { "Online list page must be positive" }
        require(limit in 1..100) { "Online list limit must be 1..100" }
        loadPlaylistMusic(listId, page, limit)
    }

    override fun supportsPublicPlaylistImport(): Boolean = true

    override suspend fun getPublicPlaylistMusic(
        providerId: String,
        page: Int,
        limit: Int,
    ): OnlineMusicListResult = withContext(Dispatchers.IO) {
        require(page > 0) { "Online list page must be positive" }
        require(limit in 1..100) { "Online list limit must be 1..100" }
        val playlistId = providerId.trim()
            .removePrefix(SongListIdPrefix)
            .takeIf { it.isNotBlank() }
            ?: error("Netease playlist id is required")
        loadPlaylistMusic("$SongListIdPrefix$playlistId", page, limit)
    }

    override fun supportsLyric(music: MusicItem): Boolean {
        return music.source == source && music.neteaseSongId().isNotBlank()
    }

    override suspend fun getLyric(music: MusicItem): String? = withContext(Dispatchers.IO) {
        val songId = music.neteaseSongId()
        if (songId.isBlank()) return@withContext null

        val url = lyricEndpoint.toHttpUrl().newBuilder()
            .addQueryParameter("id", songId)
            .addQueryParameter("lv", "-1")
            .addQueryParameter("kv", "-1")
            .addQueryParameter("tv", "-1")
            .build()
        withClientResponse(
            request = Request.Builder().neteaseGet(url.toString()),
            failureLabel = "Netease lyric failed",
        ) { body ->
            val root = json.parseToJsonElement(body).jsonObject
            require(root.int("code") == 200) {
                "Netease lyric failed: code=${root.int("code")}"
            }
            root.obj("lrc")
                ?.string("lyric")
                ?.takeIf { it.isNotBlank() }
        }
    }

    private fun loadLeaderboards(): List<OnlineListInfo> {
        return withClientResponse(
            request = Request.Builder().neteaseGet(toplistEndpoint),
            failureLabel = "Netease leaderboard failed",
        ) { body ->
            val root = json.parseToJsonElement(body).jsonObject
            require(root.int("code") == 200) {
                "Netease leaderboard failed: code=${root.int("code")}"
            }
            root.array("list")
                .orEmpty()
                .mapNotNull { raw -> parseOnlineListInfo(raw, OnlineListType.LEADERBOARD) }
        }
    }

    private fun loadSongLists(): List<OnlineListInfo> {
        val url = playlistEndpoint.toHttpUrl().newBuilder()
            .addQueryParameter("cat", "全部")
            .addQueryParameter("order", "hot")
            .addQueryParameter("offset", "0")
            .addQueryParameter("limit", SongListPageSize.toString())
            .addQueryParameter("total", "true")
            .build()

        return withClientResponse(
            request = Request.Builder().neteaseGet(url.toString()),
            failureLabel = "Netease song list failed",
        ) { body ->
            val root = json.parseToJsonElement(body).jsonObject
            require(root.int("code") == 200) {
                "Netease song list failed: code=${root.int("code")}"
            }
            root.array("playlists")
                .orEmpty()
                .mapNotNull { raw -> parseOnlineListInfo(raw, OnlineListType.SONG_LIST) }
        }
    }

    private fun loadPlaylistMusic(
        listId: String,
        page: Int,
        limit: Int,
    ): OnlineMusicListResult {
        val listType = if (isSongListId(listId)) OnlineListType.SONG_LIST else OnlineListType.LEADERBOARD
        val providerId = normalizeProviderId(listId, listType)
        val url = playlistDetailEndpoint.toHttpUrl().newBuilder()
            .addQueryParameter("id", providerId)
            .addQueryParameter("n", limit.toString())
            .addQueryParameter("s", "0")
            .addQueryParameter("offset", ((page - 1) * limit).toString())
            .build()

        return withClientResponse(
            request = Request.Builder().neteaseGet(url.toString()),
            failureLabel = "Netease online list detail failed",
        ) { body ->
            val root = json.parseToJsonElement(body).jsonObject
            require(root.int("code") == 200) {
                "Netease online list detail failed: code=${root.int("code")}"
            }
            val playlist = root.obj("playlist")
                ?: error("Netease online list detail response is missing playlist")
            val embeddedList = playlist.array("tracks")
                .orEmpty()
                .mapNotNull(::parseMusicItem)
            val total = playlist.int("trackCount") ?: embeddedList.size
            val pageTrackIds = playlist.array("trackIds")
                .orEmpty()
                .mapNotNull { raw -> raw.jsonObjectOrNull()?.long("id")?.toString() }
                .drop((page - 1) * limit)
                .take(limit)
            val embeddedById = embeddedList.associateBy { it.id }
            val list = when {
                pageTrackIds.isEmpty() -> embeddedList
                pageTrackIds.all { it in embeddedById } -> pageTrackIds.mapNotNull(embeddedById::get)
                else -> loadSongDetails(pageTrackIds)
            }
            val normalizedId = normalizeOnlineListId(providerId, listType)
            val info = OnlineListInfo(
                id = normalizedId,
                source = source,
                type = listType,
                title = playlist.string("name")?.takeIf { it.isNotBlank() } ?: "Netease $providerId",
                providerId = providerId,
                description = listOfNotNull(
                    playlist.obj("creator")?.string("nickname")?.takeIf { it.isNotBlank() },
                    "$total songs",
                    playlist.string("description")?.takeIf { it.isNotBlank() },
                ).joinToString(" / ").takeIf { it.isNotBlank() },
                artworkUrl = playlist.string("coverImgUrl")?.normalizeUrl(),
            )
            OnlineMusicListResult(
                info = info,
                source = source,
                page = page,
                limit = limit,
                total = total,
                allPage = ceil(total.toDouble() / limit).toInt().coerceAtLeast(1),
                list = list,
            )
        }
    }

    private fun loadSongDetails(songIds: List<String>): List<MusicItem> {
        if (songIds.isEmpty()) return emptyList()
        val url = songDetailEndpoint.toHttpUrl().newBuilder()
            .addQueryParameter("ids", songIds.joinToString(separator = ",", prefix = "[", postfix = "]"))
            .build()

        return withClientResponse(
            request = Request.Builder().neteaseGet(url.toString()),
            failureLabel = "Netease song detail failed",
        ) { body ->
            val root = json.parseToJsonElement(body).jsonObject
            require(root.int("code") == 200 || root.int("code") == null) {
                "Netease song detail failed: code=${root.int("code")}"
            }
            val byId = root.array("songs")
                .orEmpty()
                .mapNotNull(::parseMusicItem)
                .associateBy { it.id }
            songIds.mapNotNull(byId::get)
        }
    }

    private fun parseOnlineListInfo(
        raw: JsonElement,
        type: OnlineListType,
    ): OnlineListInfo? {
        val item = raw.jsonObjectOrNull() ?: return null
        val providerId = item.long("id")?.toString()?.takeIf { it.isNotBlank() } ?: return null
        val title = item.string("name")?.takeIf { it.isNotBlank() } ?: return null
        val total = item.int("trackCount") ?: item.int("trackNumberUpdateTime")
        val creator = item.obj("creator")?.string("nickname")?.takeIf { it.isNotBlank() }
        val frequency = item.string("updateFrequency")?.takeIf { it.isNotBlank() }
        return OnlineListInfo(
            id = normalizeOnlineListId(providerId, type),
            source = source,
            type = type,
            title = title,
            providerId = providerId,
            description = listOfNotNull(
                frequency,
                creator,
                total?.let { "$it songs" },
            ).joinToString(" / ").takeIf { it.isNotBlank() },
            artworkUrl = item.string("coverImgUrl")?.normalizeUrl(),
        )
    }

    private fun parseMusicItem(raw: JsonElement): MusicItem? {
        val item = raw.jsonObjectOrNull() ?: return null
        val songId = item.long("id")?.toString()?.takeIf { it.isNotBlank() } ?: return null
        val name = item.string("name")?.takeIf { it.isNotBlank() } ?: return null
        val artists = item.array("ar") ?: item.array("artists")
        val album = item.obj("al") ?: item.obj("album")
        val durationMs = item.long("dt") ?: item.long("duration")
        val albumId = album?.long("id")?.toString()
        return MusicItem(
            id = songId,
            source = source,
            name = name,
            singers = artists
                .orEmpty()
                .mapNotNull { artist -> artist.jsonObjectOrNull()?.string("name")?.takeIf { it.isNotBlank() } }
                .ifEmpty { listOf("Unknown") },
            albumName = album?.string("name")?.takeIf { it.isNotBlank() },
            durationMs = durationMs,
            artworkUrl = (album?.string("picUrl") ?: album?.string("blurPicUrl"))?.normalizeUrl(),
            qualities = parseQualities(item),
            sourceExtra = buildMap {
                put("songmid", songId)
                albumId?.takeIf { it.isNotBlank() }?.let {
                    put("albumId", it)
                    put("albumMid", it)
                }
                item.int("fee")?.let { put("fee", it.toString()) }
            },
        )
    }

    private fun parseQualities(item: JsonObject): Set<Quality> {
        return buildSet {
            if ((item.obj("l") ?: item.obj("lMusic"))?.long("size").orPositive()) add(Quality.K128)
            if ((item.obj("h") ?: item.obj("hMusic"))?.long("size").orPositive()) add(Quality.K320)
            if ((item.obj("sq") ?: item.obj("sqMusic"))?.long("size").orPositive()) add(Quality.FLAC)
            if ((item.obj("hr") ?: item.obj("hrMusic"))?.long("size").orPositive()) add(Quality.FLAC_24BIT)
        }.ifEmpty { setOf(Quality.K128) }
    }

    private fun isSongListId(listId: String): Boolean {
        return listId.startsWith(SongListIdPrefix)
    }

    private fun normalizeProviderId(
        listId: String,
        type: OnlineListType,
    ): String {
        val prefix = when (type) {
            OnlineListType.LEADERBOARD -> "${source.value}__"
            OnlineListType.SONG_LIST -> SongListIdPrefix
        }
        return listId.removePrefix(prefix)
            .takeIf { it.isNotBlank() }
            ?: error("Netease online list is not registered: $listId")
    }

    private fun normalizeOnlineListId(
        providerId: String,
        type: OnlineListType,
    ): String {
        return when (type) {
            OnlineListType.LEADERBOARD -> "${source.value}__$providerId"
            OnlineListType.SONG_LIST -> "$SongListIdPrefix$providerId"
        }
    }

    private fun MusicItem.neteaseSongId(): String {
        return sourceExtra["songmid"]?.takeIf { it.isNotBlank() }
            ?: id.takeIf { it.isNotBlank() }
            ?: ""
    }

    private fun <T> withClientResponse(
        request: Request,
        failureLabel: String,
        transform: (String) -> T,
    ): T {
        client.newCall(request).execute().use { response ->
            require(response.isSuccessful) { "$failureLabel: HTTP ${response.code}" }
            return transform(response.body?.string().orEmpty())
        }
    }

    private fun Request.Builder.neteaseGet(url: String): Request {
        return url(url)
            .header("User-Agent", UserAgent)
            .header("Referer", "https://music.163.com/")
            .get()
            .build()
    }

    private fun Long?.orPositive(): Boolean = (this ?: 0L) > 0L

    private fun String.normalizeUrl(): String {
        return when {
            startsWith("http://", ignoreCase = true) -> replaceFirst("http://", "https://")
            startsWith("https://", ignoreCase = true) -> this
            startsWith("//") -> "https:$this"
            else -> this
        }
    }

    private fun JsonObject.obj(key: String): JsonObject? = this[key]?.jsonObjectOrNull()

    private fun JsonObject.array(key: String): JsonArray? = this[key]?.jsonArrayOrNull()

    private fun JsonObject.string(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull

    private fun JsonObject.int(key: String): Int? = this[key]?.jsonPrimitive?.intOrNull

    private fun JsonObject.long(key: String): Long? = this[key]?.jsonPrimitive?.longOrNull

    private fun JsonElement.jsonObjectOrNull(): JsonObject? = runCatching { jsonObject }.getOrNull()

    private fun JsonElement.jsonArrayOrNull(): JsonArray? = runCatching { jsonArray }.getOrNull()

    private companion object {
        const val SongListPageSize = 36
        const val SongListIdPrefix = "wy_songlist__"
        val UserAgent: String = "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/125 Mobile Safari/537.36"
    }
}
