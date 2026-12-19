package com.combinedsdk.kimotv

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Live TMDB catalog client used by the app directly (no Worker hop).
 *
 * The key is the public read-only v3 key shipped in the VidNest frontend;
 * it only reads metadata and cannot modify anything. Results are normalized
 * into [TitleItem] so the existing UI, prefetch and player code are unchanged.
 */
object Tmdb {
    private const val KEY = "61e2290429798c561450eb56b26de19b"
    private const val API = "https://api.themoviedb.org/3"
    private const val IMG = "https://image.tmdb.org/t/p/w780"
    private const val TTL_MS = 10 * 60 * 1000L

    private val executor = Executors.newFixedThreadPool(4)
    private val cache = ConcurrentHashMap<String, Cached>()

    private data class Cached(val at: Long, val page: Page)

    data class Page(val page: Int, val totalPages: Int, val results: List<TitleItem>)

    private val MOVIE_GENRES = mapOf(
        28 to "Action", 12 to "Adventure", 16 to "Animation", 35 to "Comedy", 80 to "Crime",
        99 to "Documentary", 18 to "Drama", 10751 to "Family", 14 to "Fantasy", 36 to "History",
        27 to "Horror", 10402 to "Music", 9648 to "Mystery", 10749 to "Romance",
        878 to "Science Fiction", 10770 to "TV Movie", 53 to "Thriller", 10752 to "War", 37 to "Western",
    )
    private val TV_GENRES = mapOf(
        10759 to "Action & Adventure", 16 to "Animation", 35 to "Comedy", 80 to "Crime",
        99 to "Documentary", 18 to "Drama", 10751 to "Family", 10762 to "Kids", 9648 to "Mystery",
        10763 to "News", 10764 to "Reality", 10765 to "Sci-Fi & Fantasy", 10766 to "Soap",
        10767 to "Talk", 10768 to "War & Politics", 37 to "Western",
    )
    private val PROVIDERS = mapOf(
        "netflix" to "8", "prime" to "1024", "disney" to "337", "hbo" to "1899", "apple" to "350",
    )
    private val REGIONS = mapOf(
        "india" to "IN", "us" to "US", "uk" to "GB", "ca" to "CA", "au" to "AU",
    )

    /** Fetch a catalog page. kind: popular|top_rated|now_playing|upcoming|trending|discover|similar. */
    fun fetch(
        kind: String,
        type: String = "movie",
        page: Int = 1,
        region: String? = null,
        provider: String? = null,
        id: Int = 0,
        callback: (Result<Page>) -> Unit,
    ) {
        val media = if (type == "tv") "tv" else "movie"
        val path = when (kind) {
            "trending" -> "/trending/$media/week"
            "discover" -> "/discover/$media"
            "similar" -> "/$media/$id/similar"
            else -> "/$media/${kind.takeIf { it in setOf("popular", "top_rated", "now_playing", "upcoming") } ?: "popular"}"
        }
        val params = mutableMapOf("page" to page.toString(), "include_adult" to "false")
        if (kind == "discover") {
            PROVIDERS[provider]?.let { params["with_watch_providers"] = it }
            REGIONS[region]?.let { params["watch_region"] = it }
        }
        request(path, params, "fetch|$kind|$media|$page|${region ?: ""}|${provider ?: ""}|$id", media, callback)
    }

    /** Live multi-search (or movie/tv-only when type is set). */
    fun search(query: String, page: Int = 1, type: String = "all", callback: (Result<Page>) -> Unit) {
        if (query.isBlank()) {
            callback(Result.success(Page(1, 1, emptyList())))
            return
        }
        val path = if (type == "movie" || type == "tv") "/search/$type" else "/search/multi"
        request(path, mapOf("query" to query, "page" to page.toString(), "include_adult" to "false"),
            "search|$type|$query|$page", type, callback)
    }

    fun clearCache() = cache.clear()

    private fun request(
        path: String,
        params: Map<String, String>,
        cacheKey: String,
        forcedType: String,
        callback: (Result<Page>) -> Unit,
    ) {
        cache[cacheKey]?.let { c ->
            if (System.currentTimeMillis() - c.at < TTL_MS) {
                callback(Result.success(c.page)); return
            }
            cache.remove(cacheKey)
        }
        executor.execute {
            try {
                val json = get(path, params)
                val results = json.optJSONArray("results")
                val items = mutableListOf<TitleItem>()
                if (results != null) {
                    for (i in 0 until results.length()) {
                        val o = results.optJSONObject(i) ?: continue
                        if (o.optString("media_type") == "person") continue
                        val item = normalize(o, forcedType)
                        if (item.id != 0 && item.title.isNotBlank()) items.add(item)
                    }
                }
                val page = Page(
                    page = json.optInt("page", 1),
                    totalPages = json.optInt("total_pages", 1),
                    results = items,
                )
                Catalog.remember(items)
                cache[cacheKey] = Cached(System.currentTimeMillis(), page)
                callback(Result.success(page))
            } catch (e: Exception) {
                callback(Result.failure(e))
            }
        }
    }

    private fun get(path: String, params: Map<String, String>): JSONObject {
        val sb = StringBuilder(API).append(path).append("?api_key=").append(KEY).append("&language=en-US")
        for ((k, v) in params) {
            sb.append('&').append(URLEncoder.encode(k, "UTF-8")).append('=').append(URLEncoder.encode(v, "UTF-8"))
        }
        val conn = (URL(sb.toString()).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 12_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "KimoTvNative/1.0")
        }
        try {
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.readText() ?: ""
            if (status !in 200..299) throw java.io.IOException("TMDB HTTP $status: ${text.take(120)}")
            return JSONObject(text)
        } finally {
            conn.disconnect()
        }
    }

    private fun normalize(o: JSONObject, forcedType: String): TitleItem {
        val media = when (o.optString("media_type")) {
            "tv" -> "tv"
            "movie" -> "movie"
            else -> forcedType
        }
        val type = if (media == "tv") "tv" else "movie"
        val date = o.optString("release_date").ifBlank { o.optString("first_air_date") }
        val year = date.takeIf { it.length >= 4 }?.substring(0, 4) ?: ""
        val map = if (type == "tv") TV_GENRES else MOVIE_GENRES
        val genres = mutableListOf<String>()
        val ids = o.optJSONArray("genre_ids")
        if (ids != null) {
            for (i in 0 until ids.length()) {
                map[ids.optInt(i)]?.let { genres.add(it) }
            }
        }
        val posterPath = o.optString("poster_path")
        val backdropPath = o.optString("backdrop_path")
        return TitleItem(
            id = o.optInt("id"),
            type = type,
            title = o.optString("title").ifBlank { o.optString("name") },
            year = year,
            genres = genres,
            overview = o.optString("overview"),
            poster = if (posterPath.isNotBlank()) IMG + posterPath else "",
            backdrop = if (backdropPath.isNotBlank()) IMG + backdropPath else "",
            ott = emptyList(),
            anime = type == "tv" && genres.contains("Animation") &&
                o.optJSONArray("origin_country")?.let { it.length() > 0 && it.optString(0) == "JP" } == true,
        )
    }
}
