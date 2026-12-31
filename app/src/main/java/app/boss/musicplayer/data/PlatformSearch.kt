package app.boss.musicplayer.data

import app.boss.musicplayer.model.Song
import app.boss.musicplayer.model.SourcePlugin
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * Built-in platform search producing LX-shaped [Song]s. Only "wy" (NetEase)
 * and "kw" (Kuwo) are implemented; other platforms return an empty list.
 *
 * Results shorter than 60s are dropped (previews / ringtones / interludes),
 * covers are upgraded to https, and [Song.musicInfoJson] carries the LX
 * musicInfo fields source scripts expect:
 * - wy: id, songmid, name, singer, albumName, albumId, interval, _types
 * - kw: hash, id, songmid, name, singer, albumName, albumId, interval, _types
 * (plus "source" and "img" on both).
 *
 * [source] is the plugin the results will be resolved through; it only
 * stamps sourceId/sourceName onto the songs and may be null.
 */
object PlatformSearch {

    private const val MIN_DURATION_SEC = 60
    private const val LIMIT = 50
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/124.0.0.0 Mobile Safari/537.36"

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    suspend fun search(platform: String, keyword: String, source: SourcePlugin?): List<Song> {
        val kw = keyword.trim()
        if (kw.isEmpty()) return emptyList()
        return withContext(Dispatchers.IO) {
            when (platform.lowercase()) {
                "wy" -> searchWy(kw, source)
                "kw" -> searchKw(kw, source)
                else -> emptyList()
            }
        }
    }

    // ------------------------------------------------------------------ wy

    private fun searchWy(keyword: String, source: SourcePlugin?): List<Song> {
        val url = "https://music.163.com/api/cloudsearch/pc".toHttpUrl().newBuilder()
            .addQueryParameter("s", keyword)
            .addQueryParameter("type", "1")
            .addQueryParameter("limit", LIMIT.toString())
            .addQueryParameter("offset", "0")
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Referer", "https://music.163.com/")
            .header("User-Agent", USER_AGENT)
            .build()
        val root = JSONObject(getString(request))
        val songs = root.optJSONObject("result")?.optJSONArray("songs") ?: return emptyList()

        val out = mutableListOf<Song>()
        for (i in 0 until songs.length()) {
            val item = songs.optJSONObject(i) ?: continue
            val id = item.optLong("id", 0L)
            if (id <= 0L) continue
            val name = clean(item.optString("name"))
            if (name.isEmpty()) continue
            val durationSec = ((item.optLong("dt", 0L).takeIf { it > 0 }
                ?: item.optLong("duration", 0L)) / 1000L).toInt()
            if (durationSec < MIN_DURATION_SEC) continue

            val artists = item.optJSONArray("ar") ?: item.optJSONArray("artists")
            val singer = joinNames(artists)
            val album = item.optJSONObject("al") ?: item.optJSONObject("album")
            val albumName = clean(album?.optString("name").orEmpty())
            val albumId = album?.optLong("id", 0L) ?: 0L
            val cover = httpsCover(album?.optString("picUrl").orEmpty())

            val musicInfo = JSONObject()
                .put("id", id)
                .put("songmid", id)
                .put("name", name)
                .put("singer", singer)
                .put("albumName", albumName)
                .put("albumId", albumId)
                .put("interval", formatInterval(durationSec))
                .put("source", "wy")
                .put("img", cover ?: "")
                .put("_types", wyTypes(item))

            out += Song(
                id = id.toString(),
                title = name,
                artist = singer,
                album = albumName,
                cover = cover,
                durationSec = durationSec,
                platform = "wy",
                sourceId = source?.id ?: "",
                sourceName = source?.name ?: "",
                musicInfoJson = musicInfo.toString(),
            )
        }
        return out
    }

    /** LX _types for NetEase, from the hr/sq/h/m/l quality blocks. */
    private fun wyTypes(item: JSONObject): JSONObject {
        val types = JSONObject()
        fun add(key: String, block: JSONObject?) {
            if (block != null) {
                types.put(key, JSONObject().put("size", block.optLong("size", 0L)))
            }
        }
        add("128k", item.optJSONObject("l") ?: item.optJSONObject("m"))
        add("320k", item.optJSONObject("h"))
        add("flac", item.optJSONObject("sq"))
        add("flac24bit", item.optJSONObject("hr"))
        if (types.length() == 0) {
            // Fall back to the privilege block's max bitrate.
            val maxBr = item.optJSONObject("privilege")?.optLong("maxbr", 0L) ?: 0L
            types.put("128k", JSONObject().put("size", 0L))
            if (maxBr >= 320_000L) types.put("320k", JSONObject().put("size", 0L))
            if (maxBr >= 999_000L) types.put("flac", JSONObject().put("size", 0L))
        }
        return types
    }

    // ------------------------------------------------------------------ kw

