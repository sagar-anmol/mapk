package com.combinedsdk.kimotv

import android.app.Activity
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.GridView
import android.widget.ImageView
import android.widget.TextView

class WatchListActivity : Activity() {
    private var items: List<WatchEntry> = emptyList()
    private lateinit var adapter: WatchAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_watchlist)
        findViewById<View>(R.id.btn_watchlist_back).setOnClickListener { finishWithFade() }
        adapter = WatchAdapter()
        val grid = findViewById<GridView>(R.id.watchlist_grid)
        grid.adapter = adapter
        grid.setOnItemClickListener { _, _, pos, _ ->
            val e = items.getOrNull(pos) ?: return@setOnItemClickListener
            val item = Catalog.byId(this, e.id, e.type) ?: TitleItem(
                id = e.id, type = e.type, title = e.title, year = "", genres = emptyList(),
                overview = "", poster = e.poster, backdrop = "", ott = emptyList(), anime = false,
            )
            KimoNav.openDetail(this, item)
        }
        refresh()
    }

    override fun onResume() {
        super.onResume(); refresh()
    }

    private fun refresh() {
        items = KimoPrefs.watchlist(this)
        findViewById<TextView>(R.id.watchlist_empty).visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
    }

    private inner class WatchAdapter : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(pos: Int) = items[pos]
        override fun getItemId(pos: Int) = pos.toLong()
        override fun getView(pos: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(parent.context).inflate(R.layout.item_poster, parent, false)
            val e = items[pos]
            ImageLoader.loadInto(view.findViewById<ImageView>(R.id.poster_image), e.poster)
            view.findViewById<TextView>(R.id.poster_title).text = e.title
            return view
        }
    }
}
