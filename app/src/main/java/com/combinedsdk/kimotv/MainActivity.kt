package com.combinedsdk.kimotv

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.combinedsdk.CombinedRequest

class MainActivity : Activity() {

    private lateinit var catalog: List<TitleItem>
    private var selectedCountry: String = "india"
    private var selectedProvider: String = "netflix"
    private var currentTab: String = "home"

    private val sectionIds = mapOf(
        "home" to R.id.section_home,
        "movies" to R.id.section_movies,
        "tv" to R.id.section_tv,
        "search" to R.id.section_search,
        "discover" to R.id.section_discover,
    )
    private val tabIds = mapOf(
        "home" to R.id.tab_home,
        "movies" to R.id.tab_movies,
        "tv" to R.id.tab_tv,
        "search" to R.id.tab_search,
        "discover" to R.id.tab_discover,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        catalog = Catalog.load(this)
        selectedCountry = KimoPrefs.country(this) ?: "india"
        selectedProvider = KimoPrefs.provider(this) ?: "netflix"

        for ((key, tabId) in tabIds) {
            findViewById<TextView>(tabId).setOnClickListener { showTab(key) }
        }
        findViewById<Button>(R.id.btn_onboarding_continue).setOnClickListener {
            KimoPrefs.saveOnboarding(this, selectedCountry, selectedProvider)
            findViewById<View>(R.id.section_onboarding).visibility = View.GONE
            showTab("home")
            refreshHome()
        }
        findViewById<Button>(R.id.btn_discover_watchlist).setOnClickListener {
            startActivity(Intent(this, WatchListActivity::class.java))
        }
        findViewById<Button>(R.id.btn_discover_about).setOnClickListener {
            openTextPage(getString(R.string.about), "kimoTv — native Android edition.\n\nPick a country and a streaming service, browse movies and TV shows available there, play them with the bundled player, and save titles to your watchlist.\n\nPowered by the Combined SDK for Android.")
        }
        findViewById<Button>(R.id.btn_discover_privacy).setOnClickListener {
            openTextPage(getString(R.string.privacy), "Privacy\n\nThis demo build keeps your country, provider and watchlist only on this device (local preferences). Playback links are minted locally by the SDK and verified by the server; the server does not store which titles you watched beyond operational logs. No account is required.")
        }
        findViewById<Button>(R.id.btn_discover_clear).setOnClickListener {
            KimoPrefs.clearWatchlist(this)
            Toast.makeText(this, "Watchlist cleared", Toast.LENGTH_SHORT).show()
        }
        findViewById<View>(R.id.btn_header_history)?.setOnClickListener {
            startActivity(Intent(this, HistoryActivity::class.java))
        }
        findViewById<View>(R.id.btn_header_downloads)?.setOnClickListener {
            startActivity(Intent(this, DownloadsActivity::class.java))
        }
        findViewById<View>(R.id.btn_header_playlists)?.setOnClickListener {
            startActivity(Intent(this, PlaylistsActivity::class.java))
        }
        findViewById<Button>(R.id.btn_discover_downloads).setOnClickListener {
            startActivity(Intent(this, DownloadsActivity::class.java))
        }
        findViewById<Button>(R.id.btn_discover_history).setOnClickListener {
            startActivity(Intent(this, HistoryActivity::class.java))
        }
        findViewById<Button>(R.id.btn_discover_playlists).setOnClickListener {
            startActivity(Intent(this, PlaylistsActivity::class.java))
        }

        val searchInput = findViewById<EditText>(R.id.search_input)
        findViewById<Button>(R.id.btn_search_go).setOnClickListener { runSearch(searchInput.text.toString().trim()) }
        searchInput.setOnEditorActionListener { _, actionId, ev ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || (ev?.action == KeyEvent.ACTION_DOWN && ev.keyCode == KeyEvent.KEYCODE_ENTER)) {
                runSearch(searchInput.text.toString().trim()); true
            } else false
        }

