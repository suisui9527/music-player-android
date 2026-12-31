package app.boss.musicplayer.engine

/**
 * Static analysis of an imported source script at import time: header
 * metadata, the hosts it mentions (candidate whitelist for user approval),
 * and which format it is. Nothing here executes the script.
 */
object SourceImport {

    private val headerComment = Regex("""/\*\*?([\s\S]*?)\*/""")
    private val urlHost = Regex("""(?i)\b(?:https?|wss?)://([a-z0-9][a-z0-9.-]*[a-z0-9])(?::\d+)?""")
    private val protocolRelativeHost = Regex("""(?i)["'`](?:https?:)?//([a-z0-9][a-z0-9.-]*[a-z0-9])(?::\d+)?/""")

    /**
     * Reads @name / @version / @author from the leading JSDoc header
     * (LX format). Falls back to scanning the whole file when there is no
     * header block. Returns (name, version, author); name defaults to
     * "未命名音源", the others to "".
     */
    fun parseMeta(code: String): Triple<String, String, String> {
        val header = headerComment.find(code.trimStart())?.groupValues?.getOrNull(1)
            ?.takeIf { it.contains('@') }
            ?: code
        fun field(tag: String): String {
            val match = Regex("""(?m)^[\s*]*@$tag\b[ \t]*(.+?)[ \t]*$""").find(header)
            return match?.groupValues?.getOrNull(1)?.trim()?.trimEnd('*')?.trim().orEmpty()
        }
        val name = field("name").ifBlank { "未命名音源" }
        return Triple(name, field("version"), field("author"))
    }

    /**
     * Every host mentioned in a URL (http/https/ws/wss or protocol-relative
     * in a string literal), lowercased, de-duplicated, in first-seen order.
     * Hosts without a dot (e.g. "localhost") are dropped. This is a
     * candidate list for the user to approve, not a guarantee the script
     * only talks to these hosts (it could build URLs dynamically, which the
     * engine's whitelist will then block).
     */
    fun extractDomains(code: String): List<String> {
        val found = LinkedHashSet<String>()
        for (regex in listOf(urlHost, protocolRelativeHost)) {
            for (match in regex.findAll(code)) {
                val host = match.groupValues.getOrNull(1)?.lowercase()?.trimEnd('.').orEmpty()
                if (host.contains('.') && !host.contains("..")) found += host
            }
        }
        return found.toList()
    }

    /**
     * "lx" for LX Music custom sources (globalThis.lx / window.lx /
     * EVENT_NAMES), "own" for this app's format (a global `source` object
     * with search/playUrl/lyric, or an ES-module default export of one).
     * Unknown scripts default to "lx", the common import format.
     */
    fun detectKind(code: String): String {
        val lxMarkers = listOf(
            "globalThis.lx", "window.lx", "EVENT_NAMES", "lx.send", "lx.on", "lx.request",
        )
        if (lxMarkers.any { code.contains(it) }) return "lx"
        val ownMarkers = listOf(
            "globalThis.source", "playUrl", "export default",
        )
        val looksOwn = ownMarkers.any { code.contains(it) } ||
            (Regex("""(?m)^\s*(?:const|let|var)\s+source\s*=""").containsMatchIn(code) &&
                (code.contains("search") || code.contains("lyric")))
        return if (looksOwn) "own" else "lx"
    }
}
