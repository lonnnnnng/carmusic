package com.lonng.carmusic.platform

import com.lonng.carmusic.account.Account
import com.lonng.carmusic.model.Quality
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class QqPlaylistProtocolTest {
    private val client=QqClient(PlatformHttp())
    private val account=Account("tx","uin=o00123; qqmusic_key=fixture")

    @Test fun personalPlaylistUsesAuthenticatedPublicIdAndPageOffset() {
        val request=client.playlistDetailRequest(account,"987654",2)
        val block=request.getJSONObject("playlist")
        val params=block.getJSONObject("param")
        assertEquals("music.srfDissInfo.DissInfo",block.getString("module"))
        assertEquals("CgiGetDiss",block.getString("method"))
        assertEquals(987654L,params.getLong("disstid"))
        assertEquals(0,params.getInt("dirid"))
        assertEquals(30,params.getInt("song_begin"))
        assertEquals(30,params.getInt("song_num"))
        assertEquals("123",request.getJSONObject("comm").getString("qq"))
        assertEquals("fixture",request.getJSONObject("comm").getString("authst"))
    }

    @Test fun legacyFallbackUsesActualFcgDirectory() {
        val url=client.legacyPlaylistDetailUrl(account,"987654",3).toHttpUrl()
        assertEquals("/qzone/fcg-bin/fcg_ucc_getcdinfo_byids_cp.fcg",url.encodedPath)
        assertEquals("987654",url.queryParameter("disstid"))
        assertEquals("60",url.queryParameter("song_begin"))
    }

    @Test fun detailRejectsDeniedAndMalformedResponsesButAcceptsEmptyPlaylist() {
        val data=JSONObject().put("songlist",JSONArray())
        val result=JSONObject().put("code",0).put("playlist",JSONObject().put("code",0).put("data",data))
        assertSame(data,client.playlistDetailData(result))
        data.put("subcode",4000)
        assertThrows(IllegalStateException::class.java) { client.playlistDetailData(result) }
        data.remove("subcode");data.remove("songlist")
        assertThrows(IllegalStateException::class.java) { client.playlistDetailData(result) }
    }

    @Test fun nestedSongCountAndHasMoreKeepLaterPagesReachable() {
        assertEquals(68,client.playlistTotal(JSONObject().put("dirinfo",JSONObject().put("songnum",68)),1,30))
        assertEquals(61,client.playlistTotal(JSONObject().put("hasmore",1),2,30))
        assertEquals(60,client.playlistTotal(JSONObject().put("hasmore",false),2,30))
        assertEquals(0,client.playlistTotal(JSONObject().put("total_song_num",0),1,0))
    }

    @Test fun legacyPlaylistTypeAndMissingMediaAreReplacedBySameSongDetail() {
        val original=client.song(JSONObject().put("mid","song-mid").put("songtype",13).put("file",JSONObject().put("media_mid","old-media")))!!
        assertEquals("true",original.sourceExtra["qqNeedsDetail"])
        val hydrated=client.hydratePlaybackMusic(original,JSONObject().put("mid","song-mid").put("type",1)
            .put("file",JSONObject().put("media_mid","real-media-mid")))
        val param=client.androidVkeyRequest(account,hydrated,Quality.K128,"UrlGetVkey").getJSONObject("req_1").getJSONObject("param")
        assertEquals("M500real-media-mid.mp3",param.getJSONArray("filename").getString(0))
        assertEquals(0,param.getJSONArray("songtype").getInt(0))
        assertEquals(original.id,hydrated.id)
        assertThrows(IllegalStateException::class.java) { client.hydratePlaybackMusic(original,JSONObject().put("mid","different-song")) }
    }
}
