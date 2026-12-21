package com.combinedsdk.kimotv

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Client for the Render-hosted license / config / update API (`pingermov`).
 *
 * Base URL fails over from the custom domain to the onrender.com host, so a
 * DNS or custom-domain problem does not take out update checks or licensing.
 * All stream extraction stays on-device in [TakilaSdk] (`libtakila.so`).
 */
object TakilaApi {
    private val BASES = listOf(
        "https://highping.247kimo.eu.org",
        "https://takila-api.onrender.com",
        // Enabled once DNS for the fallback domain is live.
        "https://test.hellokimofallbacktesthellohayhere.xyz",
    )
    private const val UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    private const val PREFS = "takila_api"
    private const val KEY_TOKEN = "license_token"
    private const val KEY_LICENSE = "license_key"

    private val executor = Executors.newCachedThreadPool()
    private val main = Handler(Looper.getMainLooper())

    @Volatile private var resolvedBase: String? = null

    data class UpdateInfo(
        val versionCode: Int,
        val versionName: String,
        val url: String?,
        val sha256: String?,
        val mandatory: Boolean,
        val changelog: String,
    )

    private class HttpError(val status: Int, message: String) : Exception("HTTP $status: $message")

    private fun call(
        method: String,
        path: String,
        body: JSONObject? = null,
        timeoutMs: Int = 12_000,
    ): JSONObject {
        val candidateBases = buildList {
            resolvedBase?.let { add(it) }
            addAll(BASES.filter { it != resolvedBase })
        }
        var lastError: Exception? = null
        for (base in candidateBases) {
            try {
                val conn = (URL(base.trimEnd('/') + path).openConnection() as HttpURLConnection).apply {
                    requestMethod = method
                    connectTimeout = 6_000
                    readTimeout = timeoutMs
                    setRequestProperty("User-Agent", UA)
                    setRequestProperty("Accept", "application/json")
                    if (body != null) {
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json")
                    }
                }
                if (body != null) {
                    conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                }
                val status = conn.responseCode
                val stream = if (status in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                conn.disconnect()
                val json = runCatching { JSONObject(text) }.getOrElse { JSONObject() }
                if (status !in 200..299) {
                    throw HttpError(status, json.optString("error").ifBlank { text.take(160) })
                }
                resolvedBase = base
                return json
            } catch (e: Exception) {
                lastError = e
                if (base == resolvedBase) resolvedBase = null
            }
        }
        throw lastError ?: IllegalStateException("API unreachable")
    }

    // ------------------------------------------------------------------ update

    /** Blocking `/v1/update` check against the app's versionCode. */
    fun fetchUpdate(versionCode: Int = BuildConfig.VERSION_CODE): UpdateInfo? {
        val json = try {
            call("GET", "/v1/update?platform=android&version_code=$versionCode")
        } catch (_: Exception) {
            return null
        }
        val latest = json.optJSONObject("latest") ?: return null
        return UpdateInfo(
            versionCode = latest.optInt("version_code", 0),
            versionName = latest.optString("version_name"),
            url = latest.optString("url").trim().takeIf { it.isNotEmpty() },
            sha256 = latest.optString("sha256").trim().takeIf { it.isNotEmpty() },
            mandatory = latest.optBoolean("mandatory", false),
            changelog = latest.optString("changelog"),
        )
    }

    /** Check for an app update in the background and show a dialog when one exists. */
    fun checkUpdateAndPrompt(activity: Activity) {
        executor.execute {
            val update = fetchUpdate() ?: return@execute
            if (update.versionCode <= BuildConfig.VERSION_CODE) return@execute
            main.post {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    showUpdateDialog(activity, update)
                }
            }
        }
    }

    private fun showUpdateDialog(activity: Activity, update: UpdateInfo) {
        val message = buildString {
            append("Version ${update.versionName.ifBlank { update.versionCode.toString() }} is available.")
            if (update.changelog.isNotBlank()) append("\n\n").append(update.changelog)
            if (update.mandatory) append("\n\nThis update is required to keep using the app.")
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle(if (update.mandatory) "Update required" else "Update available")
            .setMessage(message)
            .setCancelable(!update.mandatory)
            .setPositiveButton("Update") { _, _ ->
                val url = update.url
                if (url.isNullOrBlank()) {
                    activity.runOnUiThread {
                        AlertDialog.Builder(activity)
                            .setMessage("No download link is configured yet.")
                            .setPositiveButton(android.R.string.ok, null)
                            .show()
                    }
                } else {
                    runCatching {
                        activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    }
                    if (update.mandatory) activity.finishAffinity()
                }
            }
        if (!update.mandatory) {
            dialog.setNegativeButton("Later", null)
        }
        dialog.show()
    }

    // ----------------------------------------------------------------- license

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun cachedToken(context: Context): String? =
        prefs(context).getString(KEY_TOKEN, null)?.takeIf { it.isNotBlank() }

    fun savedLicenseKey(context: Context): String? =
        prefs(context).getString(KEY_LICENSE, null)?.takeIf { it.isNotBlank() }

    private fun deviceId(context: Context): String {
        val androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        return if (!androidId.isNullOrBlank()) {
            "android-$androidId"
        } else {
            "android-${Build.MODEL}-${Build.FINGERPRINT.hashCode()}"
        }
    }

    /** Activate a license key on this device and cache the signed token. */
    fun activate(context: Context, licenseKey: String, callback: (Result<String>) -> Unit) {
        val app = context.applicationContext
        executor.execute {
            val result = runCatching {
                val body = JSONObject()
                    .put("key", licenseKey.trim())
                    .put("device_id", deviceId(app))
                    .put("app_version", BuildConfig.VERSION_NAME)
                val json = call("POST", "/v1/activate", body)
                val token = json.optString("token").ifBlank { throw IllegalStateException("missing token") }
                prefs(app).edit()
                    .putString(KEY_TOKEN, token)
                    .putString(KEY_LICENSE, licenseKey.trim().uppercase())
                    .apply()
                token
            }
            main.post { callback(result) }
        }
    }

    /** Refresh the cached token; falls back to re-activating the saved key. */
    fun refreshLicense(context: Context, callback: (Result<String>) -> Unit) {
        val app = context.applicationContext
        val token = cachedToken(app)
        val savedKey = savedLicenseKey(app)
        if (token == null) {
            if (savedKey != null) activate(app, savedKey, callback)
            else callback(Result.failure(IllegalStateException("no license activated")))
            return
        }
        executor.execute {
            val result = runCatching {
                val body = JSONObject().put("token", token).put("device_id", deviceId(app))
                val json = call("POST", "/v1/refresh", body)
                val fresh = json.optString("token").ifBlank { throw IllegalStateException("missing token") }
                prefs(app).edit().putString(KEY_TOKEN, fresh).apply()
                fresh
            }
            if (result.isFailure && savedKey != null) {
                activate(app, savedKey, callback)
            } else {
                main.post { callback(result) }
            }
        }
    }

    /** GET /v1/config (feature flags / require_token / latest version hints). */
    fun fetchConfig(): JSONObject? = try {
        call("GET", "/v1/config")
    } catch (_: Exception) {
        null
    }
}
