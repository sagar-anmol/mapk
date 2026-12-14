package com.combinedsdk

import android.util.Base64
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import org.json.JSONObject

/**
 * Verifies Worker-signed update manifests. Canonical string:
 * `v1|<versionCode>|<minVersionCode>|<kid>|<baseUrl>|<apkUrl>|<exp>`
 * signed with HMAC-SHA256 under the SDK secret; `sig` is base64url.
 */
internal object UpdateChecker {
    fun verify(manifest: JSONObject, secretProvider: () -> String?): Boolean {
        val secret = secretProvider() ?: return false
        val exp = manifest.optLong("exp", 0)
        if (exp < System.currentTimeMillis() / 1000) return false
        val canonical = listOf(
            "v1",
            manifest.optInt("versionCode").toString(),
            manifest.optInt("minVersionCode").toString(),
            manifest.optString("kid"),
            manifest.optString("baseUrl"),
            manifest.optString("apkUrl"),
            exp.toString(),
        ).joinToString("|")
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val expected = mac.doFinal(canonical.toByteArray(Charsets.UTF_8))
        val got = try {
            Base64.decode(manifest.optString("sig"), Base64.URL_SAFE or Base64.NO_WRAP)
        } catch (_: Exception) {
            return false
        }
        return MessageDigest.isEqual(expected, got)
    }
}
