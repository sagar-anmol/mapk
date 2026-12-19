package com.combinedsdk.kimotv

import com.combinedsdk.CombinedRequest
import com.combinedsdk.CombinedResult

/**
 * Fast-play source policy for the UI.
 *
 * Only the two providers that start reliably and quickly are kept:
 *  - swan  : HLS with multiple renditions, served through the SDK gateway
 *  - deer  : direct progressive file (seekable, starts without HLS setup)
 *
 * Everything calls [fetch], which serves an in-memory result when it is still
 * fresh. [prefetch] warms that cache while the user is still on the detail
 * screen, so pressing Play is effectively instant.
 */
object FastSources {
    private const val TTL_MS = 10 * 60 * 1000L
    private val ALLOWED = setOf("swan", "deer")

    private data class Key(val type: String, val id: Int, val season: Int, val episode: Int)
    private data class Entry(val at: Long, val result: CombinedResult)

    private val cache = java.util.concurrent.ConcurrentHashMap<Key, Entry>()

    fun request(item: TitleItem, season: Int = 1, episode: Int = 1) = CombinedRequest(
        op = "c1",
        type = item.type,
        id = item.id.toString(),
        season = season,
        episode = episode,
        providers = ALLOWED.toList(),
        verify = false,
        expand = false,
        subtitles = false,
        ttlSec = 600,
    )

    private fun key(item: TitleItem, season: Int, episode: Int) =
        Key(item.type, item.id, season, episode)

    /** Remove slow/unreliable providers and put the direct file first. */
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
            playableWithHeaders = sources.map { com.combinedsdk.PlayableWithHeaders(it.url, it.headers) },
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
        KimoSdk.sdk.fetchCombined(request(item, season, episode)) { res ->
            val fast = res.map { fastify(it) }
            fast.getOrNull()?.let { cache[key(item, season, episode)] = Entry(System.currentTimeMillis(), it) }
            callback(fast)
        }
    }

    /** Warm the cache without showing a spinner. Safe to call repeatedly. */
    fun prefetch(item: TitleItem, season: Int = 1, episode: Int = 1) {
        if (cached(item, season, episode) != null) return
        fetch(item, season, episode) { }
    }

    fun clear() = cache.clear()
}
