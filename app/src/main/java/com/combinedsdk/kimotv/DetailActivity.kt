package com.combinedsdk.kimotv

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class DetailActivity : Activity() {

    private lateinit var item: TitleItem

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_detail)

        val id = intent.getIntExtra("tmdb_id", 0)
        val type = intent.getStringExtra("type") ?: "movie"
        item = if (!intent.getStringExtra("title").isNullOrBlank()) TitleItem(
            id = id, type = type,
            title = intent.getStringExtra("title") ?: "",
            year = intent.getStringExtra("year") ?: "",
            genres = intent.getStringExtra("genres")?.split(" • ") ?: emptyList(),
            overview = intent.getStringExtra("overview") ?: "",
            poster = intent.getStringExtra("poster") ?: "",
            backdrop = intent.getStringExtra("backdrop") ?: "",
            ott = emptyList(), anime = intent.getBooleanExtra("anime", false),
        ) else (Catalog.byId(this, id, type) ?: TitleItem(
            id = id, type = type,
            title = intent.getStringExtra("title") ?: "",
            year = intent.getStringExtra("year") ?: "",
            genres = intent.getStringExtra("genres")?.split(" • ") ?: emptyList(),
            overview = intent.getStringExtra("overview") ?: "",
            poster = intent.getStringExtra("poster") ?: "",
            backdrop = intent.getStringExtra("backdrop") ?: "",
            ott = emptyList(), anime = intent.getBooleanExtra("anime", false),
        ))
        Catalog.remember(listOf(item))

        findViewById<ImageButton>(R.id.btn_back_detail).setOnClickListener { finishWithFade() }
        ImageLoader.loadInto(findViewById<ImageView>(R.id.detail_backdrop), item.backdrop)
        ImageLoader.loadInto(findViewById<ImageView>(R.id.detail_poster), item.poster)
        findViewById<TextView>(R.id.detail_title).text = item.title
        findViewById<TextView>(R.id.detail_meta).text = listOf(
            item.year,
            item.genres.joinToString(" • "),
            if (item.type == "tv") getString(R.string.tv_shows) else getString(R.string.movies),
        ).filter { it.isNotBlank() }.joinToString("  •  ")
        findViewById<TextView>(R.id.detail_overview).text = item.overview

        val providersRow = findViewById<LinearLayout>(R.id.detail_providers)
        findViewById<TextView>(R.id.detail_providers_label).visibility =
            if (item.ott.isEmpty()) View.GONE else View.VISIBLE
        for (key in item.ott) {
            val chip = TextView(this).apply {
                text = ProviderLabels.providerLabel(key)
                textSize = 13f
                setTextColor(resources.getColor(R.color.text_primary, theme))
                setPadding(28, 14, 28, 14)
                background = resources.getDrawable(R.drawable.chip_bg, theme)
            }
            providersRow.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = 16
            })
        }

        // Warm the fast-source cache while the user is still reading the detail page.
        FastSources.prefetch(item)

        findViewById<Button>(R.id.btn_play).setOnClickListener { KimoNav.openPlayer(this, item) }
        findViewById<Button>(R.id.btn_trailer).setOnClickListener { KimoNav.openTrailer(this, item) }
        val watchBtn = findViewById<Button>(R.id.btn_watchlist)
        fun refreshWatch() {
            watchBtn.text = if (KimoPrefs.isWatched(this, item.id, item.type)) getString(R.string.added) else getString(R.string.watchlist)
        }
        refreshWatch()
        watchBtn.setOnClickListener {
            val added = KimoPrefs.toggleWatchlist(
                this, WatchEntry(item.id, item.type, item.title, item.poster)
            )
            refreshWatch()
            Toast.makeText(this, if (added) R.string.added else R.string.watchlist, Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btn_download).setOnClickListener {
            DownloadHelper.download(this, item)
        }
        findViewById<Button>(R.id.btn_playlist).setOnClickListener {
            PlaylistDialog.showAdd(this, item)
        }
        findViewById<ImageView>(R.id.detail_poster).setOnLongClickListener {
            PlaylistDialog.showAdd(this, item); true
        }

        val row = findViewById<LinearLayout>(R.id.row_similar)
        fun fillSimilar(list: List<TitleItem>) {
            row.removeAllViews()
            for (s in list.filter { it.id != item.id }.take(10)) {
                KimoNav.inflatePoster(row, s) { KimoNav.openDetail(this, s) }
            }
        }
        fillSimilar(Catalog.load(this).filter { it.genres.any { g -> g in item.genres } })
        Tmdb.fetch("similar", item.type, 1, id = item.id) { res ->
            res.getOrNull()?.results?.takeIf { it.isNotEmpty() }?.let { live ->
                runOnUiThread { fillSimilar(live) }
            }
        }
    }
}