        buildChips()
        val onboarded = KimoPrefs.country(this) != null && KimoPrefs.provider(this) != null
        if (onboarded) {
            findViewById<View>(R.id.section_onboarding).visibility = View.GONE
            showTab("home")
        } else {
            for ((_, id) in sectionIds) findViewById<View>(id).visibility = View.GONE
        }
        refreshHome()
        fillGrid(R.id.grid_movies, catalog.filter { it.type == "movie" })
        fillGrid(R.id.grid_tv, catalog.filter { it.type == "tv" })
        findViewById<ScrollView>(R.id.section_home).postDelayed({
            findViewById<ScrollView>(R.id.section_home).scrollTo(0, 0)
        }, 400)
    }

    override fun onResume() {
        super.onResume()
        updateHeaderSummary()
    }

    private fun openTextPage(title: String, body: String) {
        startActivity(
            Intent(this, TextPageActivity::class.java)
                .putExtra("title", title).putExtra("body", body)
        )
    }

    private fun showTab(key: String) {
        currentTab = key
        for ((k, id) in sectionIds) {
            val section = findViewById<View>(id)
            section.visibility = if (k == key) View.VISIBLE else View.GONE
            if (k == key) {
                section.alpha = 0f
                section.animate().alpha(1f).setDuration(180).start()
            }
        }
        if (key == "home") {
            findViewById<ScrollView>(R.id.section_home).postDelayed({
                findViewById<ScrollView>(R.id.section_home).scrollTo(0, 0)
            }, 250)
        }
        val active = resources.getColor(R.color.accent, theme)
        val idle = resources.getColor(R.color.text_muted, theme)
        for ((k, id) in tabIds) {
            findViewById<TextView>(id).setTextColor(if (k == key) active else idle)
        }
        updateHeaderSummary()
    }

    private fun updateHeaderSummary() {
        findViewById<TextView>(R.id.header_summary).text =
            "${ProviderLabels.countryLabel(selectedCountry)} • ${ProviderLabels.providerLabel(selectedProvider)}"
    }

    private fun buildChips() {
        buildChipRow(findViewById(R.id.onboarding_countries), ProviderLabels.countries, selectedCountry) { v ->
            selectedCountry = v; buildChips()
        }
        buildChipRow(findViewById(R.id.onboarding_providers), ProviderLabels.providers, selectedProvider) { v ->
            selectedProvider = v; buildChips()
        }
        buildChipRow(findViewById(R.id.discover_countries), ProviderLabels.countries, selectedCountry) { v ->
            selectedCountry = v
            KimoPrefs.saveOnboarding(this, selectedCountry, selectedProvider)
            buildChips(); refreshHome(); updateHeaderSummary()
        }
        buildChipRow(findViewById(R.id.discover_providers), ProviderLabels.providers, selectedProvider) { v ->
            selectedProvider = v
            KimoPrefs.saveOnboarding(this, selectedCountry, selectedProvider)
            buildChips(); refreshHome(); updateHeaderSummary()
        }
    }

    private fun buildChipRow(row: LinearLayout, options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
        row.removeAllViews()
        for ((key, label) in options) {
            val tv = TextView(this).apply {
                text = label
                textSize = 14f
                setTextColor(resources.getColor(if (key == selected) R.color.accent else R.color.text_primary, theme))
                setPadding(36, 18, 36, 18)
                background = resources.getDrawable(R.drawable.chip_bg, theme)
                setOnClickListener { onSelect(key) }
            }
            row.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = 24
            })
        }
    }

    private fun refreshHome() {
        updateHeaderSummary()
        val hero = catalog.firstOrNull { selectedProvider in it.ott } ?: catalog.firstOrNull()
        if (hero != null) {
            ImageLoader.loadInto(findViewById<ImageView>(R.id.hero_backdrop), hero.backdrop)
            findViewById<TextView>(R.id.hero_title).text = hero.title
            findViewById<TextView>(R.id.hero_meta).text =
                listOf(hero.year, hero.genres.take(2).joinToString(" • ")).filter { it.isNotBlank() }.joinToString(" • ")
            FastSources.prefetch(hero)
            findViewById<Button>(R.id.hero_play).setOnClickListener { KimoNav.openPlayer(this, hero) }
            findViewById<Button>(R.id.hero_trailer).setOnClickListener { KimoNav.openTrailer(this, hero) }
        }
        findViewById<TextView>(R.id.home_provider_label).text =
            getString(R.string.available_on, ProviderLabels.providerLabel(selectedProvider))
        fillRow(R.id.row_provider, catalog.filter { selectedProvider in it.ott })
        fillRow(R.id.row_movies_popular, catalog.filter { it.type == "movie" })
        fillRow(R.id.row_tv_popular, catalog.filter { it.type == "tv" })
        fillRow(R.id.row_trending, catalog.take(10))
    }

    private fun fillRow(id: Int, items: List<TitleItem>) {
        val row = findViewById<LinearLayout>(id) ?: return
        row.removeAllViews()
        for (item in items) {
            KimoNav.inflatePoster(row, item) { KimoNav.openDetail(this, item) }
        }
    }

    private fun fillGrid(gridId: Int, items: List<TitleItem>) {
        val grid = findViewById<GridView>(gridId) ?: return
        grid.adapter = PosterAdapter(items)
        grid.setOnItemClickListener { _, _, pos, _ ->
            items.getOrNull(pos)?.let { KimoNav.openDetail(this, it) }
        }
    }

    private fun runSearch(query: String) {
        val local = if (query.isBlank()) emptyList()
            else catalog.filter { it.title.contains(query, ignoreCase = true) || it.genres.any { g -> g.contains(query, ignoreCase = true) } }
        if (local.isNotEmpty() || query.isBlank()) {
            showSearchResults(local); return
        }
        val id = query.toLongOrNull()
        if (id != null) {
            KimoSdk.sdk.fetchCombined(CombinedRequest.movie(id) { copy(subtitles = false) }) { res ->
                res.onSuccess { data ->
                    val item = TitleItem(
                        id = id.toInt(), type = "movie", title = data.title ?: query,
                        year = data.year ?: "", genres = emptyList(), overview = "", poster = "",
                        backdrop = "", ott = emptyList(), anime = false,
                    )
                    runOnUiThread { showSearchResults(listOf(item)) }
                }.onFailure { runOnUiThread { showSearchResults(emptyList()) } }
            }
        } else {
            showSearchResults(emptyList())
        }
    }

    private fun showSearchResults(items: List<TitleItem>) {
        findViewById<TextView>(R.id.search_empty).visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        fillGrid(R.id.grid_search, items)
    }

    private inner class PosterAdapter(private val items: List<TitleItem>) : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(pos: Int) = items[pos]
        override fun getItemId(pos: Int) = pos.toLong()
        override fun getView(pos: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(parent.context).inflate(R.layout.item_poster, parent, false)
            val item = items[pos]
            ImageLoader.loadInto(view.findViewById<ImageView>(R.id.poster_image), item.poster)
            view.findViewById<TextView>(R.id.poster_title).text = item.title
            return view
        }
    }
}
