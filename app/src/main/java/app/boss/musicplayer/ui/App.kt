package app.boss.musicplayer.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Source
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.boss.musicplayer.data.AppStore
import app.boss.musicplayer.data.PlatformSearch
import app.boss.musicplayer.engine.LxEngine
import app.boss.musicplayer.engine.SourceImport
import app.boss.musicplayer.model.Playlist
import app.boss.musicplayer.model.Song
import app.boss.musicplayer.model.SourcePlugin
import app.boss.musicplayer.player.PlayerController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.Calendar
import java.util.UUID
import java.util.concurrent.TimeUnit

private enum class Tab(val label: String, val icon: ImageVector) {
    HOME("首页", Icons.Filled.Home),
    SEARCH("搜索", Icons.Filled.Search),
    SOURCES("音源", Icons.Filled.Source),
    LIBRARY("我的", Icons.Filled.Person)
}

private enum class LibrarySegment(val label: String) {
    FAVORITES("我喜欢"), HISTORY("最近播放"), PLAYLISTS("歌单")
}

/**
 * Why search is showing a notice. Only FAILED is retryable; empty input,
 * no enabled source and no match each get their own accurate next action
 * instead of a generic retry that cannot succeed.
 */
private enum class SearchNoticeKind { EMPTY_INPUT, NO_SOURCE, NO_MATCH, FAILED }

/** A parsed-but-not-yet-approved source import awaiting domain confirmation. */
private data class PendingImport(
    val code: String,
    val draft: SourcePlugin,
    val domains: List<String>,
    val kind: String
)

