package com.lonng.carmusic.account

import android.annotation.SuppressLint
import android.os.Bundle
import android.webkit.*
import android.net.Uri
import android.view.ViewGroup
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.lonng.carmusic.MusicApplication
import com.lonng.carmusic.playback.PlaybackSession
import kotlinx.coroutines.*

/** long: 官方登录页不注入原生桥；用户完成授权后才读取本应用 WebView 中的 Cookie。 */
class WebLoginActivity:ComponentActivity() {
    private lateinit var web:WebView
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        val platform=Platform.entries.firstOrNull { it.id==intent.getStringExtra("platform") } ?: run {finish();return}
        val app=application as MusicApplication
        val layout=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setBackgroundColor(0xff101215.toInt()) }
        ViewCompat.setOnApplyWindowInsetsListener(layout) { view,insets ->
            val safe=insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(safe.left,safe.top,safe.right,safe.bottom)
            insets
        }
        val toolbar=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL }
        val back=Button(this).apply { text="返回";setOnClickListener{finish()} }
        val status=TextView(this).apply { text="在${platform.title}官网完成登录后，点击保存";setTextColor(0xfff3f4f6.toInt());textSize=16f;setPadding(12,12,12,12) }
        val save=Button(this).apply { text="保存登录" }
        toolbar.addView(back);toolbar.addView(status,LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f));toolbar.addView(save)
        layout.addView(toolbar)
        web=WebView(this).apply {
            settings.javaScriptEnabled=true;settings.domStorageEnabled=true
            settings.allowFileAccess=false;settings.allowContentAccess=false
            settings.mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW
            // long: 酷我官网按桌面宽度排版；保留手势缩放，并按实际可视区调整页面比例以显示完整登录协议区。
            settings.builtInZoomControls=true;settings.displayZoomControls=false
            settings.useWideViewPort=true;settings.loadWithOverviewMode=true
            settings.javaScriptCanOpenWindowsAutomatically=true;settings.setSupportMultipleWindows(false)
            settings.userAgentString="Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
            webChromeClient=WebChromeClient()
            webViewClient=object:WebViewClient(){
                override fun shouldOverrideUrlLoading(view:WebView?,request:WebResourceRequest?):Boolean = request?.url?.scheme !in listOf("https","http")
                override fun onPageFinished(view:WebView?,url:String?) {
                    if(platform==Platform.KUWO) {
                        // long: 官网登录卡片高于手机横屏 WebView；动态视口缩放让协议勾选留在可视区内。
                        view?.post { if(!isFinishing && !isDestroyed)fitKuwoViewport(view) }
                    }
                }
                override fun onReceivedSslError(view:WebView?,handler:SslErrorHandler?,error:android.net.http.SslError?){handler?.cancel();status.text="网站证书校验失败，请检查车机时间或稍后重试"}
            }
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web,true)
        layout.addView(web,LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,0,1f));setContentView(layout)
        // long: WebView 只承载本次授权，已保存账号由加密存储恢复，不沿用网页登录数据库里的旧身份。
        web.post {
            if(!isFinishing && !isDestroyed) {
                CookieManager.getInstance().removeAllCookies { if(!isFinishing && !isDestroyed)web.loadUrl(platform.loginUrl) }
            }
        }
        save.setOnClickListener {
            lifecycleScope.launch {
                save.isEnabled=false
                try {
                    app.playbackSession.ready.await()
                    val cookie=collectCookies(platform)
                    require(cookie.isNotBlank()){ "尚未读取到登录信息，请先在网页完成登录" }
                    if(platform==Platform.NETEASE)require(cookie.split(';').any { it.trim().startsWith("MUSIC_U=") }) { "网易云尚未完成登录" }
                    val old=app.accounts.accounts.value[platform.id]
                    var account=Account(platform.id,cookie,deviceId=old?.deviceId ?: java.util.UUID.randomUUID().toString(),platformData=old?.platformData.orEmpty())
                    status.text="正在核对账号…"
                    var verified=false
                    try {account=withContext(Dispatchers.IO){app.platforms.verify(account)};verified=account.verified}
                    catch(e:CancellationException){throw e}catch(_:Exception){ /* long: 网页凭据候选可以保存，但不能冒充服务端已确认的账号。 */ }
                    app.playbackSession.saveAccount(account)
                    clearPlatformWebCookies(platform)
                    Toast.makeText(this@WebLoginActivity,if(verified)"账号已验证并保存" else "已保存网页登录，平台身份仍待验证",Toast.LENGTH_LONG).show()
                    finish()
                } catch(e:CancellationException){throw e}catch(e:Exception){status.text=PlaybackSession.safeMessage(e);save.isEnabled=true}
            }
        }
    }
    private fun fitKuwoViewport(view:WebView) {
        val density=resources.displayMetrics.density.coerceAtLeast(1f)
        val availableCssHeight=view.height/density
        // long: 酷我登录卡片实测高 540 CSS 像素；只在矮屏缩放，并保留最低字号和用户手势放大空间。
        val scale=(availableCssHeight/540f).coerceIn(0.5f,1f)
        val scaleText=java.lang.String.format(java.util.Locale.US,"%.3f",scale)
        val script="""(function(){var meta=document.querySelector('meta[name="viewport"]');if(!meta){meta=document.createElement('meta');meta.name='viewport';document.head.appendChild(meta);}meta.content='width=device-width, initial-scale=$scaleText, minimum-scale=0.5, maximum-scale=3, user-scalable=yes';})()"""
        view.evaluateJavascript(script,null)
    }
    private fun collectCookies(platform:Platform):String {
        val values=linkedMapOf<String,String>()
        platform.cookieOrigins.asReversed().forEach { origin ->
            CookieManager.getInstance().getCookie(origin).orEmpty().split(';').forEach { raw ->
                val i=raw.indexOf('=');if(i>0)values[raw.substring(0,i).trim()]=raw.substring(i+1).trim()
            }
        }
        return values.entries.joinToString("; "){"${it.key}=${it.value}"}
    }
    override fun onDestroy() {
        if(::web.isInitialized){web.stopLoading();(web.parent as? ViewGroup)?.removeView(web);web.destroy()}
        CookieManager.getInstance().removeAllCookies { CookieManager.getInstance().flush() }
        WebStorage.getInstance().deleteAllData()
        super.onDestroy()
    }
}

fun clearPlatformWebCookies(platform:Platform) {
    val manager=CookieManager.getInstance()
    // long: 本应用只开启一个临时登录 WebView；清整个应用 Cookie 容器才能覆盖父域及多路径 Cookie。
    manager.removeAllCookies { manager.flush() }
    WebStorage.getInstance().deleteAllData()
}
