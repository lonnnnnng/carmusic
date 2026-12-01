package com.lonng.carmusic.platform

import com.lonng.carmusic.account.Account
import com.lonng.carmusic.model.*
import com.lonng.carmusic.source.*
import java.math.BigInteger
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class QqClient(private val http:PlatformHttp) {
    private var diagnosedAccountAt:Long?=null
    internal fun uin(account:Account):String {
        val c=cookies(account.cookie).mapValues { decoded(it.value) }
        // long: Cookie 可能残留另一渠道的身份，显式登录类型优先，避免 qq 与 authst 来自不同账号。
        val wechat=when(c["tmeLoginType"]) { "1" -> true; "2" -> false; else -> !c["wxopenid"].isNullOrBlank() }
        val value=(if(wechat) c["wxuin"] else c["uin"]) ?: c["p_uin"] ?: ""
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
    suspend fun resolve(requestedMusic:MusicItem,account:Account,quality:Quality):ResolvedMusicUrl {
        val music=playbackMetadata(requestedMusic,account)
        val diagnostics=mutableListOf<String>()
        var failureCodes=emptyList<String>()
        // long: Android 分支使用音乐账号公共头和单个媒体文件名；网页取址参数不能直接替代这一请求模型。
        for(method in listOf("UrlGetVkey","CgiGetDownUrl")) {
            try {
                val result=http.json("https://u.y.qq.com/cgi-bin/musicu.fcg",account.cookie,
                    body=androidVkeyRequest(account,music,quality,method).toString(),
                    headers=mapOf("Referer" to "https://y.qq.com/"))
                val summary=vkeySummary(result,"req_1",vkeyFilenames(music,quality))
                diagnostics += "android/$method $summary"
                extractVkeyUrl(result,listOf(vkeyFilenames(music,quality).first()))?.let {
                    android.util.Log.i("CarMusicProtocol","qq_vkey success=android/$method $summary")
                    return ResolvedMusicUrl(music,it,quality,false,false,"tx")
                }
                failureCodes=(failureCodes+vkeyFailureCodes(result,"req_1")).distinct()
            } catch(e:CancellationException){throw e}
            catch(e:Exception){diagnostics += "android/$method failed=${e.javaClass.simpleName}"}
        }
        // long: 历史网页会话可能只接受 CgiGetEVkey，保留网页协议作为 Android 路径之外的兼容回退。
        listOf("GetEVkey" to "CgiGetEVkey","GetVkey" to "UrlGetVkey").forEach { (method,action) ->
            try {
                val result=http.json("https://u.y.qq.com/cgi-bin/musicu.fcg",account.cookie,
                    body=vkeyRequest(account,music,quality,stableGuid(account),method to action,commonCt=if(method=="GetVkey")19 else 24).toString(),
                    headers=mapOf("Referer" to "https://y.qq.com/","Origin" to "https://y.qq.com"))
                val response=result.optJSONObject("req_1")
                val data=response?.optJSONObject("data")
                val rows=data?.optJSONArray("midurlinfo").objects()
                val names=vkeyFilenames(music,quality)
                // long: 历史网页接口保留候选文件名作为兼容回退；Android 分支优先使用真实 media_mid。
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
        // long: 登录形态诊断仅统计已知凭据字段是否存在及候选是否一致，禁止把票据内容写入日志。
        val credentialFields=listOf("qqmusic_key","qm_keyst","music_key","authst","musickey","musicid","str_musicid","qqmusic_uin","uin","p_uin","wxuin","wxopenid","psrf_qqopenid","psrf_qqaccess_token","psrf_musickey","refresh_key","wxrefresh_token")
            .filter { !accountCookies[it].isNullOrBlank() }
        val ticketVariants=listOf("qqmusic_key","qm_keyst","music_key").mapNotNull { accountCookies[it]?.takeIf(String::isNotBlank) }.distinct().size
        android.util.Log.i("CarMusicProtocol","qq_credentials fields=${credentialFields.joinToString(",")} ticket_variants=$ticketVariants songtype=${songType(music)} distinct_media=${music.sourceExtra["strMediaMid"]!=music.id}")
        android.util.Log.i("CarMusicProtocol","qq_vkey quality=${quality.lxName} music_ticket=${if(ticket.isBlank())"missing" else "present"} login_type=${loginType.ifBlank { "unknown" }} wx_identity=$wxIdentity get_guid_source=$guidSource attempts=${diagnostics.joinToString(";")}")
        val failure=failureCodes.joinToString("/").ifBlank { "unknown" }
        if("104003" in failureCodes && diagnosedAccountAt!=account.savedAt) {
            diagnosedAccountAt=account.savedAt
            // long: 权益诊断不能占满播放解析超时，否则已收到的授权拒绝会被模糊的超时提示覆盖。
            withTimeoutOrNull(1500) { diagnosePlaybackAccount(account) }
        }
        if("104003" in failureCodes) {
            // long: 广告畅听独立于普通会员；按每次失败读取剩余时间，才能识别用户刚在官方 App 完成广告后的变化。
            val freeMode=withTimeoutOrNull(2500) { queryFreeMode(account) }
            val hint=when {
                freeMode==null -> "请核对登录账号及广告畅听状态"
                freeMode.remainingSeconds>0 -> "当前账号有广告畅听时间，但此曲仍未获播放授权"
                else -> "当前会话未查到有效广告畅听时间，请在官方 QQ 音乐确认权益后重试"
            }
            error("QQ 音乐：$hint（104003）")
        }
        error("QQ 音乐未返回播放地址（歌曲码 $failure），可重试或手动换平台")
    }
    private suspend fun playbackMetadata(music:MusicItem,account:Account):MusicItem {
        val media=music.sourceExtra["strMediaMid"].orEmpty()
        // long: 升级前的断点队列可能已保存目录类型 13，缺少新标记时也必须重新校准，避免旧数据持续失败。
        if(music.sourceExtra["qqNeedsDetail"]!="true" && media.isNotBlank() && media!=music.id && songType(music) in setOf(0,1,111,112,113))return music
        // long: 旧个人歌单的 songtype 和管道字段属于目录格式，播放前按同一 MID 补真实媒体文件，不能用歌名搜索替换版本。
        val result=http.json("https://u.y.qq.com/cgi-bin/musicu.fcg",account.cookie,
            body=songDetailRequest(account,music).toString(),headers=mapOf("Referer" to "https://y.qq.com/"))
        val block=result.optJSONObject("detail")
        val row=block?.optJSONObject("data")?.optJSONObject("track_info")
        check(result.optInt("code",-1)==0 && block?.optInt("code",-1)==0 && row!=null) { "QQ 音乐歌曲详情读取失败，请重试" }
        val hydrated=hydratePlaybackMusic(music,row)
        android.util.Log.i("CarMusicProtocol","qq_song_detail matched=true media_present=true pay_play=${row.optJSONObject("pay")?.optInt("pay_play",-1) ?: -1}")
        return hydrated
    }
    internal fun songDetailRequest(account:Account,music:MusicItem):JSONObject = JSONObject().put("comm",authComm(account))
        .put("detail",JSONObject().put("module","music.pf_song_detail_svr").put("method","get_song_detail_yqq")
            .put("param",JSONObject().put("song_mid",music.sourceExtra["songmid"].orEmpty().ifBlank { music.id }).put("song_type",0)))
    internal fun hydratePlaybackMusic(music:MusicItem,row:JSONObject):MusicItem {
        val mid=music.sourceExtra["songmid"].orEmpty().ifBlank { music.id }
        check(row.text("mid","songmid")==mid) { "QQ 音乐歌曲详情不匹配，请刷新歌单" }
        val media=row.optJSONObject("file")?.text("media_mid").orEmpty()
        check(media.isNotBlank()) { "QQ 音乐歌曲缺少媒体信息" }
        return music.copy(sourceExtra=music.sourceExtra+mapOf("strMediaMid" to media,"songtype" to row.optInt("songtype").toString(),"qqNeedsDetail" to "false"))
    }
    private suspend fun diagnosePlaybackAccount(account:Account) {
        try {
            // long: 首次权限拒绝时只读查询账号状态，区分目录可见与会员信息；仅输出白名单状态字段，绝不导出身份与票据。
            val request=JSONObject().put("comm",authComm(account)).put("membership",JSONObject()
                .put("module","VipLogin.VipLoginInter").put("method","vip_login_base").put("param",JSONObject()))
            val result=http.json("https://u.y.qq.com/cgi-bin/musicu.fcg",account.cookie,body=request.toString(),headers=mapOf("Referer" to "https://y.qq.com/"))
            val block=result.optJSONObject("membership")
            val allowed=setOf("vip","HugeVip","yearflag","HugeYearFlag","ExpVip","AdVipFlag","twelve","eight")
            val values=mutableListOf<String>()
            fun visit(node:JSONObject,depth:Int) {
                if(depth>4)return
                node.keys().forEach { key ->
                    if(key in allowed)node.opt(key)?.toString()?.takeIf { it.matches(Regex("[0-9]{1,4}|true|false")) }?.let { values += "$key=$it" }
                    node.optJSONObject(key)?.let { visit(it,depth+1) }
                }
            }
            block?.optJSONObject("data")?.let { visit(it,0) }
            android.util.Log.i("CarMusicProtocol","qq_membership outer=${result.optInt("code",-1)} block=${block?.optInt("code",-1) ?: -1} flags=${values.distinct().joinToString(",")}")
        } catch(e:CancellationException){throw e}
        catch(e:Exception){android.util.Log.i("CarMusicProtocol","qq_membership failed=${e.javaClass.simpleName}")}
    }
    internal data class FreeModeState(val remainingSeconds:Long,val startSeconds:Long,val endSeconds:Long)
    internal fun freeModeRequest(account:Account):JSONObject = JSONObject().put("comm",authComm(account))
        .put("freeMode",JSONObject().put("module","music.stream.TaskFreeListen").put("method","GetFreeModeInfo").put("param",JSONObject()))
    internal fun freeModeState(result:JSONObject):FreeModeState? {
        val block=result.optJSONObject("freeMode") ?: return null
        if(result.optInt("code",-1)!=0 || block.optInt("code",-1)!=0)return null
        val data=block.optJSONObject("data") ?: return null
        // long: 原生广告管理器把 expire 当剩余秒数并做服务端校时；缺字段不能误报为没有权益，也不能按本机时钟重算。
        if(!data.has("expire"))return null
        val remaining=data.optLong("expire",-1).takeIf { it>=0 } ?: return null
        return FreeModeState(remaining,data.optLong("startTs"),data.optLong("endTs"))
    }
    private suspend fun queryFreeMode(account:Account):FreeModeState? {
        return try {
            val result=http.json("https://u.y.qq.com/cgi-bin/musicu.fcg",account.cookie,
                body=freeModeRequest(account).toString(),headers=mapOf("Referer" to "https://y.qq.com/"))
            val block=result.optJSONObject("freeMode");val state=freeModeState(result)
            android.util.Log.i("CarMusicProtocol","qq_free_mode outer=${result.optInt("code",-1)} block=${block?.optInt("code",-1) ?: -1} remaining_seconds=${state?.remainingSeconds ?: -1} valid_interval=${state?.let { it.endSeconds>it.startSeconds && it.startSeconds>0 } ?: false} fields=${block?.optJSONObject("data")?.keys()?.asSequence()?.sorted()?.joinToString(",").orEmpty()}")
            state
        } catch(e:CancellationException){throw e}
        catch(e:Exception){android.util.Log.i("CarMusicProtocol","qq_free_mode failed=${e.javaClass.simpleName}");null}
    }
    internal fun androidVkeyRequest(account:Account,music:MusicItem,quality:Quality,method:String):JSONObject {
        require(method in listOf("UrlGetVkey","CgiGetDownUrl"))
        val guid=playbackGuid(account)
        val params=JSONObject().put("uin",uin(account)).put("guid",guid)
            .put("songmid",JSONArray().put(music.sourceExtra["songmid"].orEmpty().ifBlank { music.id }))
            .put("songtype",JSONArray().put(songType(music)))
            .put("filename",JSONArray().put(vkeyFilenames(music,quality).first()))
            .put("vecPrefix",JSONArray()).put("downloadfrom",0).put("ctx",1).put("biz","")
        val comm=authComm(account).put("uin",uin(account)).put("guid",guid)
        val c=cookies(account.cookie).mapValues { decoded(it.value) }
        // long: 原生公共头按当前登录渠道携带 OAuth 上下文，只复用本次官网登录已有字段，不合成第三方凭据。
        val identityKeys=if(comm.optString("tmeLoginType")=="1") listOf("wxopenid","wxrefresh_token")
            else listOf("psrf_qqopenid","psrf_qqaccess_token","psrf_access_token_expiresAt")
        (identityKeys+"tmeLoginMethod").forEach { key -> c[key]?.takeIf(String::isNotBlank)?.let { comm.put(key,it) } }
        return JSONObject().put("comm",comm)
            .put("req_1",JSONObject().put("module","music.vkey.GetEVkey").put("method",method).put("param",params))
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
            // long: 本人创建/收藏歌单也需要音乐身份公共头；优先使用与私有目录相同的认证详情接口。
            data=try {
                val result=http.json("https://u.y.qq.com/cgi-bin/musicu.fcg",account.cookie,
                    body=playlistDetailRequest(account,info.providerId,page).toString(),headers=mapOf("Referer" to "https://y.qq.com/"))
                playlistDetailData(result).also { android.util.Log.i("CarMusicProtocol","qq_playlist_detail source=musicu page=$page count=${it.optJSONArray("songlist")?.length() ?: 0}") }
            } catch(e:CancellationException){throw e}
            catch(_:Exception) {
                val result=http.json(legacyPlaylistDetailUrl(account,info.providerId,page),account.cookie,headers=mapOf("Referer" to "https://y.qq.com/"))
                check(result.optInt("code",-1)==0 && result.optInt("subcode")==0) { "QQ 音乐歌单详情读取失败" }
                (result.optJSONArray("cdlist")?.optJSONObject(0) ?: error("QQ 音乐歌单详情缺少歌曲列表"))
                    .also { android.util.Log.i("CarMusicProtocol","qq_playlist_detail source=legacy page=$page count=${it.optJSONArray("songlist")?.length() ?: 0}") }
            }
            rows=(data.optJSONArray("songlist") ?: data.optJSONArray("SongList")).objects()
        }
        val total=playlistTotal(data,page,rows.size)
        return OnlineMusicListResult(info,SourceId("tx"),page,30,total,(total+29)/30,rows.mapNotNull(::song))
    }
    internal fun playlistDetailRequest(account:Account,playlistId:String,page:Int):JSONObject {
        val id=playlistId.toLongOrNull()?.takeIf { it>0 } ?: error("QQ 音乐歌单编号无效")
        require(page>0)
        val params=JSONObject().put("disstid",id).put("dirid",0).put("new_format",1).put("enc_host_uin","")
            .put("tag",1).put("userinfo",1).put("onlysonglist",0).put("orderlist",1).put("optype",2)
            .put("is_mobile",1).put("guid",playbackGuid(account)).put("song_begin",(page-1)*30).put("song_num",30)
        return JSONObject().put("comm",authComm(account)).put("playlist",JSONObject().put("module","music.srfDissInfo.DissInfo").put("method","CgiGetDiss").put("param",params))
    }
    internal fun legacyPlaylistDetailUrl(account:Account,playlistId:String,page:Int):String {
        require(page>0 && playlistId.toLongOrNull()?.let { it>0 }==true)
        // long: qzone 旧接口目录是 fcg-bin，误写 fcgi-bin 会在读取歌单之前直接返回 HTTP 404。
        return query("https://c.y.qq.com/qzone/fcg-bin/fcg_ucc_getcdinfo_byids_cp.fcg",mapOf("disstid" to playlistId,"format" to "json","type" to "1","utf8" to "1","onlysong" to "0","new_format" to "1","song_begin" to ((page-1)*30).toString(),"song_num" to "30","loginUin" to uin(account)))
    }
    internal fun playlistDetailData(result:JSONObject):JSONObject {
        val block=result.optJSONObject("playlist");val data=block?.optJSONObject("data")
        check(result.optInt("code",-1)==0 && block?.optInt("code",-1)==0 && data!=null &&
            data.optInt("code")==0 && data.optInt("subcode")==0 && data.optJSONArray("songlist")!=null) { "QQ 音乐歌单详情读取失败" }
        return data
    }
    internal fun playlistTotal(data:JSONObject,page:Int,count:Int):Int {
        val total=listOf("totalsong","total_song_num","TotalSongNum","SongCount","total","songnum")
            .firstNotNullOfOrNull { key -> data.optInt(key,-1).takeIf { it>=0 } }
            ?: data.optJSONObject("dirinfo")?.optInt("songnum",-1)?.takeIf { it>=0 }
            ?: ((page-1)*30+count+if(data.optInt("hasmore")==1 || data.optBoolean("hasmore"))1 else 0)
        return total.coerceAtLeast((page-1)*30+count)
    }
    internal fun vkeyRequest(account:Account,music:MusicItem,quality:Quality,guid:String,moduleMethod:Pair<String,String> = ("GetVkey" to "UrlGetVkey"),guestCompatibility:Boolean=false,commonCt:Int=24):JSONObject {
        val mid=music.sourceExtra["songmid"].orEmpty().ifBlank { music.id }
        val names=if(guestCompatibility)vkeyCompatibilityFilenames(music,quality) else vkeyFilenames(music,quality)
        val requestUin=if(guestCompatibility)"0" else uin(account)
        val params=JSONObject().put("guid",guid).put("songmid",JSONArray(names.map { mid })).put("songtype",JSONArray(names.map { songType(music) }))
            .put("uin",requestUin).put("loginflag",1).put("platform","20").put("filename",JSONArray(names))
        if(!guestCompatibility)params.put("xcdn",1)
        val comm=JSONObject().put("cv",0).put("ct",commonCt).put("format","json").put("uin",requestUin)
        if(!guestCompatibility) {
            val authCookies=cookies(account.cookie).mapValues { decoded(it.value) }
            val (authst,loginType)=musicCredential(authCookies)
            // long: uin 是请求参数身份，音乐鉴权还需要公共头中的 qq 与 authst 成对对应。
            if(authst.isNotBlank())comm.put("qq",requestUin).put("authst",authst).put("tmeLoginType",loginType)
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
        val param=JSONObject().put("guid",guid).put("songmid",JSONArray().put(mid)).put("songtype",JSONArray().put(songType(music)))
            .put("filename",JSONArray().put(filename)).put("uin",id).put("loginflag",1).put("platform","20")
        val comm=JSONObject().put("uin",id).put("format","json").put("ct",24).put("cv",0).put("g_tk",gtk(gtkToken)).put("platform","yqq.json")
        return JSONObject().put("comm",comm).put("req_0",JSONObject().put("module","vkey.GetVkeyServer").put("method","CgiGetVkey").put("param",param))
    }
    internal fun playbackGuid(account:Account):String {
        val saved=cookies(account.cookie).mapValues { decoded(it.value) }["qqmusic_guid"].orEmpty()
        // long: QQ 的设备 GUID 若随官网登录 Cookie 保存则沿用，避免取址票据绑定到另一设备身份。
        return saved.takeIf { it.matches(Regex("[0-9a-fA-F]{32}")) }?.lowercase() ?: stableGuidHex(account)
    }
    internal fun extractVkeyUrl(result:JSONObject,names:List<String>,responseKey:String="req_1"):String? {
        val response=result.optJSONObject(responseKey) ?: return null
        if(result.optInt("code")!=0 || response.optInt("code")!=0) return null
        val data=response.optJSONObject("data") ?: return null
        if(data.has("retcode") && data.optInt("retcode",-1)!=0) return null
        for(entry in data.optJSONArray("midurlinfo").objects()) {
            if(entry.text("filename") !in names || (entry.has("result") && entry.optInt("result",-1)!=0)) continue
            // long: 原生模型的 errtype 是字符串且成功时默认为空，不能把空串转整数失败当成业务拒绝。
            val errorType=entry.text("errtype")
            if(errorType.isNotBlank() && errorType.toIntOrNull()!=0) continue
            // long: 普通播放器只消费明文整曲地址，不能把带解密密钥的音轨或独立试听字段当作成功。
            if(entry.text("ekey").isNotBlank()) continue
            for(key in listOf("wifiurl","flowurl","purl")) {
                val value=entry.text(key)
                if(value.isBlank()) continue
                // long: 服务端可返回省略协议的 CDN 地址，按 HTTPS 补协议；查询参数内的冒号不代表非法协议。
                val direct=(if(value.startsWith("//")) "https:$value" else value).toHttpUrlOrNull()
                if(direct!=null && direct.username.isEmpty() && direct.password.isEmpty()) return direct.toString()
                if(direct!=null || value.startsWith("//")) continue
                // long: 相对地址优先使用响应中的 CDN；旧网页 purl 未提供前缀时才采用历史默认域。
                val prefixes=data.optJSONArray("thirdip").strings()+data.optJSONArray("sip").strings()
                val base=prefixes.firstNotNullOfOrNull { it.toHttpUrlOrNull()?.takeIf { url -> url.username.isEmpty() && url.password.isEmpty() } }
                    ?: if(prefixes.isEmpty() && key=="purl") "https://ws.stream.qqmusic.qq.com/".toHttpUrlOrNull()!! else continue
                base.resolve(value)?.takeIf { it.username.isEmpty() && it.password.isEmpty() }?.let { return it.toString() }
            }
        }
        return null
    }
    internal fun vkeyFailureCodes(result:JSONObject,key:String):List<String> {
        val block=result.optJSONObject(key)
        val data=block?.optJSONObject("data")
        return (listOf(result.optInt("code"),block?.optInt("code") ?: 0,data?.optInt("retcode") ?: 0)+
            data?.optJSONArray("midurlinfo").objects().flatMap { listOf(it.optInt("result"),it.optInt("errtype")) })
            .filter { it!=0 }.distinct().map(Int::toString)
    }
    private fun vkeySummary(result:JSONObject,key:String,names:List<String>):String {
        val block=result.optJSONObject(key);val data=block?.optJSONObject("data")
        val rows=data?.optJSONArray("midurlinfo").objects()
        return "outer=${result.optInt("code")} block=${block?.optInt("code") ?: -1} retcode=${data?.optInt("retcode") ?: -1} rows=${rows.size} wifi=${rows.count { it.text("wifiurl").isNotBlank() }} flow=${rows.count { it.text("flowurl").isNotBlank() }} purl=${rows.count { it.text("purl").isNotBlank() }} filematch=${rows.count { it.text("filename") in names }} ekey=${rows.count { it.text("ekey").isNotBlank() }} absolute=${rows.count { it.text("wifiurl","flowurl","purl").toHttpUrlOrNull()!=null }} network_path=${rows.count { it.text("wifiurl","flowurl","purl").startsWith("//") }} codes=${vkeyFailureCodes(result,key).joinToString("/")}"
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
                if(album.isBlank())null else "https://y.gtimg.cn/music/photo_new/T002R300x300M000$album.jpg",sourceExtra=mapOf("songmid" to mid,"strMediaMid" to mid,"qqNeedsDetail" to "true"))
        }
        val row=raw.optJSONObject("data") ?: raw.optJSONObject("track_info") ?: raw.optJSONObject("songInfo") ?: raw.optJSONObject("songinfo") ?: raw.optJSONObject("song") ?: raw
        val id=row.text("songmid","mid"); if(id.isBlank())return null
        val album=row.optJSONObject("album") ?: JSONObject()
        val albumMid=album.text("mid").ifBlank { row.text("albummid") }
        return MusicItem(id,SourceId("tx"),row.text("songname","title","name"),row.optJSONArray("singer").objects().map { it.text("name") },album.text("name","title").ifBlank { row.text("albumname") },row.optLong("interval")*1000,
            if(albumMid.isBlank())null else "https://y.gtimg.cn/music/photo_new/T002R300x300M000$albumMid.jpg",sourceExtra=mapOf("songmid" to id,
                "songtype" to row.optInt("songtype").toString(),
                // long: 个人目录即使带 file 也可能使用目录 songtype（如 13）；统一补同 MID 的标准详情后再播放。
                "qqNeedsDetail" to "true",
                "strMediaMid" to (row.optJSONObject("file")?.text("media_mid").orEmpty().ifBlank { row.text("strMediaMid","media_mid").ifBlank { id } })))
    }
    companion object {
        private fun songType(music:MusicItem):Int = music.sourceExtra["songtype"]?.toIntOrNull()?.takeIf { it>=0 } ?: 0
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
