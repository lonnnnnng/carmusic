package com.lonng.carmusic.source

import com.lonng.carmusic.model.MusicItem
import com.lonng.carmusic.model.Quality
import com.lonng.carmusic.model.SourceId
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

class KugouSourceSdk(
    private val client: OkHttpClient = defaultSourceHttpClient(),
    private val searchEndpoint: String = "https://songsearch.kugou.com/song_search_v2",
    private val leaderboardEndpoint: String = "https://m.kugou.com/rank/list",
    private val leaderboardDetailEndpoint: String = "https://m.kugou.com/rank/info/",
    private val songListEndpoint: String = "https://m.kugou.com/plist/index",
    private val songListDetailEndpoint: String = "http://www2.kugou.kugou.com/yueku/v9/special/single",
    private val newSongListDetailEndpoint: String = "https://m.kugou.com/songlist",
) : SourceSdk {
    override val source: SourceId = SourceId("kg")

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
            .addQueryParameter("keyword", trimmedKeyword)
            .addQueryParameter("page", page.toString())
            .addQueryParameter("pagesize", limit.toString())
            .addQueryParameter("platform", "WebFilter")
            .addQueryParameter("tag", "em")
            .addQueryParameter("filter", "2")
            .addQueryParameter("iscorrection", "1")
            .addQueryParameter("privilege_filter", "0")
            .build()

        client.readSourceBody(
            request = Request.Builder().kugouGet(url.toString(), "https://www.kugou.com/"),
            failureLabel = "Kugou search failed",
        ) { body ->
            val root = json.parseToJsonElement(body).jsonObject
            require(root.int("status") == null || root.int("status") == 1) {
                "Kugou search failed: status=${root.int("status")}, error=${root.string("error_msg")}"
            }
            val data = root.obj("data") ?: root
            val total = data.int("total") ?: 0
            val list = data.array("lists")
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
            OnlineListType.SONG_LIST -> withContext(Dispatchers.IO) { loadSongLists(page = 1) }
        }
    }

    override suspend fun getOnlineListMusic(
        listId: String,
        page: Int,
        limit: Int,
    ): OnlineMusicListResult = withContext(Dispatchers.IO) {
        if (isSongListId(listId)) {
            loadSongListMusic(listId, page, limit)
        } else {
            loadLeaderboardMusic(listId, page)
        }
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
            ?: error("Kugou playlist id is required")
        if (playlistId.startsWith("gcid_", ignoreCase = true)) {
            loadGcidSongListMusic(playlistId, page, limit)
        } else {
            loadSongListMusic("$SongListIdPrefix$playlistId", page, limit)
        }
    }

    private fun loadLeaderboards(): List<OnlineListInfo> {
        val url = leaderboardEndpoint.toHttpUrl().newBuilder()
            .addQueryParameter("json", "true")
            .build()
        return withClientResponse(
            request = Request.Builder().kugouGet(url.toString(), "https://m.kugou.com/rank/list"),
            failureLabel = "Kugou leaderboard failed",
        ) { body ->
            val root = json.parseToJsonElement(body).jsonObject
            val rank = root.obj("rank") ?: root
            rank.array("list")
                .orEmpty()
                .mapNotNull(::parseLeaderboardInfo)
        }
    }

    private fun loadSongLists(page: Int): List<OnlineListInfo> {
        val url = songListEndpoint.toHttpUrl().newBuilder()
            .addQueryParameter("json", "true")
            .addQueryParameter("page", page.toString())
            .build()
        return withClientResponse(
            request = Request.Builder().kugouGet(url.toString(), "https://m.kugou.com/plist/index"),
            failureLabel = "Kugou song list failed",
        ) { body ->
            val root = json.parseToJsonElement(body).jsonObject
            val list = root.obj("plist")?.obj("list") ?: root
            list.array("info")
                .orEmpty()
                .mapNotNull(::parseSongListInfo)
        }
    }

    private fun loadLeaderboardMusic(
        listId: String,
        page: Int,
    ): OnlineMusicListResult {
        require(page > 0) { "Online list page must be positive" }
        val providerId = listId.substringAfter("${source.value}__", listId)
            .takeIf { it.isNotBlank() }
            ?: error("Kugou leaderboard is not registered: $listId")
        val url = leaderboardDetailEndpoint.toHttpUrl().newBuilder()
            .addQueryParameter("rankid", providerId)
            .addQueryParameter("page", page.toString())
            .addQueryParameter("json", "true")
            .build()

        return withClientResponse(
            request = Request.Builder().kugouGet(url.toString(), "https://m.kugou.com/rank/info/"),
            failureLabel = "Kugou leaderboard detail failed",
        ) { body ->
            val root = json.parseToJsonElement(body).jsonObject
            val info = root.obj("info") ?: JsonObject(emptyMap())
            val songs = root.obj("songs") ?: root
            val list = songs.array("list")
                .orEmpty()
                .mapNotNull(::parseMusicItem)
            val total = songs.int("total") ?: list.size
            val pageSize = songs.int("pagesize") ?: KugouLeaderboardPageSize
            val onlineInfo = parseLeaderboardDetailInfo(info, providerId)
            OnlineMusicListResult(
                info = onlineInfo,
                source = source,
                page = page,
                limit = pageSize,
                total = total,
                allPage = ceil(total.toDouble() / pageSize).toInt().coerceAtLeast(1),
                list = list,
            )
        }
    }

    private suspend fun loadSongListMusic(
        listId: String,
        page: Int,
        limit: Int,
    ): OnlineMusicListResult {
        require(page > 0) { "Online list page must be positive" }
        require(limit in 1..100) { "Online list limit must be 1..100" }
        val playlistId = normalizeSongListProviderId(listId)
        // long: 移动分享页只暴露预览歌曲；使用原版的完整歌单页面，并按客户端页长切片，避免上拉后跳过或重复歌曲。
        val url = "${songListDetailEndpoint.trimEnd('/')}/$playlistId-5-9999.html"

        return client.readSourceBody(
            request = Request.Builder().kugouGet(url, "https://www.kugou.com/"),
            failureLabel = "酷狗歌单详情加载失败",
        ) { body ->
            val rawItems = extractDesktopSongJson(body)
            val songs = rawItems.mapNotNull { raw ->
                // long: 桌面歌单的 duration 已是毫秒，搜索接口为秒；标准化后复用歌曲映射，避免时长扩大一千倍。
                val item = raw.jsonObjectOrNull() ?: return@mapNotNull null
                val normalized = item["duration"]?.let { JsonObject(item + ("timelen" to it)) } ?: item
                parseMusicItem(normalized)
            }
            require(rawItems.isEmpty() || songs.isNotEmpty()) { "酷狗歌单歌曲数据无法识别，请稍后重试" }
            val total = songs.size
            val offset = ((page.toLong() - 1) * limit).coerceAtMost(total.toLong()).toInt()
            val title = extractDesktopInfoString(body, "name")
                ?: extractHtmlTitle(body)
                ?: "Kugou $playlistId"
            val info = OnlineListInfo(
                id = "$SongListIdPrefix$playlistId",
                source = source,
                type = OnlineListType.SONG_LIST,
                title = title,
                providerId = playlistId,
                description = total.takeIf { it > 0 }?.let { "$it songs" },
                artworkUrl = extractDesktopInfoString(body, "pic")?.normalizeKugouImageUrl(),
            )
            OnlineMusicListResult(
                info = info,
                source = source,
                page = page,
                limit = limit,
                total = total,
                allPage = ceil(total.toDouble() / limit).toInt().coerceAtLeast(1),
                list = songs.drop(offset).take(limit),
            )
        }
    }

    private fun loadGcidSongListMusic(
        playlistId: String,
        page: Int,
        limit: Int,
    ): OnlineMusicListResult {
        require(page == 1) { "Kugou GCID song list only exposes the shared first page" }
        val url = "${newSongListDetailEndpoint.trimEnd('/')}/$playlistId/".toHttpUrl().newBuilder()
            .addQueryParameter("src_cid", playlistId.removePrefix("gcid_"))
            .addQueryParameter("iszlist", "1")
            .build()

        return withClientResponse(
            request = Request.Builder().kugouGet(url.toString(), "https://m.kugou.com/"),
            failureLabel = "Kugou shared song list detail failed",
        ) { body ->
            val output = extractWindowOutput(body)
            val info = output.obj("info") ?: JsonObject(emptyMap())
            val listInfo = info.obj("listinfo") ?: JsonObject(emptyMap())
            val rawItems = info.array("songs") ?: JsonArray(emptyList())
            val list = rawItems
                .take(limit)
                .mapNotNull(::parseMusicItem)
            val declaredTotal = listInfo.int("count") ?: rawItems.size
            val importableTotal = rawItems.size
            val title = listInfo.firstScalarString("name")
                ?.takeIf { it.isNotBlank() }
                ?.let(::htmlDecode)
                ?: "Kugou $playlistId"
            val artworkUrl = listInfo.firstScalarString("pic")
                ?.normalizeKugouImageUrl()
                ?: extractFirstImageUrl(body)
            val description = listOfNotNull(
                listInfo.firstScalarString("list_create_username")?.takeIf { it.isNotBlank() },
                declaredTotal.takeIf { it > 0 }?.let { "$it songs" },
                importableTotal.takeIf { declaredTotal > it }?.let { "shared preview $it songs" },
                listInfo.firstScalarString("intro")?.takeIf { it.isNotBlank() },
            ).joinToString(" / ").takeIf { it.isNotBlank() }?.let(::htmlDecode)

            OnlineMusicListResult(
                info = OnlineListInfo(
                    id = "$SongListIdPrefix$playlistId",
                    source = source,
                    type = OnlineListType.SONG_LIST,
                    title = title,
                    providerId = playlistId,
                    description = description,
                    artworkUrl = artworkUrl,
                ),
                source = source,
                page = page,
                limit = limit,
                total = importableTotal,
                allPage = 1,
                list = list,
            )
        }
    }

    private fun parseLeaderboardInfo(raw: JsonElement): OnlineListInfo? {
        val item = raw.jsonObjectOrNull() ?: return null
        val providerId = item.firstScalarString("rankid", "id")?.takeIf { it.isNotBlank() } ?: return null
        val title = item.firstScalarString("rankname", "name")?.takeIf { it.isNotBlank() } ?: return null
        return OnlineListInfo(
            id = "${source.value}__$providerId",
            source = source,
            type = OnlineListType.LEADERBOARD,
            title = htmlDecode(title),
            providerId = providerId,
            description = item.firstScalarString("update_frequency", "intro")?.takeIf { it.isNotBlank() }?.let(::htmlDecode),
            artworkUrl = item.firstScalarString("imgurl", "img_9", "bannerurl", "album_img_9")?.normalizeKugouImageUrl(),
        )
    }

    private fun parseLeaderboardDetailInfo(
        info: JsonObject,
        providerId: String,
    ): OnlineListInfo {
        return OnlineListInfo(
            id = "${source.value}__$providerId",
            source = source,
            type = OnlineListType.LEADERBOARD,
            title = info.firstScalarString("rankname", "name")?.takeIf { it.isNotBlank() }?.let(::htmlDecode)
                ?: "Kugou $providerId",
            providerId = providerId,
            description = listOfNotNull(
                info.firstScalarString("update_frequency")?.takeIf { it.isNotBlank() },
                info.firstScalarString("intro")?.takeIf { it.isNotBlank() },
            ).joinToString(" / ").takeIf { it.isNotBlank() }?.let(::htmlDecode),
            artworkUrl = info.firstScalarString("imgurl", "img_9", "bannerurl", "album_img_9")?.normalizeKugouImageUrl(),
        )
    }

    private fun parseSongListInfo(raw: JsonElement): OnlineListInfo? {
        val item = raw.jsonObjectOrNull() ?: return null
        val providerId = item.firstScalarString("specialid", "id")?.takeIf { it.isNotBlank() } ?: return null
        val title = item.firstScalarString("specialname", "name")?.takeIf { it.isNotBlank() } ?: return null
        val total = item.firstScalarString("songcount", "musicNum")?.takeIf { it.isNotBlank() }
        return OnlineListInfo(
            id = "$SongListIdPrefix$providerId",
            source = source,
            type = OnlineListType.SONG_LIST,
            title = htmlDecode(title),
            providerId = providerId,
            description = listOfNotNull(
                item.firstScalarString("username", "singername")?.takeIf { it.isNotBlank() },
                total?.let { "$it songs" },
                item.firstScalarString("intro")?.takeIf { it.isNotBlank() },
            ).joinToString(" / ").takeIf { it.isNotBlank() }?.let(::htmlDecode),
            artworkUrl = item.firstScalarString("imgurl", "cover")?.normalizeKugouImageUrl(),
        )
    }

    private fun parseMusicItem(raw: JsonElement): MusicItem? {
        val item = raw.jsonObjectOrNull() ?: return null
        val hash = item.firstScalarString("hash", "Hash", "FileHash")?.takeIf { it.isNotBlank() } ?: return null
        val filename = item.firstScalarString("filename", "FileName", "name", "songname")?.let(::htmlDecode).orEmpty()
        val parsedName = splitFilename(filename)
        val songName = item.firstScalarString("songname", "SongName")
            ?.takeIf { it.isNotBlank() }
            ?.let(::htmlDecode)
            ?: parsedName.second
            ?: filename
        val singerName = item.firstScalarString("singername", "SingerName", "author", "h5_author_name")
            ?.takeIf { it.isNotBlank() }
            ?.let(::htmlDecode)
            ?: item.array("singerinfo")
                ?.mapNotNull { rawSinger ->
                    rawSinger.jsonObjectOrNull()
                        ?.firstScalarString("name")
                        ?.takeIf { it.isNotBlank() }
                        ?.let(::htmlDecode)
                }
                ?.joinToString("/")
                ?.takeIf { it.isNotBlank() }
            ?: parsedName.first.orEmpty()
        val albumId = item.firstScalarString("album_id", "AlbumID")
        val durationSeconds = item.firstScalarString("duration", "Duration", "HQDuration")
            ?.toLongOrNull()
            ?: item.long("duration")
            ?: item.long("Duration")
        val durationMs = item.firstScalarString("timelen")
            ?.toLongOrNull()
            ?: item.long("timelen")
        return MusicItem(
            id = hash,
            source = source,
            name = songName.ifBlank { filename.ifBlank { hash } },
            singers = splitSingers(singerName),
            albumName = item.firstScalarString("album_name", "AlbumName")
                ?.takeIf { it.isNotBlank() }
                ?.let(::htmlDecode)
                ?: item.obj("albuminfo")
                    ?.firstScalarString("name")
                    ?.takeIf { it.isNotBlank() }
                    ?.let(::htmlDecode),
            durationMs = durationMs ?: durationSeconds?.times(1000),
            artworkUrl = parseArtworkUrl(item),
            qualities = parseQualities(item),
            sourceExtra = buildMap {
                put("hash", hash)
                put("songmid", hash)
                albumId?.takeIf { it.isNotBlank() }?.let {
                    put("albumId", it)
                    put("albumMid", it)
                }
                item.firstScalarString("audio_id", "Audioid", "album_audio_id")?.let { put("audioId", it) }
                // long: 概念版取址需要专辑歌曲标识，普通 audioId 不能替代 MixSongID。
                item.firstScalarString("album_audio_id", "MixSongID")?.let { put("album_audio_id", it) }
                parseRelatedGoodsHash(item, minBitrate = 320)?.let { put("hash320", it) }
                    ?: item.firstScalarString("320hash", "HQFileHash", "hash_320")?.takeIf { it.isNotBlank() }?.let { put("hash320", it) }
                parseRelatedGoodsHash(item, minBitrate = 700)?.let { put("hashFlac", it) }
                    ?: item.firstScalarString("sqhash", "SQFileHash", "hash_flac")?.takeIf { it.isNotBlank() }?.let { put("hashFlac", it) }
            },
        )
    }

    private fun parseQualities(item: JsonObject): Set<Quality> {
        return buildSet {
            add(Quality.K128)
            if (item.hasPositive("320filesize", "HQFileSize", "filesize_320") || item.firstScalarString("320hash", "HQFileHash", "hash_320").isNotNullOrBlank()) {
                add(Quality.K320)
            }
            if (item.hasPositive("sqfilesize", "SQFileSize", "filesize_flac") || item.firstScalarString("sqhash", "SQFileHash", "hash_flac").isNotNullOrBlank()) {
                add(Quality.FLAC)
            }
            if (parseRelatedGoodsHash(item, minBitrate = 320) != null) {
                add(Quality.K320)
            }
            if (parseRelatedGoodsHash(item, minBitrate = 700) != null) {
                add(Quality.FLAC)
            }
            if (item.hasPositive("filesize_high", "FileSizeHigh", "filesize_super") ||
                item.firstScalarString("hash_high", "SuperFileHash", "hash_super").isNotNullOrBlank()
            ) {
                add(Quality.FLAC_24BIT)
            }
        }.ifEmpty { setOf(Quality.K128) }
    }

    private fun parseArtworkUrl(item: JsonObject): String? {
        return item.firstScalarString(
            "Image",
            "image",
            "album_sizable_cover",
            "cover",
        )?.normalizeKugouImageUrl()
            ?: item.obj("trans_param")
                ?.firstScalarString("union_cover")
                ?.normalizeKugouImageUrl()
    }

    private fun parseRelatedGoodsHash(
        item: JsonObject,
        minBitrate: Int,
    ): String? {
        return item.array("relate_goods")
            ?.firstNotNullOfOrNull { raw ->
                val goods = raw.jsonObjectOrNull() ?: return@firstNotNullOfOrNull null
                val bitrate = goods.int("bitrate")
                    ?: goods.firstScalarString("bitrate")?.toIntOrNull()
                    ?: 0
                goods.firstScalarString("hash")?.takeIf { it.isNotBlank() && bitrate >= minBitrate }
            }
    }

    private fun extractDesktopSongJson(body: String): JsonArray {
        // long: 只解析 JSON 数组，不执行网页脚本；缺少已知结构说明页面失效，不能伪装成空歌单。
        val data = Regex("""global\.data\s*=\s*(\[[\s\S]*?\])\s*;""")
            .find(body)?.groupValues?.get(1)
            ?: error("酷狗歌单详情结构已变化或暂不可访问，请稍后重试")
        return json.parseToJsonElement(data).jsonArray
    }

    private fun extractDesktopInfoString(body: String, name: String): String? {
        // long: Android 使用 ICU 正则，字面量右花括号也必须转义，不能只依赖桌面 JVM 的宽松语法。
        val info = Regex("""var\s+global\s*=\s*\{([\s\S]*?)\}\s*;""").find(body)?.groupValues?.get(1)
            ?: return null
        val value = Regex("""\b${Regex.escape(name)}\s*:\s*("(?:\\.|[^"\\])*")""")
            .find(info)?.groupValues?.get(1) ?: return null
        return json.parseToJsonElement(value).jsonPrimitive.content.takeIf { it.isNotBlank() }?.let(::htmlDecode)
    }

    private fun extractWindowOutput(body: String): JsonObject {
        val start = body.indexOf("window.\$output")
        require(start >= 0) { "Kugou shared song list does not contain embedded data" }
        val assignment = body.indexOf("=", start)
        val end = body.indexOf("};", assignment)
        require(assignment >= 0 && end > assignment) { "Kugou shared song list embedded data is incomplete" }
        val rawJson = body.substring(assignment + 1, end + 1).trim()
        return json.parseToJsonElement(rawJson).jsonObject
    }

    private fun extractHtmlTitle(body: String): String? {
        return Regex("""<title>\s*(.*?)\s*</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(body)
            ?.groupValues
            ?.getOrNull(1)
            ?.substringBefore("_")
            ?.takeIf { it.isNotBlank() }
            ?.let(::htmlDecode)
    }

    private fun extractFirstImageUrl(body: String): String? {
        return Regex("""https?://[^"'\s]+?\.(?:jpg|jpeg|png|webp)""", RegexOption.IGNORE_CASE)
            .find(body)
            ?.value
            ?.normalizeKugouImageUrl()
    }

    private fun splitFilename(filename: String): Pair<String?, String?> {
        val parts = filename.split(" - ", limit = 2)
        return when (parts.size) {
            2 -> parts[0].takeIf { it.isNotBlank() } to parts[1].takeIf { it.isNotBlank() }
            else -> null to filename.takeIf { it.isNotBlank() }
        }
    }

    private fun isSongListId(listId: String): Boolean {
        return listId.startsWith(SongListIdPrefix)
    }

    private fun normalizeSongListProviderId(listId: String): String {
        return listId.removePrefix(SongListIdPrefix)
            .takeIf { it.isNotBlank() }
            ?: error("Kugou song list is not registered: $listId")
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

    private fun Request.Builder.kugouGet(
        url: String,
        referer: String,
    ): Request {
        return url(url)
            .header("User-Agent", UserAgent)
            .header("Referer", referer)
            .get()
            .build()
    }

    private fun splitSingers(value: String): List<String> {
        return value.replace("&", "/")
            .replace("、", "/")
            .split("/", ";", ",")
            .map { stripHtml(it).trim() }
            .filter { it.isNotBlank() }
            .ifEmpty { listOf("Unknown") }
    }

    private fun stripHtml(value: String): String = value.replace(Regex("""<[^>]+>"""), "")

    private fun htmlDecode(value: String): String {
        return value
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
    }

    private fun String.normalizeKugouImageUrl(): String {
        val normalized = replace("{size}", "400")
        return when {
            normalized.startsWith("http://", ignoreCase = true) -> normalized.replaceFirst("http://", "https://")
            normalized.startsWith("https://", ignoreCase = true) -> normalized
            normalized.startsWith("//") -> "https:$normalized"
            else -> normalized
        }
    }

    private fun JsonObject.hasPositive(vararg keys: String): Boolean {
        return keys.any { key ->
            firstScalarString(key)?.toLongOrNull()?.let { it > 0 } == true
        }
    }

    private fun String?.isNotNullOrBlank(): Boolean = !isNullOrBlank()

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

    private companion object {
        const val SongListIdPrefix = "kg_songlist__"
        const val KugouLeaderboardPageSize = 30
        val UserAgent: String = "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/125 Mobile Safari/537.36"
    }
}
