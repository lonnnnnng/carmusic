package com.lonng.carmusic.platform

import com.lonng.carmusic.source.readCancellable
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

data class WireResponse(val bytes: ByteArray, val cookies: List<String>) {
    fun json(): JSONObject = try { JSONObject(bytes.toString(Charsets.UTF_8)) } catch (_: Exception) { error("平台响应格式异常，请稍后重试") }
}

/** long: 凭据请求固定到第一方 HTTPS，拒绝跟随重定向，避免账号头被转发到媒体 CDN。 */
class PlatformHttp {
    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(12, TimeUnit.SECONDS).readTimeout(18, TimeUnit.SECONDS).callTimeout(22, TimeUnit.SECONDS).build()
    suspend fun request(url: String, cookie: String = "", form: Map<String, String>? = null,
        body: String? = null, headers: Map<String, String> = emptyMap(), contentType: String = "application/json"): WireResponse {
        val parsed = url.toHttpUrl()
        require(parsed.isHttps && listOf("music.163.com", "kuwo.cn", "kugou.com", "qq.com").any { parsed.host == it || parsed.host.endsWith(".$it") }) { "平台请求域名不受支持" }
        val builder = Request.Builder().url(parsed).header("User-Agent", "Mozilla/5.0 AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36")
        if (cookie.isNotBlank()) builder.header("Cookie", cookie)
        headers.forEach { (k, v) -> builder.header(k, v) }
        if (form != null) {
            val encoded=FormBody.Builder().apply { form.forEach { (k,v) -> add(k,v) } }.build()
            if(headers.keys.any{it.equals("Content-Type",true)}) {
                val buffer=okio.Buffer();encoded.writeTo(buffer)
                builder.post(buffer.readByteArray().toRequestBody(headers.entries.first{it.key.equals("Content-Type",true)}.value.toMediaType()))
            }else builder.post(encoded)
        }
        else if (body != null) builder.post(body.toRequestBody(contentType.toMediaType()))
        return try {
            client.newCall(builder.build()).readCancellable { response ->
                check(response.isSuccessful) { "平台请求失败（HTTP ${response.code}）" }
                check(response.header("ssa-code").isNullOrBlank()) { "平台要求设备验证，请重新登录" }
                WireResponse(response.body?.byteStream()?.use { it.boundedBytes(2 * 1024 * 1024) } ?: byteArrayOf(), response.headers("Set-Cookie"))
            }
        } catch (e: CancellationException) { throw e }
        catch (e: java.io.IOException) {
            // long: 只记录固定 endpoint 和异常类型，定位 DNS/TLS/连接问题时不泄露 Cookie、查询参数或地址签名。
            android.util.Log.w("CarMusicNetwork","request_failed host=${parsed.host} path=${parsed.encodedPath} type=${e.javaClass.simpleName}")
            error("连接平台失败，请检查网络后重试")
        }
    }
    suspend fun json(url: String, cookie: String = "", form: Map<String,String>? = null,
        body: String? = null, headers: Map<String,String> = emptyMap()): JSONObject = request(url,cookie,form,body,headers).json()
}

internal fun InputStream.boundedBytes(limit: Int): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = read(buffer)
        if (count < 0) break
        check(output.size() + count <= limit) { "平台响应超过大小限制" }
        output.write(buffer,0,count)
    }
    return output.toByteArray()
}
internal fun cookies(value: String): Map<String,String> = value.split(';').mapNotNull {
    val at = it.indexOf('='); if (at < 1) null else it.substring(0,at).trim() to it.substring(at+1).trim()
}.toMap()
internal fun decoded(value: String): String = runCatching { URLDecoder.decode(value.replace("+", "%2B"), "UTF-8") }.getOrDefault(value)
internal fun md5(value: String) = MessageDigest.getInstance("MD5").digest(value.toByteArray()).hex()
internal fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
internal fun query(url: String, values: Map<String,String>) = url.toHttpUrl().newBuilder().apply { values.forEach { (k,v) -> addQueryParameter(k,v) } }.build().toString()
internal fun JSONObject.text(vararg keys: String): String = keys.firstNotNullOfOrNull { k -> optString(k).takeIf { it.isNotBlank() && it != "null" } }.orEmpty()
internal fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
internal fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { optString(it) }.filter { it.isNotBlank() }
