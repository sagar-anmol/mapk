package com.combinedsdk.kimotv

import com.combinedsdk.TakilaSdk
import com.combinedsdk.CombinedRequest
import com.combinedsdk.CombinedResult
import com.combinedsdk.CombinedSource
import com.combinedsdk.PlayableWithHeaders
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * Fast-play source policy for the UI.
 *
 * Primary path: on-device extraction through [TakilaSdk] (`libtakila.so`, Rust).
 * The extraction logic and network calls happen inside the compiled native
 * library; this file only maps the JSON result into [CombinedResult].
 *
 * If the native extractor fails (e.g. a title the site does not have), it falls
 * back to the legacy combined resolver using swan/deer providers.
 *
 * Results are served from an in-memory cache for 10 minutes; [prefetch] warms
 * that cache while the user is still on the detail screen.
 */
object FastSources {
    private const val TTL_MS = 10 * 60 * 1000L
    private val LEGACY_ALLOWED = setOf("swan", "deer")
    private val executor = Executors.newCachedThreadPool()

    private data class Key(val type: String, val id: Int, val season: Int, val episode: Int)
    private data class Entry(val at: Long, val result: CombinedResult)

    private val cache = java.util.concurrent.ConcurrentHashMap<Key, Entry>()

    private fun jsonStr(o: JSONObject, key: String): String? =
        if (o.isNull(key)) null else o.optString(key).trim().takeIf { it.isNotEmpty() && it != "null" }

    private fun toSource(o: JSONObject, fallbackProvider: String): CombinedSource? {
        val url = jsonStr(o, "url") ?: return null
        val provider = jsonStr(o, "provider") ?: fallbackProvider
        val headers = mutableMapOf<String, String>()
        o.optJSONObject("headers")?.let { h ->
            for (k in h.keys()) {
                val v = h.optString(k)
                if (v.isNotEmpty()) headers[k] = v
            }
        }
        val rawKind = jsonStr(o, "type")?.lowercase() ?: "hls"
        val kind = when (rawKind) {
            "hls", "mp4", "dash", "mkv" -> rawKind
            else -> "hls"
        }
        return CombinedSource(
            source = "takila",
            provider = provider,
            providerId = provider,
            server = provider,
            kind = kind,
            url = url,
            label = jsonStr(o, "label"),
            quality = jsonStr(o, "quality"),
            headers = headers,
            thumbnails = jsonStr(o, "thumbnails"),
        )
    }

    /** Map a `takila` extraction payload into the app's CombinedResult shape. **/
    fun mapTakila(json: JSONObject): CombinedResult {
        val provider = jsonStr(json, "provider") ?: "orbit"
        val arr = json.optJSONArray("streams")
        val sources = if (arr == null) emptyList() else (0 until arr.length())
            .mapNotNull { i -> arr.optJSONObject(i)?.let { toSource(it, provider) } }
            .distinctBy { it.url }
        val best = json.optJSONObject("default")?.let { toSource(it, provider) } ?: sources.firstOrNull()
        return CombinedResult(
            raw = json,
            title = jsonStr(json, "title"),
            year = null,
            warnings = emptyList(),
            best = best,
            bestBySource = mapOf("takila" to best),
            sources = sources,
            subtitles = emptyList(),
            playable = sources.map { it.url },
            playableWithHeaders = sources.map { PlayableWithHeaders(it.url, it.headers) },
        )
    }

    private fun request(item: TitleItem, season: Int, episode: Int) = CombinedRequest(
        op = "c1",
        type = item.type,
        id = item.id.toString(),
        season = season,
        episode = episode,
        providers = LEGACY_ALLOWED.toList(),
        verify = false,
        expand = false,
        subtitles = false,
        ttlSec = 600,
    )

    private fun key(item: TitleItem, season: Int, episode: Int) =
        Key(item.type, item.id, season, episode)

    /** Remove slow/unreliable legacy providers and put the direct file first. */
    fun fastify(data: CombinedResult): CombinedResult {
        val sources = data.sources
            .filter { s ->
                s.provider.equals("swan", true) || s.server.equals("swan", true) ||
                    s.provider.equals("deer", true) || s.server.equals("deer", true)
            }
            .distinctBy { it.url }
        val best = sources.firstOrNull { it.provider.equals("deer", true) || it.server.equals("deer", true) }
            ?: sources.firstOrNull()
        return data.copy(
            best = best,
            sources = sources,
            playable = sources.map { it.url },
            playableWithHeaders = sources.map { PlayableWithHeaders(it.url, it.headers) },
            bestBySource = mapOf("c1" to best),
        )
    }

    /** Cached result if still fresh. */
    fun cached(item: TitleItem, season: Int = 1, episode: Int = 1): CombinedResult? {
        val e = cache[key(item, season, episode)] ?: return null
        if (System.currentTimeMillis() - e.at > TTL_MS) {
            cache.remove(key(item, season, episode))
            return null
        }
        return e.result
    }

    /** Fetch fast sources, serving cache when possible. */
    fun fetch(
        item: TitleItem,
        season: Int = 1,
        episode: Int = 1,
        callback: (Result<CombinedResult>) -> Unit,
    ) {
        cached(item, season, episode)?.let { callback(Result.success(it)); return }
        val k = key(item, season, episode)
        executor.execute {
            val local = runCatching {
                mapTakila(TakilaSdk.extract(item.type, item.id.toLong(), season, episode))
            }
            local.onSuccess { result ->
                if (result.best != null) {
                    cache[k] = Entry(System.currentTimeMillis(), result)
                    callback(Result.success(result))
                    return@execute
                }
            }
            val localError = local.exceptionOrNull() ?: IllegalStateException("no playable stream found")
            // Legacy fallback keeps playback working for anything the local extractor misses.
            try {
                KimoSdk.sdk.fetchCombined(request(item, season, episode)) { res ->
                    val fast = res.map { fastify(it) }
                    fast.getOrNull()?.let { cache[k] = Entry(System.currentTimeMillis(), it) }
                    callback(fast.fold({ Result.success(it) }, { Result.failure(localError) }))
                }
            } catch (_: Throwable) {
                callback(Result.failure(localError))
            }
        }
    }

    /** Warm the cache without showing a spinner. Safe to call repeatedly. */
    fun prefetch(item: TitleItem, season: Int = 1, episode: Int = 1) {
        if (cached(item, season, episode) != null) return
        fetch(item, season, episode) { }
    }

    fun clear() = cache.clear()
}
