package com.lonng.carmusic.platform

import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import com.lonng.carmusic.account.Account
import com.lonng.carmusic.model.MusicItem
import com.lonng.carmusic.model.Quality
import com.lonng.carmusic.model.SourceId
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ProtocolTest {
    @Test fun registrationSignatureUsesLiteralKeyNotBase64DecodedKey() {
        assertEquals("AfwKXk83sQ/wAKzoswSsn7/DgRvQ6zfI4O5eOSKnkIA=",NeteaseCrypto.signature("1700000000000","1234567890123456"))
    }
    @Test fun qqVkeyUsesWebProtocolAndAllRealMediaFilenameCandidates() {
        val account=Account("tx","uin=o00123; qqmusic_key=music%2Bticket")
        val music=MusicItem("songMid",SourceId("tx"),"歌曲",emptyList(),sourceExtra=mapOf("songmid" to "songMid","strMediaMid" to "mediaMid"))
        val request=QqClient(PlatformHttp()).vkeyRequest(account,music,Quality.K128,"12345678")
        val comm=request.getJSONObject("comm")
        assertEquals("123",comm.getString("uin"))
        assertEquals(24,comm.getInt("ct"))
        assertEquals(0,comm.getInt("cv"))
        assertEquals("music+ticket",comm.getString("authst"))
        assertEquals("2",comm.getString("tmeLoginType"))
        val vkey=request.getJSONObject("req_1")
        assertEquals("music.vkey.GetVkey",vkey.getString("module"))
        assertEquals("UrlGetVkey",vkey.getString("method"))
        val params=vkey.getJSONObject("param")
        assertEquals("M500mediaMid.mp3",params.getJSONArray("filename").getString(0))
        assertEquals("M500mediaMidmediaMid.mp3",params.getJSONArray("filename").getString(1))
        assertEquals("M500songMidsongMid.mp3",params.getJSONArray("filename").getString(2))
        assertEquals("M500songMid.mp3",params.getJSONArray("filename").getString(3))
        assertEquals("songMid",params.getJSONArray("songmid").getString(0))
        assertEquals("12345678",params.getString("guid"))
        assertEquals(1,params.getInt("xcdn"))
    }
    @Test fun qqEvkeyUsesObservedCgiMethodAndWechatCredentialType() {
        val account=Account("tx","wxuin=123; wxopenid=open-id; qqmusic_key=W_Xmusic-ticket; tmeLoginType=1")
        val music=MusicItem("songMid",SourceId("tx"),"歌曲",emptyList(),sourceExtra=mapOf("songmid" to "songMid","strMediaMid" to "mediaMid"))
        val request=QqClient(PlatformHttp()).vkeyRequest(account,music,Quality.K128,"12345678","GetEVkey" to "CgiGetEVkey")
        val comm=request.getJSONObject("comm")
        val vkey=request.getJSONObject("req_1")
        assertEquals("W_Xmusic-ticket",comm.getString("authst"))
        assertEquals("1",comm.getString("tmeLoginType"))
        assertEquals("music.vkey.GetEVkey",vkey.getString("module"))
        assertEquals("CgiGetEVkey",vkey.getString("method"))
    }
    @Test fun qqWechatWebIdentitySelectsWechatLoginTypeEvenWhenTicketHasNoPrefix() {
        val account=Account("tx","wxuin=123; wxopenid=openid; qqmusic_key=opaque-ticket")
        val music=MusicItem("songMid",SourceId("tx"),"歌曲",emptyList())
        val request=QqClient(PlatformHttp()).vkeyRequest(account,music,Quality.K128,"12345678")
        assertEquals("1",request.getJSONObject("comm").getString("tmeLoginType"))
        assertEquals("123",request.getJSONObject("comm").getString("uin"))
    }
    @Test fun qqStandardVkeySupportsMusicWebCt19Session() {
        val account=Account("tx","uin=o00123; qqmusic_key=music-ticket")
        val music=MusicItem("songMid",SourceId("tx"),"歌曲",emptyList())
        val request=QqClient(PlatformHttp()).vkeyRequest(account,music,Quality.K128,"12345678",commonCt=19)
        assertEquals(19,request.getJSONObject("comm").getInt("ct"))
        assertEquals("music-ticket",request.getJSONObject("comm").getString("authst"))
    }
    @Test fun qqGetVkeyUsesGetTransportEnvelopeAndMediaMidFilename() {
        val account=Account("tx","uin=o00123; skey=csrf-token",deviceId="11111111-2222-3333-4444-555555555555")
        val music=MusicItem("songMid",SourceId("tx"),"歌曲",emptyList(),sourceExtra=mapOf("songmid" to "songMid","strMediaMid" to "mediaMid"))
        val request=QqClient(PlatformHttp()).getVkeyRequest(account,music,Quality.K128,QqClient.stableGuidHex(account),"csrf-token")
        val block=request.getJSONObject("req_0")
        assertEquals("vkey.GetVkeyServer",block.getString("module"))
        assertEquals("CgiGetVkey",block.getString("method"))
        val params=block.getJSONObject("param")
        assertEquals("songMid",params.getJSONArray("songmid").getString(0))
        assertEquals("M500mediaMid.mp3",params.getJSONArray("filename").getString(0))
        assertTrue(params.getString("guid").matches(Regex("[a-f0-9]{32}")))
        assertEquals(QqClient.gtk("csrf-token"),request.getJSONObject("comm").getInt("g_tk"))
    }
    @Test fun qqPlaybackGuidPrefersValidDeviceCookieAndFallsBackSafely() {
        val deviceGuid="0123456789abcdef0123456789ABCDEF"
        val account=Account("tx","uin=o00123; qqmusic_guid=$deviceGuid",deviceId="11111111-2222-3333-4444-555555555555")
        val client=QqClient(PlatformHttp())
        assertEquals(deviceGuid.lowercase(),client.playbackGuid(account))
        val withoutCookie=account.copy(cookie="uin=o00123")
        assertEquals(QqClient.stableGuidHex(withoutCookie),client.playbackGuid(withoutCookie))
    }
    @Test fun qqSocialSkeyIsNotSentAsMusicPlaybackCredential() {
        val account=Account("tx","uin=o00123; p_skey=social-ticket; skey=social-key")
        val music=MusicItem("songMid",SourceId("tx"),"歌曲",emptyList())
        val request=QqClient(PlatformHttp()).vkeyRequest(account,music,Quality.K128,"12345678")
        val comm=request.getJSONObject("comm")
        assertFalse(comm.has("authst"))
        assertFalse(comm.has("tmeLoginType"))
        assertEquals(24,comm.getInt("ct"))
    }
    @Test fun qqDeviceGuidIsStableAcrossCookieRefreshes() {
        val account=Account("tx","uin=o00123",deviceId="11111111-2222-3333-4444-555555555555")
        val refreshed=account.copy(cookie="uin=o00123; qqmusic_key=updated-ticket")
        val guid=QqClient.stableGuid(account)
        assertEquals(guid,QqClient.stableGuid(refreshed))
        assertTrue(guid.matches(Regex("[1-9][0-9]{9}")))
    }
    @Test fun qqGuestCompatibilityRequestUsesStandardDoubleSongMidFilename() {
        val account=Account("tx","uin=o00123; qqmusic_key=music%2Bticket")
        val music=MusicItem("songMid",SourceId("tx"),"歌曲",emptyList(),sourceExtra=mapOf("songmid" to "songMid","strMediaMid" to "mediaMid"))
        val request=QqClient(PlatformHttp()).vkeyRequest(account,music,Quality.K128,"1234567890",guestCompatibility=true)
        val comm=request.getJSONObject("comm")
        val vkey=request.getJSONObject("req_1")
        val params=vkey.getJSONObject("param")
        assertEquals("0",comm.getString("uin"))
        assertFalse(comm.has("g_tk"))
        assertEquals("music.vkey.GetVkey",vkey.getString("module"))
        assertEquals("UrlGetVkey",vkey.getString("method"))
        assertEquals("M500songMidsongMid.mp3",params.getJSONArray("filename").getString(0))
        assertFalse(params.has("xcdn"))
    }
    @Test fun qqPrivateDirectoryUsesAuthenticatedPaginatedMusicuRead() {
        val account=Account("tx","uin=o00123; qm_keyst=music%2Bticket")
        val request=QqClient(PlatformHttp()).privateDirectoryRequest(account,"201",2)
        val playlist=request.getJSONObject("playlist")
        assertEquals("music.srfDissInfo.DissInfo",playlist.getString("module"))
        assertEquals("CgiGetDiss",playlist.getString("method"))
        val params=playlist.getJSONObject("param")
        assertEquals(0,params.getInt("disstid"))
        assertEquals(201,params.getInt("dirid"))
        assertEquals(30,params.getInt("song_begin"))
        assertEquals(30,params.getInt("song_num"))
        assertTrue(params.getBoolean("tag"))
        assertFalse(params.getBoolean("onlysonglist"))
        assertEquals("music+ticket",request.getJSONObject("comm").getString("authst"))
        assertEquals("2",request.getJSONObject("comm").getString("tmeLoginType"))
        assertEquals("123",request.getJSONObject("comm").getString("uid"))
        assertEquals("123",request.getJSONObject("comm").getString("qq"))
        assertEquals("11",request.getJSONObject("comm").getString("ct"))
    }
    @Test fun qqOwnedPlaylistsUseMusicAssetModuleAndNormalizeResponse() {
        val client=QqClient(PlatformHttp())
        val account=Account("tx","uin=o00123; qqmusic_key=music-ticket")
        val request=client.ownedPlaylistsRequest(account)
        val block=request.getJSONObject("music.musicasset.PlaylistBaseRead")
        assertEquals("music.musicasset.PlaylistBaseRead",block.getString("module"))
        assertEquals("GetPlaylistByUin",block.getString("method"))
        assertEquals("123",block.getJSONObject("param").getString("uin"))
        assertEquals("music-ticket",request.getJSONObject("comm").getString("authst"))
        val response=JSONObject().put("code",0).put("music.musicasset.PlaylistBaseRead",JSONObject().put("code",0)
            .put("data",JSONObject().put("v_playlist",JSONArray().put(JSONObject().put("tid",17).put("dirId",201).put("dirName","测试歌单").put("picUrl","https://example.com/cover.jpg")))))
        val parsed=client.ownedPlaylists(response,1).single()
        assertEquals("my:17",parsed.id)
        assertEquals("创建的歌单",parsed.description)
        assertEquals("测试歌单",parsed.title)
    }
    @Test fun qqChoosesIdentityAccordingToLoginType() {
        val client=QqClient(PlatformHttp())
        assertEquals("123",client.uin(Account("tx","uin=o00123; wxuin=456")))
        assertEquals("456",client.uin(Account("tx","uin=o00123; wxuin=456; wxopenid=test")))
    }
    @Test fun kugouDurationNormalizesSecondsAndMillisecondsForPreviewChecks() {
        assertEquals(240_000L,KugouClient.normalizeDurationMs(240))
        assertEquals(240_000L,KugouClient.normalizeDurationMs(240_000))
        assertEquals(0L,KugouClient.normalizeDurationMs(0))
    }
    @Test fun decodingEncryptedGzipChecksContentAndIntegrity() {
        val plain="{\"code\":200,\"data\":[]}".toByteArray()
        val compressed=ByteArrayOutputStream().apply {GZIPOutputStream(this).use {it.write(plain)}}.toByteArray()
        assertEquals(200,NeteaseCrypto.decode(encrypt(compressed)).getInt("code"))
        compressed[compressed.size-8]=(compressed[compressed.size-8].toInt() xor 1).toByte()
        assertThrows(Exception::class.java){NeteaseCrypto.decode(encrypt(compressed))}
    }
    @Test fun oversizedGzipIsRejectedBeforeUnboundedAllocation() {
        val compressed=ByteArrayOutputStream().apply {GZIPOutputStream(this).use {it.write(ByteArray(1024*1024+1))}}.toByteArray()
        assertThrows(IllegalStateException::class.java){NeteaseCrypto.decode(encrypt(compressed))}
    }
    @Test fun cookiesKeepEqualsAndPlusCharacters() {
        assertEquals("a+b==",cookies("token=a+b==; userid=12")["token"])
        assertEquals("a+b=",decoded("a+b%3D"))
    }
    @Test fun qqPrivateDirectoryWithoutPublicIdStillOpens() {
        assertEquals("dir:9",QqClient.personalListId(org.json.JSONObject("{\"dirid\":9}")))
        assertEquals("21",QqClient.personalListId(org.json.JSONObject("{\"dissid\":0,\"tid\":21,\"dirid\":9}")))
        assertNull(QqClient.personalListId(org.json.JSONObject()))
    }
    @Test fun qqLegacyPrivateSongIsNotDropped() {
        val row=org.json.JSONObject().put("type",12).put("data","0012345678|测试歌曲|singer-mid|歌手|album-mid|专辑||230")
        val song=QqClient(PlatformHttp()).song(row)
        assertEquals("0012345678",song?.id)
        assertEquals("测试歌曲",song?.name)
        assertEquals(230000L,song?.durationMs)
    }
    @Test fun qqModernPrivateSongSupportsNestedTrackInfo() {
        val raw=JSONObject().put("track_info",JSONObject().put("mid","song-mid").put("name","测试歌曲")
            .put("singer",JSONArray().put(JSONObject().put("name","测试歌手")))
            .put("album",JSONObject().put("mid","album-mid").put("name","测试专辑"))
            .put("file",JSONObject().put("media_mid","media-mid")).put("interval",230))
        val song=QqClient(PlatformHttp()).song(raw)
        assertEquals("测试歌曲",song?.name)
        assertEquals(listOf("测试歌手"),song?.singers)
        assertEquals("media-mid",song?.sourceExtra?.get("strMediaMid"))
        assertEquals(230000L,song?.durationMs)
    }
    @Test fun xeapiEnvelopeCanBeIndependentlyDecoded() {
        val private=ByteArray(32){(it+1).toByte()};val public=ByteArray(32)
        org.bouncycastle.math.ec.rfc7748.X25519.generatePublicKey(private,0,public,0)
        val encoded=NeteaseCrypto.encode(mapOf("ids" to "[123]","level" to "standard"),NeteaseCrypto.SessionKey("fixture-session","1",public))
        java.io.File("build/xeapi-fixture.json").apply{parentFile.mkdirs()}.writeText(org.json.JSONObject(encoded).put("peerPrivate",java.util.Base64.getEncoder().encodeToString(private)).toString())
        assertTrue(encoded.getValue("C").isNotBlank())
    }
    private fun encrypt(value:ByteArray):ByteArray=Cipher.getInstance("AES/ECB/PKCS5Padding").run {
        init(Cipher.ENCRYPT_MODE,SecretKeySpec("e82ckenh8dichen8".toByteArray(),"AES"));doFinal(value)
    }
}
