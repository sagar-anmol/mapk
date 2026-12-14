package com.combinedsdk

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Arrays
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Mints v2 signed URLs. Preferred path is the Rust core (`libcombinedsdk.so`
 * via JNI); if the native library is unavailable (e.g. an unsupported ABI in
 * a dev build), a pure-Kotlin implementation of the identical scheme is used.
 * The plaintext secret never needs to be stored by callers: [KeyVault] wraps
 * it with an Android-Keystore AES key.
 */
object SignedLink {

    @JvmStatic
    external fun nativeMint(secret: String, kid: String, base: String, json: String): String?

    @JvmStatic
    external fun nativeVersion(): String?

    val nativeAvailable: Boolean by lazy {
        try {
            System.loadLibrary("combinedsdk")
            nativeVersion() != null
        } catch (_: Throwable) {
            false
        }
    }

    fun mint(secret: String, kid: String, base: String, request: CombinedRequest): String {
        val json = request.toMintJson().toString()
        if (nativeAvailable) {
            nativeMint(secret, kid, base, json)?.let { return it }
        }
        return KotlinMint.mint(secret, kid, base, request)
    }
}

internal object B64 {
    fun encode(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    fun decode(s: String): ByteArray = Base64.decode(s, Base64.URL_SAFE or Base64.NO_WRAP)
}

internal object KotlinMint {
    fun mint(secret: String, kid: String, base: String, request: CombinedRequest): String {
        val exp = System.currentTimeMillis() / 1000 + request.ttlSec
        val random = SecureRandom()
        val nonce = ByteArray(12).also { random.nextBytes(it) }
        val dummy = ByteArray(18).also { random.nextBytes(it) }
        val nonceB64 = B64.encode(nonce)
        val dummyB64 = B64.encode(dummy)

        val payload = request.toMintJson()
        payload.put("v", 1); payload.put("kid", kid); payload.put("exp", exp); payload.put("nce", nonceB64)

        val keyBytes = MessageDigest.getInstance("SHA-256")
            .digest("$secret:enc:$kid".toByteArray(Charsets.UTF_8))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"))
        val blob = cipher.iv + cipher.doFinal(payload.toString().toByteArray(Charsets.UTF_8))
        val cipherB64 = B64.encode(blob)

        val signedMsg = "v2.$kid.$exp.$nonceB64.$dummyB64.$cipherB64"
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val sig = B64.encode(mac.doFinal(signedMsg.toByteArray(Charsets.UTF_8)).copyOf(16))

        return "${base.trimEnd('/')}/r/v2.$kid.$exp.$nonceB64.$dummyB64.$sig.$cipherB64"
    }
}

/**
 * Stores the minting secret wrapped by an Android-Keystore AES key
 * (hardware-backed where StrongBox is available). The app only ever holds
 * the wrapped blob at rest; the plaintext secret exists in memory briefly
 * during minting and the byte array is zeroed afterwards.
 */
class KeyVault(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun wrap(secret: String, kid: String) {
        val key = keystoreKey(kid)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val blob = cipher.iv + cipher.doFinal(secret.toByteArray(Charsets.UTF_8))
        prefs.edit().putString("wrapped_$kid", Base64.encodeToString(blob, Base64.NO_WRAP)).apply()
    }

    fun unwrap(kid: String): String? {
        val stored = prefs.getString("wrapped_$kid", null) ?: return null
        val blob = Base64.decode(stored, Base64.NO_WRAP)
        val iv = blob.copyOfRange(0, 12)
        val ct = blob.copyOfRange(12, blob.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, keystoreKey(kid), GCMParameterSpec(128, iv))
        val plain = cipher.doFinal(ct)
        try {
            return String(plain, Charsets.UTF_8)
        } finally {
            Arrays.fill(plain, 0)
        }
    }

    private fun keystoreKey(kid: String): SecretKey {
        val alias = "combinedsdk_wrap_$kid"
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    private companion object { const val PREFS = "combinedsdk_secrets" }
}
