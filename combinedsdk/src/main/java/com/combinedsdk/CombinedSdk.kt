package com.combinedsdk

import android.content.Context
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import org.json.JSONObject

/** Callback for streaming combined events. */
interface StreamListener {
    fun onEvent(event: StreamEvent)
    fun onError(e: Exception) {}
}

/** One NDJSON event from a streaming combined call. */
class StreamEvent(val raw: JSONObject) {
    val event: String get() = raw.optString("event")
    val source: String get() = raw.optString("source")
    val provider: String get() = raw.optString("provider")
    val ok: Boolean get() = raw.optBoolean("ok", true)
    val streams: List<CombinedSource> get() =
        raw.optJSONArray("streams")?.let { a -> List(a.length()) { i -> JsonParse.source(a.optJSONObject(i) ?: JSONObject()) } } ?: emptyList()
    val best: CombinedSource? get() = raw.optJSONObject("best")?.let { JsonParse.source(it) }
    val subtitles: List<SubtitleRef> get() = JsonParse.subtitles(raw.optJSONArray("subtitles"))
    val error: String? get() = raw.optString("error").takeIf { it.isNotEmpty() }
}

sealed class UpdateState {
    data class UpToDate(val manifest: JSONObject) : UpdateState()
    data class UpdateAvailable(val manifest: JSONObject, val apkUrl: String?) : UpdateState()
    data class ForceUpdate(val manifest: JSONObject, val apkUrl: String?) : UpdateState()
    data class Failed(val error: Exception) : UpdateState()
}

interface UpdateListener { fun onUpdate(state: UpdateState) }

/**
 * Entry point. Create once per app:
 *
 * ```kotlin
 * val sdk = CombinedSdk.create(context, SdkConfig(secret = "…", kid = "k1"))
 * val data = sdk.fetchCombinedSync(CombinedRequest.movie(299536) { copy(verify = true, expand = true) })
 * val player = CombinedPlayer(context); player.play(data.best!!)
 * ```
 */
class CombinedSdk private constructor(
    private val config: SdkConfig,
    private val vault: KeyVault,
) {
    private val executor = Executors.newCachedThreadPool()

    fun makeUrl(request: CombinedRequest): String {
        val secret = vault.unwrap(config.kid) ?: config.secret
        return SignedLink.mint(secret, config.kid, config.baseUrl, request)
    }

    /** Blocking buffered call (run off the main thread). */
    fun fetchCombinedSync(request: CombinedRequest): CombinedResult {
        val url = makeUrl(request.copy(stream = false))
        val (status, text) = httpGet(url)
        val json = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
        if (status !in 200..299) throw CombinedException(status, json.optString("error").ifEmpty { text.take(160) })
        return JsonParse.combined(json)
    }

    /** Async buffered call. */
    fun fetchCombined(request: CombinedRequest, callback: (Result<CombinedResult>) -> Unit) {
        executor.execute {
            try { callback(Result.success(fetchCombinedSync(request))) }
            catch (e: Exception) { callback(Result.failure(e)) }
        }
    }

    /** Streaming call: events arrive as each provider finishes. */
    fun streamCombined(request: CombinedRequest, listener: StreamListener) {
        executor.execute {
            try {
                val url = makeUrl(request.copy(stream = true))
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    setRequestProperty("Accept", "application/x-ndjson")
                    connectTimeout = 15_000; readTimeout = 0 // streams may run long
                }
                val reader = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8))
                reader.forEachLine { line ->
                    if (line.isNotBlank()) listener.onEvent(StreamEvent(JSONObject(line)))
                }
                conn.disconnect()
            } catch (e: Exception) {
                listener.onError(e)
            }
        }
    }

    /** Check the signed update manifest (see /sdk/manifest on the Worker). */
    fun checkForUpdate(listener: UpdateListener) {
        executor.execute {
            try {
                val (status, text) = httpGet("${config.baseUrl.trimEnd('/')}/sdk/manifest")
                val manifest = JSONObject(text)
                if (status !in 200..299 || !UpdateChecker.verify(manifest) { vault.unwrap(config.kid) ?: config.secret }) {
                    listener.onUpdate(UpdateState.Failed(CombinedException(status, "bad manifest signature")))
                    return@execute
                }
                val current = BuildConfig.VERSION_CODE_VALUE
                val min = manifest.optInt("minVersionCode", 1)
                val latest = manifest.optInt("versionCode", current)
                val apkUrl = manifest.optString("apkUrl").takeIf { it.isNotEmpty() }
                listener.onUpdate(
                    when {
                        current < min -> UpdateState.ForceUpdate(manifest, apkUrl)
                        latest > current -> UpdateState.UpdateAvailable(manifest, apkUrl)
                        else -> UpdateState.UpToDate(manifest)
                    }
                )
            } catch (e: Exception) {
                listener.onUpdate(UpdateState.Failed(e))
            }
        }
    }

    private fun httpGet(url: String): Pair<Int, String> {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
            connectTimeout = 15_000; readTimeout = 60_000
        }
        val status = conn.responseCode
        val stream = if (status in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.readText() ?: ""
        conn.disconnect()
        return status to text
    }

    companion object {
        fun create(context: Context, config: SdkConfig): CombinedSdk {
            val vault = KeyVault(context.applicationContext)
            if (config.secret.isNotEmpty()) vault.wrap(config.secret, config.kid)
            return CombinedSdk(config, vault)
        }
    }
}