@Composable
fun MusicApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val store = remember { AppStore(context.applicationContext) }
    val engine = remember { LxEngine(context.applicationContext) }
    val controller = remember { PlayerController(context.applicationContext, store, engine) }

    val sources by store.sources.collectAsState()
    val favorites by store.favorites.collectAsState()
    val history by store.history.collectAsState()
    val playlists by store.playlists.collectAsState()
    val health by store.health.collectAsState()
    val currentSong by controller.current.collectAsState()
    val isPlaying by controller.isPlaying.collectAsState()
    val currentLoading by controller.loading.collectAsState()
    val currentUnavailable by controller.currentUnavailable.collectAsState()

    var tab by remember { mutableStateOf(Tab.HOME) }
    var librarySegment by remember { mutableStateOf(LibrarySegment.FAVORITES) }
    var showPlayer by remember { mutableStateOf(false) }

    // Toast state: controller toasts + local messages funnel through here.
    var toastMessage by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(controller) {
        controller.toast.collect { toastMessage = it }
    }
    LaunchedEffect(toastMessage) {
        toastMessage?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            toastMessage = null
        }
    }

    LaunchedEffect(store) {
        runCatching { store.load() }
    }

    // Inline, recoverable search feedback: input and prior results are kept
    // on failure so a weak network never costs the user their typing.
    // Declared here (before confirmImport) because confirmImport clears
    // a stale NO_SOURCE notice when a new source is enabled.
    var searchNotice by remember { mutableStateOf<String?>(null) }
    var searchNoticeKind by remember { mutableStateOf<SearchNoticeKind?>(null) }
    var searchSuggestion by remember { mutableStateOf<String?>(null) }

    // ---------------------------------------------------------- importing
    var pendingImport by remember { mutableStateOf<PendingImport?>(null) }
    var showPasteDialog by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }

    fun prepareImport(code: String) {
        if (code.isBlank()) {
            toastMessage = "内容为空，导入失败"
            return
        }
        scope.launch {
            importing = true
            try {
                val parsed = withContext(Dispatchers.Default) {
                    val (name, version, author) = SourceImport.parseMeta(code)
                    val domains = SourceImport.extractDomains(code)
                    val kind = SourceImport.detectKind(code)
                    val draft = SourcePlugin(
                        id = UUID.randomUUID().toString(),
                        name = name,
                        version = version,
                        author = author,
                        code = code,
                        kind = kind,
                        lxPlatforms = emptyList(),
                        approvedDomains = domains,
                        enabled = true
                    )
                    PendingImport(code, draft, domains, kind)
                }
                pendingImport = parsed
            } catch (e: Exception) {
                toastMessage = "解析音源失败：${e.message ?: "未知错误"}"
            } finally {
                importing = false
            }
        }
    }

    val fileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            importing = true
            val code = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                }.getOrNull()
            }
            importing = false
            if (code.isNullOrBlank()) toastMessage = "读取文件失败" else prepareImport(code)
        }
    }

    fun importFromLinkOrCode(input: String) {
        val text = input.trim()
        if (text.isEmpty()) return
        if (!text.startsWith("http://") && !text.startsWith("https://")) {
            // Pasted raw source code.
            prepareImport(text)
            return
        }
        scope.launch {
            importing = true
            val code = withContext(Dispatchers.IO) {
                runCatching { httpGet(text) }.getOrNull()
            }
            importing = false
            if (code.isNullOrBlank()) toastMessage = "下载音源失败，请检查链接" else prepareImport(code)
        }
    }

    fun confirmImport(pending: PendingImport) {
        val plugin = pending.draft.copy(
            id = pending.draft.id.ifBlank { UUID.randomUUID().toString() },
            code = pending.code,
            kind = pending.kind,
            approvedDomains = pending.domains,
            enabled = true
        )
        scope.launch {
            val updated = sources.filterNot { it.id == plugin.id } + plugin
            // Never report "enabled" when the save itself failed: stop
            // here and keep the confirmation dialog open for a retry.
            // saveSources returns false on encode/write failure
            // (Store.kt), it never throws for those, so check the
            // Boolean instead of only catching exceptions (§5.1-3).
            val saved = runCatching { store.saveSources(updated) }.getOrDefault(false)
            if (!saved) {
                toastMessage = "保存失败，请重试"
                return@launch
            }
            pendingImport = null
            // A newly enabled source retires the stale no-source prompt
            // left by an earlier search (§5.1-4); the keyword is kept,
            // so the user lands back on search with their input intact.
            if (searchNoticeKind == SearchNoticeKind.NO_SOURCE) {
                searchNotice = null
                searchNoticeKind = null
                searchSuggestion = null
            }
            toastMessage = "音源「${plugin.name}」已启用，正在识别渠道…"
            // Probe once so lxPlatforms is populated for source matching.
            val platforms = runCatching {
                withContext(Dispatchers.IO) { engine.probe(plugin) }
            }.getOrDefault(emptyList())
            if (platforms.isNotEmpty()) {
                val probed = plugin.copy(lxPlatforms = platforms.map { it.substringBefore(':') })
                val probeSaved = runCatching {
                    store.saveSources(store.sources.value.map { if (it.id == probed.id) probed else it })
                }.getOrDefault(false)
                if (!probeSaved) {
                    // Enabled, but the recognised channels did not
                    // persist: stay on the source page instead of
                    // sending the user to search with dead channels.
                    toastMessage = "保存失败，请重试"
                    tab = Tab.SOURCES
                } else {
                    // Step 2 (确认并启用) done -> step 3 搜歌播放: land on search.
                    // Channels are script-declared, not playback-verified, so
                    // say 识别到, never 可用. Count only; no brand list in UI.
                    toastMessage = "已启用，识别到 ${platforms.size} 个渠道，去搜第一首歌吧"
                    tab = Tab.SEARCH
                }
            } else {
                toastMessage = "已启用，但没识别到渠道，可在「音源」里点「检测可用性」再试"
                tab = Tab.SOURCES
            }
        }
    }

    // ------------------------------------------------------------- search
    var searchKeyword by remember { mutableStateOf("") }
    var searchPlatform by remember { mutableStateOf(PLATFORMS.first()) }
    var searchResults by remember { mutableStateOf<List<Song>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    // True when the list on screen predates the latest failed/blocked
    // search, so it can be labelled 上次结果 instead of passing as fresh.
    var searchResultsStale by remember { mutableStateOf(false) }

    fun doSearch(overrideKeyword: String? = null) {
        val kw = (overrideKeyword ?: searchKeyword).trim().replace(Regex("\\s+"), " ")
        if (kw.isEmpty()) {
            searchNotice = "先输入歌名或歌手，再点搜索"
            searchNoticeKind = SearchNoticeKind.EMPTY_INPUT
            searchSuggestion = null
            searchResultsStale = searchResults.isNotEmpty()
            return
        }
        if (overrideKeyword != null) searchKeyword = kw
        if (sources.none { it.enabled }) {
            searchNotice = "先导入并启用音源，识别到渠道后自动进入搜索"
            searchNoticeKind = SearchNoticeKind.NO_SOURCE
            searchSuggestion = null
            searchResultsStale = searchResults.isNotEmpty()
            return
        }
        scope.launch {
            searching = true
            searchNotice = null
            searchNoticeKind = null
            searchSuggestion = null
            try {
                val source = sources.firstOrNull {
                    it.enabled && it.lxPlatforms.any { p -> p.equals(searchPlatform, true) }
                } ?: sources.firstOrNull { it.enabled }
                var results = withContext(Dispatchers.IO) {
                    PlatformSearch.search(searchPlatform, kw, source)
                }
                if (results.isEmpty()) {
                    // Typo tolerance within the same search: retry once with a
                    // simplified query (drop bracket/version words, then keep
                    // the first term) before asking the user to retype.
                    val simplified = kw
                        .replace(Regex("[\\(（\\[【].*?[\\)）\\]】]"), " ")
                        .replace(Regex("(?i)\\b(live|remix|伴奏|现场版|翻唱)\\b"), " ")
                        .trim().replace(Regex("\\s+"), " ")
                    val fallback = listOf(simplified, simplified.substringBefore(" "))
                        .firstOrNull { it.isNotBlank() && it != kw }
                    if (fallback != null) {
                        results = withContext(Dispatchers.IO) {
                            PlatformSearch.search(searchPlatform, fallback, source)
                        }
                        if (results.isNotEmpty()) searchSuggestion = fallback
                    }
                }
                searchResults = results
                searchResultsStale = false
                if (results.isEmpty()) {
                    // No match is not a failure: retrying the same query
                    // cannot help, so no retry - only a broader suggestion.
                    searchNotice = "没有找到匹配的歌，换个关键词，或只搜歌名试试"
                    searchNoticeKind = SearchNoticeKind.NO_MATCH
                    searchSuggestion = kw.substringBefore(" ").takeIf { it.isNotBlank() && it != kw }
                }
            } catch (e: Exception) {
                // Keep keyword + previous results (labelled 上次结果);
                // this is the one state where retry can succeed.
                searchNotice = "网络不稳定，搜索没完成。输入已保留，点重试即可"
                searchNoticeKind = SearchNoticeKind.FAILED
                searchResultsStale = searchResults.isNotEmpty()
            } finally {
                searching = false
            }
        }
    }


    // ---------------------------------------------- random play / 主题探索
    var randomLoading by remember { mutableStateOf(false) }
    var showHotChart by remember { mutableStateOf(false) }
    var hotSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var hotLoading by remember { mutableStateOf(false) }

    suspend fun searchEverywhere(keyword: String): List<Song> {
        val out = mutableListOf<Song>()
        for (platform in listOf("wy", "kw")) {
            val source = sources.firstOrNull {
                it.enabled && it.lxPlatforms.any { p -> p.equals(platform, true) }
            } ?: sources.firstOrNull { it.enabled }
            out += runCatching {
                withContext(Dispatchers.IO) { PlatformSearch.search(platform, keyword, source) }
            }.getOrDefault(emptyList())
        }
        return out.filter { it.durationSec >= 60 }
            .distinctBy { it.title.lowercase() + "|" + it.artist.lowercase() }
    }

    fun playRandom() {
        if (randomLoading) return
        if (sources.none { it.enabled }) {
            toastMessage = "还没有启用的音源，先导入脚本并确认启用"
            tab = Tab.SOURCES
            return
        }
        scope.launch {
            randomLoading = true
            try {
                for (keyword in RANDOM_KEYWORDS.shuffled().take(3)) {
                    val songs = searchEverywhere(keyword)
                    if (songs.isNotEmpty()) {
                        val queue = songs.shuffled().take(50)
                        controller.play(queue.first(), queue)
                        toastMessage = "随机听歌开始，下一首也是随机的"
                        return@launch
                    }
                }
                toastMessage = "随机听歌没找到歌，再点一次重试"
            } catch (e: Exception) {
                toastMessage = "随机听歌失败，再点一次重试"
            } finally {
                randomLoading = false
            }
        }
    }

    fun loadHotChart() {
        if (hotLoading) return
        if (sources.none { it.enabled }) {
            toastMessage = "还没有启用的音源，先导入脚本并确认启用"
            return
        }
        scope.launch {
            hotLoading = true
            try {
                val merged = mutableListOf<Song>()
                val seen = mutableSetOf<String>()
                for (keyword in listOf("热门歌曲", "排行榜", "热歌榜")) {
                    for (song in searchEverywhere(keyword)) {
                        val key = song.title.lowercase() + "|" + song.artist.lowercase()
                        if (seen.add(key)) merged += song
                    }
                    if (merged.size >= 50) break
                }
                hotSongs = merged.take(50)
                if (hotSongs.isEmpty()) toastMessage = "主题探索暂时没加载出来，检查网络后点刷新重试"
            } catch (e: Exception) {
                toastMessage = "网络不稳定，主题探索没加载出来，点刷新重试"
            } finally {
                hotLoading = false
            }
        }
    }

    val favoriteKeys = remember(favorites) { favorites.map { it.uniqueKey }.toSet() }
    fun toggleFavorite(song: Song) {
        scope.launch { runCatching { store.toggleFavorite(song) } }
    }

    // Song-row tap: start playback AND open the player screen.
    // controller.play() alone only starts audio in the background
    // (MiniPlayer); it never sets showPlayer, so a row tap played the
    // song but never opened the player — the only opener was the
    // MiniPlayer tap. play() sets the current song synchronously
    // (PlayerController.startCurrent), so the showPlayer gate below
    // (showPlayer && currentSong != null) holds immediately, even
    // while the URL is still resolving.
    fun playAndOpen(song: Song, queue: List<Song>) {
        controller.play(song, queue)
        showPlayer = true
    }

    AppTheme {
        Box(Modifier.fillMaxSize().background(BgDark)) {
            Scaffold(
                containerColor = BgDark,
                bottomBar = {
                    Column(Modifier.background(BgCard)) {
                        if (currentSong != null && !showPlayer) {
                            MiniPlayer(
                                controller = controller,
                                onOpen = { showPlayer = true }
                            )
                        }
                        NavigationBar(containerColor = BgCard, tonalElevation = 0.dp) {
                            Tab.values().forEach { t ->
                                NavigationBarItem(
                                    selected = tab == t,
                                    onClick = { tab = t },
                                    icon = { Icon(t.icon, contentDescription = t.label) },
                                    label = { Text(t.label) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = PinkAccent,
                                        selectedTextColor = PinkAccent,
                                        unselectedIconColor = TextMuted,
                                        unselectedTextColor = TextMuted,
                                        indicatorColor = PinkAccent.copy(alpha = 0.16f)
                                    )
                                )
                            }
                        }
                    }
                }
            ) { padding ->
                Box(Modifier.fillMaxSize().padding(padding)) {
                    when (tab) {
                        Tab.HOME -> HomeScreen(
                            favoritesCount = favorites.size,
                            historyCount = history.size,
                            playlistsCount = playlists.size,
                            recommended = (history + favorites).distinctBy { it.uniqueKey }.take(12),
                            hasEnabledSource = sources.any { it.enabled },
                            favoriteKeys = favoriteKeys,
                            currentKey = currentSong?.uniqueKey,
                            currentIsPlaying = isPlaying,
                            currentIsLoading = currentLoading,
                            currentIsUnavailable = currentUnavailable,
                            randomLoading = randomLoading,
                            onRandom = ::playRandom,
                            onHotChart = {
                                showHotChart = true
                                if (hotSongs.isEmpty()) loadHotChart()
                            },
                            onSearchEntry = { tab = Tab.SEARCH },
                            onShortcut = { segment ->
                                librarySegment = segment
                                tab = Tab.LIBRARY
                            },
                            onPlay = ::playAndOpen,
                            onToggleFavorite = ::toggleFavorite,
                            onImportFile = { fileLauncher.launch(arrayOf("*/*")) },
                            onImportLink = { showPasteDialog = true }
                        )
                        Tab.SEARCH -> SearchScreen(
                            keyword = searchKeyword,
                            onKeywordChange = { searchKeyword = it },
                            platform = searchPlatform,
                            onPlatformChange = { searchPlatform = it },
                            results = searchResults,
                            searching = searching,
                            notice = searchNotice,
                            noticeKind = searchNoticeKind,
                            suggestion = searchSuggestion,
                            resultsStale = searchResultsStale,
                            favoriteKeys = favoriteKeys,
                            currentKey = currentSong?.uniqueKey,
                            currentIsPlaying = isPlaying,
                            currentIsLoading = currentLoading,
                            currentIsUnavailable = currentUnavailable,
                            hasEnabledSource = sources.any { it.enabled },
                            onGoSources = { tab = Tab.SOURCES },
                            onSearch = { kw -> doSearch(kw) },
                            onPlay = { song -> playAndOpen(song, searchResults) },
                            onToggleFavorite = ::toggleFavorite
                        )
                        Tab.SOURCES -> SourcesScreen(
                            sources = sources,
                            healthRate = { id ->
                                health[id]?.takeIf { it.attempts > 0 }
                                    ?.successRate?.toFloat()
                            },
                            importing = importing,
                            onImportFile = { fileLauncher.launch(arrayOf("*/*")) },
                            onImportLink = { showPasteDialog = true },
                            onToggle = { plugin, enabled ->
                                scope.launch {
                                    // The switch reflects the saved state,
                                    // not the tap: a failed write rolls the
                                    // in-memory list back (Store.kt) and
                                    // reports here instead of showing the
                                    // source as enabled (§5.1-3).
                                    val saved = runCatching {
                                        store.saveSources(
                                            sources.map { if (it.id == plugin.id) it.copy(enabled = enabled) else it }
                                        )
                                    }.getOrDefault(false)
                                    if (!saved) {
                                        toastMessage = "保存失败，请重试"
                                        return@launch
                                    }
                                    // A newly enabled source retires the
                                    // stale no-source prompt (§5.1-4).
                                    if (enabled && searchNoticeKind == SearchNoticeKind.NO_SOURCE) {
                                        searchNotice = null
                                        searchNoticeKind = null
                                        searchSuggestion = null
                                    }
                                }
                            },
                            onDelete = { plugin ->
                                scope.launch {
                                    val saved = runCatching {
                                        store.saveSources(sources.filterNot { it.id == plugin.id })
                                    }.getOrDefault(false)
                                    toastMessage = if (saved) "已删除「${plugin.name}」" else "保存失败，请重试"
                                }
                            },
                            onProbe = { plugin ->
                                scope.launch {
                                    toastMessage = "正在检测「${plugin.name}」…"
                                    // 真探针：搜测试歌逐档取链，320k→128k→flac 任一成功即通过
                                    val outcome = withContext(Dispatchers.IO) {
                                        runCatching {
                                            val declared = engine.probe(plugin)
                                                .map { it.substringBefore(':') }
                                            val platform = declared.firstOrNull { it == "wy" || it == "kw" }
                                                ?: return@runCatching null
                                            val song = PlatformSearch.search(platform, "晴天 周杰伦", plugin)
                                                .firstOrNull() ?: return@runCatching null
                                            var lastError: Throwable? = null
                                            for (q in listOf("320k", "128k", "flac")) {
                                                try {
                                                    engine.musicUrl(plugin, song, q)
                                                    return@runCatching q
                                                } catch (e: Throwable) {
                                                    lastError = e
                                                }
                                            }
                                            throw lastError ?: IllegalStateException("取链失败")
                                        }
                                    }
                                    val okQuality = outcome.getOrNull()
                                    if (okQuality != null) {
                                        store.recordHealth(plugin.id, true)
                                        toastMessage = "「${plugin.name}」检测通过：$okQuality 取链成功"
                                    } else {
                                        store.recordHealth(
                                            plugin.id, false,
                                            outcome.exceptionOrNull()?.message ?: "探针无结果"
                                        )
                                        toastMessage = "「${plugin.name}」检测未通过，稍后再试"
                                    }
                                }
                            }
                        )
                        Tab.LIBRARY -> LibraryScreen(
                            segment = librarySegment,
                            onSegmentChange = { librarySegment = it },
                            favorites = favorites,
                            history = history,
                            playlists = playlists,
                            favoriteKeys = favoriteKeys,
                            currentKey = currentSong?.uniqueKey,
                            currentIsPlaying = isPlaying,
                            currentIsLoading = currentLoading,
                            currentIsUnavailable = currentUnavailable,
                            onPlay = ::playAndOpen,
                            onToggleFavorite = ::toggleFavorite,
                            onSavePlaylists = { updated ->
                                scope.launch { runCatching { store.savePlaylists(updated) } }
                            },
                            onToast = { toastMessage = it }
                        )
                    }
                }
            }

            if (showHotChart) {
                HotChartScreen(
                    songs = hotSongs,
                    loading = hotLoading,
                    favoriteKeys = favoriteKeys,
                    currentKey = currentSong?.uniqueKey,
                    currentIsPlaying = isPlaying,
                    currentIsLoading = currentLoading,
                    currentIsUnavailable = currentUnavailable,
                    hasEnabledSource = sources.any { it.enabled },
                    onGoSources = { showHotChart = false; tab = Tab.SOURCES },
                    onClose = { showHotChart = false },
                    onRefresh = ::loadHotChart,
                    onPlay = ::playAndOpen,
                    onPlayAll = {
                        hotSongs.firstOrNull()?.let { controller.play(it, hotSongs) }
                    },
                    onShuffle = {
                        val queue = hotSongs.shuffled()
                        queue.firstOrNull()?.let {
                            controller.play(it, queue)
                            toastMessage = "主题探索随机播放"
                        }
                    },
                    onToggleFavorite = ::toggleFavorite
                )
            }

            if (showPlayer && currentSong != null) {
                PlayerScreen(
                    controller = controller,
                    isFavorite = currentSong!!.uniqueKey in favoriteKeys,
                    onToggleFavorite = ::toggleFavorite,
                    onClose = { showPlayer = false }
                )
            }
        }

        // Paste link / code dialog
        if (showPasteDialog) {
            var input by remember { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { showPasteDialog = false },
                containerColor = BgCard,
                shape = RoundedCornerShape(FoliaTokens.RadiusSheet),
                title = { Text("导入音源", color = TextPrimary) },
                text = {
                    Column {
                        Text(
                            "第 1 步 · 导入脚本：粘贴音源链接（.js）或音源代码。下一步确认并启用，之后就能搜歌播放。本应用不提供歌曲和音源，只导入你信任的脚本。",
                            color = TextMuted, fontSize = 14.sp, lineHeight = 20.sp
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = input,
                            onValueChange = { input = it },
                            placeholder = { Text("https://…/source.js", color = TextMuted) },
                            modifier = Modifier.fillMaxWidth(),
                            colors = textFieldColors(),
                            minLines = 2,
                            maxLines = 5
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        showPasteDialog = false
                        importFromLinkOrCode(input)
                    }) { Text("导入", color = PinkAccent) }
                },
                dismissButton = {
                    TextButton(onClick = { showPasteDialog = false }) {
                        Text("取消", color = TextMuted)
                    }
                }
            )
        }

        // Domain confirmation before saving an imported source.
        pendingImport?.let { pending ->
            AlertDialog(
                onDismissRequest = { pendingImport = null },
                containerColor = BgCard,
                shape = RoundedCornerShape(FoliaTokens.RadiusSheet),
                title = { Text("第 2 步 · 确认并启用", color = TextPrimary) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text(
                            listOf(
                                pending.draft.name.ifBlank { "未命名音源" },
                                pending.draft.version.takeIf { it.isNotBlank() }?.let { "v$it" },
                                pending.draft.author.takeIf { it.isNotBlank() }?.let { "作者 $it" },
                                "类型 ${pending.kind}"
                            ).filterNotNull().joinToString(" · "),
                            color = TextPrimary, fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "确认信任后启用，并自动识别渠道；第 3 步搜歌播放。",
                            color = TextMuted, fontSize = 14.sp, lineHeight = 20.sp
                        )
                        Spacer(Modifier.height(8.dp))
                        // Count only — no domain list / brand names in UI.
                        Text(
                            "脚本声明访问 ${pending.domains.size} 个域名。启用后只放行它声明的范围。",
                            color = GoldAccent, fontSize = 14.sp, lineHeight = 20.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = { confirmImport(pending) }) {
                        Text("信任并启用", color = PinkAccent, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingImport = null }) {
                        Text("取消", color = TextMuted)
                    }
                }
            )
        }
    }
}

