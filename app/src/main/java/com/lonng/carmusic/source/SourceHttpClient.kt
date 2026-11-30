package com.lonng.carmusic.source

import okhttp3.OkHttpClient
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import java.util.concurrent.TimeUnit

internal fun defaultSourceHttpClient(): OkHttpClient {
    return OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()
}

internal suspend fun <T> Call.readCancellable(transform: (Response) -> T): T = suspendCancellableCoroutine { pending ->
    // long: 取消钩子保持到响应体读取完成；只取消等待响应头无法终止卡在 body.string() 的搜索。
    pending.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) { pending.resumeWithException(e) }
        override fun onResponse(call: Call, response: Response) {
            try {
                val result = response.use { transform(it) }
                pending.resume(result)
            } catch (error: Throwable) { pending.resumeWithException(error) }
        }
    })
}

internal suspend fun <T> OkHttpClient.readSourceBody(
    request: Request,
    failureLabel: String,
    transform: (String) -> T,
): T = newCall(request).readCancellable { response ->
    require(response.isSuccessful) { "$failureLabel: HTTP ${response.code}" }
    transform(response.body?.string().orEmpty())
}
