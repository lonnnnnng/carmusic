package com.lonng.carmusic.platform

import com.lonng.carmusic.account.Account
import com.lonng.carmusic.model.*
import com.lonng.carmusic.source.*
import java.net.URLEncoder
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

class NeteaseClient(private val http: PlatformHttp) {
    data class Qr(val key: String, val url: String, val cookies:MutableMap<String,String>, val device:String)
    data class Poll(val code: Int, val cookie: String)
    private var registered: Triple<String,Long,NeteaseCrypto.SessionKey>? = null
    private val mutex = Mutex()
    suspend fun createQr(): Qr {
        val device=java.util.UUID.randomUUID().toString()
        val jar=linkedMapOf("os" to "pc","appver" to "3.0.18.203152","deviceId" to device,"channel" to "netease","__remember_me" to "true")
        val response=qrRequest("/api/login/qrcode/unikey",JSONObject().put("type",3),jar,device)
        capture(jar,response)
        val result=response.json()
        val key = result.text("unikey").ifBlank { result.optJSONObject("data")?.text("unikey").orEmpty() }
        check(result.optInt("code") == 200 && key.isNotBlank()) { "网易云未返回二维码，请重试" }
        return Qr(key,"https://music.163.com/login?codekey="+URLEncoder.encode(key,"UTF-8"),jar,device)
    }
    suspend fun poll(qr: Qr): Poll {
        val response=qrRequest("/api/login/qrcode/client/login",JSONObject().put("key",qr.key).put("type",3),qr.cookies,qr.device)
        capture(qr.cookies,response)
        val result = response.json()
        val nested=result.optJSONObject("data")
        val cookie=result.text("cookie").ifBlank { nested?.text("cookie").orEmpty() }
        if(cookie.isNotBlank())qr.cookies.putAll(cookies(cookie))
        val code=if(result.optInt("code")==200 && nested?.has("code")==true)nested.optInt("code") else result.optInt("code")
        val hasLogin=!qr.cookies["MUSIC_U"].isNullOrBlank()
        android.util.Log.i("CarMusicLogin","netease_qr code=$code login_cookie=$hasLogin")
        return Poll(if(hasLogin && code in listOf(200,803))803 else code,qr.cookies.entries.joinToString("; "){"${it.key}=${it.value}"})
    }
    private fun capture(jar:MutableMap<String,String>,response:WireResponse) {
        response.cookies.forEach { value->jar.putAll(cookies(value.substringBefore(';'))) }
    }
    private suspend fun qrRequest(path:String,data:JSONObject,jar:Map<String,String>,device:String):WireResponse {
        // long: 申请和确认复用设备标识及服务端 Cookie；授权后换一套请求环境会让服务端拒绝兑现凭据。
        val header=JSONObject().put("os","pc").put("appver","3.0.18.203152").put("deviceId",device).put("requestId","${System.currentTimeMillis()}_1234").put("__csrf",jar["__csrf"].orEmpty())
        data.put("header",header)
        return http.request("https://interfacepc.music.163.com/eapi/"+path.removePrefix("/api/"),jar.entries.joinToString("; "){"${it.key}=${it.value}"},NeteaseCrypto.eapi(path,data),headers=mapOf("Referer" to "https://music.163.com/","User-Agent" to "Mozilla/5.0 NeteaseMusicDesktop/3.0.18.203152"))
    }
    suspend fun account(account: Account): Account {
        val response=weapi("/weapi/nuser/account/get",JSONObject(),account)
        val profile=response.optJSONObject("profile") ?: response.optJSONObject("data")?.optJSONObject("profile")
        check(profile != null && profile.optLong("userId") > 0) { "网易云登录已过期，请重新登录" }
        return account.copy(verified=true,userId=profile.getLong("userId").toString(),displayName=profile.text("nickname").ifBlank { "网易云账号" })
    }
    suspend fun playlists(account: Account, page: Int): List<OnlineListInfo> {
        val identity = if (account.userId.isBlank()) account(account) else account
        val result=weapi("/weapi/user/playlist",JSONObject().put("uid",identity.userId).put("limit",30).put("offset",(page-1)*30).put("includeVideo",false),account)
        return result.optJSONArray("playlist").objects().map { row ->
            OnlineListInfo("my:${row.text("id")}",SourceId("wy"),OnlineListType.SONG_LIST,row.text("name"),row.text("id"),
                if(row.optBoolean("subscribed")) "收藏的歌单" else "创建的歌单",row.text("coverImgUrl"))
        }
    }
    suspend fun tracks(info: OnlineListInfo, account: Account, page: Int): OnlineMusicListResult {
        val result=weapi("/weapi/v3/playlist/detail",JSONObject().put("id",info.providerId).put("n",0),account)
        val ids=result.getJSONObject("playlist").optJSONArray("trackIds").objects().map { it.text("id") }
        val wanted=ids.drop((page-1)*30).take(30)
        val songs=if(wanted.isEmpty()) emptyList() else {
            val data=JSONObject().put("c",JSONArray(wanted.map { JSONObject().put("id",it) }).toString()).put("ids",JSONArray(wanted).toString())
            weapi("/weapi/v3/song/detail",data,account).optJSONArray("songs").objects().map(::song)
        }
        return OnlineMusicListResult(info,SourceId("wy"),page,30,ids.size,(ids.size+29)/30,songs)
    }
    suspend fun resolve(music: MusicItem, account: Account, quality: Quality): ResolvedMusicUrl {
        check(cookies(account.cookie)["MUSIC_U"].orEmpty().isNotBlank()) { "请先登录网易云" }
        val level=when(quality){Quality.K128->"standard";Quality.K320->"exhigh";Quality.FLAC->"lossless";Quality.FLAC_24BIT->"hires"}
        val result=xeapi("/api/song/enhance/player/url/v1",mapOf("ids" to "[${music.id}]","level" to level,"encodeType" to "flac"),account)
        val row=result.optJSONArray("data")?.optJSONObject(0) ?: error("网易云没有返回歌曲地址")
        val duration=row.optLong("time")
        check(row.optInt("code",200)==200 && row.text("url").isNotBlank()) { "网易云当前账号无法播放这首歌曲" }
        check((row.isNull("freeTrialInfo") || !row.has("freeTrialInfo")) && !row.optBoolean("freeTrial") && row.optInt("freeTrial",0)!=1 && duration>0 && (music.durationMs == null || duration >= music.durationMs*0.85)) { "网易云仅返回试听，请检查该账号的播放权益" }
        val actual=when { row.optInt("br")>=700000 || row.text("type")=="flac" -> Quality.FLAC;row.optInt("br")>=300000->Quality.K320;else->Quality.K128 }
        return ResolvedMusicUrl(music,row.getString("url"),actual,false,false,"wy")
    }
    private suspend fun weapi(path:String,data:JSONObject,account:Account):JSONObject {
        data.put("csrf_token",cookies(account.cookie)["__csrf"].orEmpty())
        val result=http.json("https://music.163.com$path",account.cookie,NeteaseCrypto.weapi(data),headers=mapOf("Referer" to "https://music.163.com/","Origin" to "https://music.163.com"))
        check(result.optInt("code")==200) { "网易云请求未通过（${result.optInt("code")}），请刷新或重新登录" }
        return result
    }
    private suspend fun xeapi(path:String,data:Map<String,String>,account:Account):JSONObject {
        val device=cookies(account.cookie)["deviceId"] ?: cookies(account.cookie)["sDeviceId"] ?: account.deviceId
        val generation=md5(account.cookie+device)
        val key=mutex.withLock {
            registered?.takeIf { it.first==generation && it.second>System.currentTimeMillis() }?.third ?: run {
                val nonce=NeteaseCrypto.randomBytes(16).joinToString(""){((it.toInt() and 255)%10).toString()}
                val time=System.currentTimeMillis().toString()
                val form=mapOf("appVersion" to "9.5.61","currentKeyVersion" to "","deviceId" to device,"nonce" to nonce,"os" to "android","requestType" to "active","signature" to NeteaseCrypto.signature(time,nonce),"t1" to "","t2" to "","timestamp" to time,"uid" to "")
                val response=http.json("https://interface3.music.163.com/api/bsr/sk/get","deviceId=$device",form)
                NeteaseCrypto.registration(response,nonce).also { registered=Triple(generation,System.currentTimeMillis()+30*60000,it) }
            }
        }
        val headers=mapOf("Content-Type" to "application/x-www-form-urlencoded;charset=utf-8","User-Agent" to "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36","X-Client-Enc-State" to "ENCRYPTED","x-aeapi" to "true","x-deviceid" to device,"x-sdeviceid" to device,
            "x-os" to "android","x-osver" to "16","x-appver" to "9.5.61","x-music-u" to cookies(account.cookie).getValue("MUSIC_U"))
        val body=NeteaseCrypto.encode(data,key)
        val bytes=http.request("https://interface3.music.163.com/xeapi/"+path.removePrefix("/api/"),"MUSIC_U="+cookies(account.cookie).getValue("MUSIC_U"),body,headers=headers).bytes
        val plain=runCatching {JSONObject(bytes.toString(Charsets.UTF_8))}.getOrNull()
        android.util.Log.i("CarMusicProtocol","netease_xeapi bytes=${bytes.size} plain_json=${plain!=null} code=${plain?.optInt("code",-1) ?: -1}")
        if(plain!=null)error("网易云播放请求被拒绝（${plain.optInt("code",-1)}），请稍后重试")
        val result=NeteaseCrypto.decode(bytes)
        check(result.optInt("code")==200) { "网易云未授权该请求，请重新登录或稍后重试" }
        return result
    }
    private fun song(row:JSONObject):MusicItem {
        val album=row.optJSONObject("al") ?: JSONObject()
        return MusicItem(row.text("id"),SourceId("wy"),row.text("name"),row.optJSONArray("ar").objects().map { it.text("name") },album.text("name"),row.optLong("dt"),album.text("picUrl"),sourceExtra=mapOf("songmid" to row.text("id")))
    }
}
