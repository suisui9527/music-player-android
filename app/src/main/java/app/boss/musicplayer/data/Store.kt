package app.boss.musicplayer.data

import android.content.Context
import android.util.Log
import app.boss.musicplayer.model.Playlist
import app.boss.musicplayer.model.Song
import app.boss.musicplayer.model.SourceHealth
import app.boss.musicplayer.model.SourcePlugin
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * JSON-file persistence in filesDir: sources.json / favorites.json /
 * history.json / playlists.json / health.json.
 *
 * Safety rules:
 * - A file that fails to decode is copied aside to `<name>.corrupt`
 *   (timestamped if that already exists) and remembered in [loadFailed].
 * - While a file is in [loadFailed], an empty collection is never written
 *   over it, so a bad decode can never wipe the user's data. Writing a
 *   non-empty collection is allowed (the corrupt original is preserved in
 *   the .corrupt backup) and clears the guard for that file.
 * - Writes go to `<name>.tmp` then rename, so a crash mid-write cannot
 *   truncate the live file.
 *
 * All mutators update the StateFlow first, then persist; they are safe to
 * call from any dispatcher.
 */
class AppStore(context: Context) {

    private val filesDir: File = context.applicationContext.filesDir
    private val mutex = Mutex()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _sources = MutableStateFlow<List<SourcePlugin>>(emptyList())
    val sources: StateFlow<List<SourcePlugin>> = _sources.asStateFlow()

    private val _favorites = MutableStateFlow<List<Song>>(emptyList())
    val favorites: StateFlow<List<Song>> = _favorites.asStateFlow()

    private val _history = MutableStateFlow<List<Song>>(emptyList())
    val history: StateFlow<List<Song>> = _history.asStateFlow()

    private val _playlists = MutableStateFlow<List<Playlist>>(emptyList())
    val playlists: StateFlow<List<Playlist>> = _playlists.asStateFlow()

    private val _health = MutableStateFlow<Map<String, SourceHealth>>(emptyMap())
    val health: StateFlow<Map<String, SourceHealth>> = _health.asStateFlow()

    /** File names whose last decode failed; guarded against empty overwrite. */
    private val loadFailed = mutableSetOf<String>()

