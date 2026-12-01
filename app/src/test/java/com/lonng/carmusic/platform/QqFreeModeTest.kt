package com.lonng.carmusic.platform

import com.lonng.carmusic.account.Account
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class QqFreeModeTest {
    private val client=QqClient(PlatformHttp())

    @Test fun queryOnlyReadsFreeModeWithMusicIdentity() {
        val request=client.freeModeRequest(Account("tx","uin=o00123; qqmusic_key=fixture"))
        val block=request.getJSONObject("freeMode")
        assertEquals("music.stream.TaskFreeListen",block.getString("module"))
        assertEquals("GetFreeModeInfo",block.getString("method"))
        assertEquals(0,block.getJSONObject("param").length())
        assertEquals("123",request.getJSONObject("comm").getString("qq"))
        assertEquals("fixture",request.getJSONObject("comm").getString("authst"))
    }

    @Test fun positiveExpireIsRemainingSecondsRatherThanExpiredFlag() {
        val result=response(JSONObject().put("expire",1790).put("startTs",1000).put("endTs",2800))
        val state=client.freeModeState(result)!!
        assertEquals(1790L,state.remainingSeconds)
        assertEquals(1000L,state.startSeconds)
        assertEquals(2800L,state.endSeconds)
        assertEquals(0L,client.freeModeState(response(JSONObject().put("expire",0)))!!.remainingSeconds)
    }

    @Test fun missingOrRejectedStateIsUnknownNotExpired() {
        assertNull(client.freeModeState(response(JSONObject())))
        assertNull(client.freeModeState(response(JSONObject().put("expire",-1))))
        assertNull(client.freeModeState(response(JSONObject().put("expire","invalid"))))
        assertNull(client.freeModeState(response(JSONObject().put("expire",100)).put("code",1000)))
        val denied=response(JSONObject().put("expire",100))
        denied.getJSONObject("freeMode").put("code",1000)
        assertNull(client.freeModeState(denied))
    }

    private fun response(data:JSONObject)=JSONObject().put("code",0)
        .put("freeMode",JSONObject().put("code",0).put("data",data))
}
