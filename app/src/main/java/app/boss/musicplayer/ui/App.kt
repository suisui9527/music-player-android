package app.boss.musicplayer.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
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
            runCatching { store.saveSources(updated) }
                .onSuccess { toastMessage = "音源「${plugin.name}」导入成功，正在检测支持平台…" }
                .onFailure { toastMessage = "保存失败：${it.message}" }
            pendingImport = null
            // Probe once so lxPlatforms is populated for source matching.
            val platforms = runCatching {
                withContext(Dispatchers.IO) { engine.probe(plugin) }
            }.getOrDefault(emptyList())
            if (platforms.isNotEmpty()) {
                val probed = plugin.copy(lxPlatforms = platforms.map { it.substringBefore(':') })
                runCatching {
                    store.saveSources(store.sources.value.map { if (it.id == probed.id) probed else it })
                }
                toastMessage = "「${plugin.name}」支持：" +
                    platforms.joinToString("、") { platformName(it.substringBefore(':')) }
            }
        }
    }

    // ------------------------------------------------------------- search
    var searchKeyword by remember { mutableStateOf("") }
    var searchPlatform by remember { mutableStateOf("kw") }
    var searchResults by remember { mutableStateOf<List<Song>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }

    fun doSearch() {
        val kw = searchKeyword.trim()
        if (kw.isEmpty()) return
        scope.launch {
            searching = true
            try {
                val source = sources.firstOrNull {
                    it.enabled && it.lxPlatforms.any { p -> p.equals(searchPlatform, true) }
                } ?: sources.firstOrNull { it.enabled }
                searchResults = withContext(Dispatchers.IO) {
                    PlatformSearch.search(searchPlatform, kw, source)
                }
                if (searchResults.isEmpty()) toastMessage = "没有搜到结果，换个关键词试试"
            } catch (e: Exception) {
                toastMessage = "搜索失败，请稍后重试"
            } finally {
                searching = false
            }
        }
    }


    // ------------------------------------------------- random play / hot chart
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
            toastMessage = "还没有启用的音源，先导入一个 JS 音源再听"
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
            toastMessage = "还没有启用的音源，先导入一个 JS 音源再看热榜"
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
                if (hotSongs.isEmpty()) toastMessage = "热榜加载失败，点刷新重试"
            } catch (e: Exception) {
                toastMessage = "热榜加载失败，点刷新重试"
            } finally {
                hotLoading = false
            }
        }
    }

    val favoriteKeys = remember(favorites) { favorites.map { it.uniqueKey }.toSet() }
    fun toggleFavorite(song: Song) {
        scope.launch { runCatching { store.toggleFavorite(song) } }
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
                            onPlay = { song, queue -> controller.play(song, queue) },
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
                            favoriteKeys = favoriteKeys,
                            currentKey = currentSong?.uniqueKey,
                            onSearch = ::doSearch,
                            onPlay = { song -> controller.play(song, searchResults) },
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
                                    store.saveSources(
                                        sources.map { if (it.id == plugin.id) it.copy(enabled = enabled) else it }
                                    )
                                }
                            },
                            onDelete = { plugin ->
                                scope.launch {
                                    store.saveSources(sources.filterNot { it.id == plugin.id })
                                    toastMessage = "已删除「${plugin.name}」"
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
                            onPlay = { song, queue -> controller.play(song, queue) },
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
                    onClose = { showHotChart = false },
                    onRefresh = ::loadHotChart,
                    onPlay = { song, queue -> controller.play(song, queue) },
                    onPlayAll = {
                        hotSongs.firstOrNull()?.let { controller.play(it, hotSongs) }
                    },
                    onShuffle = {
                        val queue = hotSongs.shuffled()
                        queue.firstOrNull()?.let {
                            controller.play(it, queue)
                            toastMessage = "热榜随机播放"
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
                title = { Text("导入音源", color = TextPrimary) },
                text = {
                    Column {
                        Text(
                            "粘贴音源链接（.js）或直接粘贴音源代码",
                            color = TextMuted, fontSize = 13.sp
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
                title = { Text("确认音源", color = TextPrimary) },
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
                        if (pending.draft.lxPlatforms.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "支持平台：" + pending.draft.lxPlatforms.joinToString("、") { platformName(it) },
                                color = TextMuted, fontSize = 13.sp
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "该音源脚本将访问 ${pending.domains.size} 个域名，确认信任后再导入，确认后只放行这些域名。",
                            color = GoldAccent, fontSize = 13.sp, fontWeight = FontWeight.Bold
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = { confirmImport(pending) }) {
                        Text("信任并导入", color = PinkAccent, fontWeight = FontWeight.Bold)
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
            Column(Modifier.padding(horizontal = 16.dp, vertical = 18.dp)) {
                Text(
                    "$greeting，BOSS",
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    style = androidx.compose.ui.text.TextStyle(brush = PinkGoldBrush)
                )
                Text("今天想听点什么？", color = TextMuted, fontSize = 14.sp)
            }
            // Search entry capsule
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .background(BgCardLight)
                    .clickable { onSearchEntry() }
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Filled.Search, contentDescription = null, tint = PinkAccent)
                Spacer(Modifier.width(10.dp))
                Text("搜索歌曲、歌手、专辑", color = TextMuted, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(16.dp))

            // 随机听歌 / 热榜入口
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.weight(1f)
                        .clip(RoundedCornerShape(18.dp))
                        .background(PinkGoldBrush)
                        .clickable(enabled = !randomLoading) { onRandom() }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (randomLoading) {
                        CircularProgressIndicator(
                            color = Color.White, strokeWidth = 2.dp,
                            modifier = Modifier.size(22.dp)
                        )
                    } else {
                        Icon(
                            Icons.Filled.Shuffle, contentDescription = "随机听歌",
                            tint = Color.White, modifier = Modifier.size(24.dp)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            if (randomLoading) "正在找歌…" else "随机听歌",
                            color = Color.White, fontWeight = FontWeight.Bold,
                            fontSize = 16.sp, maxLines = 1, softWrap = false
                        )
                        Text(
                            "不用选，点开就听", color = Color.White.copy(alpha = 0.85f),
                            fontSize = 12.sp, maxLines = 1, softWrap = false
                        )
                    }
                }
                Row(
                    modifier = Modifier.weight(1f)
                        .clip(RoundedCornerShape(18.dp))
                        .background(BgCard)
                        .clickable { onHotChart() }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Filled.Whatshot, contentDescription = "热榜",
                        tint = GoldAccent, modifier = Modifier.size(24.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            "热榜", color = TextPrimary, fontWeight = FontWeight.Bold,
                            fontSize = 16.sp, maxLines = 1, softWrap = false
                        )
                        Text(
                            "大家都在听", color = TextMuted, fontSize = 12.sp,
                            maxLines = 1, softWrap = false
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))


            if (!hasEnabledSource) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(BgCard)
                        .padding(18.dp)
                ) {
                    Text("还没有可用的音源", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "导入一个 LX 音源脚本后，就能搜索和播放各平台歌曲。导入前由你确认授权。",
                        color = TextMuted, fontSize = 13.sp
                    )
                    Spacer(Modifier.height(14.dp))
                    Row {
                        GradientButton("从文件导入") { onImportFile() }
                        Spacer(Modifier.width(10.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(24.dp))
                                .background(BgCardLight)
                                .clickable { onImportLink() }
                                .padding(horizontal = 20.dp, vertical = 11.dp)
                        ) {
                            Text("粘贴链接", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, softWrap = false)
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }

            // Shortcut cards
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                ShortcutCard(
                    icon = Icons.Filled.Favorite, title = "我喜欢", count = favoritesCount,
                    modifier = Modifier.weight(1f)
                ) { onShortcut(LibrarySegment.FAVORITES) }
                ShortcutCard(
                    icon = Icons.Filled.History, title = "最近播放", count = historyCount,
                    modifier = Modifier.weight(1f)
                ) { onShortcut(LibrarySegment.HISTORY) }
                ShortcutCard(
                    icon = Icons.Filled.LibraryMusic, title = "我的歌单", count = playlistsCount,
                    modifier = Modifier.weight(1f)
                ) { onShortcut(LibrarySegment.PLAYLISTS) }
            }

            SectionTitle("为你推荐")
            if (recommended.isEmpty()) {
                EmptyState("听几首歌后，这里会根据你的收藏和最近播放推荐")
            }
        }
        items(recommended, key = { it.uniqueKey }) { song ->
            SongRow(
                song = song,
                isFavorite = song.uniqueKey in favoriteKeys,
                isCurrent = song.uniqueKey == currentKey,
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
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(BgCard)
            .clickable { onClick() }
            .padding(14.dp)
    ) {
        Icon(icon, contentDescription = null, tint = PinkAccent, modifier = Modifier.size(24.dp))
        Spacer(Modifier.height(8.dp))
        Text(title, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, softWrap = false)
        Text("$count 首", color = TextMuted, fontSize = 12.sp, maxLines = 1, softWrap = false)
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
    onClose: () -> Unit,
    onRefresh: () -> Unit,
    onPlay: (Song, List<Song>) -> Unit,
    onPlayAll: () -> Unit,
    onShuffle: () -> Unit,
    onToggleFavorite: (Song) -> Unit
) {
    Column(Modifier.fillMaxSize().background(BgDark)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "返回", tint = TextPrimary)
            }
            Icon(
                Icons.Filled.Whatshot, contentDescription = null,
                tint = GoldAccent, modifier = Modifier.size(24.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                "热榜", color = TextPrimary, fontSize = 20.sp,
                fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onRefresh, enabled = !loading) {
                Icon(Icons.Filled.Refresh, contentDescription = "刷新热榜", tint = TextPrimary)
            }
        }
        if (loading && songs.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = PinkAccent)
                    Spacer(Modifier.height(12.dp))
                    Text("正在加载热榜…", color = TextMuted, fontSize = 14.sp)
                }
            }
        } else if (songs.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.Filled.Whatshot, contentDescription = null,
                        tint = GoldAccent, modifier = Modifier.size(44.dp)
                    )
                    Spacer(Modifier.height(12.dp))
                    Text("热榜暂时没有歌", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Spacer(Modifier.height(6.dp))
                    Text("先导入一个 JS 音源，或检查网络后重试", color = TextMuted, fontSize = 13.sp)
                    Spacer(Modifier.height(16.dp))
                    GradientButton("重试") { onRefresh() }
                }
            }
        } else {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                GradientButton("全部播放", Modifier.weight(1f)) { onPlayAll() }
                Box(
                    modifier = Modifier.weight(1f)
                        .clip(RoundedCornerShape(24.dp))
                        .background(BgCardLight)
                        .clickable { onShuffle() }
                        .padding(vertical = 11.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Filled.Shuffle, contentDescription = null,
                            tint = TextPrimary, modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "随机播放", color = TextPrimary, fontWeight = FontWeight.Bold,
                            fontSize = 14.sp, maxLines = 1, softWrap = false
                        )
                    }
                }
            }
            LazyColumn(Modifier.fillMaxSize()) {
                items(songs.withIndex().toList(), key = { it.value.uniqueKey }) { (index, song) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${index + 1}",
                            color = if (index < 3) PinkAccent else TextMuted,
                            fontSize = if (index < 3) 20.sp else 16.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1, softWrap = false,
                            modifier = Modifier.width(44.dp).padding(start = 12.dp)
                        )
                        Box(Modifier.weight(1f)) {
                            SongRow(
                                song = song,
                                isFavorite = song.uniqueKey in favoriteKeys,
                                isCurrent = song.uniqueKey == currentKey,
                                onClick = { onPlay(song, songs) },
                                onToggleFavorite = { onToggleFavorite(song) }
                            )
                        }
                    }
                }
                item { Spacer(Modifier.height(24.dp)) }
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
    favoriteKeys: Set<String>,
    currentKey: String?,
    onSearch: () -> Unit,
    onPlay: (Song) -> Unit,
    onToggleFavorite: (Song) -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        // Capsule search bar
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = keyword,
                onValueChange = onKeywordChange,
                placeholder = { Text("搜索歌曲、歌手", color = TextMuted) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = PinkAccent) },
                singleLine = true,
                shape = RoundedCornerShape(26.dp),
                colors = textFieldColors(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(10.dp))
            // Fixed size: large-font OEMs otherwise stretch it into a circle.
            GradientButton("搜索", Modifier.width(76.dp).height(48.dp)) { onSearch() }
        }

        // Platform chips
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PLATFORMS.forEach { p ->
                Chip(label = platformName(p), selected = p == platform) { onPlatformChange(p) }
            }
        }

        if (results.isEmpty() && !searching) {
            SectionTitle("热门搜索")
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                HOT_KEYWORDS.forEach { hot ->
                    Chip(label = hot, selected = false) {
                        onKeywordChange(hot)
                        onSearch()
                    }
                }
            }
            EmptyState("输入关键词，跨平台搜歌")
        }

        if (searching) {
            Box(Modifier.fillMaxWidth().padding(36.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = PinkAccent)
            }
        }

        LazyColumn(Modifier.fillMaxSize()) {
            items(results, key = { it.uniqueKey }) { song ->
                SongRow(
                    song = song,
                    isFavorite = song.uniqueKey in favoriteKeys,
                    isCurrent = song.uniqueKey == currentKey,
                    onClick = { onPlay(song) },
                    onToggleFavorite = { onToggleFavorite(song) }
                )
            }
        }
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(if (selected) PinkAccent else BgCardLight)
            .clickable { onClick() }
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (selected) Color.White else TextPrimary,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            softWrap = false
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
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("音源管理", color = TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            Spacer(Modifier.weight(1f))
            if (importing) CircularProgressIndicator(color = PinkAccent, modifier = Modifier.size(20.dp))
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            GradientButton("从文件导入", Modifier.weight(1f)) { onImportFile() }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(24.dp))
                    .background(BgCardLight)
                    .clickable { onImportLink() }
                    .padding(vertical = 11.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Link, contentDescription = null, tint = GoldAccent, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("粘贴链接/代码", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, softWrap = false)
                }
            }
        }
        Spacer(Modifier.height(8.dp))

        if (sources.isEmpty()) {
            EmptyState("还没有音源，先导入一个 LX 音源脚本")
        }

        LazyColumn(Modifier.fillMaxSize()) {
            items(sources, key = { it.id }) { plugin ->
                val rate = healthRate(plugin.id)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(BgCard)
                        .padding(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        HealthDot(rate)
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                plugin.name.ifBlank { "未命名音源" },
                                color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                listOfNotNull(
                                    plugin.version.takeIf { it.isNotBlank() }?.let { "v$it" },
                                    plugin.author.takeIf { it.isNotBlank() },
                                    plugin.kind.takeIf { it.isNotBlank() },
                                    if (plugin.lxPlatforms.isNotEmpty())
                                        plugin.lxPlatforms.joinToString("/") { platformName(it) } else null,
                                    rate?.let { "成功率 ${(it * 100).toInt()}%" } ?: "暂无播放记录"
                                ).joinToString(" · "),
                                color = TextMuted, fontSize = 12.sp,
                                maxLines = 2, overflow = TextOverflow.Ellipsis
                            )
                        }
                        Switch(
                            checked = plugin.enabled,
                            onCheckedChange = { onToggle(plugin, it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = PinkAccent,
                                uncheckedTrackColor = BgCardLight
                            )
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = { onProbe(plugin) }) {
                            Text("检测可用平台", color = GoldAccent, fontSize = 13.sp)
                        }
                        IconButton(onClick = { onDelete(plugin) }) {
                            Icon(Icons.Filled.Delete, contentDescription = "删除", tint = DangerRed)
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
            color = TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LibrarySegment.values().forEach { seg ->
                Chip(label = seg.label, selected = seg == segment) { onSegmentChange(seg) }
            }
        }
        Spacer(Modifier.height(8.dp))

        when (segment) {
            LibrarySegment.FAVORITES -> {
                if (favorites.isEmpty()) EmptyState("还没有收藏，点歌曲右侧的爱心收藏")
                LazyColumn(Modifier.fillMaxSize()) {
                    items(favorites, key = { it.uniqueKey }) { song ->
                        SongRow(
                            song = song,
                            isFavorite = true,
                            isCurrent = song.uniqueKey == currentKey,
                            onClick = { onPlay(song, favorites) },
                            onToggleFavorite = { onToggleFavorite(song) }
                        )
                    }
                }
            }
            LibrarySegment.HISTORY -> {
                if (history.isEmpty()) EmptyState("还没有播放记录")
                LazyColumn(Modifier.fillMaxSize()) {
                    items(history, key = { it.uniqueKey }) { song ->
                        SongRow(
                            song = song,
                            isFavorite = song.uniqueKey in favoriteKeys,
                            isCurrent = song.uniqueKey == currentKey,
                            onClick = { onPlay(song, history) },
                            onToggleFavorite = { onToggleFavorite(song) }
                        )
                    }
                }
            }
            LibrarySegment.PLAYLISTS -> {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    GradientButton("新建歌单", Modifier.weight(1f)) { showCreateDialog = true }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(24.dp))
                            .background(BgCardLight)
                            .clickable { showImportDialog = true }
                            .padding(vertical = 11.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("导入歌单", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, softWrap = false)
                    }
                }
                if (playlists.isEmpty()) EmptyState("还没有歌单，新建一个或导入歌单")
                LazyColumn(Modifier.fillMaxSize()) {
                    items(playlists, key = { it.id }) { playlist ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { openPlaylist = playlist }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CoverImage(playlist.songs.firstOrNull()?.cover, size = 54.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    playlist.name, color = TextPrimary,
                                    fontWeight = FontWeight.Bold, fontSize = 15.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                Text("${playlist.songs.size} 首", color = TextMuted, fontSize = 12.sp)
                            }
                            IconButton(onClick = {
                                if (playlist.songs.isNotEmpty()) {
                                    onPlay(playlist.songs.first(), playlist.songs)
                                } else onToast("歌单是空的")
                            }) {
                                Icon(Icons.Filled.PlaylistPlay, contentDescription = "播放全部", tint = GoldAccent)
                            }
                            IconButton(onClick = {
                                onSavePlaylists(playlists.filterNot { it.id == playlist.id })
                                onToast("已删除歌单「${playlist.name}」")
                            }) {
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
            title = { Text("导入歌单", color = TextPrimary) },
            text = {
                Column {
                    Text("粘贴歌单分享链接", color = TextMuted, fontSize = 13.sp)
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
            title = {
                Column {
                    Text(playlist.name, color = TextPrimary, fontWeight = FontWeight.Bold)
                    Text("${playlist.songs.size} 首", color = TextMuted, fontSize = 12.sp)
                }
            },
            text = {
                if (playlist.songs.isEmpty()) {
                    Text("歌单是空的", color = TextMuted)
                } else {
                    LazyColumn(Modifier.height(360.dp)) {
                        items(playlist.songs, key = { it.uniqueKey }) { song ->
                            SongRow(
                                song = song,
                                isFavorite = song.uniqueKey in favoriteKeys,
                                isCurrent = song.uniqueKey == currentKey,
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
    val positionMs by controller.positionMs.collectAsState()
    val durationMs by controller.durationMs.collectAsState()
    val current = song ?: return

    Column(
        Modifier
            .fillMaxWidth()
            .background(BgCardLight)
            .clickable { onOpen() }
    ) {
        LinearProgressIndicator(
            progress = {
                if (durationMs > 0) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
            },
            color = PinkAccent,
            trackColor = Color.White.copy(alpha = 0.12f),
            modifier = Modifier.fillMaxWidth().height(2.dp)
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CoverImage(current.cover, size = 44.dp, corner = 22.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    current.title, color = TextPrimary, fontSize = 14.sp,
                    fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Text(
                    current.artist, color = TextMuted, fontSize = 12.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(PinkGoldBrush)
                    .clickable { controller.togglePlayPause() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = if (isPlaying) "暂停" else "播放",
                    tint = Color(0xFF2A1220)
                )
            }
            IconButton(onClick = { controller.next() }) {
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
