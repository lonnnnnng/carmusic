package com.lonng.carmusic.ui

import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import com.lonng.carmusic.MusicApplication
import com.lonng.carmusic.account.*
import com.lonng.carmusic.playback.PlaybackSession
import kotlinx.coroutines.*

@Composable
fun LoginDialog(app:MusicApplication,platform:Platform,onDismiss:()->Unit) {
    val context=LocalContext.current
    var qr by remember {mutableStateOf<Bitmap?>(null)}
    var status by remember {mutableStateOf("正在生成二维码…")}
    var retry by remember {mutableIntStateOf(0)}
    var busy by remember {mutableStateOf(true)}
    LaunchedEffect(platform,retry) {
        busy=true;qr=null
        try {
            app.playbackSession.ready.await()
            val kg=if(platform==Platform.KUGOU)app.platforms.kugouLogin.createSession() else null
            val ne=if(platform==Platform.NETEASE)app.platforms.netease.createQr() else null
            val url=kg?.second ?: ne?.url ?: error("该平台请使用网页登录")
            qr=withContext(Dispatchers.Default) {
                val matrix=MultiFormatWriter().encode(url,BarcodeFormat.QR_CODE,320,320)
                Bitmap.createBitmap(320,320,Bitmap.Config.RGB_565).apply {
                    val pixels=IntArray(320*320){i->if(matrix[i%320,i/320])0xff000000.toInt() else 0xffffffff.toInt()}
                    setPixels(pixels,0,320,0,0,320,320)
                }
            }
            status="请用手机${platform.title}扫码并确认"
            repeat(100) {
                delay(1800)
                val cookie=if(kg!=null) {
                    when(val result=app.platforms.kugouLogin.poll(kg.first)) {
                        is KugouQrLogin.PollResult.Authorized -> result.cookie
                        KugouQrLogin.PollResult.Expired -> error("二维码已过期，请刷新")
                        KugouQrLogin.PollResult.Rejected -> error("授权未完成，请刷新二维码")
                        KugouQrLogin.PollResult.Waiting -> null
                    }
                } else {
                    val result=app.platforms.netease.poll(requireNotNull(ne))
                    when(result.code){
                        803->result.cookie
                        802->{status="已扫码，请在手机上确认";null}
                        801->null
                        800->error("二维码已过期，请刷新")
                        else->error("二维码状态异常（${result.code}），请刷新或使用网页登录")
                    }
                }
                if(!cookie.isNullOrBlank()) {
                    status="正在保存账号…"
                    var account=Account(platform.id,cookie,displayName="扫码授权已完成")
                    // long: 先保存已授权凭据；用户关闭页面或资料校验失败不应丢掉刚完成的手机授权。
                    app.playbackSession.saveAccount(account)
                    try {val verified=app.platforms.verify(account);app.accounts.updateVerified(account,verified)}catch(e:CancellationException){throw e}catch(_:Exception){}
                    onDismiss();return@LaunchedEffect
                }
            }
            status="二维码已过期，请刷新"
        }catch(e:CancellationException){throw e}catch(e:Exception){status=PlaybackSession.safeMessage(e)}
        finally {busy=false}
    }
    AlertDialog(onDismissRequest=onDismiss,title={Text("登录${platform.title}")},text={
        Row(horizontalArrangement=Arrangement.spacedBy(24.dp),verticalAlignment=Alignment.CenterVertically) {
            Box(Modifier.size(230.dp),contentAlignment=Alignment.Center){
                qr?.let {Image(it.asImageBitmap(),"${platform.title}登录二维码",Modifier.fillMaxSize())} ?: CircularProgressIndicator()
            }
            Column(Modifier.width(200.dp),verticalArrangement=Arrangement.spacedBy(16.dp)){
                Text(status)
                Text("登录状态仅保存在这台车机",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                if(platform==Platform.NETEASE)OutlinedButton(onClick={context.startActivity(Intent(context,WebLoginActivity::class.java).putExtra("platform",platform.id));onDismiss()}){Text("使用网页登录")}
            }
        }
    },confirmButton={TextButton(onClick={retry++},enabled=!busy){Text("刷新二维码")}},dismissButton={TextButton(onClick=onDismiss){Text("关闭")}})
}