@Composable
private fun textFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = PinkAccent,
    unfocusedBorderColor = TextMuted.copy(alpha = 0.5f),
    focusedTextColor = TextPrimary,
    unfocusedTextColor = TextPrimary,
    cursorColor = PinkAccent
)

// --------------------------------------------------------------------- home

@Composable
private fun HomeScreen(
    favoritesCount: Int,
    historyCount: Int,
    playlistsCount: Int,
    recommended: List<Song>,
    hasEnabledSource: Boolean,
    favoriteKeys: Set<String>,
    currentKey: String?,
    currentIsPlaying: Boolean,
    currentIsLoading: Boolean,
    currentIsUnavailable: Boolean,
    randomLoading: Boolean,
    onRandom: () -> Unit,
    onHotChart: () -> Unit,
    onSearchEntry: () -> Unit,
    onShortcut: (LibrarySegment) -> Unit,
    onPlay: (Song, List<Song>) -> Unit,
    onToggleFavorite: (Song) -> Unit,
    onImportFile: () -> Unit,
    onImportLink: () -> Unit
) {
    val greeting = remember {
        when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
            in 5..8 -> "早上好"
            in 9..11 -> "上午好"
            in 12..13 -> "中午好"
            in 14..17 -> "下午好"
            in 18..22 -> "晚上好"
            else -> "夜深了"
        }
    }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            // One H1 per screen; greeting is secondary text, no fixed name,
            // no gradient title (the screen's one gradient is the primary action).
            Column(
                Modifier.padding(
                    start = FoliaTokens.ScreenEdge, end = FoliaTokens.ScreenEdge,
                    top = FoliaTokens.Space20, bottom = FoliaTokens.Space16
                )
            ) {
                Text(
                    "今天想听点什么？",
                    color = TextPrimary, fontSize = 28.sp, lineHeight = 36.sp,
                    fontWeight = FontWeight.Bold, maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(greeting, color = TextMuted, fontSize = 14.sp, lineHeight = 20.sp)
            }
            if (!hasEnabledSource) {
                // Zero-source first screen: onboarding first, before search
                // or any unusable entry, with the screen's one gradient.
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = FoliaTokens.ScreenEdge)
                        .clip(RoundedCornerShape(FoliaTokens.RadiusCard))
                        .background(BgCard)
                        .padding(FoliaTokens.Space20)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ArcGoldMotif(Modifier.size(40.dp))
                        Spacer(Modifier.width(FoliaTokens.Space12))
                        Text(
                            "带上你自己的音乐",
                            color = TextPrimary, fontWeight = FontWeight.SemiBold,
                            fontSize = 20.sp, lineHeight = 28.sp, maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.height(FoliaTokens.Space12))
                    Text(
                        "$ONBOARDING_STEPS\n只导入你信任的脚本，本应用不提供歌曲和音源。",
                        color = TextMuted, fontSize = 14.sp, lineHeight = 20.sp
                    )
                    Spacer(Modifier.height(FoliaTokens.Space16))
                    // The screen's one gradient: 导入文件. Link stays secondary.
                    AdaptivePairedButtons(
                        primaryText = "导入文件", onPrimary = onImportFile,
                        secondaryText = "粘贴链接", onSecondary = onImportLink
                    )
                }
                Spacer(Modifier.height(FoliaTokens.Space16))
            }

            // Search entry capsule (>=48dp touch target)
            val searchInteraction = remember { MutableInteractionSource() }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = FoliaTokens.ScreenEdge)
                    .heightIn(min = 56.dp)
                    .pressScale(searchInteraction)
                    .clip(RoundedCornerShape(FoliaTokens.RadiusPill))
                    .background(BgCardLight)
                    .clickable(interactionSource = searchInteraction, indication = null) { onSearchEntry() }
                    .padding(horizontal = FoliaTokens.Space20, vertical = FoliaTokens.Space12),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Filled.Search, contentDescription = null, tint = PinkAccent, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(FoliaTokens.Space12))
                Text(
                    "搜索歌曲、歌手、专辑", color = TextMuted,
                    fontSize = 16.sp, lineHeight = 24.sp,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(FoliaTokens.Space16))

            // Random / explore need an enabled source; with none they are
            // hidden rather than offered as dead ends (onboarding above is
            // the one gradient). From fontScale 1.15 the cards stack.
            if (hasEnabledSource) {
                val randomCard: @Composable (Modifier) -> Unit = { cardModifier ->
                    val randomInteraction = remember { MutableInteractionSource() }
                    Row(
                        modifier = cardModifier
                            .heightIn(min = 72.dp)
                            .pressScale(randomInteraction)
                            .clip(RoundedCornerShape(FoliaTokens.RadiusCard))
                            .background(PinkGoldBrush)
                            .clickable(
                                interactionSource = randomInteraction, indication = null,
                                enabled = !randomLoading
                            ) { onRandom() }
                            .padding(FoliaTokens.Space16),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (randomLoading) {
                            CircularProgressIndicator(
                                color = OnGradient, strokeWidth = 2.dp,
                                modifier = Modifier.size(24.dp)
                            )
                        } else {
                            Icon(
                                Icons.Filled.Shuffle, contentDescription = "随机听歌",
                                tint = OnGradient, modifier = Modifier.size(24.dp)
                            )
                        }
                        Spacer(Modifier.width(FoliaTokens.Space12))
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (randomLoading) "正在找歌…" else "随机听歌",
                                color = OnGradient, fontWeight = FontWeight.Bold,
                                fontSize = 16.sp, lineHeight = 24.sp
                            )
                            Text(
                                "不用选，点开就听",
                                color = OnGradient, fontSize = 13.sp, lineHeight = 18.sp
                            )
                        }
                    }
                }
                val exploreCard: @Composable (Modifier) -> Unit = { cardModifier ->
                    val exploreInteraction = remember { MutableInteractionSource() }
                    Row(
                        modifier = cardModifier
                            .heightIn(min = 72.dp)
                            .pressScale(exploreInteraction)
                            .clip(RoundedCornerShape(FoliaTokens.RadiusCard))
                            .background(BgCard)
                            .clickable(
                                interactionSource = exploreInteraction, indication = null
                            ) { onHotChart() }
                            .padding(FoliaTokens.Space16),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Filled.Whatshot, contentDescription = "主题探索",
                            tint = GoldAccent, modifier = Modifier.size(24.dp)
                        )
                        Spacer(Modifier.width(FoliaTokens.Space12))
                        Column(Modifier.weight(1f)) {
                            Text(
                                "主题探索", color = TextPrimary, fontWeight = FontWeight.Bold,
                                fontSize = 16.sp, lineHeight = 24.sp
                            )
                            Text(
                                "按搜索结果整理，非排行榜", color = TextMuted,
                                fontSize = 13.sp, lineHeight = 18.sp
                            )
                        }
                    }
                }
                if (LocalDensity.current.fontScale >= FoliaTokens.StackFontScale) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = FoliaTokens.ScreenEdge),
                        verticalArrangement = Arrangement.spacedBy(FoliaTokens.Space12)
                    ) {
                        randomCard(Modifier.fillMaxWidth())
                        exploreCard(Modifier.fillMaxWidth())
                    }
                } else {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = FoliaTokens.ScreenEdge),
                        horizontalArrangement = Arrangement.spacedBy(FoliaTokens.Space12)
                    ) {
                        randomCard(Modifier.weight(1f))
                        exploreCard(Modifier.weight(1f))
                    }
                }
                Spacer(Modifier.height(FoliaTokens.Space16))
            }

            // Shortcut cards; stacked full-width from fontScale 1.15 so
            // the three labels/counts never squeeze or truncate.
            val shortcutCards: @Composable (Modifier) -> Unit = { cardModifier ->
                ShortcutCard(
                    icon = Icons.Filled.Favorite, title = "我喜欢",
                    count = favoritesCount, unit = "首", modifier = cardModifier
                ) { onShortcut(LibrarySegment.FAVORITES) }
                ShortcutCard(
                    icon = Icons.Filled.History, title = "最近播放",
                    count = historyCount, unit = "首", modifier = cardModifier
                ) { onShortcut(LibrarySegment.HISTORY) }
                ShortcutCard(
                    icon = Icons.Filled.LibraryMusic, title = "我的歌单",
                    count = playlistsCount, unit = "个", modifier = cardModifier
                ) { onShortcut(LibrarySegment.PLAYLISTS) }
            }
            if (LocalDensity.current.fontScale >= FoliaTokens.StackFontScale) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = FoliaTokens.ScreenEdge),
                    verticalArrangement = Arrangement.spacedBy(FoliaTokens.Space12)
                ) { shortcutCards(Modifier.fillMaxWidth()) }
            } else {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = FoliaTokens.ScreenEdge),
                    horizontalArrangement = Arrangement.spacedBy(FoliaTokens.Space12)
                ) { shortcutCards(Modifier.weight(1f)) }
            }

            SectionTitle("为你推荐")
            if (recommended.isEmpty()) {
                EmptyState(
                    "还没有推荐",
                    message = "听几首歌后，这里会根据你的收藏和最近播放整理"
                )
            }
        }
        items(recommended, key = { it.uniqueKey }) { song ->
            SongRow(
                song = song,
                isFavorite = song.uniqueKey in favoriteKeys,
                isCurrent = song.uniqueKey == currentKey,
                isPlaying = currentIsPlaying,
                isLoading = currentIsLoading,
                isUnavailable = currentIsUnavailable,
                onClick = { onPlay(song, recommended) },
                onToggleFavorite = { onToggleFavorite(song) }
            )
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun ShortcutCard(
    icon: ImageVector,
    title: String,
    count: Int,
    unit: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .heightIn(min = 88.dp)
            .pressScale(interaction)
            .clip(RoundedCornerShape(FoliaTokens.RadiusCard))
            .background(BgCard)
            .clickable(interactionSource = interaction, indication = null) { onClick() }
            .padding(FoliaTokens.Space16)
    ) {
        Icon(icon, contentDescription = null, tint = PinkAccent, modifier = Modifier.size(24.dp))
        Spacer(Modifier.height(FoliaTokens.Space8))
        Text(
            title, color = TextPrimary, fontWeight = FontWeight.Bold,
            fontSize = 15.sp, lineHeight = 20.sp
        )
        Text(
            "$count $unit", color = TextMuted, fontSize = 13.sp, lineHeight = 18.sp
        )
    }
}


