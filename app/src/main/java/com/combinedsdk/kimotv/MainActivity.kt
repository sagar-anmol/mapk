package com.combinedsdk.kimotv

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private val fallbackCatalog: List<TitleItem> by lazy { Catalog.load(this) }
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

    private inner class RowState(
        val scrollId: Int,
        val rowId: Int,
        val kind: String,
        val type: String,
    ) {
        val items = mutableListOf<TitleItem>()
        var page = 0
        var pages = 1
        var loading = false
    }

    private inner class GridState(
        val gridId: Int,
        val kind: String,
        val type: String,
    ) {
        val items = mutableListOf<TitleItem>()
        var page = 0
        var pages = 1
        var loading = false
    }

    private lateinit var rowProvider: RowState
    private lateinit var rowMovies: RowState
    private lateinit var rowTv: RowState
    private lateinit var rowTrending: RowState
    private lateinit var gridMovies: GridState
    private lateinit var gridTv: GridState

    private var searchQuery = ""
    private val searchItems = mutableListOf<TitleItem>()
    private var searchPage = 0
    private var searchPages = 1
    private var searchLoading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        TakilaApi.checkUpdateAndPrompt(this)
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
            openTextPage(getString(R.string.about), "kimoTv — native Android edition.\n\nPick a country and a streaming service, browse live movies and TV shows from TMDB, play them with the bundled player, and save titles to your watchlist.\n\nPowered by the Combined SDK for Android.")
        }
        findViewById<Button>(R.id.btn_discover_privacy).setOnClickListener {
            openTextPage(getString(R.string.privacy), "Privacy\n\nThis build keeps your country, provider and watchlist only on this device. Titles and artwork are fetched live from TMDB. Playback links are minted locally by the SDK and verified by the server; no account is required.")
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

        rowProvider = RowState(R.id.scroll_provider, R.id.row_provider, "discover", "movie")
        rowMovies = RowState(R.id.scroll_movies_popular, R.id.row_movies_popular, "popular", "movie")
        rowTv = RowState(R.id.scroll_tv_popular, R.id.row_tv_popular, "popular", "tv")
        rowTrending = RowState(R.id.scroll_trending, R.id.row_trending, "trending", "movie")
        gridMovies = GridState(R.id.grid_movies, "popular", "movie")
        gridTv = GridState(R.id.grid_tv, "popular", "tv")

        attachRowPaging(rowProvider)
        attachRowPaging(rowMovies)
        attachRowPaging(rowTv)
        attachRowPaging(rowTrending)
        attachGridPaging(gridMovies)
        attachGridPaging(gridTv)
        attachSearchPaging()

        val onboarded = KimoPrefs.country(this) != null && KimoPrefs.provider(this) != null
        if (onboarded) {
            findViewById<View>(R.id.section_onboarding).visibility = View.GONE
            showTab("home")
        } else {
            for ((_, id) in sectionIds) findViewById<View>(id).visibility = View.GONE
        }
        refreshHome()
        loadGridPage(gridMovies)
        loadGridPage(gridTv)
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
            buildChips(); refreshHome(); resetGrids(); updateHeaderSummary()
        }
        buildChipRow(findViewById(R.id.discover_providers), ProviderLabels.providers, selectedProvider) { v ->
            selectedProvider = v
            KimoPrefs.saveOnboarding(this, selectedCountry, selectedProvider)
            buildChips(); refreshHome(); resetGrids(); updateHeaderSummary()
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

    // ------------------------------------------------------------- live catalog

    private fun refreshHome() {
        updateHeaderSummary()
        findViewById<TextView>(R.id.home_provider_label).text =
            getString(R.string.available_on, ProviderLabels.providerLabel(selectedProvider))

        loadRowPage(rowProvider, reset = true)
        loadRowPage(rowMovies, reset = true)
        loadRowPage(rowTv, reset = true)
        loadRowPage(rowTrending, reset = true) { page ->
            page.results.firstOrNull { it.backdrop.isNotBlank() }?.let { showHero(it) }
        }
    }

    private fun showHero(hero: TitleItem) {
        ImageLoader.loadInto(findViewById<ImageView>(R.id.hero_backdrop), hero.backdrop)
        findViewById<TextView>(R.id.hero_title).text = hero.title
        findViewById<TextView>(R.id.hero_meta).text =
            listOf(hero.year, hero.genres.take(2).joinToString(" • ")).filter { it.isNotBlank() }.joinToString(" • ")
        FastSources.prefetch(hero)
        findViewById<Button>(R.id.hero_play).setOnClickListener { KimoNav.openPlayer(this, hero) }
        findViewById<Button>(R.id.hero_trailer).setOnClickListener { KimoNav.openTrailer(this, hero) }
    }

    private fun loadRowPage(state: RowState, reset: Boolean = false, after: ((Tmdb.Page) -> Unit)? = null) {
        if (state.loading) return
        if (!reset && state.page >= state.pages) return
        state.loading = true
        val next = if (reset) 1 else state.page + 1
        Tmdb.fetch(
            kind = state.kind, type = state.type, page = next,
            region = if (state.kind == "discover") selectedCountry else null,
            provider = if (state.kind == "discover") selectedProvider else null,
        ) { res ->
            res.onSuccess { data ->
                runOnUiThread {
                    state.loading = false
                    state.page = data.page
                    state.pages = data.totalPages
                    if (reset) state.items.clear()
                    state.items.addAll(data.results)
                    fillRow(state.rowId, state.items)
                    after?.invoke(data)
                }
            }.onFailure {
                runOnUiThread {
                    state.loading = false
                    if (reset && state.items.isEmpty()) fillRow(state.rowId, fallbackCatalog.filter { t ->
                        when (state.kind) {
                            "discover" -> selectedProvider in t.ott
                            "trending" -> true
                            else -> t.type == state.type
                        }
                    }.take(20))
                }
            }
        }
    }

    private fun attachRowPaging(state: RowState) {
        val scroll = findViewById<HorizontalScrollView>(state.scrollId) ?: return
        scroll.setOnScrollChangeListener { v, _, _, _, _ ->
            val hsv = v as HorizontalScrollView
            val child = hsv.getChildAt(0) ?: return@setOnScrollChangeListener
            if (hsv.scrollX + hsv.width >= child.width - 240 && !state.loading && state.page < state.pages) {
                loadRowPage(state)
            }
        }
    }

    private fun fillRow(id: Int, items: List<TitleItem>) {
        val row = findViewById<LinearLayout>(id) ?: return
        row.removeAllViews()
        for (item in items) {
            KimoNav.inflatePoster(row, item) { KimoNav.openDetail(this, item) }
        }
        Catalog.remember(items)
    }

    private fun loadGridPage(state: GridState, reset: Boolean = false) {
        if (state.loading) return
        if (!reset && state.page >= state.pages) return
        state.loading = true
        val next = if (reset) 1 else state.page + 1
        Tmdb.fetch(state.kind, state.type, next) { res ->
            res.onSuccess { data ->
                runOnUiThread {
                    state.loading = false
                    state.page = data.page
                    state.pages = data.totalPages
                    if (reset) state.items.clear()
                    state.items.addAll(data.results)
                    fillGrid(state.gridId, state.items)
                }
            }.onFailure {
                runOnUiThread {
                    state.loading = false
                    if (reset && state.items.isEmpty()) {
                        state.items.addAll(fallbackCatalog.filter { it.type == state.type })
                        fillGrid(state.gridId, state.items)
                    }
                }
            }
        }
    }

    private fun resetGrids() {
        gridMovies.page = 0; gridMovies.pages = 1; gridMovies.items.clear()
        gridTv.page = 0; gridTv.pages = 1; gridTv.items.clear()
        loadGridPage(gridMovies, reset = true)
        loadGridPage(gridTv, reset = true)
    }

    private fun attachGridPaging(state: GridState) {
        val grid = findViewById<GridView>(state.gridId) ?: return
        grid.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView?, scrollState: Int) {}
            override fun onScroll(view: AbsListView?, firstVisible: Int, visibleCount: Int, totalCount: Int) {
                if (!state.loading && state.page < state.pages && totalCount > 0 &&
                    firstVisible + visibleCount >= totalCount - 6
                ) loadGridPage(state)
            }
        })
    }

    private fun runSearch(query: String) {
        searchQuery = query
        searchPage = 0
        searchPages = 1
        searchItems.clear()
        if (query.isBlank()) {
            showSearchResults(emptyList())
            findViewById<TextView>(R.id.search_empty).text = getString(R.string.search_hint)
            findViewById<TextView>(R.id.search_empty).visibility = View.VISIBLE
            return
        }
        loadSearchPage()
    }

    private fun loadSearchPage() {
        if (searchLoading || searchPage >= searchPages) return
        searchLoading = true
        val next = searchPage + 1
        Tmdb.search(searchQuery, next) { res ->
            res.onSuccess { data ->
                runOnUiThread {
                    searchLoading = false
                    searchPage = data.page
                    searchPages = data.totalPages
                    searchItems.addAll(data.results)
                    showSearchResults(searchItems)
                }
            }.onFailure {
                runOnUiThread {
                    searchLoading = false
                    if (searchItems.isEmpty()) {
                        val local = fallbackCatalog.filter { it.title.contains(searchQuery, ignoreCase = true) }
                        searchItems.addAll(local)
                        showSearchResults(searchItems)
                    }
                }
            }
        }
    }

    private fun attachSearchPaging() {
        val grid = findViewById<GridView>(R.id.grid_search) ?: return
        grid.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView?, scrollState: Int) {}
            override fun onScroll(view: AbsListView?, firstVisible: Int, visibleCount: Int, totalCount: Int) {
                if (searchQuery.isNotBlank() && !searchLoading && searchPage < searchPages && totalCount > 0 &&
                    firstVisible + visibleCount >= totalCount - 6
                ) loadSearchPage()
            }
        })
    }

    private fun showSearchResults(items: List<TitleItem>) {
        findViewById<TextView>(R.id.search_empty).visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        fillGrid(R.id.grid_search, items)
    }

    private fun fillGrid(gridId: Int, items: List<TitleItem>) {
        val grid = findViewById<GridView>(gridId) ?: return
        grid.adapter = PosterAdapter(items)
        grid.setOnItemClickListener { _, _, pos, _ ->
            items.getOrNull(pos)?.let { KimoNav.openDetail(this, it) }
        }
        Catalog.remember(items)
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
