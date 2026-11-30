package com.lonng.carmusic.platform

import com.lonng.carmusic.account.Account
import com.lonng.carmusic.model.*
import com.lonng.carmusic.source.*
import java.security.KeyFactory
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

class KugouClient(private val http: PlatformHttp) {
    private val salt="LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
    private val ua="Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi"
    private val registered=mutableMapOf<String,String>()
    private fun identity(account:Account):Map<String,String> {
        val c=cookies(account.cookie)
        check(c["token"].orEmpty().isNotBlank() && c["userid"].orEmpty().matches(Regex("[1-9][0-9]*")) && c["KUGOU_API_MID"].orEmpty().isNotBlank()) { "请用酷狗概念版重新扫码登录" }
        return c
    }
    private fun params(account:Account):LinkedHashMap<String,String> {
        val c=identity(account)
        return linkedMapOf("dfid" to (registered[md5(account.cookie)] ?: c["dfid"] ?: "-"),"mid" to c.getValue("KUGOU_API_MID"),"uuid" to "-","appid" to "3116","clientver" to "11440","clienttime" to (System.currentTimeMillis()/1000).toString(),"token" to c.getValue("token"),"userid" to c.getValue("userid"))
    }
    private fun signed(values:Map<String,String>,body:String=""):Map<String,String> = values + ("signature" to md5(salt+values.toSortedMap().entries.joinToString(""){"${it.key}=${it.value}"}+body+salt))
    private fun headers(p:Map<String,String>,router:String="")=mapOf("User-Agent" to ua,"dfid" to p.getValue("dfid"),"mid" to p.getValue("mid"),"clienttime" to p.getValue("clienttime"),"kg-rc" to "1","kg-thash" to "5d816a0","kg-rec" to "1","kg-rf" to "B9EDA08A64250DEFFBCADDEE00F8F25F") + if(router.isBlank()) emptyMap() else mapOf("x-router" to router)
    private suspend fun gateway(path:String,account:Account,body:JSONObject?=null,router:String="",extra:Map<String,String> = emptyMap()):JSONObject {
        val p=params(account).apply { putAll(extra) }; val raw=body?.toString()
        val result=http.json(query("https://gateway.kugou.com$path",signed(p,raw.orEmpty())),account.cookie,body=raw,headers=headers(p,router))
        check(result.optInt("status",1)!=0 && result.optInt("error_code",0)==0 && result.optInt("errcode",0)==0) { "酷狗请求被拒绝（${result.optInt("error_code",result.optInt("errcode"))}），请重新登录或稍后重试" }
        return result
    }
    suspend fun account(account:Account):Account {
        val c=identity(account)
        val result=gateway("/youth/v2/ad/play_status",account,extra=mapOf("is_gradient" to "1"))
        check(result.optInt("status")==1) { "酷狗登录状态未确认，请重新扫码" }
        return account.copy(verified=true,userId=c.getValue("userid"),displayName="酷狗概念版账号")
    }
    suspend fun playlists(account:Account,page:Int):List<OnlineListInfo> {
        val c=identity(account)
        val body=JSONObject().put("userid",c.getValue("userid")).put("token",c.getValue("token")).put("total_ver",979).put("type",2).put("page",page).put("pagesize",30)
        return gateway("/v7/get_all_list",account,body,"cloudlist.service.kugou.com",mapOf("plat" to "1")).optJSONObject("data")?.optJSONArray("info").objects().mapNotNull { row ->
            val id=row.text("listid","list_id")
            if(id.isBlank()) null else OnlineListInfo("my:$id",SourceId("kg"),OnlineListType.SONG_LIST,row.text("name","listname"),id,"${row.text("count","songcount")} 首",row.text("pic","img","cover"))
        }
    }
    suspend fun tracks(info:OnlineListInfo,account:Account,page:Int):OnlineMusicListResult {
        val c=identity(account)
        val body=JSONObject().put("listid",info.providerId).put("userid",c.getValue("userid")).put("token",c.getValue("token")).put("type",0).put("page",page).put("pagesize",30).put("area_code",1).put("allplatform",1).put("show_cover",1)
        val data=gateway("/v4/get_list_all_file_v3",account,body,"cloudlist.service.kugou.com").optJSONObject("data") ?: error("酷狗歌单响应为空")
        val rows=(data.optJSONArray("info") ?: data.optJSONArray("list")).objects()
        val total=data.optInt("count",data.optInt("total",rows.size+(page-1)*30))
        return OnlineMusicListResult(info,SourceId("kg"),page,30,total,(total+29)/30,rows.mapNotNull(::song))
    }
    suspend fun resolve(music:MusicItem,account:Account):ResolvedMusicUrl {
        val hash=music.sourceExtra["hash"].orEmpty().ifBlank { music.id }.lowercase()
        require(hash.matches(Regex("[a-f0-9]{32}"))) { "酷狗歌曲标识无效" }
        val registrationAttempted=params(account)["dfid"]=="-"
        if(registrationAttempted) {
            try { register(account) } catch(e:CancellationException){throw e} catch(_:Exception){ /* long: 登记失败不能伪造 dfid，仍用协议占位值尝试该账号请求。 */ }
        }
        val deviceReady=params(account)["dfid"]!="-"
        val p=params(account)
        val extra=music.sourceExtra
        p.putAll(mapOf("clientver" to "11430","album_id" to (extra["albumId"] ?: extra["album_id"] ?: "0"),"area_code" to "1","hash" to hash,"ssa_flag" to "is_fromtrack","version" to "11430","page_id" to "967177915","quality" to "128","album_audio_id" to (extra["album_audio_id"] ?: extra["MixSongID"] ?: "0"),"behavior" to "play","pid" to "411","cmd" to "26","pidversion" to "3001","IsFreePart" to "0","ppage_id" to "356753938,823673182,967485191","cdnBackup" to "1","module" to ""))
        p["key"]=md5(hash+"185672dd44712f60bb1736df5a377e82"+"3116"+p.getValue("mid")+p.getValue("userid"))
        val result=http.json(query("https://gateway.kugou.com/v5/url",signed(p)),account.cookie,headers=headers(p,"trackercdn.kugou.com"))
        val requestCode=result.optInt("error_code",result.optInt("errcode",0))
        // long: 只记录设备登记状态和响应计数，区分试听限制与设备授权，不记录 hash、Cookie 或播放地址。
        if(result.optInt("status",1)==0 || requestCode!=0) android.util.Log.i("CarMusicProtocol","kg_vkey registration_attempted=$registrationAttempted device_ready=$deviceReady status=${result.optInt("status",1)} error_code=$requestCode")
        check(result.optInt("status",1)!=0 && result.optInt("error_code")==0) { "酷狗未授权播放（${result.optInt("error_code")}），请检查登录或稍后重试" }
        val data=result.optJSONObject("data") ?: result
        val candidates=listOfNotNull(data.optJSONObject("128"),result.optJSONObject("128"),data,result)
        var previewRows=0;var encryptedRows=0;var shortRows=0;var urlRows=0
        val candidateDurations=mutableListOf<Long>()
        val expectedDuration=music.durationMs ?: 0L
        for(row in candidates) {
            val isPreview=row.optBoolean("is_free_part") || row.optInt("is_free_part")==1 || row.optInt("isFreePart")==1 || row.optBoolean("is_try") || row.optInt("is_try")==1
            if(isPreview) {previewRows++;continue}
            if(row.optInt("encrypted")==1) {encryptedRows++;continue}
            val urls=listOf("url","backup_url","backupUrl","play_url","play_backup_url").flatMap { k -> row.optJSONArray(k)?.strings() ?: listOf(row.text(k)) }
            val url=urls.firstOrNull { it.startsWith("http") && !Regex("\\.(kgm|kgg|kgma|vpr|qmc)",RegexOption.IGNORE_CASE).containsMatchIn(it) } ?: continue
            urlRows++
            val duration=normalizeDurationMs(listOf("timeLength","timelength","timelen","time_length","duration").firstNotNullOfOrNull { row.optLong(it).takeIf { value->value>0 } } ?: 0L)
            if(duration>0)candidateDurations+=duration
            if(duration>0 && expectedDuration>0 && duration<expectedDuration*0.85) {shortRows++;continue}
            android.util.Log.i("CarMusicProtocol","kg_vkey registration_attempted=$registrationAttempted device_ready=$deviceReady status=${result.optInt("status",1)} rows=${candidates.size} url_rows=$urlRows preview_rows=$previewRows short_rows=$shortRows encrypted_rows=$encryptedRows expected_s=${expectedDuration/1000} candidate_s=${candidateDurations.joinToString(","){(it/1000).toString()}} full_duration=true")
            return ResolvedMusicUrl(music,url,Quality.K128,false,false,"kg")
        }
        android.util.Log.i("CarMusicProtocol","kg_vkey registration_attempted=$registrationAttempted device_ready=$deviceReady status=${result.optInt("status",1)} rows=${candidates.size} url_rows=$urlRows preview_rows=$previewRows short_rows=$shortRows encrypted_rows=$encryptedRows expected_s=${expectedDuration/1000} candidate_s=${candidateDurations.joinToString(","){(it/1000).toString()}} full_duration=false")
        if(previewRows>0 || shortRows>0) error("酷狗仅返回试听片段")
        error("酷狗没有返回完整播放地址，请检查账号权益后重试")
    }
    private suspend fun register(account:Account) {
        val c=identity(account); val seed=NeteaseCrypto.randomBytes(3).hex();val digest=md5(seed)
        val key=digest.take(16).toByteArray();val iv=digest.takeLast(16).toByteArray()
        val guid=c["KUGOU_API_GUID"] ?: account.deviceId
        val device=JSONObject().put("availableRamSize",1024L*1024*1024).put("availableRomSize",16L*1024*1024*1024).put("availableSDSize",0)
            .put("basebandVer","").put("batteryLevel",100).put("batteryStatus",3).put("brand",android.os.Build.BRAND).put("buildSerial","unknown").put("device",android.os.Build.DEVICE)
            .put("imei",guid).put("imsi","").put("manufacturer",android.os.Build.MANUFACTURER).put("uuid",guid)
        listOf("accelerometer","gravity","gyroscope","light","magnetic","orientation","pressure","step_counter","temperature").forEach { device.put(it,false).put(it+"Value","") }
        fun aes(bytes:ByteArray,decrypt:Boolean=false)=Cipher.getInstance("AES/CBC/PKCS5Padding").run { init(if(decrypt) Cipher.DECRYPT_MODE else Cipher.ENCRYPT_MODE,SecretKeySpec(key,"AES"),IvParameterSpec(iv));doFinal(bytes) }
        val body=Base64.getEncoder().encodeToString(aes(device.toString().toByteArray()))
        val public="MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDECi0Np2UR87scwrvTr72L6oO01rBbbBPriSDFPxr3Z5syug0O24QyQO8bg27+0+4kBzTBTBOZ/WWU0WryL1JSXRTXLgFVxtzIY41Pe7lPOgsfTCn5kZcvKhYKJesKnnJDNr5/abvTGf+rHG3YRwsCHcQ08/q6ifSioBszvb3QiwIDAQAB"
        val encrypted=Cipher.getInstance("RSA/ECB/PKCS1Padding").run { init(Cipher.ENCRYPT_MODE,KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(public))));doFinal(JSONObject().put("aes",seed).put("uid",c.getValue("userid")).put("token",c.getValue("token")).toString().toByteArray()).hex() }
        val p=params(account).apply { putAll(mapOf("dfid" to "-","part" to "1","platid" to "1","p" to encrypted)) }
        val response=http.request(query("https://userservice.kugou.com/risk/v3/r_register_dev",signed(p,body)),account.cookie,body=body,headers=headers(p),contentType="application/x-www-form-urlencoded")
        val data=runCatching { response.json() }.getOrElse { JSONObject(aes(response.bytes,true).toString(Charsets.UTF_8)) }
        val dfid=data.optJSONObject("data")?.text("dfid").orEmpty()
        if(data.optInt("status")==1 && dfid.matches(Regex("[a-zA-Z0-9_-]{1,128}"))) registered[md5(account.cookie)]=dfid
    }
    private fun song(row:JSONObject):MusicItem? {
        val hash=row.text("hash","FileHash").lowercase();if(!hash.matches(Regex("[a-f0-9]{32}"))) return null
        val full=row.text("name","filename","FileName")
        val name=row.text("songname","SongName").ifBlank { full.substringAfter(" - ",full) }
        val singer=row.text("singername","SingerName").ifBlank { full.substringBefore(" - ","") }
        val duration=row.optLong("timelen").takeIf { it>0 }?.let(::normalizeDurationMs)
        return MusicItem(hash,SourceId("kg"),name,listOf(singer),durationMs=duration,artworkUrl=row.text("cover","pic","imgurl").replace("{size}","240"),sourceExtra=mapOf("hash" to hash,"albumId" to row.text("album_id","AlbumID"),"album_audio_id" to row.text("album_audio_id","MixSongID")))
    }
    companion object {
        // long: 酷狗云歌单通常用毫秒、部分接口用秒；统一为毫秒才能和试听地址时长作同单位比较。
        internal fun normalizeDurationMs(value:Long):Long=when {
            value<=0L -> 0L
            value>1000L -> value
            else -> value*1000L
        }
    }
}
