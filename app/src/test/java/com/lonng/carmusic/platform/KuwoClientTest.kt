package com.lonng.carmusic.platform

import com.lonng.carmusic.account.Account
import com.lonng.carmusic.model.SourceId
import com.lonng.carmusic.model.Quality
import com.lonng.carmusic.source.OnlineListInfo
import com.lonng.carmusic.source.OnlineListType
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class KuwoClientTest {
    private val client = KuwoClient(PlatformHttp())
    private val account = Account("kw", "userid=12345; sid=session%2Btoken", deviceId = "car-device")
    private fun playlist(kind: String = "owned", count: Int = 601) = OnlineListInfo(
        "my:101", SourceId("kw"), OnlineListType.SONG_LIST, "歌单", "101",
        sourceExtra = mapOf("kind" to kind, "trackCount" to count.toString()),
    )

    @Test fun identityPreservesEncodedPlusAndRejectsGuestSession() {
        val session = KuwoClient.sessionFromCookies("", account.cookie)
        assertEquals("12345", session.uid)
        assertEquals("session+token", session.sid)
        assertThrows(IllegalStateException::class.java) { KuwoClient.sessionFromCookies("", "userid=0; sid=0") }
    }

    @Test fun validationChecksSessionInsteadOfAssumingPublicDirectoryIsAuthenticated() {
        val url = client.validationUrl(account).toHttpUrl()
        assertEquals("loginserver.kuwo.cn", url.host)
        assertEquals("new_validate_ext", url.queryParameter("type"))
        assertEquals("session+token", url.queryParameter("sid"))
        assertEquals("0", url.queryParameter("dev_id"))
        client.requireValidSession(JSONObject("""{"result":"ok"}"""))
        assertThrows(IllegalStateException::class.java) { client.requireValidSession(JSONObject("""{"plist":[]}""")) }
        val error = assertThrows(IllegalStateException::class.java) {
            client.requireValidSession(JSONObject("""{"result":"fail","reason":"error_user_invalid"}"""))
        }
        assertTrue(error.message.orEmpty().contains("会话已失效"))
    }

    @Test fun ownedRequestsUseNativeSyncWithEmptyLocalSignatureAndServerPaging() {
        val url = client.listUrl(account).toHttpUrl()
        assertEquals("pl3_getuserlists", url.queryParameter("op"))
        assertEquals("1", url.queryParameter("recommend"))
        assertEquals("12345", url.queryParameter("uid"))
        assertEquals("session+token", url.queryParameter("sid"))
        val tracks = client.tracksUrl(playlist(), account, 2).toHttpUrl()
        assertEquals("pl3_getlist", tracks.queryParameter("op"))
        assertEquals("101", tracks.queryParameter("pid"))
        assertEquals("0", tracks.queryParameter("sig"))
        assertEquals("1", tracks.queryParameter("pn"))
        assertNull(tracks.queryParameter("rn"))
        assertNull(tracks.queryParameter("loginUid"))
    }

    @Test fun nativeRequestsCarryKuwoSessionInItsPlatformCookieHeader() {
        val headers = client.nativeHeaders(account)
        assertFalse(headers.containsKey("Cookies"))
        val header = decodeHeader(headers.getValue("encvCookies"))
        assertTrue(header.contains("user=cardevice"))
        assertTrue(header.contains("ct=11"))
        assertTrue(header.contains("cv=12260"))
        assertTrue(header.contains("chid=qq"))
        assertTrue(header.contains("loginUid=12345"))
        assertTrue(header.contains("loginSid=session+token"))
        assertTrue(header.contains("appUid=0"))
    }

    @Test fun previouslyRegisteredAppUidIsReusedForNativeCloudRequests() {
        val registered = account.copy(platformData = mapOf("kuwoAppUid" to "2468"))
        val url = client.listUrl(registered).toHttpUrl()
        assertEquals("2468", url.queryParameter("devid"))
        assertEquals("2468", client.validationUrl(registered).toHttpUrl().queryParameter("dev_id"))
        assertTrue(decodeHeader(client.nativeHeaders(registered).getValue("encvCookies")).contains("appUid=2468"))
    }

    @Test fun nativeCloudRequestsEncodeDeviceFieldsAndKeepSessionUnchanged() {
        val url = client.nativeUrl(client.listUrl(account), account).toHttpUrl()
        assertEquals("CBQFCzoTBwA6", url.queryParameter("user"))
        assertEquals("CBQFCzoTBwA6", url.queryParameter("imei"))
        assertEquals("devid,user,imei", url.queryParameter("jfencv"))
        assertEquals("12345", url.queryParameter("uid"))
        assertEquals("session+token", url.queryParameter("sid"))
    }

    private fun decodeHeader(value: String): String {
        val bytes = java.util.Base64.getDecoder().decode(java.net.URLDecoder.decode(value, "UTF-8"))
        val key = "kuwo_enc_key".toByteArray()
        return ByteArray(bytes.size) { (bytes[it].toInt() xor key[it % key.size].toInt()).toByte() }.toString(Charsets.UTF_8)
    }

    @Test fun likesAreSongCollectionAndHiddenDefaultListsAreFiltered() {
        val root = JSONObject("""{"errcode":0,"plist":[
          {"id":101,"type":"MYFAVORITE","title":"ignored","musicnum":3},
          {"id":102,"type":"GENERAL","title":"驾驶","musicnum":2,"pic":"//img1.kuwo.cn/a.jpg"},
          {"id":103,"type":"MOBI_DEFAULT","hidden":1},
          {"id":104,"type":"RADIO"}, {"id":105,"type":"ORDER"}
        ]}""")
        val lists = client.parsePlaylists(root, 1)
        assertEquals(2, lists.size)
        assertEquals("我喜欢听", lists[0].title)
        assertEquals("喜欢的歌曲 · 3 首", lists[0].description)
        assertEquals("owned", lists[0].sourceExtra["kind"])
        assertEquals("创建的歌单 · 2 首", lists[1].description)
        assertEquals("https://img1.kuwo.cn/a.jpg", lists[1].artworkUrl)
        assertTrue(client.parsePlaylists(root, 2).isEmpty())
    }

    @Test fun collectedPlaylistsUseOffsetAndDifferentTrackEndpoint() {
        val url = client.favoritesUrl(account, 2).toHttpUrl()
        assertEquals("get_like_sl", url.queryParameter("type"))
        assertEquals("30", url.queryParameter("start"))
        assertEquals("30", url.queryParameter("count"))
        assertEquals("12345", url.queryParameter("uid"))
        val list = client.parseFavorites(JSONObject("""{"total":1,"data":[{"id":201,"name":"收藏的公开歌单","total":31}]}""")).single()
        assertEquals("collected", list.sourceExtra["kind"])
        assertEquals("收藏的歌单 · 31 首", list.description)
        val tracks = client.tracksUrl(list, account, 2).toHttpUrl()
        assertEquals("mobilist.kuwo.cn", tracks.host)
        assertEquals("201", tracks.queryParameter("id"))
        assertEquals("collect", tracks.queryParameter("entry"))
        assertEquals("0", tracks.queryParameter("uid"))
        assertEquals("12345", tracks.queryParameter("loginUid"))
        assertEquals("1", tracks.queryParameter("pn"))
        assertEquals("30", tracks.queryParameter("rn"))
    }

    @Test fun ownedTracksHonorServerPageCountInsteadOfAssumingThirtySongsPerPage() {
        val root = JSONObject("""{"errcode":0,"pagenum":3,"songchange":true,"info":{"musiclist":[
          {"id":123,"name":"夜路","artist":"甲/乙","duration":201,"albumpic":"//img1.kuwo.cn/a.jpg"}
        ]}}""")
        val page = client.parseTracks(root, playlist(), 2)
        assertEquals(3, page.allPage)
        assertEquals(601, page.total)
        assertEquals("123", page.list.single().id)
        assertEquals(201000L, page.list.single().durationMs)
        assertEquals(listOf("甲", "乙"), page.list.single().singers)
    }

    @Test fun emptyDeltaIsOnlyEmptySuccessWhenDirectoryAlsoReportsNoSongs() {
        val root = JSONObject("""{"errcode":0,"songchange":0,"pagenum":0}""")
        assertTrue(client.parseTracks(root, playlist(count = 0), 1).list.isEmpty())
        assertThrows(IllegalStateException::class.java) { client.parseTracks(root, playlist(count = 1), 1) }
    }

    @Test fun failedOrMalformedResponsesNeverLookLikeEmptySongLists() {
        for (root in listOf(
            JSONObject("""{"result":"fail","errcode":1000,"info":{"musiclist":[]}}"""),
            JSONObject("""{"result":"ok","errcode":"invalid","plist":[]}"""),
        )) assertThrows(IllegalStateException::class.java) { client.parseTracks(root, playlist(), 1) }
    }

    @Test fun collectedTrackCountComesFromTrackResponseNotFavoriteDirectoryCount() {
        val root = JSONObject("""{"data":{"total":41,"musiclist":[{"rid":123,"name":"夜路","artist":"甲","duration":180}]}}""")
        val page = client.parseTracks(root, playlist("collected"), 1)
        assertEquals(41, page.total)
        assertEquals(2, page.allPage)
        assertEquals("123", page.list.single().id)
    }

    @Test fun standardAacIsPlayableWithoutTreatingItAsHigherQuality() {
        val standard = JSONObject("""{"format":"aac","bitrate":100}""")
        KuwoClient.requirePlaybackQuality(standard, Quality.K128)
        assertThrows(IllegalStateException::class.java) { KuwoClient.requirePlaybackQuality(standard, Quality.K320) }
        assertThrows(IllegalStateException::class.java) { KuwoClient.requirePlaybackQuality(standard, Quality.FLAC) }
        assertThrows(IllegalStateException::class.java) {
            KuwoClient.requirePlaybackQuality(JSONObject("""{"format":"mp3","bitrate":64}"""), Quality.K128)
        }
    }
}