// ---------------------------------------------------------------- hot chart

/** 通用随机词池：热门/经典/流行/年份/心情，不含任何平台品牌 */
private val RANDOM_KEYWORDS = listOf(
    "热门歌曲", "经典老歌", "流行歌曲", "热歌", "经典情歌", "怀旧金曲",
    "2024 热门", "2023 热门", "2022 热门", "90年代经典", "80年代经典",
    "治愈歌曲", "伤感情歌", "励志歌曲", "夜晚听的歌", "开车听的歌",
    "华语流行", "粤语经典", "民谣", "摇滚经典", "情歌对唱", "网络热歌"
)

@Composable
private fun HotChartScreen(
    songs: List<Song>,
    loading: Boolean,
    favoriteKeys: Set<String>,
    currentKey: String?,
    currentIsPlaying: Boolean,
    currentIsLoading: Boolean,
    currentIsUnavailable: Boolean,
    hasEnabledSource: Boolean,
    onGoSources: () -> Unit,
    onClose: () -> Unit,
    onRefresh: () -> Unit,
    onPlay: (Song, List<Song>) -> Unit,
    onPlayAll: () -> Unit,
    onShuffle: () -> Unit,
    onToggleFavorite: (Song) -> Unit
) {
    Column(Modifier.fillMaxSize().background(BgDark)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = FoliaTokens.Space8, vertical = FoliaTokens.Space8),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose, modifier = Modifier.size(FoliaTokens.TouchMin)) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "返回", tint = TextPrimary)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    "主题探索", color = TextPrimary, fontSize = 28.sp, lineHeight = 36.sp,
                    fontWeight = FontWeight.Bold, maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "按搜索结果整理，非排行榜", color = TextMuted,
                    fontSize = 13.sp, lineHeight = 18.sp
                )
            }
            IconButton(
                onClick = onRefresh, enabled = !loading,
                modifier = Modifier.size(FoliaTokens.TouchMin)
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = "刷新主题探索", tint = TextPrimary)
            }
        }
        if (loading && songs.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = PinkAccent)
                    Spacer(Modifier.height(FoliaTokens.Space12))
                    Text(
                        "正在整理主题歌曲…网络慢时多等一会儿", color = TextMuted,
                        fontSize = 14.sp, lineHeight = 20.sp
                    )
                }
            }
        } else if (songs.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                // Retry only when it can succeed: with no enabled source
                // the accurate action is importing one, not refreshing.
                if (hasEnabledSource) {
                    EmptyState(
                        "主题探索暂时没有歌",
                        message = "检查网络后重试",
                        actionLabel = "重试",
                        onAction = onRefresh
                    )
                } else {
                    EmptyState(
                        "还没有启用的音源",
                        message = ONBOARDING_STEPS,
                        actionLabel = "去导入音源",
                        onAction = onGoSources
                    )
                }
            }
        } else {
            AdaptivePairedButtons(
                primaryText = "全部播放", onPrimary = onPlayAll,
                secondaryText = "随机播放", onSecondary = onShuffle,
                modifier = Modifier.fillMaxWidth().padding(
                    horizontal = FoliaTokens.ScreenEdge, vertical = FoliaTokens.Space8
                )
            )
            LazyColumn(Modifier.fillMaxSize()) {
                // No rank numbers: this is themed exploration, not a chart.
                items(songs, key = { it.uniqueKey }) { song ->
                    SongRow(
                        song = song,
                        isFavorite = song.uniqueKey in favoriteKeys,
                        isCurrent = song.uniqueKey == currentKey,
                        isPlaying = currentIsPlaying,
                        isLoading = currentIsLoading,
                        isUnavailable = currentIsUnavailable,
                        onClick = { onPlay(song, songs) },
                        onToggleFavorite = { onToggleFavorite(song) }
                    )
                }
                item { Spacer(Modifier.height(FoliaTokens.GroupGap)) }
            }
        }
    }
}

