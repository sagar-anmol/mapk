package com.combinedsdk.kimotv

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.widget.EditText
import android.widget.Toast
import com.combinedsdk.CombinedRequest
import com.combinedsdk.CombinedSource
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class HistoryEntry(
    val id: Int, val type: String, val title: String, val poster: String,
    val progress: Float, val season: Int = 1, val episode: Int = 1,
)

data class DownloadEntry(
    val id: Int, val type: String, val title: String, val poster: String,
    val filePath: String, val dmId: Long, val sizeLabel: String,
)

data class PlaylistEntry(val id: Int, val type: String, val title: String, val poster: String)
data class Playlist(val name: String, val items: MutableList<PlaylistEntry>)

object HistoryStore {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("kimotv_history", Context.MODE_PRIVATE)

    @Synchronized fun list(ctx: Context): MutableList<HistoryEntry> {
        val arr = try { JSONArray(prefs(ctx).getString("items", "[]")) } catch (_: Exception) { JSONArray() }
        return MutableList(arr.length()) { i ->
            val o = arr.optJSONObject(i) ?: JSONObject()
            HistoryEntry(
                o.optInt("id"), o.optString("type", "movie"), o.optString("title"), o.optString("poster"),
                o.optDouble("progress", 0.0).toFloat(), o.optInt("season", 1), o.optInt("episode", 1),
            )
        }
    }

    @Synchronized fun save(ctx: Context, list: List<HistoryEntry>) {
        val arr = JSONArray(list.map {
            JSONObject().put("id", it.id).put("type", it.type).put("title", it.title).put("poster", it.poster)
                .put("progress", it.progress.toDouble()).put("season", it.season).put("episode", it.episode)
        })
        prefs(ctx).edit().putString("items", arr.toString()).apply()
    }

    @Synchronized fun add(ctx: Context, e: HistoryEntry) {
        val list = list(ctx).filterNot { it.id == e.id && it.type == e.type && it.season == e.season && it.episode == e.episode }.toMutableList()
        list.add(0, e)
        save(ctx, list)
    }

    @Synchronized fun clear(ctx: Context) = prefs(ctx).edit().clear().apply()
}

object DownloadsStore {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("kimotv_downloads", Context.MODE_PRIVATE)

    @Synchronized fun list(ctx: Context): MutableList<DownloadEntry> {
        val arr = try { JSONArray(prefs(ctx).getString("items", "[]")) } catch (_: Exception) { JSONArray() }
        return MutableList(arr.length()) { i ->
            val o = arr.optJSONObject(i) ?: JSONObject()
            DownloadEntry(
                o.optInt("id"), o.optString("type", "movie"), o.optString("title"), o.optString("poster"),
                o.optString("filePath"), o.optLong("dmId", -1), o.optString("size"),
            )
        }
    }

    @Synchronized fun save(ctx: Context, list: List<DownloadEntry>) {
        val arr = JSONArray(list.map {
            JSONObject().put("id", it.id).put("type", it.type).put("title", it.title).put("poster", it.poster)
                .put("filePath", it.filePath).put("dmId", it.dmId).put("size", it.sizeLabel)
        })
        prefs(ctx).edit().putString("items", arr.toString()).apply()
    }

    @Synchronized fun add(ctx: Context, e: DownloadEntry) {
        val list = list(ctx).filterNot { it.id == e.id && it.type == e.type && it.filePath == e.filePath }.toMutableList()
        list.add(0, e); save(ctx, list)
    }

    @Synchronized fun remove(ctx: Context, e: DownloadEntry) {
        save(ctx, list(ctx).filterNot { it.id == e.id && it.type == e.type && it.filePath == e.filePath })
    }
}

object PlaylistsStore {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("kimotv_playlists", Context.MODE_PRIVATE)

    @Synchronized fun list(ctx: Context): MutableList<Playlist> {
        val arr = try { JSONArray(prefs(ctx).getString("items", "[]")) } catch (_: Exception) { JSONArray() }
        return MutableList(arr.length()) { i ->
            val o = arr.optJSONObject(i) ?: JSONObject()
            val itemsArr = o.optJSONArray("items") ?: JSONArray()
            Playlist(
                o.optString("name"),
                MutableList(itemsArr.length()) { j ->
                    val it = itemsArr.optJSONObject(j) ?: JSONObject()
                    PlaylistEntry(it.optInt("id"), it.optString("type", "movie"), it.optString("title"), it.optString("poster"))
                },
            )
        }
    }

