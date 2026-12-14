package com.combinedsdk.kimotv

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.GridView
import android.widget.ImageView
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import java.io.File

class DownloadsActivity : Activity() {
    private var items: List<DownloadEntry> = emptyList()
    private lateinit var adapter: DownloadAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_downloads)
        findViewById<View>(R.id.btn_downloads_back).setOnClickListener { finishWithFade() }
        adapter = DownloadAdapter()
        findViewById<ListView>(R.id.downloads_list).adapter = adapter
        refresh()
    }

    override fun onResume() { super.onResume(); refresh() }

    private fun dmStatus(e: DownloadEntry): Pair<String, Int> {
        if (e.dmId < 0) return "Queued" to 0
        val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val q = DownloadManager.Query().setFilterById(e.dmId)
        dm.query(q)?.use { c ->
            if (c.moveToFirst()) {
                val status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                val downloaded = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                val pct = if (total > 0) ((downloaded * 100) / total).toInt().coerceIn(0, 100) else 0
                return when (status) {
                    DownloadManager.STATUS_SUCCESSFUL -> "Downloaded ✓" to 100
                    DownloadManager.STATUS_FAILED -> "Failed" to pct
                    DownloadManager.STATUS_PAUSED -> "Paused" to pct
                    DownloadManager.STATUS_RUNNING -> "Downloading… $pct%" to pct
                    else -> "Pending…" to pct
                }
            }
        }
        return "Unknown" to 0
    }

    private fun refresh() {
        items = DownloadsStore.list(this)
        findViewById<TextView>(R.id.downloads_empty).visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
    }

    private inner class DownloadAdapter : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(pos: Int) = items[pos]
        override fun getItemId(pos: Int) = pos.toLong()
        override fun getView(pos: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(parent.context).inflate(R.layout.item_download, parent, false)
            val e = items[pos]
            ImageLoader.loadInto(view.findViewById<ImageView>(R.id.item_poster), e.poster)
            view.findViewById<TextView>(R.id.item_title).text = e.title
            val (label, pct) = dmStatus(e)
            view.findViewById<TextView>(R.id.item_size).text = e.sizeLabel
            val statusView = view.findViewById<TextView>(R.id.item_status)
            statusView.text = label
            statusView.visibility = View.VISIBLE
            val prog = view.findViewById<ProgressBar>(R.id.item_progress)
            prog.visibility = if (label.startsWith("Download") || label.startsWith("Pending") || label.startsWith("Paused")) View.VISIBLE else View.GONE
            prog.progress = pct
            view.findViewById<Button>(R.id.btn_play_download).setOnClickListener {
                val item = Catalog.byId(this@DownloadsActivity, e.id, e.type) ?: TitleItem(
                    id = e.id, type = e.type, title = e.title, year = "", genres = emptyList(),
                    overview = "", poster = e.poster, backdrop = "", ott = emptyList(), anime = false,
                )
                if (label.startsWith("Downloaded")) {
                    val intent = KimoNav.itemIntent(this@DownloadsActivity, item)
                        .setClass(this@DownloadsActivity, PlayerActivity::class.java)
                        .putExtra("direct_url", Uri.fromFile(File(e.filePath)).toString())
                        .putExtra("direct_kind", "mp4")
                    startActivity(intent)
                } else {
                    Toast.makeText(this@DownloadsActivity, label, Toast.LENGTH_SHORT).show()
                }
            }
            view.findViewById<Button>(R.id.btn_cancel_download).setOnClickListener {
                val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                if (e.dmId >= 0) dm.remove(e.dmId)
                try { File(e.filePath).delete() } catch (_: Exception) {}
                DownloadsStore.remove(this@DownloadsActivity, e)
                refresh()
            }
            return view
        }
    }
}

class HistoryActivity : Activity() {
    private var items: List<HistoryEntry> = emptyList()
    private lateinit var adapter: HistoryAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_history)
        findViewById<View>(R.id.btn_history_back).setOnClickListener { finishWithFade() }
        findViewById<Button>(R.id.btn_clear_history).setOnClickListener {
            HistoryStore.clear(this); refresh()
        }
        adapter = HistoryAdapter()
        findViewById<ListView>(R.id.history_list).adapter = adapter
        refresh()
    }

    override fun onResume() { super.onResume(); refresh() }

    private fun refresh() {
        items = HistoryStore.list(this)
        findViewById<TextView>(R.id.history_empty).visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
    }

    private inner class HistoryAdapter : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(pos: Int) = items[pos]
        override fun getItemId(pos: Int) = pos.toLong()
        override fun getView(pos: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(parent.context).inflate(R.layout.item_history, parent, false)
            val e = items[pos]
            ImageLoader.loadInto(view.findViewById<ImageView>(R.id.item_poster), e.poster)
            view.findViewById<TextView>(R.id.item_title).text = e.title
            view.findViewById<ProgressBar>(R.id.item_progress).progress = (e.progress * 100).toInt().coerceIn(0, 100)
            view.findViewById<TextView>(R.id.item_meta).text =
                if (e.type == "tv") "S${e.season} E${e.episode} • ${"%.0f".format(e.progress * 100)}% watched" else "Movie • ${"%.0f".format(e.progress * 100)}% watched"
            view.setOnClickListener {
                val item = Catalog.byId(this@HistoryActivity, e.id, e.type) ?: TitleItem(
                    id = e.id, type = e.type, title = e.title, year = "", genres = emptyList(),
                    overview = "", poster = e.poster, backdrop = "", ott = emptyList(), anime = false,
                )
                KimoNav.openDetail(this@HistoryActivity, item)
            }
            return view
        }
    }
}

