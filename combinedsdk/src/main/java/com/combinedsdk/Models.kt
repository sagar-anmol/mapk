package com.combinedsdk

import org.json.JSONArray
import org.json.JSONObject

/** SDK configuration. [secret] is wrapped into the Android Keystore vault at init. */
data class SdkConfig(
    val secret: String,
    val kid: String = "k1",
    val baseUrl: String = DEFAULT_BASE,
    val ttlSec: Long = 600,
) {
    companion object {
        const val DEFAULT_BASE = "https://cdnbunny.247kimo.eu.org"
    }
}

/** A combined-resolver request. App code should use the factories below. */
data class CombinedRequest(
    val op: String = "combined",
    val type: String = "movie",
    val id: String,
    val season: Int = 1,
    val episode: Int = 1,
    val dub: String? = null,
    val audio: String? = null,
    val lang: String? = null,
    val servers: List<String>? = null,
    val providers: List<String>? = null,
    val verify: Boolean = false,
    val expand: Boolean = false,
    val stream: Boolean = false,
    val subtitles: Boolean = true,
    val opensubs: Boolean = false,
    val preferAlt: Boolean = false,
    val compact: Boolean = false,
    val format: String? = null,
    val ttlSec: Long = 600,
) {
    fun toMintJson(): JSONObject {
        val o = JSONObject()
        o.put("op", op); o.put("type", type); o.put("id", id)
        o.put("s", season); o.put("e", episode)
        dub?.let { o.put("dub", it) }
        audio?.let { o.put("audio", it) }
        lang?.let { o.put("lang", it) }
        servers?.let { o.put("servers", JSONArray(it)) }
        providers?.let { o.put("providers", JSONArray(it)) }
        if (verify) o.put("verify", 1)
        if (expand) o.put("expand", 1)
        if (stream) o.put("stream", 1)
        if (!subtitles) o.put("subtitles", 0)
        if (opensubs) o.put("opensubs", 1)
        if (preferAlt) o.put("preferAlt", 1)
        if (compact) o.put("compact", 1)
        format?.let { o.put("format", it) }
        o.put("ttlSec", ttlSec)
        return o
    }

    companion object {
        fun movie(id: Long, block: CombinedRequest.() -> CombinedRequest = { this }) =
            CombinedRequest(type = "movie", id = id.toString()).block()

        fun tv(id: Long, season: Int = 1, episode: Int = 1, block: CombinedRequest.() -> CombinedRequest = { this }) =
            CombinedRequest(type = "tv", id = id.toString(), season = season, episode = episode).block()
    }
}

data class TrackRef(val language: String?, val name: String?, val isDefault: Boolean, val url: String?)
data class VariantRef(val url: String?, val resolution: String?, val bandwidth: Long?, val codecs: String?, val frameRate: String?)
data class SubtitleRef(
    val source: String?, val display: String?, val label: String?, val language: String?,
    val format: String?, val url: String?, val group: String? = null, val providerSource: String? = null,
)

data class CombinedSource(
    val source: String,
    val provider: String,
    val providerId: String,
    val server: String,
    val kind: String,
    val url: String,
    val label: String? = null,
    val quality: String? = null,
    val verified: String? = null,
    val httpStatus: Int? = null,
    val contentType: String? = null,
    val sizeBytes: Long? = null,
    val headers: Map<String, String> = emptyMap(),
    val audioTracks: List<TrackRef> = emptyList(),
    val subtitleTracks: List<TrackRef> = emptyList(),
    val variants: List<VariantRef> = emptyList(),
    val subtitles: List<SubtitleRef> = emptyList(),
    val thumbnails: String? = null,
)

data class PlayableWithHeaders(val url: String, val headers: Map<String, String> = emptyMap())

data class CombinedResult(
    val raw: JSONObject,
    val title: String?,
    val year: String?,
    val warnings: List<String>,
    val best: CombinedSource?,
    val bestBySource: Map<String, CombinedSource?>,
    val sources: List<CombinedSource>,
    val subtitles: List<SubtitleRef>,
    val playable: List<String>,
    val playableWithHeaders: List<PlayableWithHeaders>,
) {
    /** First source suitable for the bundled player, or null. */
    fun playerSource(): CombinedSource? = best ?: sources.firstOrNull()
}

class CombinedException(val status: Int, message: String) : Exception("HTTP $status: $message")

