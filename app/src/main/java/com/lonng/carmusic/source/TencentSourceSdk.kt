package com.lonng.carmusic.source

import com.lonng.carmusic.model.MusicItem
import com.lonng.carmusic.model.Quality
import com.lonng.carmusic.model.SourceId
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale
import kotlin.math.ceil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class TencentSourceSdk(
    private val client: OkHttpClient = defaultSourceHttpClient(),
    private val searchEndpoint: String = "https://u.y.qq.com/cgi-bin/musics.fcg",
    private val musicApiEndpoint: String = searchEndpoint,
    private val playlistDetailEndpoint: String = "https://c.y.qq.com/qzone/fcg-bin/fcg_ucc_getcdinfo_byids_cp.fcg",
    private val songListEndpoint: String = "https://c.y.qq.com/splcloud/fcgi-bin/fcg_get_diss_by_tag.fcg",
    private val searchIdProvider: () -> String = { System.nanoTime().toString() },
    private val playlistFallbackEndpoint: String = "https://u.y.qq.com/cgi-bin/musicu.fcg",
) : SourceSdk {
    override val source: SourceId = SourceId("tx")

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

        val requestBodyText = buildSearchBody(trimmedKeyword, page, limit).toString()
        val signedUrl = searchEndpoint.toHttpUrl().newBuilder()
            .addQueryParameter("sign", zzcSign(requestBodyText))
            .build()
        val request = Request.Builder()
            .url(signedUrl)
            .post(requestBodyText.toRequestBody(jsonMediaType))
            .header("User-Agent", "QQMusic 14090508(android 12)")
            .build()

        client.newCall(request).readCancellable { response ->
            require(response.isSuccessful) { "Tencent search failed: HTTP ${response.code}" }
            val root = json.parseToJsonElement(response.body?.string().orEmpty()).jsonObject
            require(root.int("code") == 0 && root.obj("req")?.int("code") == 0) {
                "Tencent search failed"
            }
            val data = root.obj("req")?.obj("data")
                ?: error("Tencent search response is missing data")
            val body = data.obj("body")
            val meta = data.obj("meta")
            val total = meta?.int("estimate_sum") ?: 0
            val list = body?.array("item_song")
                ?.mapNotNull(::parseMusicItem)
                .orEmpty()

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
            OnlineListType.SONG_LIST -> withContext(Dispatchers.IO) { loadSongLists(page = 1, limit = TencentSongListPageSize) }
        }
    }

    override suspend fun getOnlineListMusic(
        listId: String,
        page: Int,
        limit: Int,
    ): OnlineMusicListResult = withContext(Dispatchers.IO) {
        if (isSongListId(listId)) {
            loadPublicPlaylistMusic(listId.removePrefix(TencentSongListIdPrefix), page, limit)
        } else {
            loadLeaderboardMusic(listId, page, limit)
        }
    }

    override fun supportsPublicPlaylistImport(): Boolean = true

    override suspend fun getPublicPlaylistMusic(
        providerId: String,
        page: Int,
        limit: Int,
    ): OnlineMusicListResult = withContext(Dispatchers.IO) {
        loadPublicPlaylistMusic(providerId, page, limit)
    }

    override fun supportsLyric(music: MusicItem): Boolean {
        return music.source == source && music.tencentSongMid().isNotBlank()
    }

    override suspend fun getLyric(music: MusicItem): String? = withContext(Dispatchers.IO) {
        val songMid = music.tencentSongMid()
        if (songMid.isBlank()) return@withContext null

        val root = postMusicApi(
            requestBody = buildJsonObject {
                put("comm", buildCommonComm())
                put("lyric", buildJsonObject {
                    put("module", "music.musichallSong.PlayLyricInfo")
                    put("method", "GetPlayLyricInfo")
                    put("param", buildJsonObject {
                        put("songMID", songMid)
                    })
                })
            },
            failureLabel = "Tencent lyric failed",
        )
        val lyric = root.obj("lyric")
            ?: error("Tencent lyric response is missing lyric")
        require(lyric.int("code") == 0) {
            "Tencent lyric failed: code=${lyric.int("code")}"
        }
        lyric.obj("data")
            ?.string("lyric")
            ?.takeIf { it.isNotBlank() }
            ?.let(::decodeBase64Utf8)
            ?.takeIf { it.isNotBlank() }
    }

    internal fun buildSearchBody(
        keyword: String,
        page: Int,
        limit: Int,
    ): JsonObject {
        return buildJsonObject {
            put("comm", buildJsonObject {
                put("ct", "11")
                put("cv", "14090508")
                put("v", "14090508")
                put("tmeAppID", "qqmusic")
                put("phonetype", "EBG-AN10")
                put("deviceScore", "553.47")
                put("devicelevel", "50")
                put("newdevicelevel", "20")
                put("rom", "HuaWei/EMOTION/EmotionUI_14.2.0")
                put("os_ver", "12")
                put("OpenUDID", "0")
                put("OpenUDID2", "0")
                put("QIMEI36", "0")
                put("udid", "0")
                put("chid", "0")
                put("aid", "0")
                put("oaid", "0")
                put("taid", "0")
                put("tid", "0")
                put("wid", "0")
                put("uid", "0")
                put("sid", "0")
                put("modeSwitch", "6")
                put("teenMode", "0")
                put("ui_mode", "2")
                put("nettype", "1020")
                put("v4ip", "")
            })
            put("req", buildJsonObject {
                put("module", "music.search.SearchCgiService")
                put("method", "DoSearchForQQMusicMobile")
                put("param", buildJsonObject {
                    put("search_type", 0)
                    put("searchid", searchIdProvider())
                    put("query", keyword)
                    put("page_num", page)
                    put("num_per_page", limit)
                    put("highlight", 0)
                    put("nqc_flag", 0)
                    put("multi_zhida", 0)
                    put("cat", 2)
                    put("grp", 1)
                    put("sin", 0)
                    put("sem", 0)
                })
            })
        }
    }

    private fun loadLeaderboards(): List<OnlineListInfo> {
        val root = postMusicApi(
            requestBody = buildJsonObject {
                put("comm", buildCommonComm())
                put("topList", buildJsonObject {
                    put("module", "musicToplist.ToplistInfoServer")
                    put("method", "GetAll")
                    put("param", buildJsonObject {})
                })
            },
            failureLabel = "Tencent leaderboard failed",
        )
        val topList = root.obj("topList")
            ?: error("Tencent leaderboard response is missing topList")
        require(topList.int("code") == 0) {
            "Tencent leaderboard failed: code=${topList.int("code")}"
        }
        val groups = topList.obj("data")
            ?.array("group")
            .orEmpty()

        return groups.flatMap { groupElement ->
            val group = groupElement.jsonObjectOrNull() ?: return@flatMap emptyList()
            val groupName = group.string("groupName")
            group.array("toplist")
                .orEmpty()
                .mapNotNull { raw -> parseLeaderboardInfo(raw, groupName) }
        }.distinctBy { it.id }
    }

    private fun loadSongLists(
        page: Int,
        limit: Int,
    ): List<OnlineListInfo> {
        require(page > 0) { "Online list page must be positive" }
        require(limit in 1..100) { "Online list limit must be 1..100" }
        val start = (page - 1) * limit
        val end = start + limit - 1
        val url = songListEndpoint.toHttpUrl().newBuilder()
            .addQueryParameter("picmid", "1")
            .addQueryParameter("rnd", "0.13")
            .addQueryParameter("g_tk", "5381")
            .addQueryParameter("loginUin", "0")
            .addQueryParameter("hostUin", "0")
            .addQueryParameter("format", "json")
            .addQueryParameter("inCharset", "utf8")
            .addQueryParameter("outCharset", "utf-8")
            .addQueryParameter("notice", "0")
            .addQueryParameter("platform", "yqq.json")
            .addQueryParameter("needNewCode", "0")
            .addQueryParameter("categoryId", TencentDefaultSongListCategoryId)
            .addQueryParameter("sortId", TencentDefaultSongListSortId)
            .addQueryParameter("sin", start.toString())
            .addQueryParameter("ein", end.toString())
            .build()
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0")
            .header("Referer", "https://y.qq.com/")
            .get()
            .build()

        return withClientResponse(request, "Tencent song list failed") { body ->
            val root = json.parseToJsonElement(body).jsonObject
            require(root.int("code") == 0 && root.int("subcode") == 0) {
                "Tencent song list failed: code=${root.int("code")}, subcode=${root.int("subcode")}"
            }
            root.obj("data")
                ?.array("list")
                .orEmpty()
                .mapNotNull(::parseSongListInfo)
        }
    }

    private fun loadLeaderboardMusic(
        listId: String,
        page: Int,
        limit: Int,
    ): OnlineMusicListResult {
        require(page > 0) { "Online list page must be positive" }
        require(limit in 1..100) { "Online list limit must be 1..100" }

        val providerId = normalizeLeaderboardProviderId(listId)
        val topId = providerId.toLongOrNull()
            ?: error("Tencent leaderboard id is invalid: $listId")
        val root = postMusicApi(
            requestBody = buildJsonObject {
                put("comm", buildCommonComm())
                put("detail", buildJsonObject {
                    put("module", "musicToplist.ToplistInfoServer")
                    put("method", "GetDetail")
                    put("param", buildJsonObject {
                        put("topId", topId)
                        put("offset", (page - 1) * limit)
                        put("num", limit)
                        put("period", "")
                    })
                })
            },
            failureLabel = "Tencent leaderboard detail failed",
        )
        val detail = root.obj("detail")
            ?: error("Tencent leaderboard detail response is missing detail")
        require(detail.int("code") == 0) {
            "Tencent leaderboard detail failed: code=${detail.int("code")}"
        }
        val data = detail.obj("data")?.obj("data")
            ?: error("Tencent leaderboard detail response is missing data")
        val rawSongs = data.array("song").orEmpty()
        val songIds = rawSongs.mapNotNull { raw ->
            raw.jsonObjectOrNull()?.firstScalarString("songId", "id")?.toLongOrNull()
        }
        val tracks = if (songIds.isEmpty()) emptyList() else loadTrackInfo(songIds)
        val tracksById = tracks.associateBy { it.long("id") }
        val list = songIds.mapNotNull { songId ->
            tracksById[songId]?.let(::parseMusicItem)
        }
        val total = data.int("totalNum")
            ?: data.int("total")
            ?: list.size

        return OnlineMusicListResult(
            info = parseLeaderboardDetailInfo(data, providerId),
            source = source,
            page = page,
            limit = limit,
            total = total,
            allPage = ceil(total.toDouble() / limit).toInt().coerceAtLeast(1),
            list = list,
        )
    }

    private fun loadTrackInfo(songIds: List<Long>): List<JsonObject> {
        val root = postMusicApi(
            requestBody = buildJsonObject {
                put("comm", buildCommonComm())
                put("detail", buildJsonObject {
                    put("module", "music.trackInfo.UniformRuleCtrl")
                    put("method", "GetTrackInfo")
                    put("param", buildJsonObject {
                        put("ids", JsonArray(songIds.map(::JsonPrimitive)))
                        put("types", JsonArray(songIds.map { JsonPrimitive(0) }))
                    })
                })
            },
            failureLabel = "Tencent track info failed",
        )
        val detail = root.obj("detail")
            ?: error("Tencent track info response is missing detail")
        require(detail.int("code") == 0) {
            "Tencent track info failed: code=${detail.int("code")}"
        }
        return detail.obj("data")
            ?.array("tracks")
            .orEmpty()
            .mapNotNull { it.jsonObjectOrNull() }
    }

    private suspend fun loadPublicPlaylistMusic(
        providerId: String,
        page: Int,
        limit: Int,
    ): OnlineMusicListResult {
        require(page > 0) { "Online list page must be positive" }
        require(limit in 1..100) { "Online list limit must be 1..100" }
        val playlistId = providerId.trim()
            .removePrefix(TencentSongListIdPrefix)
            .takeIf { it.isNotBlank() }
            ?: error("Tencent playlist id is required")
        val url = playlistDetailEndpoint.toHttpUrl().newBuilder()
            .addQueryParameter("type", "1")
            .addQueryParameter("json", "1")
            .addQueryParameter("utf8", "1")
            .addQueryParameter("onlysong", "0")
            .addQueryParameter("new_format", "1")
            .addQueryParameter("disstid", playlistId)
            .addQueryParameter("format", "json")
            .addQueryParameter("g_tk", "5381")
            .addQueryParameter("loginUin", "0")
            .addQueryParameter("hostUin", "0")
            .addQueryParameter("inCharset", "utf8")
            .addQueryParameter("outCharset", "utf-8")
            .addQueryParameter("notice", "0")
            .addQueryParameter("platform", "yqq.json")
            .addQueryParameter("needNewCode", "0")
            .addQueryParameter("song_begin", ((page - 1) * limit).toString())
            .addQueryParameter("song_num", limit.toString())
            .build()
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0")
            .header("Referer", "https://y.qq.com/")
            .get()
            .build()

        val root = client.readSourceBody(request, "Tencent playlist detail failed") { body ->
            json.parseToJsonElement(body).jsonObject
        }
        require(root.int("code") == 0) {
            "QQ 歌单加载失败：code=${root.int("code")}"
        }
        // long: 部分公开歌单在旧接口返回 subcode=4000；原版会改用统一详情接口，不能直接把列表可见的歌单判为不可读。
        if (root.int("subcode") != 0 || root.array("cdlist").isNullOrEmpty()) {
            return loadFallbackPlaylistMusic(playlistId, page, limit)
        }
        val playlist = root.array("cdlist")
            ?.firstOrNull()
            ?.jsonObjectOrNull()
            ?: error("Tencent playlist detail response is missing cdlist")
        val list = playlist.array("songlist")
            .let { it ?: error("QQ 歌单详情缺少歌曲列表") }
            .mapNotNull(::parsePlaylistMusicItem)
        val total = playlist.int("total_song_num")
            ?: playlist.int("songnum")
            ?: list.size
        val normalizedId = "$TencentSongListIdPrefix$playlistId"
        val info = OnlineListInfo(
            id = normalizedId,
            source = source,
            type = OnlineListType.SONG_LIST,
            title = playlist.string("dissname")?.takeIf { it.isNotBlank() } ?: "QQ Music $playlistId",
            providerId = playlistId,
            description = listOfNotNull(
                playlist.string("nickname")?.takeIf { it.isNotBlank() },
                "$total songs",
                playlist.string("desc")?.takeIf { it.isNotBlank() },
            ).joinToString(" / ").takeIf { it.isNotBlank() },
            artworkUrl = playlist.string("logo")?.takeIf { it.isNotBlank() },
        )
        return OnlineMusicListResult(
            info = info,
            source = source,
            page = page,
            limit = limit,
            total = total,
            allPage = ceil(total.toDouble() / limit).toInt().coerceAtLeast(1),
            list = list,
        )
    }

    private suspend fun loadFallbackPlaylistMusic(playlistId: String, page: Int, limit: Int): OnlineMusicListResult {
        val body = buildJsonObject {
            put("comm", buildJsonObject {
                put("cv", 4747474); put("ct", 24); put("format", "json")
                put("inCharset", "utf-8"); put("outCharset", "utf-8")
                put("platform", "yqq.json"); put("needNewCode", 1); put("uin", 0)
            })
            put("req_1", buildJsonObject {
                put("module", "music.srfDissInfo.aiDissInfo")
                put("method", "uniform_get_Dissinfo")
                put("param", buildJsonObject {
                    put("disstid", playlistId.toLong()); put("userinfo", 1); put("tag", 1)
                    put("orderlist", 1); put("onlysonglist", 0); put("enc_host_uin", "")
                    put("song_begin", (page - 1) * limit); put("song_num", limit)
                })
            })
        }
        val request = Request.Builder().url(playlistFallbackEndpoint)
            .header("User-Agent", "Mozilla/5.0")
            .header("Origin", "https://y.qq.com")
            .header("Referer", "https://y.qq.com/n/yqq/playsquare/$playlistId.html")
            .post(body.toString().toRequestBody(jsonMediaType)).build()
        return client.readSourceBody(request, "QQ 歌单详情加载失败") { text ->
            val root = json.parseToJsonElement(text).jsonObject
            val response = root.obj("req_1")
            require(root.int("code") == 0 && response?.int("code") == 0) {
                "QQ 歌单详情加载失败：code=${root.int("code")}, detail=${response?.int("code")}"
            }
            val data = response.obj("data") ?: error("QQ 歌单详情缺少数据")
            require((data.int("code") ?: 0) == 0 && (data.int("subcode") ?: 0) == 0) {
                "QQ 歌单暂不可访问：${data.string("msg").orEmpty()}"
            }
            val info = data.obj("dirinfo") ?: error("QQ 歌单详情缺少歌单信息")
            val songs = data.array("songlist") ?: error("QQ 歌单详情缺少歌曲列表")
            val total = data.int("total_song_num") ?: data.int("songnum") ?: songs.size
            OnlineMusicListResult(
                info = OnlineListInfo(
                    id = "$TencentSongListIdPrefix$playlistId", source = source, type = OnlineListType.SONG_LIST,
                    title = info.string("title")?.takeIf { it.isNotBlank() } ?: "QQ Music $playlistId",
                    providerId = playlistId,
                    description = listOfNotNull(info.string("host_nick"), "$total songs", info.string("desc"))
                        .filter { it.isNotBlank() }.joinToString(" / "),
                    artworkUrl = info.string("picurl"),
                ),
                source = source, page = page, limit = limit, total = total,
                allPage = ceil(total.toDouble() / limit).toInt().coerceAtLeast(1),
                list = songs.mapNotNull(::parsePlaylistMusicItem),
            )
        }
    }

    private fun postMusicApi(
        requestBody: JsonObject,
        failureLabel: String,
    ): JsonObject {
        val requestBodyText = requestBody.toString()
        val signedUrl = musicApiEndpoint.toHttpUrl().newBuilder()
            .addQueryParameter("sign", zzcSign(requestBodyText))
            .build()
        val request = Request.Builder()
            .url(signedUrl)
            .post(requestBodyText.toRequestBody(jsonMediaType))
            .header("User-Agent", "QQMusic 14090508(android 12)")
            .build()

        client.newCall(request).execute().use { response ->
            require(response.isSuccessful) { "$failureLabel: HTTP ${response.code}" }
            val root = json.parseToJsonElement(response.body?.string().orEmpty()).jsonObject
            require(root.int("code") == 0) {
                "$failureLabel: code=${root.int("code")}"
            }
            return root
        }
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

    private fun buildCommonComm(): JsonObject {
        return buildJsonObject {
            put("ct", "11")
            put("cv", "14090508")
            put("v", "14090508")
            put("tmeAppID", "qqmusic")
            put("phonetype", "EBG-AN10")
            put("nettype", "1020")
        }
    }

    private fun parseLeaderboardInfo(
        raw: JsonElement,
        groupName: String?,
    ): OnlineListInfo? {
        val item = raw.jsonObjectOrNull() ?: return null
        val providerId = item.firstScalarString("topId", "id")
            ?.takeIf { it.isNotBlank() }
            ?: return null
        val title = item.firstScalarString("title", "name")
            ?.takeIf { it.isNotBlank() }
            ?: return null
        val total = item.firstScalarString("totalNum", "total")
            ?.takeIf { it.isNotBlank() }
        return OnlineListInfo(
            id = "${source.value}__$providerId",
            source = source,
            type = OnlineListType.LEADERBOARD,
            title = title,
            providerId = providerId,
            description = listOfNotNull(groupName, total?.let { "$it songs" })
                .joinToString(" / ")
                .takeIf { it.isNotBlank() },
            artworkUrl = item.firstScalarString(
                "headPicUrl",
                "frontPicUrl",
                "mbHeadPicUrl",
                "mbFrontPicUrl",
            )?.takeIf { it.isNotBlank() },
        )
    }

    private fun parseLeaderboardDetailInfo(
        data: JsonObject,
        providerId: String,
    ): OnlineListInfo {
        val total = data.firstScalarString("totalNum", "total")
            ?.takeIf { it.isNotBlank() }
        return OnlineListInfo(
            id = "${source.value}__$providerId",
            source = source,
            type = OnlineListType.LEADERBOARD,
            title = data.firstScalarString("title", "titleDetail")
                ?.takeIf { it.isNotBlank() }
                ?: "QQ Music $providerId",
            providerId = providerId,
            description = listOfNotNull(
                data.firstScalarString("titleSub")?.takeIf { it.isNotBlank() },
                total?.let { "$it songs" },
                data.firstScalarString("updateTips", "intro")?.takeIf { it.isNotBlank() },
            ).joinToString(" / ").takeIf { it.isNotBlank() },
            artworkUrl = data.firstScalarString(
                "headPicUrl",
                "frontPicUrl",
                "mbHeadPicUrl",
                "mbFrontPicUrl",
            )?.takeIf { it.isNotBlank() },
        )
    }

    private fun parseSongListInfo(raw: JsonElement): OnlineListInfo? {
        val item = raw.jsonObjectOrNull() ?: return null
        val providerId = item.firstScalarString("dissid", "tid", "id")
            ?.takeIf { it.isNotBlank() }
            ?: return null
        val title = item.firstScalarString("dissname", "title", "name")
            ?.takeIf { it.isNotBlank() }
            ?: return null
        val creatorName = item.obj("creator")
            ?.firstScalarString("name", "nick")
            ?.takeIf { it.isNotBlank() }
        val listenCount = item.firstScalarString("listennum")
            ?.toLongOrNull()
            ?.let(::formatTencentCount)
        return OnlineListInfo(
            id = "$TencentSongListIdPrefix$providerId",
            source = source,
            type = OnlineListType.SONG_LIST,
            title = title,
            providerId = providerId,
            description = listOfNotNull(
                creatorName,
                listenCount?.let { "$it plays" },
                item.firstScalarString("introduction")?.takeIf { it.isNotBlank() },
            ).joinToString(" / ").takeIf { it.isNotBlank() },
            artworkUrl = item.firstScalarString("imgurl", "logo")?.normalizeTencentUrl(),
        )
    }

    private fun normalizeLeaderboardProviderId(listId: String): String {
        return listId.substringAfter("${source.value}__", listId)
            .takeIf { it.isNotBlank() }
            ?: error("Tencent leaderboard is not registered: $listId")
    }

    private fun isSongListId(listId: String): Boolean = listId.startsWith(TencentSongListIdPrefix)

    private fun MusicItem.tencentSongMid(): String {
        return sourceExtra["songmid"]?.takeIf { it.isNotBlank() }
            ?: id.takeIf { it.isNotBlank() }
            ?: ""
    }

    private fun decodeBase64Utf8(value: String): String? {
        return runCatching {
            String(Base64.getDecoder().decode(value), Charsets.UTF_8)
        }.getOrNull()
    }

    internal fun parseMusicItem(raw: JsonElement): MusicItem? {
        val item = raw.jsonObject
        val file = item.obj("file") ?: return null
        val strMediaMid = file.string("media_mid")?.takeIf { it.isNotBlank() } ?: return null
        val songMid = item.string("mid")?.takeIf { it.isNotBlank() } ?: return null
        val album = item.obj("album")
        val albumMid = album?.string("mid").orEmpty()
        val albumImageId = album?.string("pmid")
            ?.takeIf { it.isNotBlank() }
            ?: albumMid
        val albumName = album?.string("name")?.takeIf { it.isNotBlank() }
        val songId = item.long("id")?.toString()
        val durationSeconds = item.int("interval")
        val singers = item.array("singer")
            ?.mapNotNull { singer -> singer.jsonObject.string("name")?.takeIf { it.isNotBlank() } }
            .orEmpty()
            .ifEmpty { listOf("Unknown") }

        return MusicItem(
            id = songMid,
            source = source,
            name = item.string("title")?.takeIf { it.isNotBlank() }
                ?: item.string("name").orEmpty(),
            singers = singers,
            albumName = albumName,
            durationMs = durationSeconds?.times(1000L),
            artworkUrl = artworkUrl(albumImageId, item.array("singer")),
            qualities = parseQualities(file),
            sourceExtra = buildMap {
                put("songmid", songMid)
                put("strMediaMid", strMediaMid)
                // long: 只保留明确的取址类型；搜索 type 还会经过客户端模型转换，不能未经核实直接作为 songtype。
                put("songtype", (item.int("songtype") ?: 0).toString())
                if (albumMid.isNotBlank()) {
                    put("albumMid", albumMid)
                    put("albumId", albumMid)
                }
                if (albumImageId != albumMid && albumImageId.isNotBlank()) {
                    put("albumPmid", albumImageId)
                }
                songId?.let { put("songId", it) }
            },
        )
    }

    internal fun parsePlaylistMusicItem(raw: JsonElement): MusicItem? {
        val item = raw.jsonObjectOrNull() ?: return null
        // long: new_format 和统一详情接口使用嵌套 file/album；复用搜索映射以保留解析所需媒体 ID、封面和音质。
        if (item.obj("file") != null) return parseMusicItem(item)
        val songMid = item.firstScalarString("songmid", "mid") ?: return null
        val mediaMid = item.firstScalarString("strMediaMid", "media_mid").orEmpty()
        val albumMid = item.firstScalarString("albummid", "albumMid", "album_mid").orEmpty()
        val albumImageId = albumMid.takeIf { it.isNotBlank() }
        val songId = item.firstScalarString("songid", "id")
        val durationSeconds = item.int("interval")
        val singers = item.array("singer")
            ?.mapNotNull { singer -> singer.jsonObjectOrNull()?.string("name")?.takeIf { it.isNotBlank() } }
            .orEmpty()
            .ifEmpty { listOf("Unknown") }

        return MusicItem(
            id = songMid,
            source = source,
            name = item.firstScalarString("songname", "songorig", "title", "name").orEmpty(),
            singers = singers,
            albumName = item.firstScalarString("albumname", "albumName")?.takeIf { it.isNotBlank() },
            durationMs = durationSeconds?.times(1000L),
            artworkUrl = artworkUrl(albumImageId.orEmpty(), item.array("singer")),
            qualities = parsePlaylistQualities(item),
            sourceExtra = buildMap {
                put("songmid", songMid)
                put("strMediaMid", mediaMid.ifBlank { songMid })
                put("songtype", (item.int("songtype") ?: 0).toString())
                if (albumMid.isNotBlank()) {
                    put("albumMid", albumMid)
                    put("albumId", albumMid)
                }
                songId?.let { put("songId", it) }
            },
        )
    }

    private fun parseQualities(file: JsonObject): Set<Quality> {
        return buildSet {
            if ((file.int("size_128mp3") ?: 0) > 0) add(Quality.K128)
            if ((file.int("size_320mp3") ?: 0) > 0) add(Quality.K320)
            if ((file.int("size_flac") ?: 0) > 0) add(Quality.FLAC)
            if ((file.int("size_hires") ?: 0) > 0) add(Quality.FLAC_24BIT)
        }.ifEmpty { setOf(Quality.K128) }
    }

    private fun parsePlaylistQualities(item: JsonObject): Set<Quality> {
        return buildSet {
            if ((item.int("size128") ?: 0) > 0) add(Quality.K128)
            if ((item.int("size320") ?: 0) > 0) add(Quality.K320)
            if ((item.int("sizeflac") ?: 0) > 0) add(Quality.FLAC)
            if ((item.int("size_hires") ?: 0) > 0) add(Quality.FLAC_24BIT)
        }.ifEmpty { setOf(Quality.K128) }
    }

    private fun artworkUrl(
        albumMid: String,
        singers: JsonArray?,
    ): String? {
        return when {
            albumMid.isNotBlank() -> "https://y.gtimg.cn/music/photo_new/T002R500x500M000$albumMid.jpg"
            else -> singers?.firstOrNull()
                ?.jsonObject
                ?.string("mid")
                ?.takeIf { it.isNotBlank() }
                ?.let { "https://y.gtimg.cn/music/photo_new/T001R500x500M000$it.jpg" }
        }
    }

    private fun String.normalizeTencentUrl(): String {
        return when {
            startsWith("http://", ignoreCase = true) -> replaceFirst("http://", "https://")
            startsWith("https://", ignoreCase = true) -> this
            startsWith("//") -> "https:$this"
            else -> this
        }
    }

    private fun formatTencentCount(value: Long): String {
        return when {
            value >= 100_000_000L -> "%.1f亿".format(value / 100_000_000.0)
            value >= 10_000L -> "%.1f万".format(value / 10_000.0)
            else -> value.toString()
        }.replace(".0", "")
    }

    companion object {
        private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
        private val part1Indexes = intArrayOf(23, 14, 6, 36, 16, 40, 7, 19)
        private val part2Indexes = intArrayOf(16, 1, 32, 12, 19, 27, 8, 5)
        private val scrambleValues = intArrayOf(
            89, 39, 179, 150, 218, 82, 58, 252, 177, 52,
            186, 123, 120, 64, 242, 133, 143, 161, 121, 179,
        )
        private const val TencentSongListIdPrefix = "tx_songlist__"
        private const val TencentDefaultSongListCategoryId = "10000000"
        private const val TencentDefaultSongListSortId = "5"
        private const val TencentSongListPageSize = 30

        fun zzcSign(text: String): String {
            val hash = sha1Hex(text)
            val part1 = pickHashByIndex(hash, part1Indexes)
            val part2 = pickHashByIndex(hash, part2Indexes)
            val scrambled = ByteArray(scrambleValues.size) { index ->
                val byte = hash.substring(index * 2, index * 2 + 2).toInt(radix = 16)
                (scrambleValues[index] xor byte).toByte()
            }
            val part3 = Base64.getEncoder().encodeToString(scrambled)
                .replace(Regex("""[\\/+=]"""), "")
            return "zzc$part1$part3$part2".lowercase(Locale.US)
        }

        private fun sha1Hex(text: String): String {
            val digest = MessageDigest.getInstance("SHA-1")
                .digest(text.toByteArray(Charsets.UTF_8))
            return digest.joinToString(separator = "") { "%02x".format(it) }
        }

        private fun pickHashByIndex(
            hash: String,
            indexes: IntArray,
        ): String {
            return indexes.joinToString(separator = "") { index ->
                hash.getOrNull(index)?.toString().orEmpty()
            }
        }
    }

    private fun JsonObject.obj(key: String): JsonObject? = this[key]?.jsonObjectOrNull()

    private fun JsonObject.array(key: String): JsonArray? = this[key]?.jsonArrayOrNull()

    private fun JsonObject.string(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull

    private fun JsonObject.int(key: String): Int? = this[key]?.jsonPrimitive?.intOrNull

    private fun JsonObject.long(key: String): Long? = this[key]?.jsonPrimitive?.longOrNull

    private fun JsonObject.firstScalarString(vararg keys: String): String? {
        return keys.firstNotNullOfOrNull { key ->
            this[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        }
    }

    private fun JsonElement.jsonObjectOrNull(): JsonObject? = runCatching { jsonObject }.getOrNull()

    private fun JsonElement.jsonArrayOrNull(): JsonArray? = runCatching { jsonArray }.getOrNull()
}
