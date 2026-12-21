package com.combinedsdk

import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * On-device bingr.st extractor backed by `libtakila.so` (Rust).
 *
 * All extraction logic lives in the compiled native library so the APK only
 * contains the binary; Kotlin passes the TMDB id and parses the returned JSON.
 *
 * ```kotlin
 * val json = TakilaSdk.extract("movie", 157336L)
 * val url = json.getJSONObject("default").getString("url")
 * ```
 */
object TakilaSdk {
    @JvmStatic
    external fun nativeExtract(
        kind: String,
        tmdbId: Long,
        season: Int,
        episode: Int,
        provider: String,
        master: Boolean,
        subtitles: Boolean,
    ): String?

    @JvmStatic
    external fun nativeVersion(): String?

    private val loader: Result<Unit> by lazy {
        runCatching {
            System.loadLibrary("takila")
            check(!nativeVersion().isNullOrBlank()) { "nativeVersion returned empty" }
        }
    }

    val available: Boolean get() = loader.isSuccess

    fun version(): String? = if (available) nativeVersion() else null

    /** Blocking extraction (call off the main thread). Throws on failure. */
    @Throws(Exception::class)
    fun extract(
        kind: String,
        tmdbId: Long,
        season: Int = 1,
        episode: Int = 1,
        provider: String? = null,
        master: Boolean = false,
        subtitles: Boolean = false,
    ): JSONObject {
        loader.getOrThrow()
        val raw = nativeExtract(kind, tmdbId, season, episode, provider.orEmpty(), master, subtitles)
            ?: throw IllegalStateException("nativeExtract returned null")
        val json = JSONObject(raw)
        if (!json.optBoolean("ok", false)) {
            throw IllegalStateException(json.optString("error").ifBlank { "takila extraction failed" })
        }
        return json
    }

    private val executor = Executors.newCachedThreadPool()

    fun extractAsync(
        kind: String,
        tmdbId: Long,
        season: Int = 1,
        episode: Int = 1,
        provider: String? = null,
        master: Boolean = false,
        subtitles: Boolean = false,
        callback: (Result<JSONObject>) -> Unit,
    ) {
        executor.execute {
            callback(runCatching { extract(kind, tmdbId, season, episode, provider, master, subtitles) })
        }
    }
}