    @Synchronized fun save(ctx: Context, list: List<Playlist>) {
        val arr = JSONArray(list.map { pl ->
            JSONObject().put("name", pl.name).put(
                "items",
                JSONArray(pl.items.map {
                    JSONObject().put("id", it.id).put("type", it.type).put("title", it.title).put("poster", it.poster)
                })
            )
        })
        prefs(ctx).edit().putString("items", arr.toString()).apply()
    }

    @Synchronized fun create(ctx: Context, name: String): Playlist {
        val list = list(ctx)
        list.firstOrNull { it.name == name }?.let { return it }
        val pl = Playlist(name, mutableListOf())
        list.add(0, pl); save(ctx, list)
        return pl
    }

    @Synchronized fun addTo(ctx: Context, name: String, entry: PlaylistEntry): Boolean {
        val list = list(ctx)
        val pl = list.firstOrNull { it.name == name } ?: return false
        if (pl.items.any { it.id == entry.id && it.type == entry.type }) return false
        pl.items.add(entry); save(ctx, list)
        return true
    }

    @Synchronized fun removeItem(ctx: Context, name: String, id: Int, type: String) {
        val list = list(ctx)
        list.firstOrNull { it.name == name }?.items?.removeAll { it.id == id && it.type == type }
        save(ctx, list)
    }

    @Synchronized fun delete(ctx: Context, name: String) {
        save(ctx, list(ctx).filterNot { it.name == name })
    }
}

object DownloadHelper {
    private val main = Handler(Looper.getMainLooper())

    fun download(ctx: Context, item: TitleItem, season: Int = 1, episode: Int = 1) {
        KimoSdk.sdk.fetchCombined(
            CombinedRequest(type = item.type, id = item.id.toString(), season = season, episode = episode, subtitles = false)
        ) { res ->
            val best = res.getOrNull()?.sources?.firstOrNull { it.kind == "mp4" }
            main.post {
                if (best == null) {
                    Toast.makeText(ctx, "Not available yet — streaming only for this source", Toast.LENGTH_LONG).show()
                } else {
                    start(ctx, item, best, season, episode)
                }
            }
        }
    }

    fun start(ctx: Context, item: TitleItem, source: CombinedSource, season: Int = 1, episode: Int = 1) {
        if (source.kind != "mp4") {
            Toast.makeText(ctx, "Not available yet — streaming only for this source", Toast.LENGTH_LONG).show()
            return
        }
        val fileName = "${item.title} S${season}E${episode}.mp4".replace(Regex("[^A-Za-z0-9 ._-]"), "_")
        val req = DownloadManager.Request(Uri.parse(source.url))
            .setTitle(item.title)
            .setMimeType("video/mp4")
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "KimoTv/$fileName")
        source.headers.forEach { (k, v) -> req.addRequestHeader(k, v) }
        val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val dmId = dm.enqueue(req)
        val path = "/storage/emulated/0/Download/KimoTv/$fileName"
        val sizeLabel = source.sizeBytes?.let { "%.1f MB".format(it / 1_000_000.0) } ?: ""
        DownloadsStore.add(ctx, DownloadEntry(item.id, item.type, item.title, item.poster, path, dmId, sizeLabel))
        Toast.makeText(ctx, "Download started", Toast.LENGTH_SHORT).show()
    }
}

object PlaylistDialog {
    fun showAdd(activity: Activity, item: TitleItem) {
        val playlists = PlaylistsStore.list(activity)
        val entry = PlaylistEntry(item.id, item.type, item.title, item.poster)
        val names = playlists.map { it.name } + "+ New Playlist"
        AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.add_to_playlist))
            .setItems(names.toTypedArray()) { _, which ->
                if (which == names.lastIndex) {
                    promptName(activity) { name ->
                        PlaylistsStore.create(activity, name)
                        PlaylistsStore.addTo(activity, name, entry)
                        Toast.makeText(activity, "Added to $name", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    val name = names[which]
                    val added = PlaylistsStore.addTo(activity, name, entry)
                    Toast.makeText(activity, if (added) "Added to $name" else "Already in $name", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    fun promptName(activity: Activity, onCreated: (String) -> Unit) {
        val input = EditText(activity).apply { hint = "Playlist name" }
        AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.new_playlist))
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) onCreated(name)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
