package com.combinedsdk.kimotv

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.media3.ui.PlayerView
import com.combinedsdk.CombinedPlayer
import com.combinedsdk.CombinedRequest
import com.combinedsdk.CombinedResult
import com.combinedsdk.CombinedSource

class PlayerActivity : Activity() {

    private lateinit var item: TitleItem
    private var season = 1
    private var episode = 1
    private var result: CombinedResult? = null
    private var current: CombinedSource? = null
    private lateinit var player: CombinedPlayer

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_player)

        val id = intent.getIntExtra("tmdb_id", 0)
        val type = intent.getStringExtra("type") ?: "movie"
        item = Catalog.byId(this, id, type) ?: TitleItem(
            id = id, type = type, title = intent.getStringExtra("title") ?: "",
            year = intent.getStringExtra("year") ?: "", genres = emptyList(),
            overview = "", poster = intent.getStringExtra("poster") ?: "", backdrop = "",
            ott = emptyList(), anime = false,
        )
        season = intent.getIntExtra("season", 1)
        episode = intent.getIntExtra("episode", 1)
        findViewById<TextView>(R.id.player_title).text =
            if (item.type == "tv") "${item.title} S$season:E$episode" else item.title

        player = CombinedPlayer(this)
        player.attach(findViewById<PlayerView>(R.id.player_view))
        player.onFatalError = { runOnUiThread { showError() } }

        findViewById<Button>(R.id.btn_server).setOnClickListener { showServerChooser() }
        findViewById<Button>(R.id.btn_audio).setOnClickListener {
            val langs = current?.audioTracks?.mapNotNull { it.language }?.distinct().orEmpty()
            if (langs.isEmpty()) toast("Single audio track") else showChooser(langs) { lang ->
                player.selectAudio(lang); toast("Audio: $lang")
            }
        }
        findViewById<Button>(R.id.btn_subs).setOnClickListener {
            val langs = (current?.subtitleTracks?.mapNotNull { it.language } ?: emptyList()) +
                (result?.subtitles?.mapNotNull { it.language } ?: emptyList())
            val opts = (listOf<String?>(null) + langs.distinct())
            showChooser(opts.map { it ?: "Off" }) { choice ->
                val lang = if (choice == "Off") null else choice
                player.selectSubtitle(lang)
            }
        }
        findViewById<Button>(R.id.btn_player_retry).setOnClickListener { load() }

        val direct = intent.getStringExtra("direct_url")
        if (!direct.isNullOrBlank()) {
            val src = CombinedSource(
                source = "b1", provider = "direct", providerId = "direct", server = "direct",
                kind = intent.getStringExtra("direct_kind") ?: "mp4", url = direct,
            )
            findViewById<View>(R.id.player_loading).visibility = View.GONE
            current = src
            player.play(src)
            setStatus(src)
        } else {
            load()
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun load() {
        findViewById<View>(R.id.player_loading).visibility = View.VISIBLE
        findViewById<View>(R.id.player_error).visibility = View.GONE
        KimoSdk.sdk.fetchCombined(
            CombinedRequest(type = item.type, id = item.id.toString(), season = season, episode = episode, verify = true, expand = true)
        ) { res ->
            res.onSuccess { data ->
                runOnUiThread {
                    result = data
                    val best = data.best
                    if (best == null) showError() else {
                        findViewById<View>(R.id.player_loading).visibility = View.GONE
                        playSource(best)
                    }
                }
            }.onFailure { runOnUiThread { showError() } }
        }
    }

    private fun playSource(source: CombinedSource) {
        current = source
        player.play(source, result?.sources ?: listOf(source))
        setStatus(source)
    }

    private fun setStatus(source: CombinedSource) {
        findViewById<TextView>(R.id.player_status).text =
            "${source.provider} • ${source.label ?: source.kind} ${source.quality ?: ""}".trim()
    }

    private fun showError() {
        findViewById<View>(R.id.player_loading).visibility = View.GONE
        findViewById<View>(R.id.player_error).visibility = View.VISIBLE
    }

    private fun showChooser(options: List<String>, onPick: (String) -> Unit) {
        if (options.isEmpty()) { toast(getString(R.string.no_results)); return }
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 32, 48, 32) }
        for (opt in options) {
            val tv = TextView(this).apply {
                text = opt; textSize = 16f
                setTextColor(resources.getColor(R.color.text_primary, theme))
                setPadding(24, 22, 24, 22)
            }
            container.addView(tv)
        }
        val dialog = AlertDialog.Builder(this).setView(container).create()
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i)
            child.setOnClickListener { onPick(options[i]); dialog.dismiss() }
        }
        dialog.show()
    }

    private fun showServerChooser() {
        val data = result ?: return
        val labels = data.sources.map { "${it.provider} • ${it.label ?: it.kind} ${it.quality ?: ""}".trim() }
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 32, 48, 32) }
        for ((i, s) in data.sources.withIndex()) {
            val tv = TextView(this).apply {
                text = labels[i]; textSize = 15f
                setTextColor(resources.getColor(R.color.text_primary, theme))
                setPadding(24, 22, 24, 22)
            }
            tv.setOnClickListener { playSource(s) }
            container.addView(tv)
        }
        AlertDialog.Builder(this).setView(container).create().apply {
            setOnShowListener {
                for (i in 0 until container.childCount) {
                    val child = container.getChildAt(i)
                    child.setOnClickListener { playSource(data.sources[i]); dismiss() }
                }
            }
            show()
        }
    }

    override fun onPause() {
        super.onPause()
        val dur = player.player.duration
        if (dur > 0) {
            HistoryStore.add(
                this,
                HistoryEntry(
                    item.id, item.type, item.title, item.poster,
                    (player.player.currentPosition.toFloat() / dur), season, episode,
                )
            )
        }
        player.player.pause()
    }

    override fun onDestroy() {
        player.release()
        super.onDestroy()
    }
}