internal object JsonParse {
    fun source(o: JSONObject): CombinedSource {
        fun tracks(key: String): List<TrackRef> {
            val arr = o.optJSONArray(key) ?: return emptyList()
            return List(arr.length()) { i ->
                val t = arr.optJSONObject(i) ?: JSONObject()
                TrackRef(
                    language = t.optString("language").takeIf { it.isNotEmpty() },
                    name = t.optString("name").takeIf { it.isNotEmpty() },
                    isDefault = t.optBoolean("default", false),
                    url = t.optString("url").takeIf { it.isNotEmpty() },
                )
            }
        }
        val headers = mutableMapOf<String, String>()
        o.optJSONObject("headers")?.let { h ->
            for (k in h.keys()) headers[k] = h.optString(k)
        }
        return CombinedSource(
            source = o.optString("source"),
            provider = o.optString("provider"),
            providerId = o.optString("providerId"),
            server = o.optString("server"),
            kind = o.optString("kind"),
            url = o.optString("url"),
            label = o.optString("label").takeIf { it.isNotEmpty() },
            quality = if (o.has("quality")) o.optString("quality").takeIf { it.isNotEmpty() } else null,
            verified = o.optString("verified").takeIf { it.isNotEmpty() },
            httpStatus = if (o.has("httpStatus")) o.optInt("httpStatus") else null,
            contentType = o.optString("contentType").takeIf { it.isNotEmpty() },
            sizeBytes = if (o.has("sizeBytes")) o.optLong("sizeBytes") else null,
            headers = headers,
            audioTracks = tracks("audioTracks"),
            subtitleTracks = tracks("subtitleTracks"),
            variants = o.optJSONArray("variants")?.let { arr ->
                List(arr.length()) { i ->
                    val v = arr.optJSONObject(i) ?: JSONObject()
                    VariantRef(
                        url = v.optString("url").takeIf { it.isNotEmpty() },
                        resolution = v.optString("resolution").takeIf { it.isNotEmpty() },
                        bandwidth = if (v.has("bandwidth")) v.optLong("bandwidth") else null,
                        codecs = v.optString("codecs").takeIf { it.isNotEmpty() },
                        frameRate = v.optString("frameRate").takeIf { it.isNotEmpty() },
                    )
                }
            } ?: emptyList(),
            subtitles = subtitles(o.optJSONArray("subtitles")),
            thumbnails = o.optString("thumbnails").takeIf { it.isNotEmpty() },
        )
    }

    fun subtitles(arr: JSONArray?): List<SubtitleRef> {
        if (arr == null) return emptyList()
        return List(arr.length()) { i ->
            val s = arr.optJSONObject(i) ?: JSONObject()
            SubtitleRef(
                source = s.optString("source").takeIf { it.isNotEmpty() },
                display = s.optString("display").takeIf { it.isNotEmpty() },
                label = s.optString("label").takeIf { it.isNotEmpty() },
                language = s.optString("language").takeIf { it.isNotEmpty() },
                format = s.optString("format").takeIf { it.isNotEmpty() },
                url = s.optString("url").takeIf { it.isNotEmpty() } ?: s.optString("file").takeIf { it.isNotEmpty() },
                group = s.optString("group").takeIf { it.isNotEmpty() },
                providerSource = s.optString("providerSource").takeIf { it.isNotEmpty() },
            )
        }
    }

    fun combined(o: JSONObject): CombinedResult {
        val sourcesArr = o.optJSONArray("sources")
        val sources = if (sourcesArr == null) emptyList() else List(sourcesArr.length()) { i ->
            source(sourcesArr.optJSONObject(i) ?: JSONObject())
        }
        val bestBySource = mutableMapOf<String, CombinedSource?>()
        o.optJSONObject("bestBySource")?.let { b ->
            for (k in b.keys()) bestBySource[k] = if (b.isNull(k)) null else source(b.optJSONObject(k) ?: JSONObject())
        }
        val playable = mutableListOf<String>()
        o.optJSONArray("playable")?.let { a -> for (i in 0 until a.length()) playable.add(a.optString(i)) }
        val playableWithHeaders = mutableListOf<PlayableWithHeaders>()
        o.optJSONArray("playableWithHeaders")?.let { a ->
            for (i in 0 until a.length()) {
                val it = a.optJSONObject(i) ?: continue
                val h = mutableMapOf<String, String>()
                it.optJSONObject("headers")?.let { hh -> for (k in hh.keys()) h[k] = hh.optString(k) }
                playableWithHeaders.add(PlayableWithHeaders(it.optString("url"), h))
            }
        }
        val warnings = mutableListOf<String>()
        o.optJSONArray("warnings")?.let { a -> for (i in 0 until a.length()) warnings.add(a.optString(i)) }
        return CombinedResult(
            raw = o,
            title = o.optString("title").takeIf { it.isNotEmpty() },
            year = if (o.has("year")) o.optString("year") else null,
            warnings = warnings,
            best = o.optJSONObject("best")?.let { source(it) },
            bestBySource = bestBySource,
            sources = sources,
            subtitles = subtitles(o.optJSONArray("subtitles")),
            playable = playable,
            playableWithHeaders = playableWithHeaders,
        )
    }
}