    suspend fun load() {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                read(SOURCES_FILE, ListSerializer(SourcePlugin.serializer()))?.let { _sources.value = it }
                read(FAVORITES_FILE, ListSerializer(Song.serializer()))?.let { _favorites.value = it }
                read(HISTORY_FILE, ListSerializer(Song.serializer()))?.let { _history.value = it }
                read(PLAYLISTS_FILE, ListSerializer(Playlist.serializer()))?.let { _playlists.value = it }
                read(
                    HEALTH_FILE,
                    MapSerializer(String.serializer(), SourceHealth.serializer()),
                )?.let { _health.value = it }
            }
        }
    }

    /**
     * Persists the source list and reports whether it actually reached
     * disk. Returns false (instead of swallowing the failure) when
     * encoding fails, the write fails, or the load-failed guard skips
     * the write; on failure the in-memory list is rolled back so the
     * UI never shows an enabled source that is not on disk (§5.1-3).
     */
    suspend fun saveSources(list: List<SourcePlugin>): Boolean {
        mutex.withLock {
            val previous = _sources.value
            _sources.value = list
            val ok = persist(SOURCES_FILE, ListSerializer(SourcePlugin.serializer()), list, list.isEmpty())
            if (!ok) _sources.value = previous
            return ok
        }
    }

    /** Adds the song to favorites, or removes it if already favorited. */
    suspend fun toggleFavorite(song: Song) {
        mutex.withLock {
            val current = _favorites.value
            val next = if (current.any { it.uniqueKey == song.uniqueKey }) {
                current.filterNot { it.uniqueKey == song.uniqueKey }
            } else {
                listOf(song) + current
            }
            _favorites.value = next
            persist(FAVORITES_FILE, ListSerializer(Song.serializer()), next, next.isEmpty())
        }
    }

    /** Most-recent-first, deduped by uniqueKey, capped at [HISTORY_LIMIT]. */
    suspend fun addHistory(song: Song) {
        mutex.withLock {
            val next = (listOf(song) + _history.value.filterNot { it.uniqueKey == song.uniqueKey })
                .take(HISTORY_LIMIT)
            _history.value = next
            persist(HISTORY_FILE, ListSerializer(Song.serializer()), next, next.isEmpty())
        }
    }

    suspend fun savePlaylists(list: List<Playlist>) {
        mutex.withLock {
            _playlists.value = list
            persist(PLAYLISTS_FILE, ListSerializer(Playlist.serializer()), list, list.isEmpty())
        }
    }

    suspend fun recordHealth(sourceId: String, success: Boolean, error: String? = null) {
        mutex.withLock {
            val prev = _health.value[sourceId] ?: SourceHealth()
            val next = if (success) {
                prev.copy(
                    attempts = prev.attempts + 1,
                    successes = prev.successes + 1,
                    consecutiveFailures = 0,
                    lastSuccessAt = System.currentTimeMillis(),
                    lastError = null,
                )
            } else {
                prev.copy(
                    attempts = prev.attempts + 1,
                    failures = prev.failures + 1,
                    consecutiveFailures = prev.consecutiveFailures + 1,
                    lastError = error?.takeIf { it.isNotBlank() } ?: prev.lastError ?: "unknown error",
                )
            }
            val map = _health.value + (sourceId to next)
            _health.value = map
            persist(
                HEALTH_FILE,
                MapSerializer(String.serializer(), SourceHealth.serializer()),
                map,
                map.isEmpty(),
            )
        }
    }

    /**
     * Returns the decoded value, or null when the file is missing (normal
     * first run) or undecodable (backed up to .corrupt, guard armed; the
     * caller keeps whatever is currently in memory).
     */
    private fun <T> read(name: String, serializer: KSerializer<T>): T? {
        val file = File(filesDir, name)
        if (!file.isFile) return null
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrElse { e ->
            Log.w(TAG, "read $name failed", e)
            loadFailed += name
            return null
        }
        if (text.isBlank()) return null
        return runCatching { json.decodeFromString(serializer, text) }.getOrElse { e ->
            Log.w(TAG, "decode $name failed, backing up", e)
            backupCorrupt(file)
            loadFailed += name
            null
        }
    }

    private fun backupCorrupt(file: File) {
        runCatching {
            var target = File(filesDir, file.name + ".corrupt")
            if (target.exists()) {
                target = File(filesDir, file.name + ".corrupt." + System.currentTimeMillis())
            }
            file.copyTo(target, overwrite = false)
        }.onFailure { Log.w(TAG, "backup of ${file.name} failed", it) }
    }

    /**
     * Writes [value] to [name] (via `<name>.tmp` + rename) and reports
     * whether it actually landed. Encode failure, write failure and
     * the load-failed guard skip all return false instead of being
     * swallowed, so callers can gate success feedback on the real
     * result (§5.1-3).
     */
    private suspend fun <T> persist(
        name: String,
        serializer: KSerializer<T>,
        value: T,
        isEmpty: Boolean,
    ): Boolean {
        if (isEmpty && name in loadFailed) {
            Log.w(TAG, "skip empty overwrite of $name (previous load failed)")
            return false
        }
        val text = runCatching { json.encodeToString(serializer, value) }.getOrElse { e ->
            Log.w(TAG, "encode $name failed", e)
            return false
        }
        val ok = withContext(Dispatchers.IO) {
            runCatching {
                val tmp = File(filesDir, "$name.tmp")
                tmp.writeText(text, Charsets.UTF_8)
                val dest = File(filesDir, name)
                if (!tmp.renameTo(dest)) {
                    // rename can fail across some filesystems / if dest is
                    // locked; fall back to a direct write.
                    dest.writeText(text, Charsets.UTF_8)
                    tmp.delete()
                }
            }.onFailure { Log.w(TAG, "write $name failed", it) }.isSuccess
        }
        if (ok) loadFailed -= name
        return ok
    }

    private companion object {
        const val TAG = "AppStore"
        const val HISTORY_LIMIT = 200
        const val SOURCES_FILE = "sources.json"
        const val FAVORITES_FILE = "favorites.json"
        const val HISTORY_FILE = "history.json"
        const val PLAYLISTS_FILE = "playlists.json"
        const val HEALTH_FILE = "health.json"
    }
}