class PlaylistsActivity : Activity() {
    private var items: List<Playlist> = emptyList()
    private lateinit var adapter: PlaylistAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_playlists)
        findViewById<View>(R.id.btn_playlists_back).setOnClickListener { finishWithFade() }
        findViewById<Button>(R.id.btn_new_playlist).setOnClickListener {
            PlaylistDialog.promptName(this) { name ->
                PlaylistsStore.create(this, name); refresh()
            }
        }
        adapter = PlaylistAdapter()
        val list = findViewById<ListView>(R.id.playlists_list)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, pos, _ ->
            items.getOrNull(pos)?.let {
                startActivity(Intent(this, PlaylistDetailActivity::class.java).putExtra("name", it.name))
            }
        }
        refresh()
    }

    override fun onResume() { super.onResume(); refresh() }

    private fun refresh() {
        items = PlaylistsStore.list(this)
        findViewById<TextView>(R.id.playlists_empty).visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
    }

    private inner class PlaylistAdapter : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(pos: Int) = items[pos]
        override fun getItemId(pos: Int) = pos.toLong()
        override fun getView(pos: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(parent.context).inflate(R.layout.item_playlist, parent, false)
            val pl = items[pos]
            ImageLoader.loadInto(view.findViewById<ImageView>(R.id.pl_thumb), pl.items.firstOrNull()?.poster ?: "")
            view.findViewById<TextView>(R.id.pl_name).text = pl.name
            view.findViewById<TextView>(R.id.pl_count).text = "${pl.items.size} title${if (pl.items.size == 1) "" else "s"}"
            return view
        }
    }
}

class PlaylistDetailActivity : Activity() {
    private var playlistName: String = ""
    private var entries: List<PlaylistEntry> = emptyList()
    private lateinit var adapter: PosterAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_playlist_detail)
        playlistName = intent.getStringExtra("name") ?: ""
        findViewById<TextView>(R.id.playlist_detail_title).text = playlistName
        findViewById<View>(R.id.btn_playlist_detail_back).setOnClickListener { finishWithFade() }
        findViewById<Button>(R.id.btn_delete_playlist).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Delete playlist?")
                .setMessage("Remove “$playlistName”? This cannot be undone.")
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    PlaylistsStore.delete(this, playlistName); finish()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
        adapter = PosterAdapter()
        val grid = findViewById<GridView>(R.id.playlist_grid)
        grid.adapter = adapter
        grid.setOnItemClickListener { _, _, pos, _ ->
            entries.getOrNull(pos)?.let { e ->
                val item = Catalog.byId(this, e.id, e.type) ?: TitleItem(
                    id = e.id, type = e.type, title = e.title, year = "", genres = emptyList(),
                    overview = "", poster = e.poster, backdrop = "", ott = emptyList(), anime = false,
                )
                KimoNav.openDetail(this, item)
            }
        }
        grid.setOnItemLongClickListener { _, _, pos, _ ->
            entries.getOrNull(pos)?.let { e ->
                AlertDialog.Builder(this)
                    .setTitle("Remove from playlist?")
                    .setMessage("${e.title} will be removed from “$playlistName”.")
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        PlaylistsStore.removeItem(this, playlistName, e.id, e.type); refresh()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
            true
        }
        refresh()
    }

    override fun onResume() { super.onResume(); refresh() }

    private fun refresh() {
        entries = PlaylistsStore.list(this).firstOrNull { it.name == playlistName }?.items ?: emptyList()
        findViewById<TextView>(R.id.playlist_detail_empty).visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
    }

    private inner class PosterAdapter : BaseAdapter() {
        override fun getCount() = entries.size
        override fun getItem(pos: Int) = entries[pos]
        override fun getItemId(pos: Int) = pos.toLong()
        override fun getView(pos: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(parent.context).inflate(R.layout.item_poster, parent, false)
            val e = entries[pos]
            ImageLoader.loadInto(view.findViewById<ImageView>(R.id.poster_image), e.poster)
            view.findViewById<TextView>(R.id.poster_title).text = e.title
            return view
        }
    }
}
