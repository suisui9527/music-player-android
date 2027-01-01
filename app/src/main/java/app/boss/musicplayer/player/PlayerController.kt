package app.boss.musicplayer.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import app.boss.musicplayer.data.AppStore
import app.boss.musicplayer.data.PlatformSearch
import app.boss.musicplayer.engine.LxEngine
import app.boss.musicplayer.model.LrcParser
import app.boss.musicplayer.model.LyricLine
import app.boss.musicplayer.model.Song
import app.boss.musicplayer.model.SourcePlugin
import coil.ImageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

/** Lyric outcome for the current track (review §5.2-2). */
enum class LyricsState {
    /** Request in flight: show loading, never a no-lyric conclusion. */
    LOADING,
    /** Timed lines available. */
    READY,
    /** Source answered successfully with no lyric: confirmed 无歌词. */
    EMPTY,
    /** No request was made, or it failed/unparseable: 暂未获取到歌词. */
    UNKNOWN
}

/**
 * UI-side playback brain. Transport goes to the ExoPlayer singleton owned by
 * [PlaybackService] (so the notification/session stay in sync); queue,
 * URL resolution, fallback, lyrics and health/history bookkeeping live here.
 */
class PlayerController(
    private val appContext: Context,
    private val store: AppStore,
    private val engine: LxEngine
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val _current = MutableStateFlow<Song?>(null)
    val current: StateFlow<Song?> = _current.asStateFlow()

    private val _queue = MutableStateFlow<List<Song>>(emptyList())
    val queue: StateFlow<List<Song>> = _queue.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    private val _durationMs = MutableStateFlow(0L)
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()

    private val _lyrics = MutableStateFlow<List<LyricLine>>(emptyList())
    val lyrics: StateFlow<List<LyricLine>> = _lyrics.asStateFlow()

    // Loading from track start; EMPTY only for a completed request
    // that successfully came back with no lyric. A request that never
    // ran (resolve/player failure) or threw is UNKNOWN, so the page
    // says 暂未获取到歌词 instead of claiming the song has none.
    private val _lyricsState = MutableStateFlow(LyricsState.UNKNOWN)
    val lyricsState: StateFlow<LyricsState> = _lyricsState.asStateFlow()

    private val _quality = MutableStateFlow("320k")
    val quality: StateFlow<String> = _quality.asStateFlow()

    private val _shuffle = MutableStateFlow(false)
    val shuffle: StateFlow<Boolean> = _shuffle.asStateFlow()

    private val _repeatOne = MutableStateFlow(false)
    val repeatOne: StateFlow<Boolean> = _repeatOne.asStateFlow()

    // Pending playback, not just URL resolution: true while resolving
    // AND while ExoPlayer is buffering with play intent, until it is
    // actually playing. Only a genuinely paused track (no play intent)
    // reads 已暂停; buffering never falls through to it (§5.2-2).
    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    // True when the current track terminally failed to resolve/play and
    // playback stopped on it, so its row reads 暂无音源 rather than the
    // misleading 已暂停. Cleared on every new track attempt.
    private val _currentUnavailable = MutableStateFlow(false)
    val currentUnavailable: StateFlow<Boolean> = _currentUnavailable.asStateFlow()

    // Why the current track terminally failed (e.g. 《x》暂无音源).
    // Shown ahead of any lyric empty/unknown wording; cleared on a new
    // attempt and when playback actually starts.
    private val _currentFailureReason = MutableStateFlow<String?>(null)
    val currentFailureReason: StateFlow<String?> = _currentFailureReason.asStateFlow()

    private val _toast = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toast: SharedFlow<String> = _toast.asSharedFlow()

    private var currentIndex: Int = -1
    private var consecutiveFailures: Int = 0
    private var resolveJob: Job? = null

    // Bumped on every track start; async work for a track only
    // publishes lyric results / clears loading flags if it is still
    // the latest track, so a slow request for a skipped track cannot
    // clear or overwrite the new track's state.
    private var trackGeneration: Int = 0

    // Resolve-in-flight ownership + user play intent. Pausing during
    // resolve/buffering clears intent so the track lands paused and
    // loading clears; resuming restores 加载中 until it plays.
    private var pendingResolveToken: Any? = null
    private var playWanted: Boolean = false

    private fun refreshLoading() {
        val player = PlayerHolder.player
        val bufferingPending = player != null && player.playWhenReady &&
            !player.isPlaying &&
            player.playbackState != Player.STATE_IDLE &&
            player.playbackState != Player.STATE_ENDED
        _loading.value = playWanted &&
            (pendingResolveToken != null || bufferingPending)
    }

    private fun beginPendingResolve(): Any {
        val token = Any()
        pendingResolveToken = token
        refreshLoading()
        return token
    }

    private fun endPendingResolve(token: Any) {
        if (pendingResolveToken === token) pendingResolveToken = null
        refreshLoading()
    }

    // 下 5 首预加载缓存：只缓存链接/歌词/封面，不存音频文件，10 分钟过期
    private data class PreloadEntry(
        val song: Song, val url: String, val lyrics: List<LyricLine>,
        val quality: String, val expiresAt: Long
    )
    private val preloadCache = mutableMapOf<String, PreloadEntry>()
    private var preloadJob: Job? = null
    private var preloadGeneration = 0
    private var listenerAttachedTo: ExoPlayer? = null

    init {
        // Position ticker; cheap and only reads when a player exists.
        // The player still holds the previous track's media while the
        // next one resolves, so only write time/duration when the
        // loaded media is the current track (§5.1-2): otherwise the
        // old track's time/duration would be written onto the new one.
        scope.launch {
            while (true) {
                PlayerHolder.player?.let { p ->
                    val loadedKey = p.currentMediaItem?.mediaId
                    if (loadedKey != null && loadedKey == _current.value?.uniqueKey) {
                        _positionMs.value = p.currentPosition.coerceAtLeast(0L)
                        val d = p.duration
                        if (d > 0) _durationMs.value = d
                    }
                }
                delay(400)
            }
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _isPlaying.value = isPlaying
            // Actually playing again (e.g. retry after a failure) means
            // the current track is no longer unavailable.
            if (isPlaying) {
                _currentUnavailable.value = false
                _currentFailureReason.value = null
            }
            refreshLoading()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            // External pause/resume (notification, headset) is intent too.
            playWanted = playWhenReady
            refreshLoading()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            refreshLoading()
            if (playbackState == Player.STATE_ENDED) {
                if (_repeatOne.value) {
                    PlayerHolder.player?.let { it.seekTo(0); it.play() }
                } else {
                    next(auto = true)
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            handleFailure("播放失败")
        }
    }

    /** Start the service (if needed) and return its player, waiting briefly for onCreate. */
    private suspend fun ensurePlayer(): ExoPlayer? {
        PlayerHolder.player?.let { attach(it); return it }
        // App is in foreground when the user taps play, so a plain startService
        // is allowed; MediaSessionService promotes itself to foreground
        // (with notification) once playback actually starts.
        runCatching {
            appContext.startService(Intent(appContext, PlaybackService::class.java))
        }
        repeat(50) {
            PlayerHolder.player?.let { attach(it); return it }
            delay(100)
        }
        return null
    }

    private fun attach(player: ExoPlayer) {
        if (listenerAttachedTo !== player) {
            listenerAttachedTo?.removeListener(playerListener)
            player.addListener(playerListener)
            listenerAttachedTo = player
            _isPlaying.value = player.isPlaying
            // First attach happens mid-resolve (ensurePlayer), when the
            // fresh player's playWhenReady=false must not overwrite the
            // pending track's play intent.
            if (pendingResolveToken == null) playWanted = player.playWhenReady
            refreshLoading()
        }
    }

    // ------------------------------------------------------------------ API

    fun play(song: Song, queue: List<Song> = listOf(song)) {
        val q = if (queue.any { it.uniqueKey == song.uniqueKey }) queue else listOf(song) + queue
        cancelPreload(keepKeys = q.map { it.uniqueKey }.toSet())
        _queue.value = q
        currentIndex = q.indexOfFirst { it.uniqueKey == song.uniqueKey }.coerceAtLeast(0)
        consecutiveFailures = 0
        startCurrent()
    }

    fun togglePlayPause() {
        // Terminal failure: tapping play re-resolves from scratch
        // (the toast's 点播放重试), it does not just poke a dead player.
        if (_currentUnavailable.value) {
            _current.value?.let { play(it, _queue.value) }
            return
        }
        val player = PlayerHolder.player
        if (player == null) {
            if (pendingResolveToken != null) {
                // Cold start: a resolve is already in flight but the
                // player has not been created yet. Only flip the
                // pending intent — re-calling play() here would re-arm
                // play intent, so a pause tap now would still start
                // playback later. startCurrent honours playWanted
                // when the player finally appears.
                playWanted = !playWanted
                refreshLoading()
                return
            }
            _current.value?.let { play(it, _queue.value) }
            return
        }
        if (playWanted && (_isPlaying.value || _loading.value)) {
            // Pause also cancels pending playback: a buffering or
            // still-resolving track must land paused, not start anyway.
            playWanted = false
            player.pause()
            refreshLoading()
        } else {
            playWanted = true
            // While resolving, intent alone is enough: playing the
            // player now would resume the previous track's audio.
            if (pendingResolveToken == null) player.play()
            refreshLoading()
        }
    }

    fun next(auto: Boolean = false) {
        val q = _queue.value
        if (q.isEmpty()) return
        currentIndex = when {
            _shuffle.value && q.size > 1 -> {
                var idx = Random.nextInt(q.size)
                while (idx == currentIndex) idx = Random.nextInt(q.size)
                idx
            }
            currentIndex + 1 < q.size -> currentIndex + 1
            auto -> 0 // wrap around on auto-advance
            else -> 0
        }
        if (!auto) consecutiveFailures = 0
        startCurrent()
    }

    fun previous() {
        val q = _queue.value
        if (q.isEmpty()) return
        // Restart current track if we're well into it (standard behaviour).
        val pos = PlayerHolder.player?.currentPosition ?: 0L
        if (pos > 3000) {
            PlayerHolder.player?.seekTo(0)
            return
        }
        currentIndex = if (currentIndex - 1 >= 0) currentIndex - 1 else q.lastIndex
        consecutiveFailures = 0
        startCurrent()
    }

    fun seekTo(ms: Long) {
        PlayerHolder.player?.seekTo(ms.coerceAtLeast(0L))
        _positionMs.value = ms.coerceAtLeast(0L)
    }

    fun toggleShuffle() {
        _shuffle.value = !_shuffle.value
        emitToast(if (_shuffle.value) "随机播放开" else "随机播放关")
    }

    fun toggleRepeatOne() {
        _repeatOne.value = !_repeatOne.value
        emitToast(if (_repeatOne.value) "单曲循环开" else "单曲循环关")
    }

    fun setQuality(quality: String) {
        if (quality == _quality.value) return
        // The label is switched optimistically; every failure path
        // below restores it, so the display never claims a quality
        // that is not actually playing (§5.1-2).
        val previousQuality = _quality.value
        _quality.value = quality
        cancelPreload()
        val song = _current.value ?: return
        val pos = PlayerHolder.player?.currentPosition ?: 0L
        emitToast("音质切换：${qualityLabel(quality)}")
        // Cancelling resolveJob can cancel a track start before its
        // lyric fetch began; if lyrics are still loading afterwards,
        // (re)start the fetch so the loading state cannot stick.
        val generation = trackGeneration
        resolveJob?.cancel()
        val token = beginPendingResolve()
        resolveJob = scope.launch {
            try {
                val resolved = resolve(song)
                if (resolved == null) {
                    // Stale or cancelled job (user picked another
                    // quality / switched track meanwhile): its failure
                    // belongs to the old attempt, not the new one.
                    if (generation != trackGeneration || !isActive) return@launch
                    // The switch did not happen: restore the label
                    // that matches what is actually loaded/playing.
                    _quality.value = previousQuality
                    // Only claim "保持当前播放" when something is
                    // actually playing or still loaded in the player.
                    // With no player / no media there is nothing to
                    // keep: do not leave a fake paused state — the
                    // track is unresolvable right now.
                    val playerNow = PlayerHolder.player
                    when {
                        playerNow?.isPlaying == true -> {
                            emitToast("该音质获取失败，保持当前播放")
                            if (playWanted) playerNow.play()
                        }
                        playerNow?.currentMediaItem != null -> {
                            emitToast("该音质获取失败，未切换音质")
                        }
                        else -> {
                            playWanted = false
                            _currentUnavailable.value = true
                            _currentFailureReason.value = "该音质获取失败"
                            emitToast("该音质获取失败，点播放重试")
                        }
                    }
                    refreshLoading()
                    if (_lyricsState.value == LyricsState.LOADING) fetchLyric(song, generation)
                    return@launch
                }
                val player = ensurePlayer() ?: run {
                    // No player could be started and no media is
                    // loaded: same truthful failure as above, not a
                    // silent fall-through to 已暂停.
                    if (generation != trackGeneration || !isActive) return@launch
                    _quality.value = previousQuality
                    playWanted = false
                    _currentUnavailable.value = true
                    _currentFailureReason.value = "播放器启动失败"
                    emitToast("播放器启动失败，点播放重试")
                    refreshLoading()
                    if (_lyricsState.value == LyricsState.LOADING) fetchLyric(song, generation)
                    return@launch
                }
                player.setMediaItem(mediaItem(resolved.first, resolved.second))
                player.prepare()
                if (pos > 0) player.seekTo(pos)
                // A prepared track is available again even if it lands
                // paused; it no longer reads 暂无音源.
                _currentUnavailable.value = false
                _currentFailureReason.value = null
                // Preserve intent: a paused track stays paused across a
                // quality switch; a pending one buffers as 加载中.
                if (playWanted) player.play() else player.pause()
                if (_lyricsState.value == LyricsState.LOADING && _lyrics.value.isEmpty()) {
                    fetchLyric(resolved.first, generation)
                }
            } finally {
                endPendingResolve(token)
            }
        }
    }

    fun qualityLabel(q: String): String = when (q) {
        "flac" -> "无损 FLAC"
        "320k" -> "高品质 320K"
        "128k" -> "标准 128K"
        else -> q
    }

    // ------------------------------------------------------------- internals

    private fun startCurrent() {
        val song = _queue.value.getOrNull(currentIndex) ?: return
        val generation = ++trackGeneration
        _current.value = song
        _currentUnavailable.value = false
        _currentFailureReason.value = null
        _lyrics.value = emptyList()
        // Loading from the moment the track changes, not from when the
        // lyric fetch eventually starts after URL resolution.
        _lyricsState.value = LyricsState.LOADING
        playWanted = true
        _positionMs.value = 0L
        _durationMs.value = if (song.durationSec > 0) song.durationSec * 1000L else 0L
        resolveJob?.cancel()
        val token = beginPendingResolve()
        resolveJob = scope.launch {
            try {
                val hit = preloadCache.remove(song.uniqueKey)
                    ?.takeIf { it.expiresAt > System.currentTimeMillis() && it.quality == _quality.value }
                val resolved = if (hit != null) hit.song to hit.url else resolve(song)
                if (resolved == null) {
                    // A stale resolve (fast switch A→B→C, or a cancel
                    // swallowed by runCatching inside resolve() returning
                    // null) must never mark the new track failed or push
                    // the queue: check the generation — and that this job
                    // is still alive — BEFORE any failure handling, and
                    // again before the lyric-state write below (§5.1-2).
                    if (generation != trackGeneration || !isActive) return@launch
                    handleFailure("暂无音源")
                    if (generation == trackGeneration) {
                        _lyricsState.value = LyricsState.UNKNOWN
                    }
                    return@launch
                }
                val (playSong, url) = resolved
                if (playSong.uniqueKey != song.uniqueKey) {
                    // Cross-platform fallback found the same song elsewhere;
                    // show what is actually playing, keep queue position.
                    _current.value = playSong
                    emitToast("刚才的来源没播出来，已自动换源继续播放")
                }
                val player = ensurePlayer()
                if (player == null) {
                    if (generation != trackGeneration || !isActive) return@launch
                    handleFailure("播放器启动失败")
                    if (generation == trackGeneration) {
                        _lyricsState.value = LyricsState.UNKNOWN
                    }
                    return@launch
                }
                player.setMediaItem(mediaItem(playSong, url))
                player.prepare()
                // The user may have paused while resolving; honour it.
                // Otherwise play() enters buffering, which refreshLoading
                // keeps as 加载中 until onIsPlayingChanged fires.
                if (playWanted) player.play() else player.pause()
                consecutiveFailures = 0
                scope.launch { runCatching { store.addHistory(playSong) } }
                if (generation == trackGeneration) {
                    if (hit != null && hit.lyrics.isNotEmpty()) {
                        _lyrics.value = hit.lyrics
                        _lyricsState.value = LyricsState.READY
                    } else {
                        fetchLyric(playSong, generation)
                    }
                }
                schedulePreload()
            } finally {
                // Resolve done; buffering (if any) still counts as
                // loading via refreshLoading inside endPendingResolve.
                endPendingResolve(token)
            }
        }
    }

    private fun handleFailure(message: String) {
        consecutiveFailures++
        // Terminal stop when the queue is exhausted, failures pile up,
        // or the user paused while this track was resolving: a paused
        // user asked for silence, so never auto-advance the queue and
        // never re-arm play intent for a track they did not ask to
        // hear (§5.1-2). The old track's time/duration are cleared
        // here too — the paused old media must not keep reporting its
        // position onto the failed track.
        if (consecutiveFailures >= 3 || _queue.value.size <= 1 || !playWanted) {
            emitToast("$message。先停在这里，检查网络后点播放重试")
            _isPlaying.value = false
            playWanted = false
            PlayerHolder.player?.pause()
            _positionMs.value = 0L
            _durationMs.value = 0L
            _currentUnavailable.value = true
            _currentFailureReason.value = message
            // A lyric request that never completed is unknown, not
            // confirmed-empty; ready lyrics stay as they are.
            if (_lyrics.value.isEmpty() && _lyricsState.value == LyricsState.LOADING) {
                _lyricsState.value = LyricsState.UNKNOWN
            }
            refreshLoading()
            consecutiveFailures = 0
        } else {
            // This branch only moves to the next track; it never
            // retries the same song, so it must not claim a retry
            // happened.
            emitToast("$message，继续下一首")
            next(auto = true)
        }
    }

    /**
     * Resolve a playable URL: preferred source first, quality fallback
     * flac -> 320k -> 128k (starting at the selected quality), then other
     * enabled sources for the platform, then cross-platform search.
     * Returns the song actually resolved (may differ on cross-platform) + URL.
     */
    private suspend fun resolve(song: Song): Pair<Song, String>? {
        resolveOnPlatform(song)?.let { return it }

        // Cross-platform fallback: search the same title on other platforms.
        val keyword = listOf(song.title, song.artist).filter { it.isNotBlank() }.joinToString(" ")
        for (platform in listOf("kw", "kg", "tx", "wy", "mg")) {
            if (platform.equals(song.platform, ignoreCase = true)) continue
            val candidates = runCatching {
                withContext(Dispatchers.IO) {
                    PlatformSearch.search(platform, keyword, sourceFor(platform))
                }
            }.getOrDefault(emptyList())
            val match = candidates.firstOrNull {
                it.title.equals(song.title, ignoreCase = true)
            } ?: candidates.firstOrNull() ?: continue
            resolveOnPlatform(match)?.let { return it }
        }
        return null
    }

    private suspend fun resolveOnPlatform(song: Song, recordHealth: Boolean = true): Pair<Song, String>? {
        val sources = candidateSources(song)
        if (sources.isEmpty()) return null
        val qualities = qualityChain(_quality.value)
        for (source in sources) {
            for (quality in qualities) {
                val url = runCatching {
                    withContext(Dispatchers.IO) { engine.musicUrl(source, song, quality) }
                }.getOrNull()
                if (!url.isNullOrBlank() && url.startsWith("http")) {
                    if (recordHealth) scope.launch { runCatching { store.recordHealth(source.id, true) } }
                    return song to url
                }
            }
            if (recordHealth) scope.launch { runCatching { store.recordHealth(source.id, false) } }
        }
        return null
    }

    private fun candidateSources(song: Song): List<SourcePlugin> {
        val enabled = store.sources.value.filter { it.enabled }
        val preferred = enabled.filter { it.id == song.sourceId }
        val forPlatform = enabled.filter { src ->
            src.lxPlatforms.any { it.equals(song.platform, ignoreCase = true) }
        }
        // Preferred first, then platform matches, then everything else as last resort.
        return (preferred + forPlatform + enabled).distinctBy { it.id }
    }

    private fun sourceFor(platform: String): SourcePlugin? =
        store.sources.value.firstOrNull { src ->
            src.enabled && src.lxPlatforms.any { it.equals(platform, ignoreCase = true) }
        } ?: store.sources.value.firstOrNull { it.enabled }

    private fun qualityChain(selected: String): List<String> {
        // 所选音质失败先补 320k（有些源 128k 出不来但 320k 正常），再试其余档
        return (listOf(selected, "320k", "128k", "flac")).distinct()
    }

    /**
     * 播放开始后低优先级顺序预解析接下来 5 首（链接+歌词+封面），
     * 不阻塞当前播放；队列变化时取消旧任务。只存内存，10 分钟过期。
     */
    private fun schedulePreload() {
        preloadJob?.cancel()
        val generation = ++preloadGeneration
        val q = _queue.value
        if (_repeatOne.value || q.size <= 1) return
        val upcoming = (1..5).mapNotNull { offset ->
            val i = (currentIndex + offset) % q.size
            if (i == currentIndex) null else q[i]
        }.distinctBy { it.uniqueKey }
        val qualitySnapshot = _quality.value
        preloadJob = scope.launch(Dispatchers.IO) {
            delay(2000) // 先让当前歌缓冲，预加载不抢带宽
            for (song in upcoming) {
                if (generation != preloadGeneration) return@launch
                val alreadyCached = withContext(Dispatchers.Main) {
                    val existing = preloadCache[song.uniqueKey]
                    existing != null && existing.expiresAt > System.currentTimeMillis() &&
                        existing.quality == qualitySnapshot
                }
                if (alreadyCached) continue
                val resolved = runCatching {
                    resolveOnPlatform(song, recordHealth = false)
                }.getOrNull() ?: continue
                if (generation != preloadGeneration) return@launch
                val (playSong, url) = resolved
                val source = candidateSources(playSong).firstOrNull()
                val lrc = source?.let {
                    runCatching { engine.lyric(it, playSong) }.getOrNull()
                }
                val lines = if (!lrc.isNullOrBlank()) {
                    runCatching { LrcParser.parse(lrc) }.getOrDefault(emptyList())
                } else emptyList()
                if (!playSong.cover.isNullOrBlank()) {
                    runCatching {
                        ImageLoader(appContext).enqueue(
                            ImageRequest.Builder(appContext).data(playSong.cover).build()
                        )
                    }
                }
                if (generation != preloadGeneration) return@launch
                withContext(Dispatchers.Main) {
                    if (generation == preloadGeneration) {
                        preloadCache[song.uniqueKey] = PreloadEntry(
                            playSong, url, lines, qualitySnapshot,
                            System.currentTimeMillis() + 600_000
                        )
                        val now = System.currentTimeMillis()
                        preloadCache.entries.removeAll { it.value.expiresAt <= now }
                    }
                }
                delay(300)
            }
        }
    }

    private fun cancelPreload(keepKeys: Set<String>? = null) {
        preloadJob?.cancel()
        preloadJob = null
        preloadGeneration++
        if (keepKeys != null) {
            preloadCache.keys.retainAll(keepKeys)
        } else {
            preloadCache.clear()
        }
    }

    private fun fetchLyric(song: Song, generation: Int) {
        scope.launch {
            // No candidate source: no request was made, so the outcome
            // is unknown — never claim the song has no lyrics.
            val source = candidateSources(song).firstOrNull()
            if (source == null) {
                if (generation == trackGeneration) {
                    _lyricsState.value = LyricsState.UNKNOWN
                }
                return@launch
            }
            try {
                // engine.lyric throws on failure and returns null only
                // when the source answered with no lyric, which is the
                // one confirmed-empty case.
                val lrc = withContext(Dispatchers.IO) { engine.lyric(source, song) }
                if (generation != trackGeneration) return@launch
                if (lrc.isNullOrBlank()) {
                    _lyrics.value = emptyList()
                    _lyricsState.value = LyricsState.EMPTY
                } else {
                    val lines = runCatching { LrcParser.parse(lrc) }
                        .getOrDefault(emptyList())
                    _lyrics.value = lines
                    // Non-blank but unparseable/untimed is not proof of
                    // no lyrics either.
                    _lyricsState.value =
                        if (lines.isNotEmpty()) LyricsState.READY else LyricsState.UNKNOWN
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation == trackGeneration) {
                    _lyrics.value = emptyList()
                    _lyricsState.value = LyricsState.UNKNOWN
                }
            }
        }
    }

    private fun mediaItem(song: Song, url: String): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(song.title)
            .setArtist(song.artist)
            .setAlbumTitle(song.album)
            .apply {
                if (!song.cover.isNullOrBlank()) setArtworkUri(Uri.parse(song.cover))
            }
            .build()
        return MediaItem.Builder()
            .setUri(url)
            .setMediaId(song.uniqueKey)
            .setMediaMetadata(metadata)
            .build()
    }

    private fun emitToast(message: String) {
        _toast.tryEmit(message)
    }
}
