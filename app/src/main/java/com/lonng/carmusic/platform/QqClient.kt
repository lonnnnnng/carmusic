package com.lonng.carmusic.platform

import com.lonng.carmusic.account.Account
import com.lonng.carmusic.model.*
import com.lonng.carmusic.source.*
import java.math.BigInteger
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.CancellationException

class QqClient(private val http:PlatformHttp) {
    internal fun uin(account:Account):String {
        val c=cookies(account.cookie).mapValues { decoded(it.value) }
        val value=(if(!c["wxopenid"].isNullOrBlank()) c["wxuin"] else c["uin"]) ?: c["p_uin"] ?: ""
        val normalized=value.removePrefix("o").trimStart('0')
        check(normalized.matches(Regex("[1-9][0-9]*"))) { "QQ 音乐登录信息不完整，请在官网完成登录" }
        return normalized
    }
    private fun authComm(account:Account):JSONObject {
        val c=cookies(account.cookie).mapValues { decoded(it.value) }
        val (authst,loginType)=musicCredential(c)
        val id=uin(account)
        return JSONObject().put("cv",13_020_508).put("v",13_020_508).put("ct","11").put("tmeAppID","qqmusic")
            .put("format","json").put("inCharset","utf-8").put("outCharset","utf-8").put("uid",id)
            .apply { if(authst.isNotBlank()) put("qq",id).put("authst",authst).put("tmeLoginType",loginType) }
    }
    suspend fun resolve(music:MusicItem,account:Account,quality:Quality):ResolvedMusicUrl {
        val diagnostics=mutableListOf<String>()
        var failureCodes=emptyList<String>()
        // long: 已有可复现实测报告指出 EVkey 必须使用 CgiGetEVkey；先尝试该组合，再回退标准 vkey。
        listOf("GetEVkey" to "CgiGetEVkey","GetVkey" to "UrlGetVkey").forEach { (method,action) ->
            try {
                val result=http.json("https://u.y.qq.com/cgi-bin/musicu.fcg",account.cookie,
                    body=vkeyRequest(account,music,quality,stableGuid(account),method to action,commonCt=if(method=="GetVkey")19 else 24).toString(),
                    headers=mapOf("Referer" to "https://y.qq.com/","Origin" to "https://y.qq.com"))
                val response=result.optJSONObject("req_1")
                val data=response?.optJSONObject("data")
                val rows=data?.optJSONArray("midurlinfo").objects()
                val names=vkeyFilenames(music,quality)
                // long: 歌曲 MID 与 media_mid 在不同结果源中可能单拼或双拼，保留官网客户端使用的全部候选格式。
                extractVkeyUrl(result,names)?.let { return ResolvedMusicUrl(music,it,quality,false,false,"tx") }
                val codes=rows.mapNotNull { row -> row.opt("result")?.toString()?.takeIf(String::isNotBlank) ?: row.opt("code")?.toString()?.takeIf(String::isNotBlank) }.filter { it.toLongOrNull()!=0L }.distinct()
                failureCodes=(failureCodes+codes).distinct()
                // long: 诊断只记录协议名、状态码和行数，不写入 UIN、Cookie、歌曲标识或媒体 URL。
                diagnostics += "$method/$action outer=${result.optInt("code")} block=${response?.optInt("code") ?: -1} rows=${rows.size} urls=${rows.count { it.text("purl").isNotBlank() }} codes=${codes.joinToString("/")}"
            } catch(e:CancellationException){throw e}
            catch(e:Exception){diagnostics += "$method/$action failed=${e.javaClass.simpleName}"}
        }
        try {
            // long: music-lib 的通用 QQ 路径以 uin=0 请求双拼 songmid 文件名，作为网页认证接口外的兼容探测。
            val result=http.json("https://u.y.qq.com/cgi-bin/musicu.fcg",account.cookie,
                body=vkeyRequest(account,music,quality,stableGuid(account),"GetVkey" to "UrlGetVkey",guestCompatibility=true).toString(),
                headers=mapOf("Referer" to "https://y.qq.com/","Origin" to "https://y.qq.com"))
            extractVkeyUrl(result,vkeyCompatibilityFilenames(music,quality))?.let { return ResolvedMusicUrl(music,it,quality,false,false,"tx") }
            val response=result.optJSONObject("req_1")
            val data=response?.optJSONObject("data")
            val rows=data?.optJSONArray("midurlinfo").objects()
            val codes=rows.mapNotNull { it.opt("result")?.toString()?.takeIf(String::isNotBlank) ?: it.opt("code")?.toString()?.takeIf(String::isNotBlank) }.filter { it.toLongOrNull()!=0L }.distinct()
            diagnostics += "compat outer=${result.optInt("code")} block=${response?.optInt("code") ?: -1} rows=${rows.size} urls=${rows.count { it.text("purl").isNotBlank() }} codes=${codes.joinToString("/")}"
            failureCodes=(failureCodes+codes).distinct()
        } catch(e:CancellationException){throw e}
        catch(e:Exception){diagnostics += "compat failed=${e.javaClass.simpleName}"}
        try {
            // long: 独立实现报告 musicu.fcg 的 CgiGetVkey 走 GET 查询串，并使用 req_0 与 media_mid 单文件名。
            val authCookies=cookies(account.cookie).mapValues { decoded(it.value) }
            val gtkToken=authCookies["skey"] ?: authCookies["p_skey"].orEmpty()
            val envelope=getVkeyRequest(account,music,quality,playbackGuid(account),gtkToken)
            val queryValues=mapOf("g_tk" to gtk(gtkToken).toString(),"loginUin" to uin(account),"hostUin" to "0","format" to "json",
                "inCharset" to "utf8","outCharset" to "utf-8","notice" to "0","platform" to "yqq.json","needNewCode" to "0","data" to envelope.toString())
            val result=http.json(query("https://u6.y.qq.com/cgi-bin/musicu.fcg",queryValues),account.cookie,headers=mapOf("Referer" to "https://y.qq.com/"))
            val filename=vkeyFilenames(music,quality).first()
            extractVkeyUrl(result,listOf(filename),"req_0")?.let { return ResolvedMusicUrl(music,it,quality,false,false,"tx") }
            val response=result.optJSONObject("req_0")
            val rows=response?.optJSONObject("data")?.optJSONArray("midurlinfo").objects()
            val codes=rows.mapNotNull { it.opt("result")?.toString()?.takeIf(String::isNotBlank) ?: it.opt("code")?.toString()?.takeIf(String::isNotBlank) }.filter { it.toLongOrNull()!=0L }.distinct()
            diagnostics += "GET/CgiGetVkey outer=${result.optInt("code")} block=${response?.optInt("code") ?: -1} rows=${rows.size} urls=${rows.count { it.text("purl").isNotBlank() }} codes=${codes.joinToString("/")}"
            failureCodes=(failureCodes+codes).distinct()
        } catch(e:CancellationException){throw e}
        catch(e:Exception){diagnostics += "GET/CgiGetVkey failed=${e.javaClass.simpleName}"}
        val accountCookies=cookies(account.cookie).mapValues { decoded(it.value) }
        val (ticket,loginType)=musicCredential(accountCookies)
        val guidSource=if(accountCookies["qqmusic_guid"]?.matches(Regex("[0-9a-fA-F]{32}"))==true)"cookie" else "derived"
        val wxIdentity=if(!accountCookies["wxopenid"].isNullOrBlank() && !accountCookies["wxuin"].isNullOrBlank())"present" else "absent"
        android.util.Log.i("CarMusicProtocol","qq_vkey quality=${quality.lxName} music_ticket=${if(ticket.isBlank())"missing" else "present"} login_type=${loginType.ifBlank { "unknown" }} wx_identity=$wxIdentity get_guid_source=$guidSource attempts=${diagnostics.joinToString(";")}")
        val failure=failureCodes.joinToString("/").ifBlank { "unknown" }
        error("QQ 音乐未返回播放地址（歌曲码 $failure），可重试或手动换平台")
    }
    suspend fun playlists(account:Account,page:Int):List<OnlineListInfo> {
        val id=uin(account)
        val own=try {
            val result=http.json("https://u.y.qq.com/cgi-bin/musicu.fcg",account.cookie,body=ownedPlaylistsRequest(account).toString(),headers=mapOf("Referer" to "https://y.qq.com/"))
            ownedPlaylists(result,page).also { android.util.Log.i("CarMusicProtocol","qq_owned_playlists source=musicasset page=$page count=${it.size}") }
        } catch(e:CancellationException){throw e}
        catch(_:Exception){
            // long: 新版本人歌单模块在部分网页登录会话不可用时，保留旧公开目录接口作为兼容回退。
            val created=http.json(query("https://c.y.qq.com/rsc/fcgi-bin/fcg_user_created_diss",mapOf("hostuin" to id,"sin" to ((page-1)*30).toString(),"size" to "30","format" to "json","inCharset" to "utf8","outCharset" to "utf-8")),account.cookie,headers=mapOf("Referer" to "https://y.qq.com/"))
            check(created.optInt("code")==0) { "QQ 音乐歌单读取失败，请重新登录" }
            created.optJSONObject("data")?.optJSONArray("disslist").objects().mapNotNull { row ->
                val listId=personalListId(row) ?: return@mapNotNull null
                OnlineListInfo("my:$listId",SourceId("tx"),OnlineListType.SONG_LIST,row.text("diss_name","title","dissname"),listId,"创建的歌单",row.text("diss_cover","cover","imgurl"))
            }.also { android.util.Log.i("CarMusicProtocol","qq_owned_playlists source=legacy page=$page count=${it.size}") }
        }
        val favorites=asset(account,"3",page).optJSONObject("data")?.optJSONArray("cdlist").objects().map { row ->
            val listId=row.text("dissid","tid")
            OnlineListInfo("my:$listId",SourceId("tx"),OnlineListType.SONG_LIST,row.text("dissname","diss_name"),listId,"收藏的歌单",row.text("logo","picurl","imgurl"))
        }
        val liked=if(page==1) listOf(OnlineListInfo("my:favorites",SourceId("tx"),OnlineListType.SONG_LIST,"我喜欢的音乐","favorites","QQ 音乐个人收藏")) else emptyList()
        return (liked+own+favorites).distinctBy { it.id }
    }
    suspend fun verify(account:Account):Account {
        asset(account,"1",1)
        return account.copy(userId=uin(account),displayName="QQ 音乐账号",verified=true)
    }
    private suspend fun asset(account:Account,type:String,page:Int):JSONObject {
        val id=uin(account)
        val p=mapOf("format" to "json","inCharset" to "utf8","outCharset" to "utf-8","platform" to "yqq.json","needNewCode" to "0","loginUin" to id,"hostUin" to "0","notice" to "0","g_tk" to "5381","ct" to "20","cid" to "205360956","userid" to id,"sin" to ((page-1)*30).toString(),"ein" to (page*30-1).toString(),"reqtype" to type)
        val result=http.json(query("https://c.y.qq.com/fav/fcgi-bin/fcg_get_profile_order_asset.fcg",p),account.cookie,headers=mapOf("Referer" to "https://y.qq.com/"))
        check(result.optInt("code")==0 && result.optJSONObject("data")!=null) { "QQ 音乐个人收藏读取失败，请重新登录" }
        val data=result.optJSONObject("data") ?: JSONObject()
        android.util.Log.i("CarMusicProtocol","qq_asset reqtype=$type page=$page code=${result.optInt("code")} fields=${data.keys().asSequence().sorted().joinToString(",")} song_count=${data.optJSONArray("songlist")?.length() ?: -1} playlist_count=${data.optJSONArray("cdlist")?.length() ?: -1} total=${data.optInt("totalsong",-1)}")
        return result
    }
    suspend fun tracks(info:OnlineListInfo,account:Account,page:Int):OnlineMusicListResult {
        val data:JSONObject
        val rows:List<JSONObject>
        if(info.providerId=="favorites" || info.providerId.startsWith("dir:")) {
            val directoryId=if(info.providerId=="favorites") "201" else info.providerId.removePrefix("dir:")
            data=privateDirectoryData(account,directoryId,page)
            rows=data.optJSONArray("songlist").objects()
        } else {
            val p=mapOf("disstid" to info.providerId,"format" to "json","type" to "1","utf8" to "1","onlysong" to "0","new_format" to "1","song_begin" to ((page-1)*30).toString(),"song_num" to "30","loginUin" to uin(account))
            val url="https://c.y.qq.com/qzone/fcgi-bin/fcg_ucc_getcdinfo_byids_cp.fcg"
            val result=http.json(query(url,p),account.cookie,headers=mapOf("Referer" to "https://y.qq.com/"))
            check(result.optInt("code")==0) { "QQ 音乐歌单详情读取失败" }
            data=result.optJSONArray("cdlist")?.optJSONObject(0) ?: result.optJSONObject("data") ?: result
            rows=(data.optJSONArray("songlist") ?: data.optJSONArray("SongList")).objects()
        }
        val total=data.optInt("totalsong",data.optInt("total_song_num",data.optInt("TotalSongNum",data.optInt("SongCount",data.optInt("total",(page-1)*30+rows.size)))))
        return OnlineMusicListResult(info,SourceId("tx"),page,30,total,(total+29)/30,rows.mapNotNull(::song))
    }
    internal fun vkeyRequest(account:Account,music:MusicItem,quality:Quality,guid:String,moduleMethod:Pair<String,String> = ("GetVkey" to "UrlGetVkey"),guestCompatibility:Boolean=false,commonCt:Int=24):JSONObject {
        val mid=music.sourceExtra["songmid"].orEmpty().ifBlank { music.id }
        val names=if(guestCompatibility)vkeyCompatibilityFilenames(music,quality) else vkeyFilenames(music,quality)
        val requestUin=if(guestCompatibility)"0" else uin(account)
        val params=JSONObject().put("guid",guid).put("songmid",JSONArray(names.map { mid })).put("songtype",JSONArray(names.map { 0 }))
            .put("uin",requestUin).put("loginflag",1).put("platform","20").put("filename",JSONArray(names))
        if(!guestCompatibility)params.put("xcdn",1)
        val comm=JSONObject().put("cv",0).put("ct",commonCt).put("format","json").put("uin",requestUin)
        if(!guestCompatibility) {
            val authCookies=cookies(account.cookie).mapValues { decoded(it.value) }
            val (authst,loginType)=musicCredential(authCookies)
            if(authst.isNotBlank())comm.put("authst",authst).put("tmeLoginType",loginType)
        }
        return JSONObject().put("comm",comm).put("req_1",JSONObject().put("module","music.vkey.${moduleMethod.first}").put("method",moduleMethod.second).put("param",params))
    }
    private fun musicCredential(cookieValues:Map<String,String>):Pair<String,String> {
        // long: 播放接口使用 QQ 音乐专用 music key；社交登录 skey/access token 不能替代该票据。
        val authst=listOf("qqmusic_key","qm_keyst","music_key").firstNotNullOfOrNull { cookieValues[it]?.takeIf(String::isNotBlank) }.orEmpty()
        val loginType=cookieValues["tmeLoginType"]?.takeIf(String::isNotBlank)
            ?: if(!cookieValues["wxopenid"].isNullOrBlank() && !cookieValues["wxuin"].isNullOrBlank()) "1"
                else if(authst.startsWith("W_X")) "1" else if(authst.isNotBlank()) "2" else ""
        return authst to loginType
    }
    internal fun ownedPlaylistsRequest(account:Account):JSONObject {
        val id=uin(account)
        return JSONObject().put("comm",authComm(account)).put("music.musicasset.PlaylistBaseRead",JSONObject()
            .put("module","music.musicasset.PlaylistBaseRead").put("method","GetPlaylistByUin").put("param",JSONObject().put("uin",id)))
    }
    internal fun ownedPlaylists(result:JSONObject,page:Int):List<OnlineListInfo> {
        val response=result.optJSONObject("music.musicasset.PlaylistBaseRead")
        check((!result.has("code") || result.optInt("code")==0) && response!=null && response.optInt("code")==0) { "QQ 音乐歌单读取失败" }
        val rows=response.optJSONObject("data")?.optJSONArray("v_playlist") ?: error("QQ 音乐歌单格式异常")
        return rows.objects().mapNotNull { row ->
            val listId=personalListId(row) ?: return@mapNotNull null
            OnlineListInfo("my:$listId",SourceId("tx"),OnlineListType.SONG_LIST,row.text("dirName","dissname","title"),listId,"创建的歌单",row.text("picUrl","logo","diss_cover"))
        }.drop((page-1).coerceAtLeast(0)*30).take(30)
    }
    internal fun getVkeyRequest(account:Account,music:MusicItem,quality:Quality,guid:String,gtkToken:String):JSONObject {
        val mid=music.sourceExtra["songmid"].orEmpty().ifBlank { music.id }
        val filename=vkeyFilenames(music,quality).first()
        val id=uin(account)
        val param=JSONObject().put("guid",guid).put("songmid",JSONArray().put(mid)).put("songtype",JSONArray().put(0))
            .put("filename",JSONArray().put(filename)).put("uin",id).put("loginflag",1).put("platform","20")
        val comm=JSONObject().put("uin",id).put("format","json").put("ct",24).put("cv",0).put("g_tk",gtk(gtkToken)).put("platform","yqq.json")
        return JSONObject().put("comm",comm).put("req_0",JSONObject().put("module","vkey.GetVkeyServer").put("method","CgiGetVkey").put("param",param))
    }
    internal fun playbackGuid(account:Account):String {
        val saved=cookies(account.cookie).mapValues { decoded(it.value) }["qqmusic_guid"].orEmpty()
        // long: QQ 的设备 GUID 若随官网登录 Cookie 保存则沿用，避免取址票据绑定到另一设备身份。
        return saved.takeIf { it.matches(Regex("[0-9a-fA-F]{32}")) }?.lowercase() ?: stableGuidHex(account)
    }
    private fun extractVkeyUrl(result:JSONObject,names:List<String>):String? {
        return extractVkeyUrl(result,names,"req_1")
    }
    private fun extractVkeyUrl(result:JSONObject,names:List<String>,responseKey:String):String? {
        val response=result.optJSONObject(responseKey) ?: return null
        if(result.optInt("code")!=0 || response.optInt("code")!=0) return null
        val data=response.optJSONObject("data") ?: return null
        val entry=data.optJSONArray("midurlinfo").objects().firstOrNull {
            it.text("filename") in names && it.text("purl").isNotBlank() && (!it.has("result") || it.optInt("result")==0)
        } ?: return null
        val purl=entry.text("purl")
        val prefix=(data.optJSONArray("thirdip").strings()+data.optJSONArray("sip").strings()).firstOrNull { it.startsWith("http") } ?: "https://ws.stream.qqmusic.qq.com/"
        return if(purl.startsWith("http"))purl else prefix.trimEnd('/')+"/"+purl.trimStart('/')
    }
    internal fun privateDirectoryRequest(account:Account,directoryId:String,page:Int):JSONObject {
        val id=directoryId.toLongOrNull()?.takeIf { it>0 } ?: error("QQ 音乐私有目录编号无效")
        val params=JSONObject().put("disstid",0).put("dirid",id).put("tag",true).put("song_begin",(page-1)*30).put("song_num",30)
            .put("userinfo",true).put("orderlist",true).put("onlysonglist",false)
        return JSONObject().put("comm",authComm(account)).put("playlist",JSONObject().put("module","music.srfDissInfo.DissInfo").put("method","CgiGetDiss").put("param",params))
    }
    private suspend fun privateDirectoryData(account:Account,directoryId:String,page:Int):JSONObject {
        // long: 新版只读目录接口通过官网 musicu.fcg 的 HTTPS 会话读取收藏与私有目录，避开证书失配的旧 plcloud 主机。
        val result=http.json("https://u.y.qq.com/cgi-bin/musicu.fcg",account.cookie,body=privateDirectoryRequest(account,directoryId,page).toString(),headers=mapOf("Referer" to "https://y.qq.com/"))
        val block=result.optJSONObject("playlist");val data=block?.optJSONObject("data")
        val code=when {
            result.has("code") && result.optInt("code")!=0 -> result.optInt("code")
            block?.has("code")==true && block.optInt("code")!=0 -> block.optInt("code")
            data?.has("code")==true && data.optInt("code")!=0 -> data.optInt("code")
            data?.has("subcode")==true && data.optInt("subcode")!=0 -> data.optInt("subcode")
            else -> 0
        }
        // long: 只保留目录读取响应的状态码和字段计数，确认旧目录类型是否受接口支持，不记歌名或个人歌单内容。
        android.util.Log.i("CarMusicProtocol","qq_private_directory outer_code=${result.optInt("code")} block_code=${block?.optInt("code") ?: -1} data_code=${data?.optInt("code") ?: -1} subcode=${data?.optInt("subcode") ?: -1} fields=${data?.keys()?.asSequence()?.sorted()?.joinToString(",").orEmpty()} song_count=${data?.optJSONArray("songlist")?.length() ?: -1}")
        check(code==0 && data?.optJSONArray("songlist")!=null) { "QQ 音乐个人歌单读取失败（歌曲码 $code）" }
        return data
    }
    internal fun song(raw:JSONObject):MusicItem? {
        if(raw.opt("data") is String && raw.optInt("type")%10 in 2..4) {
            val parts=raw.getString("data").split('|')
            fun value(index:Int)=parts.getOrNull(index).orEmpty().trim()
            val mid=value(0);if(mid.isBlank())return null
            val album=value(4)
            return MusicItem(mid,SourceId("tx"),value(1),listOf(value(3)),value(5),(value(7).toLongOrNull() ?: 0)*1000,
                if(album.isBlank())null else "https://y.gtimg.cn/music/photo_new/T002R300x300M000$album.jpg",sourceExtra=mapOf("songmid" to mid,"strMediaMid" to mid))
        }
        val row=raw.optJSONObject("data") ?: raw.optJSONObject("track_info") ?: raw.optJSONObject("songInfo") ?: raw.optJSONObject("songinfo") ?: raw.optJSONObject("song") ?: raw
        val id=row.text("songmid","mid"); if(id.isBlank())return null
        val album=row.optJSONObject("album") ?: JSONObject()
        val albumMid=album.text("mid").ifBlank { row.text("albummid") }
        return MusicItem(id,SourceId("tx"),row.text("songname","title","name"),row.optJSONArray("singer").objects().map { it.text("name") },album.text("name","title").ifBlank { row.text("albumname") },row.optLong("interval")*1000,
            if(albumMid.isBlank())null else "https://y.gtimg.cn/music/photo_new/T002R300x300M000$albumMid.jpg",sourceExtra=mapOf("songmid" to id,"strMediaMid" to (row.optJSONObject("file")?.text("media_mid").orEmpty().ifBlank { row.text("strMediaMid").ifBlank { id } })))
    }
    companion object {
        internal fun vkeyFilenames(music:MusicItem,quality:Quality):List<String> {
            val mid=music.sourceExtra["songmid"].orEmpty().ifBlank { music.id }
            val media=music.sourceExtra["strMediaMid"].orEmpty().ifBlank { music.sourceExtra["media_mid"].orEmpty() }.ifBlank { mid }
            val (prefix,suffix)=when(quality){Quality.K128->"M500" to ".mp3";Quality.K320->"M800" to ".mp3";else->"F000" to ".flac"}
            return listOf(media,media+media,mid+mid,mid).distinct().map { "$prefix$it$suffix" }
        }
        internal fun vkeyCompatibilityFilenames(music:MusicItem,quality:Quality):List<String> {
            val mid=music.sourceExtra["songmid"].orEmpty().ifBlank { music.id }
            val (prefix,suffix)=when(quality){Quality.K128->"M500" to ".mp3";Quality.K320->"M800" to ".mp3";else->"F000" to ".flac"}
            return listOf("$prefix$mid$mid$suffix")
        }
        internal fun stableGuid(account:Account):String {
            // long: QQ 把 GUID 当作设备标识；按已持久化的本机账号设备 ID 派生，更新和重试时保持同一终端身份。
            val digest=MessageDigest.getInstance("SHA-256").digest(account.deviceId.toByteArray())
            return BigInteger(1,digest).mod(BigInteger.valueOf(9_000_000_000L)).add(BigInteger.valueOf(1_000_000_000L)).toString()
        }
        internal fun stableGuidHex(account:Account):String =
            MessageDigest.getInstance("SHA-256").digest(account.deviceId.toByteArray()).hex().take(32)
        internal fun gtk(token:String):Int {
            var hash=5381L
            token.forEach { hash=((hash shl 5)+hash+it.code) and 0xffffffffL }
            return (hash and 0x7fffffff).toInt()
        }
        internal fun personalListId(row:JSONObject):String? {
            for(key in listOf("dissid","tid"))row.text(key).takeIf { it.toLongOrNull()?.let { n->n>0 }==true }?.let { return it }
            return row.text("dirid").takeIf { it.toLongOrNull()?.let { n->n>0 }==true }?.let { "dir:$it" }
        }
    }
}
