package com.lonng.carmusic.account

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class Platform(val id: String, val title: String, val loginUrl: String, val cookieOrigins: List<String>) {
    KUWO("kw", "酷我", "https://www.kuwo.cn/", listOf("https://www.kuwo.cn/", "https://mobi.kuwo.cn/mobi.s")),
    NETEASE("wy", "网易云", "https://music.163.com/", listOf("https://music.163.com/", "https://interface3.music.163.com/")),
    KUGOU("kg", "酷狗概念版", "https://h5.kugou.com/", listOf("https://gateway.kugou.com/")),
    QQ("tx", "QQ 音乐", "https://y.qq.com/", listOf("https://y.qq.com/", "https://u.y.qq.com/"));
    companion object { fun of(id: String) = entries.first { it.id == id } }
}

@Serializable
data class Account(
    val platform: String,
    val cookie: String,
    val displayName: String = "已保存登录凭据",
    val userId: String = "",
    val verified: Boolean = false,
    val deviceId: String = java.util.UUID.randomUUID().toString(),
    val savedAt: Long = System.currentTimeMillis(),
    val platformData: Map<String, String> = emptyMap(),
)

/** long: 音乐凭据仅供本机发起平台请求，使用不可导出的 Keystore 密钥保存并关闭系统备份。 */
class AccountStore(context: Context) {
    private val preferences = context.getSharedPreferences("accounts", Context.MODE_PRIVATE)
    private val mutex = Mutex()
    private val mutable = MutableStateFlow<Map<String, Account>>(emptyMap())
    val accounts = mutable.asStateFlow()
    private val json = Json { ignoreUnknownKeys = true }
    suspend fun load() = withContext(Dispatchers.IO) {
        mutex.withLock {
            val restored = Platform.entries.mapNotNull { platform ->
                val value = preferences.getString(platform.id, null) ?: return@mapNotNull null
                runCatching { platform.id to json.decodeFromString<Account>(decrypt(value)) }.getOrNull()
            }.toMap()
            mutable.value = restored
        }
    }
    suspend fun save(account: Account) = withContext(Dispatchers.IO) {
        require(account.cookie.isNotBlank() && account.cookie.length < 65536 && !account.cookie.contains('\n'))
        mutex.withLock {
            check(preferences.edit().putString(account.platform, encrypt(json.encodeToString(account))).commit()) { "登录状态未能保存，请重试" }
            mutable.value = mutable.value + (account.platform to account)
        }
    }
    suspend fun remove(id: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            check(preferences.edit().remove(id).commit()) { "退出登录未能保存，请重试" }
            mutable.value = mutable.value - id
        }
    }
    suspend fun updateVerified(expected:Account,result:Account):Boolean=withContext(Dispatchers.IO) {
        mutex.withLock {
            // long: 验证期间可能退出或切换账号；迟到响应只能更新发起验证时的同一条会话。
            val current=mutable.value[expected.platform]
            if(current?.cookie!=expected.cookie || current.deviceId!=expected.deviceId)return@withLock false
            check(result.platform==expected.platform && result.cookie==expected.cookie)
            val updated=result.copy(platformData=current.platformData+result.platformData)
            check(preferences.edit().putString(updated.platform,encrypt(json.encodeToString(updated))).commit()) { "账号验证结果未能保存" }
            mutable.value=mutable.value+(updated.platform to updated)
            true
        }
    }
    suspend fun updatePlatformData(expected:Account,key:String,value:String):Boolean=withContext(Dispatchers.IO) {
        require(key.matches(Regex("[a-zA-Z0-9_]{1,48}")) && value.length <= 256)
        mutex.withLock {
            val current=mutable.value[expected.platform]
            if(current?.cookie!=expected.cookie || current.deviceId!=expected.deviceId)return@withLock false
            val updated=current.copy(platformData=current.platformData+(key to value))
            check(preferences.edit().putString(updated.platform,encrypt(json.encodeToString(updated))).commit()) { "平台设备信息未能保存" }
            mutable.value=mutable.value+(updated.platform to updated)
            true
        }
    }
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("carmusic.accounts", null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("carmusic.accounts", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    private fun encrypt(text: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.getEncoder().encodeToString(cipher.iv + cipher.doFinal(text.toByteArray()))
    }
    private fun decrypt(value: String): String {
        val bytes = Base64.getDecoder().decode(value)
        require(bytes.size > 28)
        return Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            doFinal(bytes.copyOfRange(12, bytes.size)).toString(Charsets.UTF_8)
        }
    }
}
