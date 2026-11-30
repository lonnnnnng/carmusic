package com.lonng.carmusic.platform

import com.lonng.carmusic.account.Account
import com.lonng.carmusic.model.MusicItem
import com.lonng.carmusic.model.Quality
import com.lonng.carmusic.model.SourceId
import com.lonng.carmusic.source.OnlineListInfo
import com.lonng.carmusic.source.OnlineListType
import com.lonng.carmusic.source.OnlineMusicListResult
import org.json.JSONObject
import java.util.Base64
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.net.URLEncoder

/** long: 本人云歌单与收藏的公开歌单使用不同读接口，登录身份通过独立校验接口确认。 */
class KuwoClient(
    private val http: PlatformHttp,
    private val persistAppUid: suspend (Account, String) -> Boolean = { _, _ -> true },
) {
    internal data class Session(val uid: String, val sid: String)
    private val deviceMutex = Mutex()
    private val appUids = java.util.concurrent.ConcurrentHashMap<String, String>()

    suspend fun account(account: Account): Account {
        ensureDevice(account)
        val result = request("validate", validationUrl(account), account)
        requireValidSession(result)
        return account.copy(
            userId = session(account).uid, displayName = "酷我账号", verified = true,
            platformData = account.platformData + ("kuwoAppUid" to appUid(account)),
        )
    }

    suspend fun playlists(account: Account, page: Int): List<OnlineListInfo> {
        require(page > 0) { "酷我歌单页码无效" }
        ensureDevice(account)
        android.util.Log.i("CarMusicProtocol", "kuwo_session uid_present=${session(account).uid.isNotBlank()} sid_present=${session(account).sid.isNotBlank()} appuid_ready=${appUid(account) != "0"}")
        val ownResponse = request("owned", listUrl(account), account)
        val favoriteResponse = request("favorites", favoritesUrl(account, page), account)
        val own = parsePlaylists(ownResponse, page)
        val favorites = parseFavorites(favoriteResponse)
        return (own + favorites).distinctBy { it.id }
    }

    suspend fun tracks(info: OnlineListInfo, account: Account, page: Int): OnlineMusicListResult {
        ensureDevice(account)
        val result = request("tracks", tracksUrl(info, account, page), account)
        return parseTracks(result, info, page)
    }

    private suspend fun request(operation: String, url: String, account: Account): JSONObject {
        // long: 原版 GET 拦截器在发送前编码设备参数和头；仅复制业务层明文 URL 会丢失这层传输协议。
        val result = http.json(nativeUrl(url, account), headers = nativeHeaders(account))
        // long: 不记录请求参数和服务端错误原文；状态、字段名和条目数足以定位协议差异，不带出身份与歌单内容。
        android.util.Log.i("CarMusicProtocol", "kuwo_$operation ${responseShape(result)}")
        return result
    }

    internal fun nativeHeaders(account: Account): Map<String, String> {
        val identity = session(account)
        val model = listOfNotNull(android.os.Build.MANUFACTURER, android.os.Build.MODEL, android.os.Build.DEVICE)
            .filter(String::isNotBlank).joinToString("/")
        // long: 新版网络栈把终端上下文编码到 encvCookies；明文 Cookies 属于旧传输栈。
        val cookies = listOf(
            "user=${deviceId(account)}", "ct=11", "cv=12260", "chid=qq",
            "os_ver=${android.os.Build.VERSION.SDK_INT}", "newdevicelevel=0",
            "QIMEI36=$Q36", "tmeAppID=kwplayer,loginUid=${identity.uid}",
            "loginSid=${identity.sid}", "nettype=UNKNOWN", "appUid=${appUid(account)}", "rom=${URLEncoder.encode(model, "UTF-8")}",
        ).joinToString(",")
        val agent = System.getProperty("http.agent") ?: "Dalvik/2.1.0 (Linux; U; Android ${android.os.Build.VERSION.RELEASE})"
        return mapOf(
            "encvCookies" to URLEncoder.encode(encodeDeviceValue(cookies), "UTF-8"),
            "User-Agent" to agent.filter { it.code in 32..126 }, "Accept" to "*/*",
        )
    }

    internal fun nativeUrl(url: String, account: Account): String {
        val parsed = url.toHttpUrl()
        val query = parsed.encodedQuery ?: return url
        val encryptedKeys = linkedSetOf<String>()
        // long: 原版按已经编码的 query 值处理；同设备值的 imei 等别名也要编码，空字段不标记。
        val parts = query.split('&').map { part ->
            val key = part.substringBefore('=')
            val value = part.substringAfter('=', "")
            if (value.isNotEmpty() && (key in DeviceKeys || value == deviceId(account))) {
                encryptedKeys += key
                "$key=${URLEncoder.encode(encodeDeviceValue(value), "UTF-8") }"
            } else part
        }
        if (encryptedKeys.isEmpty()) return url
        val encoded = parts.joinToString("&") + "&jfencv=" + URLEncoder.encode(encryptedKeys.joinToString(","), "UTF-8")
        return parsed.newBuilder().encodedQuery(encoded).build().toString()
    }

    private fun encodeDeviceValue(value: String): String {
        val bytes = value.toByteArray(Charsets.UTF_8)
        val key = "kuwo_enc_key".toByteArray(Charsets.UTF_8)
        return Base64.getEncoder().encodeToString(ByteArray(bytes.size) { index ->
            (bytes[index].toInt() xor key[index % key.size].toInt()).toByte()
        })
    }

    internal fun validationUrl(account: Account): String {
        val identity = session(account)
        return query("https://loginserver.kuwo.cn/u.s", webParams(account) + mapOf(
            "type" to "new_validate_ext", "uid" to identity.uid, "sid" to identity.sid,
            "dev_id" to appUid(account), "dev_key" to appUid(account),
            "req_enc" to "utf8", "res_enc" to "utf8",
        ))
    }

    internal fun requireValidSession(root: JSONObject) {
        check(root.text("result") == "ok") {
            when (root.text("reason")) {
                "error_user_invalid" -> "酷我登录会话已失效，请重新登录"
                "error_user_not_exist" -> "酷我账号不存在，请重新登录"
                else -> "酷我未确认登录身份，请重新登录后重试"
            }
        }
    }

    internal fun listUrl(account: Account): String = query(PlaylistEndpoint, playlistParams(account) + mapOf(
        // long: getlistbyuid 是用户公开目录，不能据其成功认定 sid 有效；本人云端同步实际使用 pl3_getuserlists。
        "op" to "pl3_getuserlists", "recommend" to "1",
    ))

    internal fun favoritesUrl(account: Account, page: Int): String {
        require(page > 0) { "酷我歌单页码无效" }
        return query("https://wapi.kuwo.cn/openapi/v1/user/quanzi", webParams(account) + mapOf(
            "f" to "web", "type" to "get_like_sl", "uid" to session(account).uid,
            "count" to PageSize.toString(), "start" to ((page - 1) * PageSize).toString(),
        ))
    }

    internal fun tracksUrl(info: OnlineListInfo, account: Account, page: Int): String {
        require(page > 0) { "酷我歌曲页码无效" }
        val pid = info.providerId
        require(pid.toLongOrNull()?.let { it > 0 } == true) { "酷我歌单编号无效" }
        if (info.sourceExtra["kind"] == "collected") {
            return query("https://mobilist.kuwo.cn/list.s", webParams(account) + mapOf(
                "type" to "songlist", "uid" to appUid(account), "id" to pid,
                "entry" to "collect", "digest" to "8", "pn" to (page - 1).toString(), "rn" to PageSize.toString(),
                "vipsec" to "1", "kubb" to "2", "fs" to "1", "showtype" to "1", "apiv" to "0",
                "hasmv" to "1", "hasinner" to "1", "hasad" to "1", "hsy" to "1", "isnew" to "2",
                "newcate" to "1", "supportfan" to "1", "isg" to "1", "aioper" to "0",
            ))
        }
        // long: sig 是本地歌曲 RID 列表的增量校验值，不是鉴权签名；本应用未缓存该歌单，传空列表校验值 0。
        // 原客户端从 pn=0 开始且不传 rn，必须按响应 pagenum 判断结束，不能假设每页 30 首。
        return query(PlaylistEndpoint, playlistParams(account) + mapOf(
            "op" to "pl3_getlist", "pid" to pid, "pn" to (page - 1).toString(), "sig" to "0",
        ))
    }

    internal fun parsePlaylists(root: JSONObject, page: Int): List<OnlineListInfo> {
        require(page > 0) { "酷我歌单页码无效" }
        requireSuccess(root)
        val rows = root.optJSONArray("plist") ?: error("酷我没有返回本人歌单目录")
        return rows.objects().mapNotNull { row ->
            val type = row.text("type")
            // long: MYFAVORITE 是本人收藏歌曲的系统列表；收藏别人歌单由 get_like_sl 单独读取。
            val category = when (type) {
                "MYFAVORITE" -> "喜欢的歌曲"
                "GENERAL" -> "创建的歌单"
                "MOBI_DEFAULT", "PC_DEFAULT" -> "默认列表"
                else -> return@mapNotNull null
            }
            if (type == "MOBI_DEFAULT" && row.optInt("hidden") == 1) return@mapNotNull null
            val pid = row.text("id")
            if (pid.toLongOrNull()?.let { it > 0 } != true) return@mapNotNull null
            val name = when (type) {
                "MYFAVORITE" -> "我喜欢听"
                "MOBI_DEFAULT" -> "默认列表"
                "PC_DEFAULT" -> "PC 默认列表"
                else -> row.text("title").ifBlank { "未命名歌单" }
            }
            val count = row.text("musicnum").toIntOrNull()?.takeIf { it >= 0 }
            OnlineListInfo(
                "my:$pid", SourceId("kw"), OnlineListType.SONG_LIST, name, pid,
                listOfNotNull(category, count?.let { "$it 首" }).joinToString(" · "),
                row.text("pic").takeIf(String::isNotBlank)?.let(::normalizeArtworkUrl),
                buildMap { put("kind", "owned"); count?.let { put("trackCount", it.toString()) } },
            )
        }.drop((page - 1) * PageSize).take(PageSize)
    }

    internal fun parseFavorites(root: JSONObject): List<OnlineListInfo> {
        requireSuccess(root)
        val rows = root.optJSONArray("data") ?: error("酷我没有返回收藏歌单目录")
        return rows.objects().mapNotNull { row ->
            val pid = row.text("id")
            if (pid.toLongOrNull()?.let { it > 0 } != true) return@mapNotNull null
            val count = row.text("total").toIntOrNull()?.takeIf { it >= 0 }
            OnlineListInfo(
                "my:$pid", SourceId("kw"), OnlineListType.SONG_LIST, row.text("name").ifBlank { "未命名歌单" }, pid,
                listOfNotNull("收藏的歌单", count?.let { "$it 首" }).joinToString(" · "),
                row.text("pic").takeIf(String::isNotBlank)?.let(::normalizeArtworkUrl),
                buildMap { put("kind", "collected"); count?.let { put("trackCount", it.toString()) } },
            )
        }
    }

    internal fun parseTracks(root: JSONObject, info: OnlineListInfo, page: Int): OnlineMusicListResult {
        require(page > 0) { "酷我歌曲页码无效" }
        requireSuccess(root)
        if (info.sourceExtra["kind"] == "collected") {
            val data = root.optJSONObject("data") ?: error("酷我收藏歌单详情格式异常")
            val rows = data.optJSONArray("musiclist") ?: error("酷我收藏歌单没有返回歌曲列表")
            val songs = rows.objects().mapNotNull(::parseSong)
            val total = data.optInt("total", songs.size)
            return OnlineMusicListResult(info, SourceId("kw"), page, PageSize, total, ((total + PageSize - 1) / PageSize).coerceAtLeast(1), songs)
        }
        val details = root.optJSONObject("info")
        val rows = details?.optJSONArray("musiclist")
        val total = details?.text("total", "musicnum")?.toIntOrNull()?.takeIf { it >= 0 }
            ?: info.sourceExtra["trackCount"]?.toIntOrNull()
        val unchanged = root.has("songchange") && root.text("songchange") in setOf("false", "0")
        // long: 空列表签名匹配且目录也明确为零首时允许空歌单；非空目录不能把缺失的增量数据冒充空结果。
        if (rows == null && unchanged && total == 0) {
            return OnlineMusicListResult(info, SourceId("kw"), page, PageSize, 0, 1, emptyList())
        }
        check(rows != null) { "酷我本人歌单没有返回歌曲列表，请刷新歌单目录后重试" }
        val songs = rows.objects().mapNotNull(::parseSong)
        val pages = root.optInt("pagenum", -1)
        check(pages >= 0) { "酷我本人歌单缺少分页信息" }
        return OnlineMusicListResult(info, SourceId("kw"), page, rows.length().coerceAtLeast(1), total ?: songs.size, pages.coerceAtLeast(1), songs)
    }

    private fun playlistParams(account: Account): Map<String, String> {
        val identity = session(account)
        return mapOf(
            "uid" to identity.uid, "sid" to identity.sid, "encode" to "utf-8", "plat" to "ar",
            // long: devid 是平台注册的数字 appUid，未登记时传 0；随机设备标识仅供 user/imei 使用。
            "devid" to appUid(account), "user" to deviceId(account), "prod" to Product, "source" to Channel, "corp" to "kuwo",
            "locationid" to "1", "approval" to "false", "city" to "", "province" to "",
            "imei" to deviceId(account), "ttime" to System.currentTimeMillis().toString(),
            "devicetype" to (android.os.Build.MODEL ?: "Android"),
        ) + privacyParams()
    }

    private fun webParams(account: Account): Map<String, String> {
        val identity = session(account)
        return mapOf(
            "user" to deviceId(account), "android_id" to deviceId(account), "appuid" to appUid(account),
            "prod" to Product, "source" to Channel, "corp" to "kuwo", "newver" to "3", "p2p" to "1",
            "vipver" to Version, "q36" to "f2ce3c2ef68ddfd1b2bea7ed00001f314716", "approval" to "false",
            "loginUid" to identity.uid, "loginSid" to identity.sid,
        ) + privacyParams()
    }

    // long: 原客户端缺少设备权限时使用无连字符 UUID；复用已保存的随机值，避免采集真实硬件标识。
    private fun deviceId(account: Account) = account.deviceId.replace("-", "")

    private fun appUid(account: Account) = appUids[deviceId(account)]
        ?: account.platformData["kuwoAppUid"]?.takeIf { it.toLongOrNull()?.let { id -> id > 0 } == true }
        ?: "0"

    private suspend fun ensureDevice(account: Account) = deviceMutex.withLock {
        if (appUid(account) != "0") return@withLock
        val result = request("device", deviceUrl(account), account)
        val id = result.optJSONObject("data")?.text("appuid").orEmpty().trim()
        check(id.toLongOrNull()?.let { it > 0 } == true) { "酷我设备登记未返回有效编号" }
        check(persistAppUid(account, id)) { "酷我设备信息未能保存，请重新打开歌单页面" }
        appUids[deviceId(account)] = id
    }

    internal fun deviceUrl(account: Account): String {
        val id = deviceId(account)
        val device = listOfNotNull(android.os.Build.MANUFACTURER, android.os.Build.MODEL, android.os.Build.DEVICE).joinToString(" ")
        // long: 平台 appUid 由设备初始化接口分配；只使用应用随机标识，不采集 IMEI、MAC 或广告标识。
        val plain = "&new_user=1&mac=$id&hd=$id&android_id=$id&oaid=&q36=$Q36&vmac=" +
            "&ver=$Product&src=$Channel&process=false&dev=$device"
        val bytes = plain.toByteArray(Charsets.UTF_8)
        val key = "yeelion ".toByteArray(Charsets.UTF_8)
        val encoded = ByteArray(bytes.size) { index -> (bytes[index].toInt() xor key[index % key.size].toInt()).toByte() }
        return query("https://wapi.kuwo.cn/openapi/v1/app/userInitData/selectFavour", mapOf(
            "len" to bytes.size.toString(), "token" to Base64.getEncoder().encodeToString(encoded), "appuid" to "0",
        ))
    }

    private fun privacyParams() = mapOf("allpay" to "0", "notrace" to "0", "oaid" to "", "vipMode" to "0")

    private fun parseSong(row: JSONObject): MusicItem? {
        val id = row.text("id", "rid", "musicrid").removePrefix("MUSIC_")
        if (id.toLongOrNull()?.let { it > 0 } != true) return null
        return MusicItem(
            id = id, source = SourceId("kw"), name = row.text("name"),
            singers = row.text("artist").split("/", ";", ",", "&").map(String::trim).filter(String::isNotBlank),
            albumName = row.text("album").takeIf(String::isNotBlank),
            durationMs = row.text("duration").toLongOrNull()?.takeIf { it > 0 }?.times(1000L),
            artworkUrl = row.text("albumpic", "img", "pic").takeIf(String::isNotBlank)?.let(::normalizeArtworkUrl),
            qualities = setOf(Quality.K128), sourceExtra = mapOf("songmid" to id),
        )
    }

    private fun requireSuccess(root: JSONObject) {
        for (key in listOf("code", "errcode")) {
            if (!root.has(key)) continue
            val code = root.text(key).toIntOrNull()
            check(code != null && (code == 0 || key == "code" && code == 200)) {
                "酷我歌单请求失败（状态 ${code ?: "未知"}）"
            }
        }
        check(!root.has("result") || root.text("result") in setOf("ok", "success")) { "酷我歌单请求失败" }
    }

    private fun normalizeArtworkUrl(value: String): String = when {
        value.startsWith("https://") || value.startsWith("http://") -> value
        value.startsWith("//") -> "https:$value"
        value.startsWith("/") -> "https://img1.kuwo.cn$value"
        else -> "https://img1.kuwo.cn/star/$value"
    }

    private fun responseShape(root: JSONObject): String {
        fun status(key: String) = root.text(key).toIntOrNull()?.toString() ?: "absent"
        val flag = root.text("result").takeIf { it in setOf("ok", "success", "fail", "error") } ?: "other"
        val reason = root.text("reason").takeIf { it in setOf("error_user_invalid", "error_user_not_exist", "param error", "业务错误") } ?: "other"
        val nested = root.optJSONObject("info") ?: root.optJSONObject("data")
        val rows = root.optJSONArray("plist") ?: root.optJSONArray("data") ?: nested?.optJSONArray("musiclist")
        return "code=${status("code")} errcode=${status("errcode")} result=$flag reason=$reason " +
            "fields=${root.keys().asSequence().sorted().joinToString(",")} nested_fields=${nested?.keys()?.asSequence()?.sorted()?.joinToString(",").orEmpty()} " +
            "rows=${rows?.length() ?: -1} pages=${status("pagenum")}"
    }

    private fun session(account: Account): Session = sessionFromCookies(account.userId, account.cookie)

    companion object {
        private const val PlaylistEndpoint = "https://nplserver.kuwo.cn/pl.svc"
        private const val Version = "12.2.6.0"
        private const val Product = "kwplayer_ar_$Version"
        private const val Channel = "${Product}_qq.apk"
        private const val Q36 = "f2ce3c2ef68ddfd1b2bea7ed00001f314716"
        private val DeviceKeys = setOf("android_id", "user", "deviceId", "devid", "oaid")
        private const val PageSize = 30

        internal fun requirePlaybackQuality(data: JSONObject, quality: Quality) {
            val format = data.text("format").lowercase()
            // long: 酷我标准档实测会返回 100 kbps AAC；音质档位不等于编码格式，高档请求仍禁止降级。
            val allowed = when (quality) {
                Quality.K128 -> setOf("mp3", "aac")
                Quality.K320 -> setOf("mp3")
                else -> setOf("flac")
            }
            check(format.isBlank() || format in allowed) { "酷我返回的音质不匹配，请选择标准音质" }
            var bitrate = data.optInt("bitrate")
            if (bitrate in 1..9999) bitrate *= 1000
            val minimum = when (quality) { Quality.K128 -> 96000; Quality.K320 -> 300000; else -> 1 }
            check(bitrate == 0 || bitrate >= minimum) { "酷我返回音质低于请求档位" }
        }

        internal fun sessionFromCookies(userId: String, cookie: String): Session {
            val values = cookies(cookie).mapKeys { it.key.lowercase() }.mapValues { decoded(it.value) }
            val uid = listOf("userid", "uid", "loginuid", "login_uid").firstNotNullOfOrNull { values[it]?.takeIf(String::isNotBlank) }
                ?: userId.takeIf(String::isNotBlank) ?: error("酷我网页登录信息缺少用户编号，请重新登录")
            val sid = listOf("sid", "loginsid", "login_sid", "websid").firstNotNullOfOrNull { values[it]?.takeIf(String::isNotBlank) }
                ?: error("酷我网页登录信息缺少会话编号，请重新登录")
            check(uid.toLongOrNull()?.let { it > 0 } == true && sid != "0") { "酷我账号尚未完成登录，请重新登录" }
            return Session(uid, sid)
        }
    }
}