    private fun searchKw(keyword: String, source: SourcePlugin?): List<Song> {
        val url = "https://search.kuwo.cn/r.s".toHttpUrl().newBuilder()
            .addQueryParameter("all", keyword)
            .addQueryParameter("ft", "music")
            .addQueryParameter("itemset", "web_2013")
            .addQueryParameter("client", "kt")
            .addQueryParameter("pn", "0")
            .addQueryParameter("rn", LIMIT.toString())
            .addQueryParameter("rformat", "json")
            .addQueryParameter("encoding", "utf8")
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Referer", "https://www.kuwo.cn/")
            .header("User-Agent", USER_AGENT)
            .build()
        val root = JSONObject(getString(request))
        val list = root.optJSONArray("abslist") ?: return emptyList()

        val out = mutableListOf<Song>()
        for (i in 0 until list.length()) {
            val item = list.optJSONObject(i) ?: continue
            val rid = item.optString("MUSICRID").ifBlank { item.optString("musicrid") }
            val id = rid.substringAfterLast('_').ifBlank {
                item.optString("DC_TARGETID").ifBlank { item.optString("id") }
            }.trim()
            if (id.isEmpty()) continue
            val name = clean(item.optString("NAME").ifBlank { item.optString("name") })
            if (name.isEmpty()) continue
            val durationSec = item.optString("DURATION").toIntOrNull()
                ?: item.optInt("duration", 0)
            if (durationSec < MIN_DURATION_SEC) continue

            val singer = clean(item.optString("ARTIST").ifBlank { item.optString("artist") })
            val albumName = clean(item.optString("ALBUM").ifBlank { item.optString("album") })
            val albumId = item.optString("ALBUMID").ifBlank { item.optString("albumId") }
            val cover = kwCover(item)
            // Kuwo search has no hash field (that is Kugou); keep the LX
            // field present, preferring a real hash if the API sends one.
            val hash = item.optString("hash").ifBlank { id }

            val musicInfo = JSONObject()
                .put("hash", hash)
                .put("id", id)
                .put("songmid", id)
                .put("name", name)
                .put("singer", singer)
                .put("albumName", albumName)
                .put("albumId", albumId)
                .put("interval", formatInterval(durationSec))
                .put("source", "kw")
                .put("img", cover ?: "")
                .put("_types", kwTypes(item))

            out += Song(
                id = id,
                title = name,
                artist = singer,
                album = albumName,
                cover = cover,
                durationSec = durationSec,
                platform = "kw",
                sourceId = source?.id ?: "",
                sourceName = source?.name ?: "",
                musicInfoJson = musicInfo.toString(),
            )
        }
        return out
    }

    private fun kwCover(item: JSONObject): String? {
        val direct = item.optString("albumpic")
            .ifBlank { item.optString("pic") }
            .ifBlank { item.optString("hts_MVPIC") }
        if (direct.startsWith("http")) return httpsCover(direct)
        val short = item.optString("web_albumpic_short")
        if (short.isNotBlank()) {
            return "https://img1.kuwo.cn/star/albumcover/" + short.trimStart('/')
        }
        return null
    }

    /** LX _types for Kuwo, parsed from the N_MINFO/MINFO bitrate list. */
    private fun kwTypes(item: JSONObject): JSONObject {
        val info = item.optString("N_MINFO").ifBlank { item.optString("MINFO") }
        val types = JSONObject()
        // Entries look like: level:ff,bitrate:2000,format:flac,size:25.6Mb
        for (entry in info.split(';')) {
            val fields = entry.split(',').mapNotNull { part ->
                val kv = part.split(':', limit = 2)
                if (kv.size == 2) kv[0].trim() to kv[1].trim() else null
            }.toMap()
            val format = fields["format"]?.lowercase().orEmpty()
            val bitrate = fields["bitrate"]?.toIntOrNull() ?: 0
            val size = fields["size"].orEmpty()
            val key = when {
                format == "flac" && bitrate >= 4000 -> "flac24bit"
                format == "flac" -> "flac"
                bitrate >= 320 -> "320k"
                bitrate >= 128 -> "128k"
                else -> null
            } ?: continue
            if (!types.has(key)) types.put(key, JSONObject().put("size", size))
        }
        if (types.length() == 0) {
            types.put("128k", JSONObject().put("size", ""))
            types.put("320k", JSONObject().put("size", ""))
        }
        return types
    }

    // -------------------------------------------------------------- helpers

    private fun getString(request: Request): String {
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} from ${request.url.host}")
            }
            if (body.isBlank()) throw IOException("empty response from ${request.url.host}")
            return body
        }
    }

    private fun joinNames(array: JSONArray?): String {
        if (array == null) return ""
        val names = mutableListOf<String>()
        for (i in 0 until array.length()) {
            val name = clean(array.optJSONObject(i)?.optString("name").orEmpty())
            if (name.isNotEmpty()) names += name
        }
        return names.joinToString("、")
    }

    private fun httpsCover(url: String): String? {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return null
        return when {
            trimmed.startsWith("https://") -> trimmed
            trimmed.startsWith("http://") -> "https://" + trimmed.removePrefix("http://")
            trimmed.startsWith("//") -> "https:$trimmed"
            else -> null
        }
    }

    private fun formatInterval(durationSec: Int): String {
        val min = durationSec / 60
        val sec = durationSec % 60
        return "%02d:%02d".format(min, sec)
    }

    /** Strips highlight tags and decodes the common HTML entities. */
    private fun clean(raw: String): String = raw
        .replace(Regex("<[^>]*>"), "")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&nbsp;", " ")
        .trim()
}
