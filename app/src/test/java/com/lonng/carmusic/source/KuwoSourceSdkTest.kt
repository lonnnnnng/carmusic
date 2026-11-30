package com.lonng.carmusic.source

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KuwoSourceSdkTest {
    @Test
    fun publicPlaylistDetailUsesPagedWapiResponse() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "application/json")
                .setBody(
                    """{"code":200,"data":{"name":"测试歌单","total":41,"img":"https://img1.kuwo.cn/cover.jpg","info":"公开歌单","userName":"创建者","musicList":[{"musicrid":"MUSIC_12345","name":"测试歌曲","artist":"歌手甲/歌手乙","album":"测试专辑","duration":180}]}}""",
                ),
        )
        server.start()
        try {
            val sdk = KuwoSourceSdk(
                client = OkHttpClient(),
                songListDetailEndpoint = server.url("/api/www/playlist/playListInfo").toString(),
            )

            val result = sdk.getOnlineListMusic("kw_songlist__digest-8__67890", 2, 30)
            val request = server.takeRequest()

            assertEquals("/api/www/playlist/playListInfo", request.requestUrl?.encodedPath)
            assertEquals("67890", request.requestUrl?.queryParameter("pid"))
            assertEquals("2", request.requestUrl?.queryParameter("pn"))
            assertEquals("30", request.requestUrl?.queryParameter("rn"))
            assertEquals("1", request.requestUrl?.queryParameter("httpsStatus"))
            assertEquals("web_www", request.requestUrl?.queryParameter("plat"))
            assertTrue(request.requestUrl?.queryParameter("reqId").orEmpty().isNotBlank())
            assertEquals("https://www.kuwo.cn/", request.getHeader("Referer"))
            assertEquals(2, result.page)
            assertEquals(41, result.total)
            assertEquals(2, result.allPage)
            assertEquals("测试歌单", result.info.title)
            assertEquals("创建者 / 41 songs / 公开歌单", result.info.description)
            assertEquals("https://img1.kuwo.cn/cover.jpg", result.info.artworkUrl)
            assertEquals("12345", result.list.single().id)
            assertEquals("测试歌曲", result.list.single().name)
            assertEquals(listOf("歌手甲", "歌手乙"), result.list.single().singers)
            assertEquals(180_000L, result.list.single().durationMs)
        } finally {
            server.shutdown()
        }
    }
}
