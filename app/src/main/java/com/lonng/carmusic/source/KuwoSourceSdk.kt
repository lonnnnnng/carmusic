package com.lonng.carmusic.source

import com.lonng.carmusic.model.MusicItem
import com.lonng.carmusic.model.Quality
import com.lonng.carmusic.model.SourceId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlin.math.ceil

class KuwoSourceSdk(
    private val client: OkHttpClient = defaultSourceHttpClient(),
    private val searchEndpoint: String = "https://search.kuwo.cn/r.s",
    private val leaderboardEndpoint: String = "https://wbd.kuwo.cn/api/bd/bang/bang_info",
    private val songListEndpoint: String = "https://wapi.kuwo.cn/api/pc/classify/playlist/getRcmPlayList",
    private val songListDetailEndpoint: String = "https://wapi.kuwo.cn/api/www/playlist/playListInfo",
    private val lyricEndpoint: String = "https://kuwo.cn/openapi/v1/www/lyric/getlyric",
    private val leaderboardResponseDecoder: (String) -> String = KuwoWbdCrypto::decodeData,
    private val timeProvider: () -> Long = { System.currentTimeMillis() },
) : SourceSdk {
    override val source: SourceId = SourceId("kw")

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
            .addQueryParameter("client", "kt")
            .addQueryParameter("all", trimmedKeyword)
            .addQueryParameter("pn", (page - 1).toString())
            .addQueryParameter("rn", limit.toString())
            .addQueryParameter("uid", "794762570")
            .addQueryParameter("ver", "kwplayer_ar_9.2.2.1")
            .addQueryParameter("vipver", "1")
            .addQueryParameter("show_copyright_off", "1")
            .addQueryParameter("newver", "1")
            .addQueryParameter("ft", "music")
            .addQueryParameter("cluster", "0")
            .addQueryParameter("strategy", "2012")
            .addQueryParameter("encoding", "utf8")
            .addQueryParameter("rformat", "json")
            .addQueryParameter("vermerge", "1")
            .addQueryParameter("mobi", "1")
            .addQueryParameter("issubtitle", "1")
            .build()

        val request = Request.Builder().url(url).get().build()
        client.newCall(request).readCancellable { response ->
            require(response.isSuccessful) { "Kuwo search failed: HTTP ${response.code}" }
            val root = json.parseToJsonElement(response.body?.string().orEmpty()).jsonObject
            val total = root.string("TOTAL")?.toIntOrNull() ?: root.int("TOTAL") ?: 0
            val list = root["abslist"]
                ?.jsonArrayOrNull()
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
            OnlineListType.LEADERBOARD -> kuwoLeaderboards
            OnlineListType.SONG_LIST -> withContext(Dispatchers.IO) { loadSongLists() }
        }
    }

    override suspend fun getOnlineListMusic(
        listId: String,
        page: Int,
        limit: Int,
    ): OnlineMusicListResult = withContext(Dispatchers.IO) {
        if (isSongListId(listId)) {
            return@withContext loadSongListMusic(listId, page, limit)
        }
        loadLeaderboardMusic(listId, page, limit)
    }

    override fun supportsPublicPlaylistImport(): Boolean = true

    override suspend fun getPublicPlaylistMusic(
        providerId: String,
        page: Int,
        limit: Int,
    ): OnlineMusicListResult = withContext(Dispatchers.IO) {
        val playlistId = providerId.trim()
            .removePrefix(SongListIdPrefix)
            .substringAfter("__")
            .takeIf { it.isNotBlank() }
            ?: error("Kuwo playlist id is required")
        loadSongListMusic("${SongListIdPrefix}digest-8__$playlistId", page, limit)
    }

    override fun supportsLyric(music: MusicItem): Boolean {
        return music.source == source && music.kuwoMusicId().isNotBlank()
    }

    override suspend fun getLyric(music: MusicItem): String? = withContext(Dispatchers.IO) {
        val musicId = music.kuwoMusicId()
        if (musicId.isBlank()) return@withContext null

        val url = lyricEndpoint.toHttpUrl().newBuilder()
            .addQueryParameter("musicId", musicId)
            .build()
        withClientResponse(
            request = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0")
                .header("Referer", "https://www.kuwo.cn/")
                .get()
                .build(),
            failureLabel = "Kuwo lyric failed",
        ) { body ->
            parseLyric(body)
        }
    }

    private fun loadSongLists(): List<OnlineListInfo> = withClientResponse(
        request = Request.Builder()
            .url(
                songListEndpoint.toHttpUrl().newBuilder()
                    .addQueryParameter("loginUid", "0")
                    .addQueryParameter("loginSid", "0")
                    .addQueryParameter("appUid", "76039576")
                    .addQueryParameter("pn", "1")
                    .addQueryParameter("rn", SongListPageSize.toString())
                    .addQueryParameter("order", "hot")
                    .build(),
            )
            .get()
            .build(),
        failureLabel = "Kuwo song list failed",
    ) { body ->
        val root = json.parseToJsonElement(body).jsonObject
        require(root.int("code") == null || root.int("code") == 200) {
            "Kuwo song list failed: code=${root.int("code")}"
        }
        val data = root.obj("data") ?: root
        val rawList = data.array("data") ?: data.array("list") ?: JsonArray(emptyList())
        rawList.mapNotNull(::parseSongListInfo)
    }

    private fun loadLeaderboardMusic(
        listId: String,
        page: Int,
        limit: Int,
    ): OnlineMusicListResult {
        require(page > 0) { "Online list page must be positive" }
        require(limit in 1..100) { "Online list limit must be 1..100" }

        val info = findLeaderboard(listId)
        val requestBody = buildJsonObject {
            put("uid", "")
            put("devId", "")
            put("sFrom", "kuwo_sdk")
            put("user_type", "AP")
            put("carSource", "kwplayercar_ar_6.0.1.0_apk_keluze.apk")
            put("id", info.providerId)
            put("pn", page - 1)
            put("rn", limit)
        }
        val encryptedParams = KuwoWbdCrypto.buildParams(
            data = requestBody.toString(),
            time = timeProvider(),
        )
        val url = leaderboardEndpoint.toHttpUrl().newBuilder()
            .addQueryParameter("data", encryptedParams.data)
            .addQueryParameter("time", encryptedParams.time.toString())
            .addQueryParameter("appId", encryptedParams.appId)
            .addQueryParameter("sign", encryptedParams.sign)
            .build()

        return withClientResponse(
            request = Request.Builder().url(url).get().build(),
            failureLabel = "Kuwo online list failed",
        ) { responseBody ->
            val decodedBody = leaderboardResponseDecoder(responseBody)
            val root = json.parseToJsonElement(decodedBody).jsonObject
            require(root.int("code") == null || root.int("code") == 200) {
                "Kuwo online list failed: code=${root.int("code")}"
            }
            val data = root.obj("data") ?: root
            val rawList = data.array("musiclist") ?: data.array("list") ?: JsonArray(emptyList())
            val list = rawList.mapNotNull(::parseMusicItem)
            val total = data.string("total")?.toIntOrNull()
                ?: data.int("total")
                ?: list.size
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

    private fun loadSongListMusic(
        listId: String,
        page: Int,
        limit: Int,
    ): OnlineMusicListResult {
        require(page > 0) { "Online list page must be positive" }
        require(limit in 1..100) { "Online list limit must be 1..100" }

        val providerId = normalizeSongListProviderId(listId)
        val playlistId = providerId.substringAfter("__", providerId)
        // long: 酷我网页 WAPI 的旧 nplserver 只给歌单元信息，公开歌单曲目需走当前 playListInfo 路由。
        val url = songListDetailEndpoint.toHttpUrl().newBuilder()
            .addQueryParameter("pid", playlistId)
            .addQueryParameter("pn", page.toString())
            .addQueryParameter("rn", limit.toString())
            .addQueryParameter("httpsStatus", "1")
            .addQueryParameter("reqId", java.util.UUID.randomUUID().toString())
            .addQueryParameter("plat", "web_www")
            .addQueryParameter("from", "")
            .build()

        return withClientResponse(
            request = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36")
                .header("Referer", "https://www.kuwo.cn/")
                .get()
                .build(),
            failureLabel = "Kuwo song list detail failed",
        ) { body ->
            val root = json.parseToJsonElement(body).jsonObject
            require(root.int("code") == null || root.int("code") == 200) {
                "Kuwo song list detail failed: code=${root.int("code")}"
            }
            val data = root.obj("data") ?: root
            val rawList = data.array("musicList") ?: data.array("musiclist") ?: JsonArray(emptyList())
            val list = rawList.mapNotNull(::parseMusicItem)
            val total = data.string("total")?.toIntOrNull()
                ?: data.int("total")
                ?: list.size
            val creator = data.firstString("userName", "uname", "author")
                ?.let(::htmlDecode)
            val description = data.string("info")
                ?.takeIf { it.isNotBlank() }
                ?.let(::htmlDecode)
            val normalizedId = "${SongListIdPrefix}$providerId"
            val info = OnlineListInfo(
                id = normalizedId,
                source = source,
                type = OnlineListType.SONG_LIST,
                title = htmlDecode(data.firstString("name", "title") ?: "Song list $playlistId"),
                providerId = providerId,
                description = listOfNotNull(creator, total.takeIf { it > 0 }?.let { "$it songs" }, description)
                    .joinToString(" / ")
                    .takeIf { it.isNotBlank() },
                artworkUrl = data.firstString("img", "pic")
                    ?.takeIf { it.isNotBlank() }
                    ?.let(::normalizeArtworkUrl),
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

    private fun parseMusicItem(raw: JsonElement): MusicItem? {
        val item = raw.jsonObject
        val songId = parseSongId(item) ?: return null
        val durationSeconds = item.string("DURATION")?.toLongOrNull()
            ?: item.string("duration")?.toLongOrNull()
            ?: item.int("duration")?.toLong()
        val qualities = parseQualities(
            item.string("N_MINFO")
                ?: item.string("n_minfo")
                ?: item.string("MINFO")
                ?: item.string("minfo")
                ?: "",
        )
        return MusicItem(
            id = songId,
            source = source,
            name = htmlDecode(item.firstString("SONGNAME", "name", "songName").orEmpty()),
            singers = splitSingers(htmlDecode(item.firstString("ARTIST", "artist", "singer").orEmpty())),
            albumName = item.firstString("ALBUM", "album")?.let(::htmlDecode),
            durationMs = durationSeconds?.times(1000),
            artworkUrl = parseArtworkUrl(item),
            qualities = qualities,
            sourceExtra = buildMap {
                put("songmid", songId)
                item.firstString("ALBUMID", "albumId", "albumid")
                    ?.takeIf { it.isNotBlank() }
                    ?.let { put("albumId", htmlDecode(it)) }
            },
        )
    }

    private fun parseSongId(item: JsonObject): String? {
        return item.string("MUSICRID")
            ?.removePrefix("MUSIC_")
            ?.takeIf { it.isNotBlank() }
            ?: item.string("musicrid")
                ?.removePrefix("MUSIC_")
                ?.takeIf { it.isNotBlank() }
            ?: item.firstString("id", "songid", "songId", "rid")
                ?.takeIf { it.isNotBlank() }
    }

    private fun parseLyric(body: String): String? {
        val root = json.parseToJsonElement(body).jsonObject
        require(root.int("code") == null || root.int("code") == 200) {
            "Kuwo lyric failed: code=${root.int("code")}"
        }
        val data = root.obj("data") ?: root
        val directLyric = data.string("lyric")
            ?.takeIf { it.isNotBlank() }
        if (directLyric != null) return directLyric

        val lines = data.array("lrclist")
            ?.mapNotNull(::parseLyricLine)
            .orEmpty()
        return lines.joinToString("\n").takeIf { it.isNotBlank() }
    }

    private fun parseLyricLine(raw: JsonElement): String? {
        val item = raw.jsonObjectOrNull() ?: return null
        val text = item.string("lineLyric")
            ?.let(::htmlDecode)
            ?.takeIf { it.isNotBlank() }
            ?: return null
        val timeMs = item.string("time")
            ?.toDoubleOrNull()
            ?.let { (it * 1000).toLong() }
            ?: return null
        return "[${timeMs.toLrcTimestamp()}]$text"
    }

    private fun parseQualities(raw: String): Set<Quality> {
        if (raw.isBlank()) return setOf(Quality.K128)
        return raw.split(";")
            .mapNotNull { qualityInfo ->
                val bitrate = Regex("""bitrate:(\d+)""").find(qualityInfo)?.groupValues?.get(1)
                when (bitrate) {
                    "4000" -> Quality.FLAC_24BIT
                    "2000" -> Quality.FLAC
                    "320" -> Quality.K320
                    "128" -> Quality.K128
                    else -> null
                }
            }
            .toSet()
            .ifEmpty { setOf(Quality.K128) }
    }

    private fun parseArtworkUrl(item: JsonObject): String? {
        val rawUrl = listOf(
            "web_albumpic",
            "WEB_ALBUMPIC",
            "web_albumpic_short",
            "WEB_ALBUMPIC_SHORT",
            "albumpic",
            "ALBUMPIC",
            "pic",
            "PIC",
        ).firstNotNullOfOrNull { key ->
            item.string(key)?.takeIf { it.isNotBlank() }
        }?.let(::htmlDecode) ?: return null

        return normalizeArtworkUrl(rawUrl)
    }

    private fun normalizeArtworkUrl(rawUrl: String): String {
        return when {
            rawUrl.startsWith("http://") || rawUrl.startsWith("https://") -> rawUrl
            rawUrl.startsWith("//") -> "https:$rawUrl"
            rawUrl.startsWith("/") -> "https://img1.kuwo.cn$rawUrl"
            else -> "https://img1.kuwo.cn/star/$rawUrl"
        }
    }

    private fun parseSongListInfo(raw: JsonElement): OnlineListInfo? {
        val item = raw.jsonObject
        val rawId = item.firstString("id", "playlistid", "playlistId")?.takeIf { it.isNotBlank() }
            ?: return null
        val digest = item.firstString("digest")?.takeIf { it.isNotBlank() } ?: "8"
        val providerId = if (rawId.startsWith("digest-")) rawId else "digest-${digest}__$rawId"
        val title = item.firstString("name", "title")
            ?.takeIf { it.isNotBlank() }
            ?.let(::htmlDecode)
            ?: return null
        val description = item.firstString("desc", "description")
            ?.takeIf { it.isNotBlank() }
            ?.let(::htmlDecode)
        val author = item.firstString("uname", "author", "userName")
            ?.takeIf { it.isNotBlank() }
            ?.let(::htmlDecode)
        val total = item.firstString("total", "songCount")
            ?.takeIf { it.isNotBlank() }
        return OnlineListInfo(
            id = "${SongListIdPrefix}$providerId",
            source = source,
            type = OnlineListType.SONG_LIST,
            title = title,
            providerId = providerId,
            description = listOfNotNull(author, total?.let { "$it songs" }, description)
                .joinToString(" / ")
                .takeIf { it.isNotBlank() },
            artworkUrl = item.firstString("img", "pic", "cover")
                ?.takeIf { it.isNotBlank() }
                ?.let(::normalizeArtworkUrl),
        )
    }

    private fun isSongListId(listId: String): Boolean {
        return listId.startsWith(SongListIdPrefix) || listId.startsWith("digest-")
    }

    private fun normalizeSongListProviderId(listId: String): String {
        return listId.removePrefix(SongListIdPrefix)
            .takeIf { it.isNotBlank() }
            ?: error("Kuwo song list is not registered: $listId")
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

    private fun splitSingers(value: String): List<String> {
        return value.replace("&", "/")
            .split("/", ";", ",")
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .ifEmpty { listOf("Unknown") }
    }

    private fun htmlDecode(value: String): String {
        return value
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
    }

    private fun findLeaderboard(listId: String): OnlineListInfo {
        val providerId = listId.substringAfter("${source.value}__", listId)
        return kuwoLeaderboards.firstOrNull { it.id == listId || it.providerId == providerId }
            ?: error("Kuwo leaderboard is not registered: $listId")
    }

    private fun MusicItem.kuwoMusicId(): String {
        return sourceExtra["songmid"]
            ?.removePrefix("MUSIC_")
            ?.takeIf { it.isNotBlank() }
            ?: id.removePrefix("MUSIC_").takeIf { it.isNotBlank() }
            ?: ""
    }

    private fun Long.toLrcTimestamp(): String {
        val minutes = this / 60_000
        val seconds = (this % 60_000) / 1_000
        val hundredths = (this % 1_000) / 10
        return String.format(Locale.US, "%02d:%02d.%02d", minutes, seconds, hundredths)
    }

    private fun JsonObject.string(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull

    private fun JsonObject.int(key: String): Int? = this[key]?.jsonPrimitive?.intOrNull

    private fun JsonObject.obj(key: String): JsonObject? = this[key]?.jsonObjectOrNull()

    private fun JsonObject.array(key: String): JsonArray? = this[key]?.jsonArrayOrNull()

    private fun JsonObject.firstString(vararg keys: String): String? {
        return keys.firstNotNullOfOrNull { key -> string(key)?.takeIf { it.isNotBlank() } }
    }

    private fun JsonElement.jsonObjectOrNull(): JsonObject? = runCatching { jsonObject }.getOrNull()

    private fun JsonElement.jsonArrayOrNull(): JsonArray? = runCatching { jsonArray }.getOrNull()

    private companion object {
        val kuwoLeaderboards = listOf(
            leaderboard("93", "飙升榜"),
            leaderboard("17", "新歌榜"),
            leaderboard("16", "热歌榜"),
            leaderboard("158", "抖音热歌榜"),
            leaderboard("292", "铃声榜"),
            leaderboard("284", "热评榜"),
            leaderboard("290", "ACG新歌榜"),
            leaderboard("286", "台湾KKBOX榜"),
            leaderboard("255", "KTV点唱榜"),
            leaderboard("242", "电音榜"),
            leaderboard("187", "流行趋势榜"),
            leaderboard("26", "经典怀旧榜"),
            leaderboard("104", "华语榜"),
            leaderboard("182", "粤语榜"),
            leaderboard("22", "欧美榜"),
            leaderboard("184", "韩语榜"),
            leaderboard("183", "日语榜"),
            leaderboard("145", "会员畅听榜"),
            leaderboard("64", "影视金曲榜"),
            leaderboard("176", "DJ嗨歌榜"),
            leaderboard("12", "Billboard榜"),
            leaderboard("49", "iTunes音乐榜"),
            leaderboard("13", "英国UK榜"),
            leaderboard("8", "香港电台榜"),
            leaderboard("15", "日本公信榜"),
            leaderboard("151", "腾讯音乐人原创榜"),
        )

        private const val SongListPageSize = 36
        private const val SongListIdPrefix = "kw_songlist__"

        fun leaderboard(providerId: String, title: String): OnlineListInfo {
            val source = SourceId("kw")
            return OnlineListInfo(
                id = "${source.value}__$providerId",
                source = source,
                type = OnlineListType.LEADERBOARD,
                title = title,
                providerId = providerId,
            )
        }
    }
}

internal object KuwoWbdCrypto {
    private const val appId = "y67sprxhhpws"
    private val key = byteArrayOf(
        112,
        87,
        39,
        61,
        199.toByte(),
        250.toByte(),
        41,
        191.toByte(),
        57,
        68,
        45,
        114,
        221.toByte(),
        94,
        140.toByte(),
        228.toByte(),
    )

    fun buildParams(
        data: String,
        time: Long,
    ): EncryptedParams {
        val encryptedData = aes(Cipher.ENCRYPT_MODE, data.toByteArray(Charsets.UTF_8))
        val encodedData = Base64.getEncoder().encodeToString(encryptedData)
        return EncryptedParams(
            data = encodedData,
            time = time,
            appId = appId,
            sign = md5Upper("$appId$encodedData$time"),
        )
    }

    fun decodeData(value: String): String {
        val decodedValue = java.net.URLDecoder.decode(value, Charsets.UTF_8.name())
        val encryptedData = Base64.getDecoder().decode(decodedValue)
        return aes(Cipher.DECRYPT_MODE, encryptedData).toString(Charsets.UTF_8)
    }

    private fun aes(mode: Int, data: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(mode, SecretKeySpec(key, "AES"))
        return cipher.doFinal(data)
    }

    private fun md5Upper(value: String): String {
        return MessageDigest.getInstance("MD5")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString(separator = "") { "%02x".format(it) }
            .uppercase()
    }

    data class EncryptedParams(
        val data: String,
        val time: Long,
        val appId: String,
        val sign: String,
    )
}
