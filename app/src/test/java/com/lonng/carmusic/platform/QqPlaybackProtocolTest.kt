package com.lonng.carmusic.platform

import com.lonng.carmusic.account.Account
import com.lonng.carmusic.model.MusicItem
import com.lonng.carmusic.model.Quality
import com.lonng.carmusic.model.SourceId
import com.lonng.carmusic.source.TencentSourceSdk
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class QqPlaybackProtocolTest {
    private val client=QqClient(PlatformHttp())
    private val name="M500media-mid.mp3"
    private val mediaUrl="https://ws.stream.qqmusic.qq.com/$name?vkey=fixture"
    private val account=Account("tx","uin=o00123; qqmusic_key=music%2Bticket")
    private val music=MusicItem("song-mid",SourceId("tx"),"测试歌曲",emptyList(),
        sourceExtra=mapOf("songmid" to "song-mid","strMediaMid" to "media-mid","songtype" to "111"))

    @Test fun androidPlaybackKeepsMusicIdentityAndSongTypeTogether() {
        for(method in listOf("UrlGetVkey","CgiGetDownUrl")) {
            val request=client.androidVkeyRequest(account,music,Quality.K128,method)
            val comm=request.getJSONObject("comm")
            val block=request.getJSONObject("req_1")
            val param=block.getJSONObject("param")
            assertEquals("123",comm.getString("qq"))
            assertEquals("music+ticket",comm.getString("authst"))
            assertEquals("2",comm.getString("tmeLoginType"))
            assertEquals("11",comm.getString("ct"))
            assertEquals(comm.getString("qq"),param.getString("uin"))
            assertEquals(comm.getString("guid"),param.getString("guid"))
            assertEquals("music.vkey.GetEVkey",block.getString("module"))
            assertEquals(method,block.getString("method"))
            assertEquals(listOf("song-mid"),param.getJSONArray("songmid").strings())
            assertEquals(111,param.getJSONArray("songtype").getInt(0))
            assertEquals(listOf(name),param.getJSONArray("filename").strings())
            assertEquals(0,param.getJSONArray("vecPrefix").length())
            assertEquals(1,param.getInt("ctx"))
            assertEquals(0,param.getInt("downloadfrom"))
            assertFalse(param.has("source"))
        }
    }

    @Test fun webFallbackAlsoRetainsSongTypeAndAuthenticatedIdentity() {
        val request=client.vkeyRequest(account,music,Quality.K128,"guid")
        assertEquals("123",request.getJSONObject("comm").getString("qq"))
        val params=request.getJSONObject("req_1").getJSONObject("param")
        assertEquals(params.getJSONArray("filename").length(),params.getJSONArray("songtype").length())
        for(i in 0 until params.getJSONArray("songtype").length()) assertEquals(111,params.getJSONArray("songtype").getInt(i))
        assertEquals(111,client.getVkeyRequest(account,music,Quality.K128,"guid","")
            .getJSONObject("req_0").getJSONObject("param").getJSONArray("songtype").getInt(0))
    }

    @Test fun androidPlaybackCarriesOnlyCurrentChannelOAuthContext() {
        val qq=account.copy(cookie=account.cookie+"; psrf_qqopenid=qq-open; psrf_qqaccess_token=qq-token; wxopenid=stale-wx; wxuin=456; tmeLoginType=2")
        val comm=client.androidVkeyRequest(qq,music,Quality.K128,"UrlGetVkey").getJSONObject("comm")
        assertEquals("qq-open",comm.getString("psrf_qqopenid"))
        assertEquals("qq-token",comm.getString("psrf_qqaccess_token"))
        assertEquals("123",comm.getString("qq"))
        assertFalse(comm.has("wxopenid"))
        val wx=account.copy(cookie="wxuin=456; wxopenid=wx-open; qqmusic_key=W_Xfixture; wxrefresh_token=wx-refresh; psrf_qqopenid=stale-qq")
        val wxComm=client.androidVkeyRequest(wx,music,Quality.K128,"UrlGetVkey").getJSONObject("comm")
        assertEquals("wx-open",wxComm.getString("wxopenid"))
        assertEquals("wx-refresh",wxComm.getString("wxrefresh_token"))
        assertFalse(wxComm.has("psrf_qqopenid"))
    }

    @Test fun androidUrlsAreUsableWithoutWebPurl() {
        for(field in listOf("wifiurl","flowurl")) {
            assertEquals(mediaUrl,client.extractVkeyUrl(response(row().put(field,mediaUrl)),listOf(name)))
        }
        assertEquals(mediaUrl,client.extractVkeyUrl(response(row().put("wifiurl","invalid").put("flowurl",mediaUrl)),listOf(name)))
        assertEquals(mediaUrl,client.extractVkeyUrl(response(row().put("errtype","").put("wifiurl",mediaUrl)),listOf(name)))
        assertEquals(mediaUrl,client.extractVkeyUrl(response(row().put("errtype",JSONObject.NULL).put("wifiurl",mediaUrl)),listOf(name)))
    }

    @Test fun webRelativeUrlStillUsesReturnedCdn() {
        val result=response(row().put("purl","$name?vkey=fixture"))
        result.getJSONObject("req_1").getJSONObject("data").put("sip",JSONArray().put("https://ws.stream.qqmusic.qq.com/"))
        assertEquals(mediaUrl,client.extractVkeyUrl(result,listOf(name)))
    }

    @Test fun protocolRelativeAndRelativeAndroidUrlsKeepServerQuery() {
        assertEquals(mediaUrl,client.extractVkeyUrl(response(row().put("wifiurl",mediaUrl.removePrefix("https:"))),listOf(name)))
        val relative="$name?vkey=fixture&address=::1"
        val result=response(row().put("wifiurl",relative))
        result.getJSONObject("req_1").getJSONObject("data").put("sip",JSONArray().put("https://ws.stream.qqmusic.qq.com/"))
        assertEquals("https://ws.stream.qqmusic.qq.com/$relative",client.extractVkeyUrl(result,listOf(name)))
    }

    @Test fun businessFailuresCannotBecomePlaybackSuccess() {
        for(field in listOf("result","errtype")) {
            val result=response(row().put("wifiurl",mediaUrl).put(field,104003))
            assertNull(client.extractVkeyUrl(result,listOf(name)))
            assertEquals(listOf("104003"),client.vkeyFailureCodes(result,"req_1"))
        }
        val retcode=response(row().put("wifiurl",mediaUrl))
        retcode.getJSONObject("req_1").getJSONObject("data").put("retcode",104003)
        assertNull(client.extractVkeyUrl(retcode,listOf(name)))
        assertNull(client.extractVkeyUrl(response(row().put("wifiurl",mediaUrl)).put("code",1),listOf(name)))
        val blockError=response(row().put("wifiurl",mediaUrl))
        blockError.getJSONObject("req_1").put("code",1)
        assertNull(client.extractVkeyUrl(blockError,listOf(name)))
    }

    @Test fun wrongFileEncryptedAndPreviewOnlyResponsesAreRejected() {
        assertNull(client.extractVkeyUrl(response(row().put("filename","other.mp3").put("wifiurl",mediaUrl)),listOf(name)))
        assertNull(client.extractVkeyUrl(response(row().put("ekey","fixture-key").put("wifiurl",mediaUrl)),listOf(name)))
        assertNull(client.extractVkeyUrl(response(row().put("opi30surl",mediaUrl)),listOf(name)))
        assertNull(client.extractVkeyUrl(response(row().put("wifiurl","file:///private/media.mp3")),listOf(name)))
        val untrustedPrefix=response(row().put("purl",name))
        untrustedPrefix.getJSONObject("req_1").getJSONObject("data").put("sip",JSONArray().put("https://user:password@ws.stream.qqmusic.qq.com/"))
        assertNull(client.extractVkeyUrl(untrustedPrefix,listOf(name)))
    }

    @Test fun searchAndPlaylistMetadataReachPlaybackWithoutLosingMediaIdentity() {
        val sdk=TencentSourceSdk()
        val modern=Json.parseToJsonElement("""{"mid":"song-mid","songtype":111,"type":1,"file":{"media_mid":"media-mid"}}""")
        val flat=Json.parseToJsonElement("""{"songmid":"song-mid","songtype":111,"media_mid":"media-mid"}""")
        val songs=listOf(sdk.parseMusicItem(modern),sdk.parsePlaylistMusicItem(modern),sdk.parsePlaylistMusicItem(flat),
            client.song(JSONObject(flat.toString())),client.song(JSONObject().put("track_info",JSONObject(modern.toString()))))
        for(song in songs) {
            assertNotNull(song)
            val params=client.androidVkeyRequest(account,song!!,Quality.K128,"UrlGetVkey").getJSONObject("req_1").getJSONObject("param")
            assertEquals(name,params.getJSONArray("filename").getString(0))
            assertEquals(111,params.getJSONArray("songtype").getInt(0))
        }
    }

    @Test fun searchResourceTypeIsNotAssumedToBeVkeySongType() {
        val raw="""{"mid":"song-mid","type":1,"file":{"media_mid":"media-mid"}}"""
        val publicSong=TencentSourceSdk().parseMusicItem(Json.parseToJsonElement(raw))!!
        val privateSong=client.song(JSONObject(raw))!!
        assertEquals("0",publicSong.sourceExtra["songtype"])
        assertEquals("0",privateSong.sourceExtra["songtype"])
    }

    private fun row()=JSONObject().put("filename",name).put("result",0).put("errtype",0)
    private fun response(row:JSONObject)=JSONObject().put("code",0).put("req_1",JSONObject().put("code",0)
        .put("data",JSONObject().put("retcode",0).put("midurlinfo",JSONArray().put(row))))
}
