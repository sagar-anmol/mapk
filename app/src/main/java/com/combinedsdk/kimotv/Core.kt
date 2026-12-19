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
import java.util.concurrent.ConcurrentHashMap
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
    private val live = ConcurrentHashMap<Pair<Int, String>, TitleItem>()

    /** Keep live TMDB results addressable by id for detail/player/watchlist screens. */
    fun remember(items: Collection<TitleItem>) {
        for (item in items) live[item.id to item.type] = item
    }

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
        live[id to type] ?: load(context).firstOrNull { it.id == id && it.type == type }
}

object ImageLoader {
    private val executor = Executors.newFixedThreadPool(4)
    private val main = Handler(Looper.getMainLooper())
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 1024 / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }
    private val inflight = java.util.concurrent.ConcurrentHashMap<String, MutableList<java.lang.ref.WeakReference<ImageView>>>()
    private val lock = Any()

    fun loadInto(imageView: ImageView, url: String?) {
        val target = normalizeUrl(url)
        if (target.isNullOrBlank()) {
            imageView.tag = null
            imageView.setImageDrawable(null)
            imageView.alpha = 1f
            return
        }
        imageView.tag = target
        cache.get(target)?.let {
            imageView.setImageBitmap(it)
            imageView.alpha = 1f
            return
        }
        val disk = readDisk(imageView.context.applicationContext, target, maxPxFor(target))
        if (disk != null) {
            cache.put(target, disk)
            imageView.setImageBitmap(disk)
            imageView.alpha = 1f
            return
        }
        imageView.setImageDrawable(null)
        imageView.alpha = 0f
        val shouldFetch = synchronized(lock) {
            val list = inflight[target]
            if (list != null) {
                list.add(java.lang.ref.WeakReference(imageView))
                false
            } else {
                inflight[target] = mutableListOf(java.lang.ref.WeakReference(imageView))
                true
            }
        }
        if (!shouldFetch) return
        val appCtx = imageView.context.applicationContext
        executor.execute {
            val bmp = try {
                fetchBitmap(appCtx, target, maxPxFor(target))
            } catch (_: Exception) {
                null
            }
            val waiters = synchronized(lock) { inflight.remove(target) ?: emptyList() }
            if (bmp != null) cache.put(target, bmp)
            main.post {
                for (ref in waiters) {
                    val v = ref.get() ?: continue
                    if (v.tag == target && bmp != null) {
                        v.setImageBitmap(bmp)
                        if (v.alpha < 1f) v.animate().alpha(1f).setDuration(150).start() else v.alpha = 1f
                    }
                }
            }
        }
    }

    private fun normalizeUrl(url: String?): String? {
        val u = url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        // TMDB originals are larger than the app needs; smaller variants load much faster.
        return when {
            u.contains("/t/p/w1280/") -> u.replace("/t/p/w1280/", "/t/p/w780/")
            u.contains("/t/p/original/") -> u.replace("/t/p/original/", "/t/p/w780/")
            else -> u
        }
    }

    private fun maxPxFor(url: String): Int = when {
        url.contains("/t/p/w780/") -> 900
        url.contains("/t/p/w500/") -> 420
        url.contains("/t/p/w342/") -> 360
        else -> 720
    }

    private fun diskFile(context: Context, url: String): java.io.File {
        val dir = java.io.File(context.cacheDir, "img-cache")
        if (!dir.exists()) dir.mkdirs()
        val name = java.security.MessageDigest.getInstance("MD5")
            .digest(url.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return java.io.File(dir, "$name.bin")
    }

    private fun readDisk(context: Context, url: String, maxPx: Int): Bitmap? {
        return try {
            val f = diskFile(context, url)
            if (!f.exists() || f.length() <= 0L) return null
            decodeFile(f.path, maxPx)
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchBitmap(context: Context, url: String, maxPx: Int): Bitmap? {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 12_000
            instanceFollowRedirects = true
            useCaches = true
            setRequestProperty("User-Agent", "KimoTvNative/1.0")
            setRequestProperty("Accept", "image/*,*/*;q=0.8")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) return null
            val bytes = conn.inputStream.use { input -> input.readBytes() }
            if (bytes.isEmpty()) return null
            val bmp = decodeBytes(bytes, maxPx) ?: return null
            try {
                val f = diskFile(context, url)
                val tmp = java.io.File(f.path + ".tmp")
                java.io.FileOutputStream(tmp).use { it.write(bytes) }
                if (!tmp.renameTo(f)) {
                    tmp.copyTo(f, overwrite = true)
                    tmp.delete()
                }
            } catch (_: Exception) { }
            return bmp
        } finally {
            conn.disconnect()
        }
    }

    private fun decodeBytes(bytes: ByteArray, maxPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxPx)
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun decodeFile(path: String, maxPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxPx)
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        return BitmapFactory.decodeFile(path, opts)
    }

    private fun sampleSize(width: Int, height: Int, maxPx: Int): Int {
        if (width <= 0 || height <= 0) return 1
        var sample = 1
        var w = width
        var h = height
        while (w / 2 >= maxPx || h / 2 >= maxPx) {
            w /= 2
            h /= 2
            sample *= 2
        }
        return sample.coerceAtLeast(1)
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
