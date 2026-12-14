package com.combinedsdk.kimotv

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

data class TitleItem(
    val id: Int,
    val type: String,
    val title: String,
    val year: String,
    val genres: List<String>,
    val overview: String,
    val poster: String,
    val backdrop: String,
    val ott: List<String>,
    val anime: Boolean,
)

object Catalog {
    @Volatile private var cache: List<TitleItem>? = null

    fun load(context: Context): List<TitleItem> {
        cache?.let { return it }
        val items = try {
            val text = context.assets.open("catalog.json").bufferedReader().readText()
            val arr = JSONArray(text)
            List(arr.length()) { i ->
                val o = arr.optJSONObject(i) ?: JSONObject()
                TitleItem(
                    id = o.optInt("id"),
                    type = o.optString("type", "movie"),
                    title = o.optString("title"),
                    year = o.optString("year"),
                    genres = o.optJSONArray("genres")?.let { g -> List(g.length()) { g.optString(it) } } ?: emptyList(),
                    overview = o.optString("overview"),
                    poster = o.optString("poster"),
                    backdrop = o.optString("backdrop"),
                    ott = o.optJSONArray("ott")?.let { g -> List(g.length()) { g.optString(it) } } ?: emptyList(),
                    anime = o.optBoolean("anime", false),
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
        cache = items
        return items
    }

    fun byId(context: Context, id: Int, type: String): TitleItem? =
        load(context).firstOrNull { it.id == id && it.type == type }
}

object ImageLoader {
    private val executor = Executors.newCachedThreadPool()
    private val main = Handler(Looper.getMainLooper())
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 1024 / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }

    fun loadInto(imageView: ImageView, url: String?) {
        if (url.isNullOrBlank()) { imageView.setImageBitmap(null); return }
        imageView.tag = url
        cache.get(url)?.let { imageView.setImageBitmap(it); imageView.alpha = 1f; return }
        imageView.alpha = 0f
        executor.execute {
            try {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000; readTimeout = 30_000
                    setRequestProperty("User-Agent", "KimoTvNative/1.0")
                }
                val bytes = conn.inputStream.use { it.readBytes() }
                conn.disconnect()
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@execute
                cache.put(url, bmp)
                main.post {
                    if (imageView.tag == url) {
                        imageView.setImageBitmap(bmp)
                        imageView.animate().alpha(1f).setDuration(260).start()
                    }
                }
            } catch (_: Exception) { }
        }
    }
}

data class WatchEntry(val id: Int, val type: String, val title: String, val poster: String)

object KimoPrefs {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("kimotv_prefs", Context.MODE_PRIVATE)

    fun country(ctx: Context): String? = prefs(ctx).getString("country", null)
    fun provider(ctx: Context): String? = prefs(ctx).getString("provider", null)
    fun saveOnboarding(ctx: Context, country: String, provider: String) {
        prefs(ctx).edit().putString("country", country).putString("provider", provider).apply()
    }

    @Synchronized fun watchlist(ctx: Context): MutableList<WatchEntry> {
        val arr = try { JSONArray(prefs(ctx).getString("watchlist", "[]")) } catch (_: Exception) { JSONArray() }
        return MutableList(arr.length()) { i ->
            val o = arr.optJSONObject(i) ?: JSONObject()
            WatchEntry(o.optInt("id"), o.optString("type", "movie"), o.optString("title"), o.optString("poster"))
        }
    }

    @Synchronized fun saveWatchlist(ctx: Context, list: List<WatchEntry>) {
        val arr = JSONArray(list.map {
            JSONObject().put("id", it.id).put("type", it.type).put("title", it.title).put("poster", it.poster)
        })
        prefs(ctx).edit().putString("watchlist", arr.toString()).apply()
    }

    @Synchronized fun toggleWatchlist(ctx: Context, e: WatchEntry): Boolean {
        val existed = watchlist(ctx).any { it.id == e.id && it.type == e.type }
        val list = watchlist(ctx).filterNot { it.id == e.id && it.type == e.type }.toMutableList()
        if (!existed) list.add(0, e)
        saveWatchlist(ctx, list)
        return !existed
    }

    @Synchronized fun isWatched(ctx: Context, id: Int, type: String) =
        watchlist(ctx).any { it.id == id && it.type == type }

    @Synchronized fun clearWatchlist(ctx: Context) {
        prefs(ctx).edit().remove("watchlist").apply()
    }
}

object ProviderLabels {
    val countries = listOf(
        "india" to "India", "us" to "United States", "uk" to "United Kingdom",
        "ca" to "Canada", "au" to "Australia",
    )
    val providers = listOf(
        "netflix" to "Netflix", "prime" to "Prime Video", "disney" to "Disney+ Hotstar",
        "hbo" to "HBO Max", "apple" to "Apple TV+",
    )

    fun countryLabel(key: String?): String = countries.firstOrNull { it.first == key }?.second ?: "India"
    fun providerLabel(key: String?): String = providers.firstOrNull { it.first == key }?.second ?: "Netflix"
}

object KimoNav {
    fun itemIntent(ctx: Context, item: TitleItem): Intent = Intent(ctx, DetailActivity::class.java).apply {
        putExtra("tmdb_id", item.id); putExtra("type", item.type); putExtra("title", item.title)
        putExtra("poster", item.poster); putExtra("backdrop", item.backdrop)
        putExtra("overview", item.overview); putExtra("year", item.year)
        putExtra("genres", item.genres.joinToString(" • ")); putExtra("anime", item.anime)
    }

    fun openDetail(ctx: Context, item: TitleItem) {
        ctx.startActivity(itemIntent(ctx, item))
        (ctx as? Activity)?.overridePendingTransition(R.anim.fade_in, R.anim.fade_out)
    }

    fun openPlayer(ctx: Context, item: TitleItem, season: Int = 1, episode: Int = 1) {
        val intent = itemIntent(ctx, item).setClass(ctx, PlayerActivity::class.java)
            .putExtra("season", season).putExtra("episode", episode)
        ctx.startActivity(intent)
        (ctx as? Activity)?.overridePendingTransition(R.anim.fade_in, R.anim.fade_out)
    }

    fun openTrailer(ctx: Context, item: TitleItem) {
        val intent = Intent(ctx, TrailerActivity::class.java)
            .putExtra("title", item.title)
            .putExtra("query", "${item.title} ${item.year} official trailer")
        ctx.startActivity(intent)
        (ctx as? Activity)?.overridePendingTransition(R.anim.fade_in, R.anim.fade_out)
    }

    fun inflatePoster(parent: ViewGroup, item: TitleItem, onClick: () -> Unit): View {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_poster, parent, false)
        ImageLoader.loadInto(view.findViewById<ImageView>(R.id.poster_image), item.poster)
        view.findViewById<TextView>(R.id.poster_title).text = item.title
        view.setOnClickListener { onClick() }
        view.alpha = 0f
        view.translationY = 14f
        parent.addView(view)
        view.animate().alpha(1f).translationY(0f)
            .setStartDelay(minOf(parent.childCount * 35L, 280L)).setDuration(240).start()
        return view
    }
}


fun Activity.finishWithFade() {
    finish()
    overridePendingTransition(R.anim.fade_in, R.anim.fade_out)
}
