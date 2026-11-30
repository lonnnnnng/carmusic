package com.lonng.carmusic.playback

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Log
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.json.JSONObject

/** long: 记录事件当时的电源/网络环境，插线恢复后仍能回看断点；字段禁止写入媒体信息及异常 message。 */
object PlaybackDiagnostics {
    private var appContext: Context? = null
    private val records = Channel<String>(256)
    private val writer = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun initialize(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        writer.launch {
            val root = File(context.applicationContext.getExternalFilesDir(null) ?: context.applicationContext.filesDir, "diagnostics")
            root.mkdirs()
            val current = File(root, "playback.log")
            val previous = File(root, "playback.previous.log")
            for (record in records) runCatching {
                if (current.length() > 512 * 1024) {
                    previous.delete()
                    current.renameTo(previous)
                }
                current.appendText(record + "\n")
            }.onFailure { Log.w("YinliuPlayback", "diagnostic_write_failed:${it.javaClass.simpleName}") }
        }
    }

    fun event(name: String, vararg fields: Pair<String, Any?>) {
        val context = appContext ?: return
        val record = JSONObject().apply {
            put("event", name)
            put("wall_ms", System.currentTimeMillis())
            put("elapsed_ms", SystemClock.elapsedRealtime())
            put("pid", Process.myPid())
            fields.forEach { (key, value) -> put(key, value ?: JSONObject.NULL) }
            runCatching {
                val power = context.getSystemService(PowerManager::class.java)
                put("doze", power.isDeviceIdleMode)
                put("interactive", power.isInteractive)
                put("battery_exempt", power.isIgnoringBatteryOptimizations(context.packageName))
                put("power_save", power.isPowerSaveMode)
                val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                put("plugged", (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0)
                val connectivity = context.getSystemService(ConnectivityManager::class.java)
                val capabilities = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
                put("network", when {
                    capabilities == null -> "none"
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
                    else -> "other"
                })
                put("network_validated", capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true)
            }
        }.toString()
        Log.i("YinliuPlayback", record)
        records.trySend(record)
    }

    fun causeTypes(error: Throwable): String {
        val seen = mutableSetOf<Throwable>()
        return generateSequence(error) { it.cause }
            .takeWhile { seen.add(it) }.take(8).joinToString(">") { it.javaClass.simpleName }
    }
}