// ------------------------------------------------------------------- search

private val HOT_KEYWORDS = listOf("周杰伦", "林俊杰", "邓紫棋", "陈奕迅", "Taylor Swift", "毛不易", "薛之谦", "五月天")

@Composable
private fun SearchScreen(
    keyword: String,
    onKeywordChange: (String) -> Unit,
    platform: String,
    onPlatformChange: (String) -> Unit,
    results: List<Song>,
    searching: Boolean,
    notice: String?,
    noticeKind: SearchNoticeKind?,
    suggestion: String?,
    resultsStale: Boolean,
    favoriteKeys: Set<String>,
    currentKey: String?,
    currentIsPlaying: Boolean,
    currentIsLoading: Boolean,
    currentIsUnavailable: Boolean,
    hasEnabledSource: Boolean,
    onGoSources: () -> Unit,
    onSearch: (String?) -> Unit,
    onPlay: (Song) -> Unit,
    onToggleFavorite: (Song) -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        Text(
            "搜索", color = TextPrimary, fontSize = 28.sp, lineHeight = 36.sp,
            fontWeight = FontWeight.Bold, maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(
                start = FoliaTokens.ScreenEdge, end = FoliaTokens.ScreenEdge,
                top = FoliaTokens.Space20
            )
        )
        // Capsule search bar; from fontScale 1.15 the search button
        // stacks full-width below the field instead of squeezing it.
        val searchField: @Composable (Modifier) -> Unit = { fieldModifier ->
            OutlinedTextField(
                value = keyword,
                onValueChange = onKeywordChange,
                placeholder = { Text("歌名或歌手", color = TextMuted) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = PinkAccent) },
                singleLine = true,
                shape = RoundedCornerShape(FoliaTokens.RadiusPill),
                colors = textFieldColors(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch(null) }),
                modifier = fieldModifier.heightIn(min = 56.dp)
            )
        }
        val searchButton: @Composable (Modifier) -> Unit = { buttonModifier ->
            // With no enabled source the gradient belongs to the import
            // action below; search stays secondary until it can succeed.
            if (hasEnabledSource) {
                GradientButton(
                    if (searching) "搜索中" else "搜索",
                    buttonModifier.heightIn(min = 56.dp)
                ) { if (!searching) onSearch(null) }
            } else {
                SecondaryButton(
                    if (searching) "搜索中" else "搜索",
                    buttonModifier.heightIn(min = 56.dp)
                ) { if (!searching) onSearch(null) }
            }
        }
        if (LocalDensity.current.fontScale >= FoliaTokens.StackFontScale) {
            Column(
                Modifier.fillMaxWidth().padding(
                    horizontal = FoliaTokens.ScreenEdge, vertical = FoliaTokens.Space16
                ),
                verticalArrangement = Arrangement.spacedBy(FoliaTokens.Space12)
            ) {
                searchField(Modifier.fillMaxWidth())
                searchButton(Modifier.fillMaxWidth())
            }
        } else {
            Row(
                Modifier.fillMaxWidth().padding(
                    horizontal = FoliaTokens.ScreenEdge, vertical = FoliaTokens.Space16
                ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                searchField(Modifier.weight(1f))
                Spacer(Modifier.width(FoliaTokens.Space12))
                searchButton(Modifier.widthIn(min = 76.dp))
            }
        }

        // Only implemented channels (PLATFORMS = wy/kw); generic labels, no brands.
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = FoliaTokens.ScreenEdge),
            horizontalArrangement = Arrangement.spacedBy(FoliaTokens.Space8)
        ) {
            PLATFORMS.forEach { p ->
                Chip(label = platformName(p), selected = p == platform) { onPlatformChange(p) }
            }
        }

        if (notice != null && !searching) {
            // Weak-network / no-result guidance in place; input is retained.
            Column(
                Modifier.fillMaxWidth()
                    .padding(horizontal = FoliaTokens.ScreenEdge, vertical = FoliaTokens.Space12)
                    .clip(RoundedCornerShape(FoliaTokens.RadiusCard))
                    .background(BgCard)
                    .padding(FoliaTokens.Space16)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(9.dp).clip(CircleShape).background(GoldAccent)
                    )
                    Spacer(Modifier.width(FoliaTokens.Space8))
                    Text(
                        notice, color = TextPrimary, fontSize = 14.sp,
                        lineHeight = 20.sp, modifier = Modifier.weight(1f)
                    )
                }
                // One accurate next action per state; retry only when
                // the request itself failed and can succeed on a re-try.
                when (noticeKind) {
                    SearchNoticeKind.FAILED -> {
                        Spacer(Modifier.height(FoliaTokens.Space12))
                        if (!suggestion.isNullOrBlank()) {
                            AdaptivePairedButtons(
                                primaryText = "重试", onPrimary = { onSearch(null) },
                                primaryGradient = false,
                                secondaryText = "搜「$suggestion」",
                                onSecondary = { onSearch(suggestion) }
                            )
                        } else {
                            SecondaryButton("重试", Modifier.fillMaxWidth()) { onSearch(null) }
                        }
                    }
                    SearchNoticeKind.NO_SOURCE -> {
                        Spacer(Modifier.height(FoliaTokens.Space12))
                        GradientButton("去导入音源", Modifier.fillMaxWidth()) { onGoSources() }
                    }
                    SearchNoticeKind.NO_MATCH -> {
                        if (!suggestion.isNullOrBlank()) {
                            Spacer(Modifier.height(FoliaTokens.Space12))
                            SecondaryButton(
                                "搜「$suggestion」", Modifier.fillMaxWidth()
                            ) { onSearch(suggestion) }
                        }
                    }
                    else -> Unit // EMPTY_INPUT: the field above is the action
                }
            }
        } else if (suggestion != null && results.isNotEmpty() && !searching) {
            Text(
                "已按「$suggestion」为你找到结果",
                color = TextMuted, fontSize = 13.sp, lineHeight = 18.sp,
                modifier = Modifier.padding(
                    horizontal = FoliaTokens.ScreenEdge, vertical = FoliaTokens.Space12
                )
            )
        }

        if (results.isEmpty() && !searching && notice == null && !hasEnabledSource) {
            EmptyState(
                "还没有启用的音源",
                message = ONBOARDING_STEPS,
                actionLabel = "去导入音源",
                onAction = onGoSources
            )
        }
        if (results.isEmpty() && !searching && notice == null && hasEnabledSource) {
            SectionTitle("热门搜索")
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = FoliaTokens.ScreenEdge),
                horizontalArrangement = Arrangement.spacedBy(FoliaTokens.Space8)
            ) {
                HOT_KEYWORDS.forEach { hot ->
                    Chip(label = hot, selected = false, isSelection = false) { onSearch(hot) }
                }
            }
            EmptyState(
                "输入歌名或歌手",
                message = "搜到后点歌曲即可播放"
            )
        }

        if (searching) {
            Column(
                Modifier.fillMaxWidth().padding(FoliaTokens.GroupGap),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CircularProgressIndicator(color = PinkAccent)
                Spacer(Modifier.height(FoliaTokens.Space12))
                Text(
                    "正在搜索…网络慢时多等一会儿，输入不会丢",
                    color = TextMuted, fontSize = 14.sp, lineHeight = 20.sp
                )
            }
        }

        if (resultsStale && results.isNotEmpty() && !searching) {
            Text(
                "上次结果",
                color = TextMuted, fontSize = 13.sp, lineHeight = 18.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(
                    horizontal = FoliaTokens.ScreenEdge, vertical = FoliaTokens.Space8
                )
            )
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(results, key = { it.uniqueKey }) { song ->
                SongRow(
                    song = song,
                    isFavorite = song.uniqueKey in favoriteKeys,
                    isCurrent = song.uniqueKey == currentKey,
                    isPlaying = currentIsPlaying,
                    isLoading = currentIsLoading,
                    isUnavailable = currentIsUnavailable,
                    onClick = { onPlay(song) },
                    onToggleFavorite = { onToggleFavorite(song) }
                )
            }
        }
    }
}

