package com.lonng.carmusic.platform

import java.math.BigInteger
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.zip.GZIPInputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.bouncycastle.math.ec.rfc7748.X25519
import org.json.JSONObject

/** long: 将已验证源的 XEAPI 协议移到原生；静态协议常量不是用户密钥，账号会话另行隔离。 */
internal object NeteaseCrypto {
    private val random = SecureRandom()
    private val staticKey = "ab1d5a430f6bb04a3f01e81ddd72bd916d5ce591248ac128714806d7f8fb1b84".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private val signKey = "mUHCwVNWJbunMqAHf5MImuirT6plvs6VSFW62MGHstFQxhBGdEoIhLItH3djc4+FB/OKty3+lL2rGeoFBpVe5g==".toByteArray()
    fun randomBytes(n: Int) = ByteArray(n).also(random::nextBytes)
    fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
    private fun mac(key: ByteArray, bytes: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key,"HmacSHA256")); doFinal(bytes) }
    private fun aes(bytes: ByteArray, key: ByteArray, decrypt: Boolean = false): ByteArray = Cipher.getInstance("AES/ECB/PKCS5Padding").run {
        init(if (decrypt) Cipher.DECRYPT_MODE else Cipher.ENCRYPT_MODE, SecretKeySpec(key,"AES")); doFinal(bytes)
    }
    fun signature(timestamp: String, nonce: String) = b64(mac(signKey,(timestamp+nonce).toByteArray()))
    data class SessionKey(val sk: String, val version: String, val publicKey: ByteArray)
    fun registration(result: JSONObject, nonce: String): SessionKey {
        check(result.optInt("code") == 200) { "网易云密钥登记失败" }
        val data = result.getJSONObject("data")
        check(MessageDigest.isEqual(data.getString("signature").toByteArray(), signature(data.get("timestamp").toString(),nonce).toByteArray())) { "网易云密钥校验失败" }
        val key = JSONObject(aes(Base64.getDecoder().decode(data.getString("encryptedData")),staticKey,true).toString(Charsets.UTF_8))
        val public = Base64.getDecoder().decode(key.getString("publicKey"))
        require(public.size == 32 && key.getString("sk").isNotBlank())
        return SessionKey(key.getString("sk"),key.get("version").toString(),public)
    }
    fun encode(data: Map<String,String>, state: SessionKey): Map<String,String> {
        val dynamic = randomBytes(16); val mask = randomBytes(16)
        val form = data.entries.joinToString("&") { URLEncoder.encode(it.key,"UTF-8")+"="+URLEncoder.encode(it.value,"UTF-8") }
        val inner = aes(JSONObject().put("content",form).put("queryString","e_r=true").toString().toByteArray(),staticKey)
        val xored = ByteArray(inner.size) { (inner[it].toInt() xor mask[it and 15].toInt()).toByte() }
        val rotate = (mask[0].toInt() and 15) % inner.size
        val c = aes(mask + xored.copyOfRange(rotate,xored.size) + xored.copyOfRange(0,rotate),dynamic)
        val secret = randomBytes(32); val public = ByteArray(32); val shared = ByteArray(32)
        X25519.generatePublicKey(secret,0,public,0)
        check(X25519.calculateAgreement(secret,0,state.publicKey,0,shared,0)) { "网易云密钥协商失败" }
        val derived = mac(mac(ByteArray(32),shared),public+byteArrayOf(1)).copyOf(16)
        val iv = randomBytes(12)
        val sealed = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(derived,"AES"), GCMParameterSpec(128,iv))
            doFinal((b64(dynamic)+"|android|"+state.sk).toByteArray())
        }
        secret.fill(0); shared.fill(0); derived.fill(0); dynamic.fill(0)
        return mapOf("C" to Base64.getUrlEncoder().withoutPadding().encodeToString(c),"S" to b64(public+iv+sealed),"R" to b64(aes((state.version+"|").toByteArray(),staticKey)))
    }
    fun decode(bytes: ByteArray): JSONObject {
        require(bytes.isNotEmpty() && bytes.size <= 512*1024 && bytes.size % 16 == 0) { "网易云响应不完整" }
        val plain = aes(bytes,"e82ckenh8dichen8".toByteArray(),true)
        // long: 限制解压后大小；GZIPInputStream 同时核验 CRC，防止损坏响应或异常内存分配。
        val decoded = if (plain.size > 2 && plain[0] == 0x1f.toByte() && plain[1] == 0x8b.toByte()) GZIPInputStream(plain.inputStream()).use { it.boundedBytes(1024*1024) } else plain
        return JSONObject(decoded.toString(Charsets.UTF_8))
    }
    fun weapi(data: JSONObject): Map<String,String> {
        val alphabet="abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
        val secret=String(CharArray(16){alphabet[random.nextInt(alphabet.length)]})
        fun encrypt(value:String,key:String)=Cipher.getInstance("AES/CBC/PKCS5Padding").run {
            init(Cipher.ENCRYPT_MODE,SecretKeySpec(key.toByteArray(),"AES"),IvParameterSpec("0102030405060708".toByteArray())); b64(doFinal(value.toByteArray()))
        }
        val modulus=BigInteger("00e0b509f6259df8642dbc35662901477df22677ec152b5ff68ace615bb7b725152b3ab17a876aea8a5aa76d2e417629ec4ee341f56135fccf695280104e0312ecbda92557c93870114af6c9d05c4f7f0c3685b7a46bee255932575cce10b424d813cfe4875d3e82047b97ddef52741d546b8e289dc6935b3ece0462db0a22b8e7",16)
        return mapOf("params" to encrypt(encrypt(data.toString(),"0CoJUm6Qyw8W8jud"),secret),"encSecKey" to BigInteger(1,secret.reversed().toByteArray()).modPow(BigInteger.valueOf(65537),modulus).toString(16).padStart(256,'0'))
    }
    fun eapi(path:String,data:JSONObject):Map<String,String> {
        val plain=data.toString()
        val digest=md5("nobody"+path+"use"+plain+"md5forencrypt")
        return mapOf("params" to aes((path+"-36cd479b6b5-"+plain+"-36cd479b6b5-"+digest).toByteArray(),"e82ckenh8dichen8".toByteArray()).hex())
    }
}
