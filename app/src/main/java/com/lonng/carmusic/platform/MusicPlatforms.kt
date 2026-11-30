package com.lonng.carmusic.platform

import com.lonng.carmusic.account.*
import com.lonng.carmusic.model.*
import com.lonng.carmusic.resolver.MusicResolver
import com.lonng.carmusic.source.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** long: 固定四平台内置协议；检索失败只影响对应平台，账号取址不自动替换歌曲来源。 */
class MusicPlatforms(val accounts:AccountStore):MusicResolver {
    private val http=PlatformHttp()
    val kuwo=KuwoClient(http) { account, appUid ->
        if (accounts.accounts.value[account.platform]?.cookie == account.cookie) {
            accounts.updatePlatformData(account,"kuwoAppUid",appUid)
        } else true
    }
    val netease=NeteaseClient(http)
    val kugou=KugouClient(http)
    val qq=QqClient(http)
    val kugouLogin=KugouQrLogin()
    private val catalogs:Map<String,SourceSdk> = listOf(KuwoSourceSdk(),NeteaseSourceSdk(),KugouSourceSdk(),TencentSourceSdk()).associateBy { it.source.value }
    data class Search(val songs:List<MusicItem>,val errors:List<String>,val hasMore:Boolean)
    suspend fun search(keyword:String,platform:String?,page:Int):Search=coroutineScope {
        val gate=Semaphore(2)
        val results=catalogs.filterKeys { platform==null || it==platform }.map { (id,sdk) -> async {
            gate.withPermit {
                try { Triple(id,sdk.searchMusic(keyword,page,30),null) }
                catch(e:CancellationException){throw e}
                catch(_:Exception){Triple(id,null,"${Platform.of(id).title}搜索失败，请稍后重试")}
            }
        } }.awaitAll()
        Search(results.flatMap { it.second?.list.orEmpty() },results.mapNotNull { it.third },results.any { it.second?.let { result->result.page<result.allPage }==true })
    }
    suspend fun lists(id:String,type:OnlineListType)=catalogs.getValue(id).getOnlineLists(type)
    suspend fun tracks(info:OnlineListInfo,page:Int):OnlineMusicListResult {
        if(info.id.startsWith("my:")) {
            val account=requireAccount(info.source.value)
            return when(info.source.value){"kw"->kuwo.tracks(info,account,page);"wy"->netease.tracks(info,account,page);"kg"->kugou.tracks(info,account,page);"tx"->qq.tracks(info,account,page);else->error("不支持该平台个人歌单")}
        }
        return catalogs.getValue(info.source.value).getOnlineListMusic(info.id,page,30)
    }
    suspend fun personal(id:String,page:Int):List<OnlineListInfo> {
        val account=requireAccount(id)
        return when(id){"kw"->kuwo.playlists(account,page);"wy"->netease.playlists(account,page);"kg"->kugou.playlists(account,page);"tx"->qq.playlists(account,page);else->error("不支持该平台个人歌单")}
    }
    suspend fun verify(account:Account):Account=when(account.platform){"kw"->kuwo.account(account);"wy"->netease.account(account);"kg"->kugou.account(account);"tx"->qq.verify(account);else->account.copy(displayName="已保存网页登录",verified=false)}
    suspend fun lyric(music:MusicItem):String?=catalogs.getValue(music.source.value).getLyric(music)
    private fun requireAccount(id:String)=accounts.accounts.value[id] ?: error("请先登录${Platform.of(id).title}")
    override suspend fun resolve(music:MusicItem,preferredQuality:Quality,refresh:Boolean,allowToggleSource:Boolean):ResolvedMusicUrl = withContext(Dispatchers.IO) {
        val account=requireAccount(music.source.value)
        val result=when(music.source.value){
            "wy"->netease.resolve(music,account,preferredQuality)
            "kg"->kugou.resolve(music,account)
            "tx"->qq.resolve(music,account,preferredQuality)
            "kw"->kuwo(music,account,preferredQuality)
            else->error("不支持该音乐平台")
        }
        // long: 退出或切换账号后，旧网络请求即使迟到也不能继续使用旧账号地址。
        check(accounts.accounts.value[music.source.value]?.cookie==account.cookie) { "账号已变更，请重新播放" }
        result
    }
    private suspend fun kuwo(music:MusicItem,account:Account,quality:Quality):ResolvedMusicUrl {
        val format=if(quality==Quality.K128) "128kmp3" else if(quality==Quality.K320) "320kmp3" else "flac"
        val result=http.json(query("https://mobi.kuwo.cn/mobi.s",mapOf("f" to "web","source" to "kwplayercar_ar_6.0.0.9_B_jiakong_vh.apk","from" to "PC","type" to "convert_url_with_sign","br" to format,"rid" to (music.sourceExtra["songmid"] ?: music.id).removePrefix("MUSIC_"),"user" to "C_APK_guanwang_${System.currentTimeMillis()}314159")),account.cookie)
        val data=result.optJSONObject("data") ?: result
        val url=data.text("url");check(url.startsWith("http")) { "酷我没有返回播放地址，请检查账号后重试" }
        val actual=data.text("format").lowercase()
        android.util.Log.i("CarMusicProtocol", "kuwo_media requested=$format format=${actual.takeIf { it.matches(Regex("[a-z0-9_]{1,24}")) } ?: "other"} bitrate=${data.optInt("bitrate")} fields=${data.keys().asSequence().sorted().joinToString(",")}")
        KuwoClient.requirePlaybackQuality(data,quality)
        return ResolvedMusicUrl(music,url,quality,false,false,"kw")
    }
}