@Composable
private fun Chip(
    label: String,
    selected: Boolean,
    // Single-choice chips expose selected state + radio role; plain
    // action chips (hot keywords) stay ordinary buttons.
    isSelection: Boolean = true,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val base = Modifier
        .heightIn(min = FoliaTokens.TouchMin)
        .pressScale(interaction)
        .clip(RoundedCornerShape(FoliaTokens.RadiusPill))
        .background(if (selected) PinkAccent else BgCardLight)
    Box(
        modifier = (if (isSelection) {
            base.selectable(
                selected = selected,
                interactionSource = interaction,
                indication = null,
                role = Role.RadioButton
            ) { onClick() }
        } else {
            base.clickable(interactionSource = interaction, indication = null) { onClick() }
        }).padding(horizontal = FoliaTokens.Space16, vertical = FoliaTokens.Space8),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (selected) OnGradient else TextPrimary,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
        )
    }
}

// ------------------------------------------------------------------ sources

@Composable
private fun SourcesScreen(
    sources: List<SourcePlugin>,
    healthRate: (String) -> Float?,
    importing: Boolean,
    onImportFile: () -> Unit,
    onImportLink: () -> Unit,
    onToggle: (SourcePlugin, Boolean) -> Unit,
    onDelete: (SourcePlugin) -> Unit,
    onProbe: (SourcePlugin) -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(
                start = FoliaTokens.ScreenEdge, end = FoliaTokens.ScreenEdge,
                top = FoliaTokens.Space20, bottom = FoliaTokens.Space16
            ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "音源", color = TextPrimary, fontSize = 28.sp, lineHeight = 36.sp,
                    fontWeight = FontWeight.Bold, maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    if (sources.isEmpty()) ONBOARDING_STEPS
                    else "已导入 ${sources.size} 个 · 启用 ${sources.count { it.enabled }} 个",
                    color = TextMuted, fontSize = 14.sp, lineHeight = 20.sp
                )
            }
            if (importing) CircularProgressIndicator(color = PinkAccent, modifier = Modifier.size(24.dp))
        }
        AdaptivePairedButtons(
            primaryText = "导入文件", onPrimary = onImportFile,
            secondaryText = "粘贴链接/代码", onSecondary = onImportLink,
            modifier = Modifier.fillMaxWidth().padding(horizontal = FoliaTokens.ScreenEdge)
        )
        Spacer(Modifier.height(FoliaTokens.Space12))

        if (sources.isEmpty()) {
            EmptyState(
                "带上你自己的音乐",
                message = "$ONBOARDING_STEPS\n只导入你信任的脚本"
            )
        } else if (sources.none { it.enabled }) {
            Text(
                "音源都已停用，打开开关启用后即可搜歌。设置仍保存在本机。",
                color = GoldAccent, fontSize = 14.sp, lineHeight = 20.sp,
                modifier = Modifier.padding(
                    horizontal = FoliaTokens.ScreenEdge, vertical = FoliaTokens.Space8
                )
            )
        }

        LazyColumn(Modifier.fillMaxSize()) {
            items(sources, key = { it.id }) { plugin ->
                val rate = healthRate(plugin.id)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = FoliaTokens.ScreenEdge, vertical = FoliaTokens.Space4)
                        .clip(RoundedCornerShape(FoliaTokens.RadiusCard))
                        .background(BgCard)
                        .padding(FoliaTokens.Space16)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        HealthDot(rate)
                        Spacer(Modifier.width(FoliaTokens.Space12))
                        Column(Modifier.weight(1f)) {
                            Text(
                                plugin.name.ifBlank { "未命名音源" },
                                color = TextPrimary, fontWeight = FontWeight.SemiBold,
                                fontSize = 16.sp, lineHeight = 24.sp,
                                maxLines = 2, overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                listOfNotNull(
                                    plugin.version.takeIf { it.isNotBlank() }?.let { "v$it" },
                                    plugin.author.takeIf { it.isNotBlank() },
                                    // Count only — no channel/brand list.
                                    if (plugin.lxPlatforms.isNotEmpty())
                                        "识别到 ${plugin.lxPlatforms.size} 个渠道" else "尚未识别渠道",
                                    "脚本声明访问 ${plugin.approvedDomains.size} 个域名",
                                    rate?.let { "成功率 ${(it * 100).toInt()}%" } ?: "暂无播放记录",
                                    if (plugin.enabled) "已启用" else "已停用"
                                ).joinToString(" · "),
                                color = TextMuted, fontSize = 13.sp, lineHeight = 18.sp
                            )
                        }
                        Spacer(Modifier.width(FoliaTokens.Space8))
                        Switch(
                            checked = plugin.enabled,
                            onCheckedChange = { onToggle(plugin, it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = OnGradient,
                                checkedTrackColor = PinkAccent,
                                uncheckedThumbColor = TextMuted,
                                uncheckedTrackColor = BgCardLight
                            )
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(top = FoliaTokens.Space8),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = { onProbe(plugin) },
                            modifier = Modifier.heightIn(min = FoliaTokens.TouchMin)
                        ) {
                            Text("检测可用性", color = GoldAccent, fontSize = 14.sp, lineHeight = 20.sp)
                        }
                        IconButton(
                            onClick = { onDelete(plugin) },
                            modifier = Modifier.size(FoliaTokens.TouchMin)
                        ) {
                            Icon(Icons.Filled.Delete, contentDescription = "删除音源", tint = DangerRed)
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

// ------------------------------------------------------------------ library

@Composable
private fun LibraryScreen(
    segment: LibrarySegment,
    onSegmentChange: (LibrarySegment) -> Unit,
    favorites: List<Song>,
    history: List<Song>,
    playlists: List<Playlist>,
    favoriteKeys: Set<String>,
    currentKey: String?,
    currentIsPlaying: Boolean,
    currentIsLoading: Boolean,
    currentIsUnavailable: Boolean,
    onPlay: (Song, List<Song>) -> Unit,
    onToggleFavorite: (Song) -> Unit,
    onSavePlaylists: (List<Playlist>) -> Unit,
    onToast: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var showCreateDialog by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var openPlaylist by remember { mutableStateOf<Playlist?>(null) }

    Column(Modifier.fillMaxSize()) {
        Text(
            "我的音乐",
            color = TextPrimary, fontSize = 28.sp, lineHeight = 36.sp,
            fontWeight = FontWeight.Bold, maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(
                start = FoliaTokens.ScreenEdge, end = FoliaTokens.ScreenEdge,
                top = FoliaTokens.Space20, bottom = FoliaTokens.Space16
            )
        )
        Row(
            Modifier.fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = FoliaTokens.ScreenEdge),
            horizontalArrangement = Arrangement.spacedBy(FoliaTokens.Space8)
        ) {
            LibrarySegment.values().forEach { seg ->
                Chip(label = seg.label, selected = seg == segment) { onSegmentChange(seg) }
            }
        }
        Spacer(Modifier.height(FoliaTokens.Space12))

        when (segment) {
            LibrarySegment.FAVORITES -> {
                if (favorites.isEmpty()) EmptyState(
                    "还没有收藏",
                    message = "点歌曲右侧的爱心，就能把喜欢的歌留在这里"
                )
                LazyColumn(Modifier.fillMaxSize()) {
                    items(favorites, key = { it.uniqueKey }) { song ->
                        SongRow(
                            song = song,
                            isFavorite = true,
                            isCurrent = song.uniqueKey == currentKey,
                            isPlaying = currentIsPlaying,
                            isLoading = currentIsLoading,
                            isUnavailable = currentIsUnavailable,
                            onClick = { onPlay(song, favorites) },
                            onToggleFavorite = { onToggleFavorite(song) }
                        )
                    }
                }
            }
            LibrarySegment.HISTORY -> {
                if (history.isEmpty()) EmptyState(
                    "还没有播放记录",
                    message = "播放过的歌会出现在这里，方便下次接着听"
                )
                LazyColumn(Modifier.fillMaxSize()) {
                    items(history, key = { it.uniqueKey }) { song ->
                        SongRow(
                            song = song,
                            isFavorite = song.uniqueKey in favoriteKeys,
                            isCurrent = song.uniqueKey == currentKey,
                            isPlaying = currentIsPlaying,
                            isLoading = currentIsLoading,
                            isUnavailable = currentIsUnavailable,
                            onClick = { onPlay(song, history) },
                            onToggleFavorite = { onToggleFavorite(song) }
                        )
                    }
                }
            }
            LibrarySegment.PLAYLISTS -> {
                AdaptivePairedButtons(
                    primaryText = "新建歌单", onPrimary = { showCreateDialog = true },
                    secondaryText = "导入歌单", onSecondary = { showImportDialog = true },
                    modifier = Modifier.fillMaxWidth().padding(
                        horizontal = FoliaTokens.ScreenEdge, vertical = FoliaTokens.Space4
                    )
                )
                if (playlists.isEmpty()) EmptyState(
                    "把第一首歌放进来",
                    message = "新建一个歌单，或导入已有歌单"
                )
                LazyColumn(Modifier.fillMaxSize()) {
                    items(playlists, key = { it.id }) { playlist ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = FoliaTokens.SongRowMinHeight)
                                .clickable { openPlaylist = playlist }
                                .padding(
                                    horizontal = FoliaTokens.ScreenEdge,
                                    vertical = FoliaTokens.Space8
                                ),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CoverImage(playlist.songs.firstOrNull()?.cover, size = 48.dp)
                            Spacer(Modifier.width(FoliaTokens.Space12))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    playlist.name, color = TextPrimary,
                                    fontWeight = FontWeight.Medium, fontSize = 16.sp,
                                    lineHeight = 24.sp, maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    "${playlist.songs.size} 首", color = TextMuted,
                                    fontSize = 14.sp, lineHeight = 20.sp
                                )
                            }
                            IconButton(
                                onClick = {
                                    if (playlist.songs.isNotEmpty()) {
                                        onPlay(playlist.songs.first(), playlist.songs)
                                    } else onToast("歌单是空的")
                                },
                                modifier = Modifier.size(FoliaTokens.TouchMin)
                            ) {
                                Icon(Icons.Filled.PlaylistPlay, contentDescription = "播放全部", tint = GoldAccent)
                            }
                            IconButton(
                                onClick = {
                                    onSavePlaylists(playlists.filterNot { it.id == playlist.id })
                                    onToast("已删除歌单「${playlist.name}」")
                                },
                                modifier = Modifier.size(FoliaTokens.TouchMin)
                            ) {
                                Icon(Icons.Filled.Delete, contentDescription = "删除歌单", tint = DangerRed)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            containerColor = BgCard,
            shape = RoundedCornerShape(FoliaTokens.RadiusSheet),
            title = { Text("新建歌单", color = TextPrimary) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = { Text("歌单名称", color = TextMuted) },
                    singleLine = true,
                    colors = textFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showCreateDialog = false
                    val trimmed = name.trim()
                    if (trimmed.isNotEmpty()) {
                        onSavePlaylists(
                            playlists + Playlist(
                                id = UUID.randomUUID().toString(),
                                name = trimmed,
                                songs = emptyList(),
                                createdAt = System.currentTimeMillis()
                            )
                        )
                        onToast("歌单「$trimmed」已创建")
                    }
                }) { Text("创建", color = PinkAccent) }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) { Text("取消", color = TextMuted) }
            }
        )
    }

    if (showImportDialog) {
        var link by remember { mutableStateOf("") }
        var importingPlaylist by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showImportDialog = false },
            containerColor = BgCard,
            shape = RoundedCornerShape(FoliaTokens.RadiusSheet),
            title = { Text("导入歌单", color = TextPrimary) },
            text = {
                Column {
                    Text(
                        "粘贴歌单分享链接，导入失败时链接会保留，可直接重试",
                        color = TextMuted, fontSize = 14.sp, lineHeight = 20.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = link,
                        onValueChange = { link = it },
                        placeholder = { Text("粘贴歌单链接", color = TextMuted) },
                        colors = textFieldColors(),
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2, maxLines = 4
                    )
                    if (importingPlaylist) {
                        Spacer(Modifier.height(10.dp))
                        CircularProgressIndicator(color = PinkAccent, modifier = Modifier.size(22.dp))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val id = parsePlaylistId(link)
                    if (id == null) {
                        onToast("没识别出歌单 ID，请检查链接")
                        return@TextButton
                    }
                    importingPlaylist = true
                    scope.launch {
                        val playlist = withContext(Dispatchers.IO) {
                            runCatching { fetchPlaylist(id) }.getOrNull()
                        }
                        importingPlaylist = false
                        if (playlist == null || playlist.songs.isEmpty()) {
                            onToast("导入失败，歌单可能不存在或未公开")
                        } else {
                            onSavePlaylists(playlists + playlist)
                            showImportDialog = false
                            onToast("已导入「${playlist.name}」共 ${playlist.songs.size} 首")
                        }
                    }
                }) { Text("导入", color = PinkAccent) }
            },
            dismissButton = {
                TextButton(onClick = { showImportDialog = false }) { Text("取消", color = TextMuted) }
            }
        )
    }

    // Playlist detail
    openPlaylist?.let { playlist ->
        AlertDialog(
            onDismissRequest = { openPlaylist = null },
            containerColor = BgCard,
            shape = RoundedCornerShape(FoliaTokens.RadiusSheet),
            title = {
                Column {
                    Text(
                        playlist.name, color = TextPrimary, fontWeight = FontWeight.SemiBold,
                        fontSize = 20.sp, lineHeight = 28.sp, maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "${playlist.songs.size} 首", color = TextMuted,
                        fontSize = 13.sp, lineHeight = 18.sp
                    )
                }
            },
            text = {
                if (playlist.songs.isEmpty()) {
                    EmptyState("歌单是空的", message = "把第一首歌放进来")
                } else {
                    // Content-height up to a cap; rows grow with font scale
                    // and the last song stays reachable by scrolling.
                    LazyColumn(Modifier.heightIn(max = 480.dp)) {
                        items(playlist.songs, key = { it.uniqueKey }) { song ->
                            SongRow(
                                song = song,
                                isFavorite = song.uniqueKey in favoriteKeys,
                                isCurrent = song.uniqueKey == currentKey,
                                isPlaying = currentIsPlaying,
                                isLoading = currentIsLoading,
                                isUnavailable = currentIsUnavailable,
                                onClick = { onPlay(song, playlist.songs) },
                                onToggleFavorite = { onToggleFavorite(song) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (playlist.songs.isNotEmpty()) {
                        onPlay(playlist.songs.first(), playlist.songs)
                        openPlaylist = null
                    } else onToast("歌单是空的")
                }) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = PinkAccent)
                    Text("播放全部", color = PinkAccent, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { openPlaylist = null }) { Text("关闭", color = TextMuted) }
            }
        )
    }
}

// --------------------------------------------------------------- mini player

@Composable
private fun MiniPlayer(controller: PlayerController, onOpen: () -> Unit) {
    val song by controller.current.collectAsState()
    val isPlaying by controller.isPlaying.collectAsState()
    val loading by controller.loading.collectAsState()
    val unavailable by controller.currentUnavailable.collectAsState()
    val failureReason by controller.currentFailureReason.collectAsState()
    val positionMs by controller.positionMs.collectAsState()
    val durationMs by controller.durationMs.collectAsState()
    val current = song ?: return
    // Same state priority as SongRow/play key: failure, then
    // loading/buffering, then playing (no label), then paused.
    // A failed track shows the confirmed failure reason, not the
    // generic 暂无音源 (§5.1-2).
    val statusLabel = when {
        unavailable -> failureReason ?: "暂无音源"
        loading -> "加载中"
        isPlaying -> null
        else -> "已暂停"
    }
    // Keyed on state, not on the label text: the failure label is now
    // the specific confirmed reason, not the literal 暂无音源.
    val statusColor = when {
        unavailable -> DangerRed
        loading -> GoldAccent
        else -> PinkAccent
    }

    // Seekable mini progress (was a display-only 3dp
    // LinearProgressIndicator inside the Column's onOpen clickable,
    // so a tap on it opened the player instead of seeking, and 3dp
    // was far below any usable touch target). The strip is a sibling
    // of the row, NOT inside the row's clickable, so its tap/drag
    // can never fire onOpen; the row below keeps tap-to-open, and
    // the play/next buttons inside it keep their own clickables,
    // which win over the row's clickable as before.
    // Scrubbing mirrors PlayerScreen's Slider: while dragging the
    // strip shows the scrub position and seeks once, on release,
    // instead of seeking on every move event.
    val scrubFraction = remember { mutableStateOf<Float?>(null) }
    val barWidthPx = remember { mutableStateOf(0) }
    val durationRef = rememberUpdatedState(durationMs)
    val progress = when {
        scrubFraction.value != null -> scrubFraction.value!!
        durationMs > 0 -> (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        else -> 0f
    }
    Column(
        Modifier
            .fillMaxWidth()
            .background(BgCard)
    ) {
        // 3dp bar centred in a 24dp hit strip: 8x the old target
        // without growing the mini player by a full 48dp row.
        Box(
            Modifier
                .fillMaxWidth()
                .height(24.dp)
                .onSizeChanged { barWidthPx.value = it.width }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val down = awaitPointerEvent().changes
                                .firstOrNull { it.changedToDown() } ?: continue
                            val duration = durationRef.value
                            if (duration <= 0L || barWidthPx.value <= 0) continue
                            down.consume()
                            var fraction =
                                (down.position.x / barWidthPx.value).coerceIn(0f, 1f)
                            scrubFraction.value = fraction
                            var released = false
                            var cancelled = false
                            while (!released && !cancelled) {
                                val event = awaitPointerEvent()
                                for (change in event.changes) {
                                    when {
                                        change.changedToUp() -> {
                                            released = true
                                            change.consume()
                                        }
                                        change.changedToUpOrCanceled() -> {
                                            cancelled = true
                                            change.consume()
                                        }
                                        change.positionChange() != Offset.Zero -> {
                                            fraction = (change.position.x / barWidthPx.value)
                                                .coerceIn(0f, 1f)
                                            scrubFraction.value = fraction
                                            change.consume()
                                        }
                                    }
                                }
                            }
                            // Tap seeks on release; a cancelled drag
                            // reverts to the live position instead.
                            if (released) {
                                controller.seekTo((fraction * duration).toLong())
                            }
                            scrubFraction.value = null
                        }
                    }
                }
                .semantics { contentDescription = "播放进度，点按或拖动以跳转" }
        ) {
            Box(
                Modifier.align(Alignment.CenterStart)
                    .fillMaxWidth().height(3.dp).background(BgCardLight)
            )
            Box(
                Modifier.align(Alignment.CenterStart)
                    .fillMaxWidth(progress).height(3.dp).background(PinkAccent)
            )
        }
        Row(
            Modifier.fillMaxWidth()
                .clickable { onOpen() }
                .heightIn(min = FoliaTokens.MiniPlayerMinHeight)
                .padding(horizontal = FoliaTokens.ScreenEdge, vertical = FoliaTokens.Space8),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CoverImage(current.cover, size = 44.dp)
            Spacer(Modifier.width(FoliaTokens.Space12))
            Column(Modifier.weight(1f)) {
                Text(
                    current.title, color = TextPrimary, fontSize = 16.sp,
                    lineHeight = 24.sp, fontWeight = FontWeight.Medium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        current.artist, color = TextMuted, fontSize = 14.sp,
                        lineHeight = 20.sp, maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (statusLabel != null) {
                        Text(
                            " · $statusLabel", color = statusColor,
                            fontSize = 14.sp, lineHeight = 20.sp,
                            fontWeight = FontWeight.Bold, maxLines = 1
                        )
                    }
                }
            }
            // Solid accent (not a second gradient over the page beneath).
            val playInteraction = remember { MutableInteractionSource() }
            // Spinner while pending/buffering; the one semantic reads
            // the next action, visible status text reads the state.
            val playAction = when {
                unavailable -> "重试播放"
                loading || isPlaying -> "暂停"
                else -> "播放"
            }
            Box(
                modifier = Modifier
                    .size(FoliaTokens.TouchMin)
                    .pressScale(playInteraction)
                    .clip(CircleShape)
                    .background(PinkAccent)
                    .semantics { contentDescription = playAction }
                    .clickable(interactionSource = playInteraction, indication = null) {
                        controller.togglePlayPause()
                    },
                contentAlignment = Alignment.Center
            ) {
                if (loading) {
                    CircularProgressIndicator(
                        color = OnGradient, strokeWidth = 2.dp,
                        modifier = Modifier.size(24.dp)
                    )
                } else {
                    // The glyph matches the spoken action: a terminally
                    // failed track reads 重试播放, so it shows the retry
                    // icon, not a play triangle (§5.1-2).
                    Icon(
                        when {
                            isPlaying -> Icons.Filled.Pause
                            unavailable -> Icons.Filled.Refresh
                            else -> Icons.Filled.PlayArrow
                        },
                        contentDescription = null,
                        tint = OnGradient,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
            IconButton(
                onClick = { controller.next() },
                modifier = Modifier.size(FoliaTokens.TouchMin)
            ) {
                Icon(Icons.Filled.SkipNext, contentDescription = "下一首", tint = TextPrimary)
            }
        }
    }
}

// -------------------------------------------------------------------- http

private val httpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
}

private fun httpGet(url: String): String {
    val request = Request.Builder()
        .url(url)
        .header(
            "User-Agent",
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
        )
        .build()
    httpClient.newCall(request).execute().use { response ->
        if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
        return response.body?.string() ?: throw IllegalStateException("空响应")
    }
}

private fun parsePlaylistId(input: String): String? {
    val text = input.trim()
    Regex("""[?&]id=(\d+)""").find(text)?.let { return it.groupValues[1] }
    Regex("""playlist/(\d+)""").find(text)?.let { return it.groupValues[1] }
    if (text.all { it.isDigit() } && text.isNotEmpty()) return text
    return null
}

private fun fetchPlaylist(id: String): Playlist {
    val body = httpGet("https://music.163.com/api/playlist/detail?id=$id")
    val root = JSONObject(body)
    val result = root.optJSONObject("result") ?: root.optJSONObject("playlist")
        ?: throw IllegalStateException("歌单数据为空")
    val name = result.optString("name", "导入歌单")
    val tracks = result.optJSONArray("tracks") ?: throw IllegalStateException("歌单无歌曲")
    val songs = mutableListOf<Song>()
    for (i in 0 until tracks.length()) {
        val track = tracks.optJSONObject(i) ?: continue
        val trackId = track.optLong("id", 0L)
        if (trackId == 0L) continue
        val artists = track.optJSONArray("artists") ?: track.optJSONArray("ar")
        val artist = (0 until (artists?.length() ?: 0))
            .mapNotNull { artists?.optJSONObject(it)?.optString("name") }
            .filter { it.isNotBlank() }
            .joinToString("/")
        val albumObj = track.optJSONObject("album") ?: track.optJSONObject("al")
        val durationMs = track.optLong("duration", track.optLong("dt", 0L))
        val durationSec = (durationMs / 1000).toInt()
        val cover = albumObj?.optString("picUrl", "")?.takeIf { it.isNotBlank() }
        val musicInfo = JSONObject()
            .put("id", trackId)
            .put("songmid", trackId)
            .put("name", track.optString("name", "未知歌曲"))
            .put("singer", artist)
            .put("albumName", albumObj?.optString("name", "") ?: "")
            .put("albumId", albumObj?.optLong("id", 0L) ?: 0L)
            .put("interval", "%02d:%02d".format(durationSec / 60, durationSec % 60))
            .put("source", "wy")
            .put("img", cover ?: "")
            .put("_types", JSONObject().put("128k", JSONObject().put("size", 0)))
        songs += Song(
            id = trackId.toString(),
            title = track.optString("name", "未知歌曲"),
            artist = artist,
            album = albumObj?.optString("name", "") ?: "",
            cover = cover,
            durationSec = durationSec,
            platform = "wy",
            sourceId = "",
            sourceName = "导入歌单",
            musicInfoJson = musicInfo.toString()
        )
    }
    return Playlist(
        id = UUID.randomUUID().toString(),
        name = name,
        songs = songs,
        createdAt = System.currentTimeMillis()
    )
}
