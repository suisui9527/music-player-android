package app.boss.musicplayer.model

import kotlinx.serialization.Serializable

/**
 * A single track as produced by platform search (see PlatformSearch) and
 * persisted in favorites / history / playlists.
 *
 * [platform] is the LX platform key: "kw" (Kuwo), "kg" (Kugou), "tx" (QQ),
 * "wy" (NetEase), "mg" (Migu) or "local".
 * [musicInfoJson] is the LX `musicInfo` object serialized as JSON; it is
 * handed verbatim to the source script when resolving a play URL / lyric.
 */
@Serializable
data class Song(
    val id: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val cover: String? = null,
    val durationSec: Int = 0,
    val platform: String,
    val sourceId: String,
    val sourceName: String,
    val musicInfoJson: String = "{}",
) {
    /** Stable identity across lists: same track from same source dedupes. */
    val uniqueKey: String
        get() = "$platform:$id:$sourceId"
}

/**
 * An imported music-source script.
 *
 * [kind] is "lx" for LX Music custom-source scripts (globalThis.lx) or
 * "own" for this app's own format (global `source` object with
 * search/playUrl/lyric). [lxPlatforms] holds the platform keys the script
 * declared in its `inited` payload (e.g. ["kw", "wy"]).
 * [approvedDomains] is the user-approved host whitelist (exact host or any
 * subdomain of an entry) the script is allowed to reach over HTTP.
 */
@Serializable
data class SourcePlugin(
    val id: String,
    val name: String,
    val version: String = "",
    val author: String = "",
    val code: String,
    val kind: String = "lx",
    val lxPlatforms: List<String> = emptyList(),
    val approvedDomains: List<String> = emptyList(),
    val enabled: Boolean = true,
)

@Serializable
data class Playlist(
    val id: String,
    val name: String,
    val songs: List<Song> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
)

@Serializable
data class LyricLine(
    val timeSec: Double,
    val text: String,
)

/** Rolling success/failure counters for one source, keyed by source id. */
@Serializable
data class SourceHealth(
    val attempts: Int = 0,
    val successes: Int = 0,
    val failures: Int = 0,
    val consecutiveFailures: Int = 0,
    val lastSuccessAt: Long? = null,
    val lastError: String? = null,
) {
    /** 0.0..1.0; 0.0 when nothing has been attempted yet. */
    val successRate: Double
        get() = if (attempts <= 0) 0.0 else successes.toDouble() / attempts.toDouble()
}

/**
 * Minimal LRC parser: `[mm:ss.xx]text`, multiple time tags per line,
 * `[offset:+123]` (milliseconds, applied to every line), metadata tags
 * ([ti:], [ar:], ...) ignored. Lines are returned sorted by time;
 * empty-text lines are dropped.
 */
object LrcParser {

    private val timeTag = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val offsetTag = Regex("""\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)

    fun parse(lrc: String): List<LyricLine> {
        if (lrc.isBlank()) return emptyList()
        val offsetSec = (offsetTag.find(lrc)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L) / 1000.0
        val lines = mutableListOf<LyricLine>()
        for (raw in lrc.lineSequence()) {
            val tags = timeTag.findAll(raw).toList()
            if (tags.isEmpty()) continue
            val text = raw.replace(timeTag, "").trim()
            if (text.isEmpty()) continue
            for (tag in tags) {
                val min = tag.groupValues.getOrNull(1)?.toIntOrNull() ?: continue
                val sec = tag.groupValues.getOrNull(2)?.toIntOrNull() ?: continue
                val fracRaw = tag.groupValues.getOrNull(3).orEmpty()
                val frac = when (fracRaw.length) {
                    0 -> 0.0
                    1 -> (fracRaw.toIntOrNull() ?: 0) / 10.0
                    2 -> (fracRaw.toIntOrNull() ?: 0) / 100.0
                    else -> (fracRaw.take(3).toIntOrNull() ?: 0) / 1000.0
                }
                val time = (min * 60 + sec + frac + offsetSec).coerceAtLeast(0.0)
                lines += LyricLine(timeSec = time, text = text)
            }
        }
        return lines.sortedBy { it.timeSec }
    }
}
