package com.combinedsdk

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView

/**
 * Media3/ExoPlayer wrapper with per-source headers, audio/subtitle/quality
 * selection helpers, and automatic failover through a source queue.
 *
 * Attach to a view with [attach]. Play [CombinedResult.best] (or any source):
 * ```kotlin
 * val player = CombinedPlayer(context)
 * player.attach(playerView)
 * player.play(result.best!!, result.sources)
 * player.selectAudio("hi")     // language code from audioTracks[].language
 * player.selectSubtitle("en")  // or null to turn subtitles off
 * ```
 */
class CombinedPlayer(context: Context) {
    val player: ExoPlayer = ExoPlayer.Builder(context.applicationContext).build()

    /** Called when every queued source failed to play. */
    var onFatalError: ((PlaybackException) -> Unit)? = null

    private var queue: List<CombinedSource> = emptyList()
    private var index: Int = -1

    init {
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                if (index + 1 < queue.size) {
                    index++
                    playAt(index)
                } else {
                    onFatalError?.invoke(error)
                }
            }
        })
    }

    fun attach(view: PlayerView) {
        view.player = player
    }

    fun play(source: CombinedSource, queue: List<CombinedSource> = listOf(source)) {
        this.queue = queue
        index = queue.indexOf(source).takeIf { it >= 0 } ?: 0
        playAt(index)
    }

    fun playUrl(url: String, headers: Map<String, String> = emptyMap(), kind: String = "hls") {
        val s = CombinedSource(
            source = "b1", provider = "custom", providerId = "custom", server = "custom",
            kind = kind, url = url, headers = headers,
        )
        play(s)
    }

    private fun playAt(i: Int) {
        val source = queue.getOrNull(i) ?: return
        val factory = DefaultHttpDataSource.Factory()
            .setUserAgent("Mozilla/5.0 (Linux; Android; KimoTv/1.0)")
            .setDefaultRequestProperties(source.headers)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(12_000)
            .setReadTimeoutMs(15_000)
        val item = MediaItem.fromUri(source.url)
        val url = source.url.lowercase()
        val isDash = source.kind == "dash" || url.contains(".mpd")
        // Direct files (.mp4/.mkv/.mkp/etc.) must be progressive. Treating
        // every non-.mp4 URL as HLS made direct-file sources fail or hang.
        val isHls = source.kind == "hls" || url.contains(".m3u8") || url.contains("/hls/")
        val mediaSource = when {
            isDash -> DashMediaSource.Factory(factory).createMediaSource(item)
            isHls -> HlsMediaSource.Factory(factory).createMediaSource(item)
            else -> ProgressiveMediaSource.Factory(factory).createMediaSource(item)
        }
        player.setMediaSource(mediaSource)
        player.prepare()
        player.playWhenReady = true
    }

    /** Prefer an audio language (e.g. "hi", "en", "tel"); falls back to player default if absent. */
    fun selectAudio(language: String?) {
        val b = player.trackSelectionParameters.buildUpon()
        b.setPreferredAudioLanguage(language?.takeIf { it.isNotEmpty() })
        player.trackSelectionParameters = b.build()
    }

    /** Prefer a subtitle language, or pass null/"" to disable subtitles. */
    fun selectSubtitle(language: String?) {
        val b = player.trackSelectionParameters.buildUpon()
        b.setPreferredTextLanguage(language?.takeIf { it.isNotEmpty() })
        player.trackSelectionParameters = b.build()
    }

    /** Prefer a video height in pixels (e.g. 1080); 0 = auto/highest. */
    fun selectQuality(maxHeight: Int) {
        val b = player.trackSelectionParameters.buildUpon()
        if (maxHeight > 0) b.setMaxVideoSize(maxHeight * 10000, maxHeight) else b.clearVideoSizeConstraints()
        player.trackSelectionParameters = b.build()
    }

    fun release() {
        player.release()
    }
}
