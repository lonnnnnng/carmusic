package com.lonng.carmusic.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lonng.carmusic.platform.boundedBytes
import com.lonng.carmusic.source.readCancellable
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

private object ArtworkLoader {
    val client=OkHttpClient.Builder().connectTimeout(8,TimeUnit.SECONDS).readTimeout(10,TimeUnit.SECONDS).build()
    val gate=Semaphore(2)
    val cache=object:LruCache<String,Bitmap>(6*1024*1024){override fun sizeOf(key:String,value:Bitmap)=value.allocationByteCount}
    suspend fun load(url:String):Bitmap?=withContext(Dispatchers.IO) {
        cache.get(url)?.let {return@withContext it}
        gate.withPermit {
            val bytes=client.newCall(Request.Builder().url(url).build()).readCancellable { response ->
                check(response.isSuccessful);response.body?.byteStream()?.use {it.boundedBytes(3*1024*1024)} ?: byteArrayOf()
            }
            val bounds=BitmapFactory.Options().apply {inJustDecodeBounds=true}
            BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
            var sample=1
            // long: 即使平台下发超大封面，也按车机实际显示需求解码，避免原图瞬时占用数十 MB。
            while(bounds.outWidth/sample>384 || bounds.outHeight/sample>384)sample*=2
            BitmapFactory.decodeByteArray(bytes,0,bytes.size,BitmapFactory.Options().apply{inSampleSize=sample})?.also {cache.put(url,it)}
        }
    }
}
@Composable
fun Artwork(url:String?,size:Dp,modifier:Modifier=Modifier) {
    var bitmap by remember(url){mutableStateOf<Bitmap?>(null)}
    LaunchedEffect(url) {
        if(!url.isNullOrBlank())try {bitmap=ArtworkLoader.load(url)}catch(e:CancellationException){throw e}catch(_:Exception){}
    }
    Box(modifier.size(size).background(MaterialTheme.colorScheme.surfaceVariant),contentAlignment=Alignment.Center) {
        bitmap?.let {Image(it.asImageBitmap(),null,Modifier.size(size),contentScale=ContentScale.Crop)}
            ?: Icon(Icons.Rounded.MusicNote,null,Modifier.size((size.value/2).coerceAtMost(72f).dp),tint=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
