package com.lonng.carmusic.account

import com.lonng.carmusic.source.readCancellable

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.math.BigInteger
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit

/** long: 二维码协议来自本地 KuGouMusicApi；授权和实际可播范围必须分别实测。 */
class KugouQrLogin {
    data class Session(
        val key: String,
        val mid: String,
        val dfid: String,
        val requestCookies: MutableMap<String, String>,
        val guid: String,
    )

    sealed interface PollResult {
        data object Waiting : PollResult
        data object Expired : PollResult
        data class Authorized(val cookie: String) : PollResult
        data object Rejected : PollResult
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .build()

    suspend fun createSession(): Pair<Session, String> {
        val guid = UUID.randomUUID().toString()
        val mid = BigInteger(1, MessageDigest.getInstance("MD5").digest(guid.toByteArray())).toString(10)
        // long: 未注册的设备指纹只能使用协议占位值，随机字符串不能冒充已登记 dfid。
        val dfid = "-"
        val now = System.currentTimeMillis() / 1000
        val params = linkedMapOf(
            "dfid" to dfid,
            "mid" to mid,
            "uuid" to "-",
            "appid" to "1001",
            "clientver" to "11440",
            "clienttime" to now.toString(),
            "type" to "1",
            "plat" to "4",
            "qrcode_txt" to "https://h5.kugou.com/apps/loginQRCode/html/index.html?appid=3116&",
            "srcappid" to "2919",
        )
        val cookies = linkedMapOf<String, String>()
        val response = get("/v2/qrcode", params, cookies)
        val data = response.optJSONObject("data") ?: JSONObject()
        val key = data.optString("qrcode").ifBlank { data.optString("key") }
        require(key.isNotBlank()) { "酷狗没有返回二维码凭据" }
        val session = Session(key, mid, dfid, cookies, guid)
        val qrUrl = "https://h5.kugou.com/apps/loginQRCode/html/index.html?qrcode=${java.net.URLEncoder.encode(key, "UTF-8")}"
        return session to qrUrl
    }

    suspend fun poll(session: Session): PollResult {
        val now = System.currentTimeMillis() / 1000
        val params = linkedMapOf(
            "dfid" to session.dfid,
            "mid" to session.mid,
            "uuid" to "-",
            "appid" to "3116",
            "clientver" to "11440",
            "clienttime" to now.toString(),
            "plat" to "4",
            "srcappid" to "2919",
            "qrcode" to session.key,
        )
        val body = get("/v2/get_userinfo_qrcode", params, session.requestCookies)
        val data = body.optJSONObject("data") ?: return PollResult.Rejected
        return when (data.optInt("status", body.optInt("status", -1))) {
            0, 1, 2, 3 -> PollResult.Waiting
            -1, 5, 6 -> PollResult.Expired
            4 -> {
                val token = data.optString("token")
                val userId = data.optString("userid")
                if (token.isBlank() || userId.isBlank() || userId == "0") PollResult.Rejected
                else PollResult.Authorized("token=$token;userid=$userId;KUGOU_API_MID=${session.mid};KUGOU_API_GUID=${session.guid}" +
                    session.requestCookies["dfid"]?.let { ";dfid=$it" }.orEmpty())
            }
            else -> PollResult.Rejected
        }
    }

    private suspend fun get(path: String, rawParams: LinkedHashMap<String, String>, cookies: MutableMap<String, String>): JSONObject {
        // long: 酷狗 Web 签名按未编码的键值对排序；再由 OkHttp 负责 URL 编码，避免签名串与实际参数不一致。
        val params = LinkedHashMap(rawParams)
        val salt = "NVPh5oo715z5DIWAeQlhMDsWXXQV4hwt"
        val signed = params.entries
            .sortedBy { it.key }
            .joinToString(separator = "") { "${it.key}=${it.value}" }
        params["signature"] = md5("$salt$signed$salt")

        val url = "https://login-user.kugou.com$path".toHttpUrl().newBuilder().apply {
            params.forEach { (key, value) -> addQueryParameter(key, value) }
        }.build()
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", "Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi")
            .header("dfid", rawParams["dfid"].orEmpty())
            .header("mid", rawParams["mid"].orEmpty())
            .header("clienttime", rawParams["clienttime"].orEmpty())
            .header("kg-rc", "1")
            .header("kg-thash", "5d816a0")
            .header("kg-rec", "1")
            .header("kg-rf", "B9EDA08A64250DEFFBCADDEE00F8F25F")
        if (cookies.isNotEmpty()) builder.header("Cookie", cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })

        return client.newCall(builder.get().build()).readCancellable { response ->
            response.headers("Set-Cookie").forEach { raw ->
                val pair = raw.substringBefore(';').split('=', limit = 2)
                if (pair.size == 2 && pair[0] in acceptedDeviceCookieNames) cookies[pair[0]] = pair[1]
            }
            val responseText = response.body?.string().orEmpty()
            require(response.isSuccessful) { "酷狗二维码接口 HTTP ${response.code}" }
            val json = JSONObject(responseText)
            val status = json.optInt("status", 1)
            val errorCode = json.optInt("error_code", 0)
            require(status != 0 && errorCode == 0) { "酷狗二维码接口拒绝请求（$errorCode）" }
            json
        }
    }

    private fun md5(value: String): String = MessageDigest.getInstance("MD5")
        .digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private companion object {
        val acceptedDeviceCookieNames = setOf("KUGOU_API_MID", "mid", "dfid", "t1")
    }
}
