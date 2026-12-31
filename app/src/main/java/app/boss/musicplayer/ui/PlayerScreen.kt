package app.boss.musicplayer.ui

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.palette.graphics.Palette
import app.boss.musicplayer.model.Song
import app.boss.musicplayer.player.PlayerController
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class PlayerTheme(val label: String) {
    COLORFUL("炫彩"), ORIGINAL("原味"), MINIMAL("极简")
}

/** Short quality label for the top bar; full label stays in the menu. */
private fun shortQualityLabel(q: String): String = when (q.lowercase()) {
    "flac" -> "FLAC"
    "320k" -> "320K"
    "128k" -> "128K"
    else -> q.uppercase()
}

@Composable
fun PlayerScreen(
    controller: PlayerController,
    isFavorite: Boolean,
    onToggleFavorite: (Song) -> Unit,
    onClose: () -> Unit
) {
    val song by controller.current.collectAsState()
    val isPlaying by controller.isPlaying.collectAsState()
    val positionMs by controller.positionMs.collectAsState()
    val durationMs by controller.durationMs.collectAsState()
    val lyrics by controller.lyrics.collectAsState()
    val quality by controller.quality.collectAsState()
    val shuffle by controller.shuffle.collectAsState()
    val repeatOne by controller.repeatOne.collectAsState()
    val loading by controller.loading.collectAsState()

    val current = song ?: run {
        Box(Modifier.fillMaxSize().background(BgDark), contentAlignment = Alignment.Center) {
            Text("暂无播放", color = TextMuted)
        }
        return
    }

    var theme by remember { mutableStateOf(PlayerTheme.COLORFUL) }
    var showLyrics by remember { mutableStateOf(false) }
    var qualityMenuOpen by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current

    // Palette colours from the cover; pink/gold fallback.
    val context = LocalContext.current
    var palettePrimary by remember(current.uniqueKey) { mutableStateOf(PinkAccent) }
    var paletteSecondary by remember(current.uniqueKey) { mutableStateOf(GoldAccent) }
    LaunchedEffect(current.uniqueKey, current.cover) {
        val cover = current.cover
        if (cover.isNullOrBlank()) return@LaunchedEffect
        val bitmap = loadBitmap(context, cover) ?: return@LaunchedEffect
        val palette = withContext(Dispatchers.Default) {
            runCatching { Palette.from(bitmap).generate() }.getOrNull()
        } ?: return@LaunchedEffect
        palette.vibrantSwatch?.rgb?.let { palettePrimary = Color(it) }
            ?: palette.dominantSwatch?.rgb?.let { palettePrimary = Color(it) }
        palette.lightVibrantSwatch?.rgb?.let { paletteSecondary = Color(it) }
            ?: palette.mutedSwatch?.rgb?.let { paletteSecondary = Color(it) }
    }

    // Disc rotation: advances only while playing.
    var rotation by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(isPlaying) {
        if (!isPlaying) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val deltaMs = (now - last) / 1_000_000f
            last = now
            rotation = (rotation + deltaMs * 360f / 18_000f) % 360f // one turn / 18s
        }
    }

    var dragTotalY by remember { mutableFloatStateOf(0f) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
            .pointerInput(current.uniqueKey) {
                detectDragGestures(
                    onDragStart = { dragTotalY = 0f },
                    onDragEnd = {
                        when {
                            dragTotalY < -140f -> {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                controller.next()
                            }
                            dragTotalY > 140f -> {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                controller.previous()
                            }
                        }
                        dragTotalY = 0f
                    },
                    onDrag = { change, dragAmount ->
                        // Only claim clearly-vertical drags so slider/buttons still work.
                        if (kotlin.math.abs(dragAmount.y) > kotlin.math.abs(dragAmount.x)) {
                            dragTotalY += dragAmount.y
                            change.consume()
                        }
                    }
                )
            }
    ) {
        // ---- Background per theme ----
        when (theme) {
            PlayerTheme.COLORFUL -> {
                if (!current.cover.isNullOrBlank()) {
                    AsyncImage(
                        model = current.cover,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().blur(48.dp)
                    )
                }
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            listOf(
                                palettePrimary.copy(alpha = 0.55f),
                                BgDark.copy(alpha = 0.88f),
                                paletteSecondary.copy(alpha = 0.35f)
                            )
                        )
                    )
                )
            }
            PlayerTheme.ORIGINAL -> {
                if (!current.cover.isNullOrBlank()) {
                    AsyncImage(
                        model = current.cover,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().blur(32.dp)
                    )
                }
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)))
            }
            PlayerTheme.MINIMAL -> {
                Box(Modifier.fillMaxSize().background(BgDark))
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top bar: close + theme chips + quality.
            // Compact single-line layout sized for 360dp screens: fixed
            // 40dp close button, three equal-weight theme chips, short
            // quality label (320K / FLAC / 128K; full name in the menu).
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IconButton(onClick = onClose, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "收起", tint = TextPrimary)
                }
                Row(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PlayerTheme.values().forEach { t ->
                        val selected = t == theme
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(16.dp))
                                .background(
                                    if (selected) PinkGoldBrush
                                    else Brush.horizontalGradient(
                                        listOf(Color.White.copy(alpha = 0.12f), Color.White.copy(alpha = 0.12f))
                                    )
                                )
                                .clickable { theme = t }
                                .padding(horizontal = 4.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                t.label,
                                color = if (selected) Color(0xFF2A1220) else TextPrimary,
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
                Box {
                    Text(
                        shortQualityLabel(quality),
                        color = GoldAccent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White.copy(alpha = 0.12f))
                            .clickable { qualityMenuOpen = true }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                    DropdownMenu(expanded = qualityMenuOpen, onDismissRequest = { qualityMenuOpen = false }) {
                        listOf("flac", "320k", "128k").forEach { q ->
                            DropdownMenuItem(
                                text = { Text(controller.qualityLabel(q)) },
                                onClick = {
                                    qualityMenuOpen = false
                                    controller.setQuality(q)
                                }
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(18.dp))

            // Disc / lyrics area (tap toggles)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clickable { showLyrics = !showLyrics },
                contentAlignment = Alignment.Center
            ) {
                if (showLyrics) {
                    LyricsView(
                        lines = lyrics,
                        positionMs = positionMs,
                        accent = palettePrimary,
                        accent2 = paletteSecondary
                    )
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(contentAlignment = Alignment.Center) {
                            // Vinyl disc
                            Box(
                                modifier = Modifier
                                    .size(280.dp)
                                    .rotate(rotation)
                                    .clip(CircleShape)
                                    .background(
                                        Brush.sweepGradient(
                                            listOf(
                                                Color(0xFF1A1A1E), Color(0xFF333038),
                                                Color(0xFF1A1A1E), Color(0xFF333038),
                                                Color(0xFF1A1A1E)
                                            )
                                        )
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                CoverImage(
                                    cover = current.cover,
                                    size = 190.dp,
                                    corner = 95.dp
                                )
                            }
                            Box(
                                Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(BgDark)
                            )
                            if (loading) {
                                CircularProgressIndicator(color = PinkAccent)
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        Text(
                            "上滑下一首 · 下滑上一首 · 点按看歌词",
                            color = TextMuted, fontSize = 12.sp,
                            maxLines = 1, softWrap = false
                        )
                    }
                }
            }

            // Title / artist / favorite
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        current.title,
                        color = TextPrimary,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        listOf(current.artist, current.album).filter { it.isNotBlank() }
                            .joinToString(" · "),
                        color = TextMuted,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                PlatformTag(current.platform)
                IconButton(onClick = { onToggleFavorite(current) }) {
                    Icon(
                        if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = "收藏",
                        tint = if (isFavorite) PinkAccent else TextMuted,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            // Progress
            var scrubbing by remember { mutableStateOf<Float?>(null) }
            val progress = when {
                scrubbing != null -> scrubbing!!
                durationMs > 0 -> (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                else -> 0f
            }
            Slider(
                value = progress,
                onValueChange = { scrubbing = it },
                onValueChangeFinished = {
                    val target = scrubbing
                    scrubbing = null
                    if (target != null && durationMs > 0) {
                        controller.seekTo((target * durationMs).toLong())
                    }
                },
                colors = SliderDefaults.colors(
                    thumbColor = PinkAccent,
                    activeTrackColor = PinkAccent,
                    inactiveTrackColor = Color.White.copy(alpha = 0.25f)
                ),
                modifier = Modifier.fillMaxWidth()
            )
            Row(Modifier.fillMaxWidth()) {
                Text(
                    formatMs(if (scrubbing != null && durationMs > 0) (scrubbing!! * durationMs).toLong() else positionMs),
                    color = TextMuted, fontSize = 12.sp
                )
                Spacer(Modifier.weight(1f))
                Text(formatMs(durationMs), color = TextMuted, fontSize = 12.sp)
            }

            Spacer(Modifier.height(8.dp))

            // Transport
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(onClick = { controller.toggleShuffle() }) {
                    Icon(
                        Icons.Filled.Shuffle,
                        contentDescription = "随机",
                        tint = if (shuffle) GoldAccent else TextMuted
                    )
                }
                IconButton(onClick = { controller.previous() }) {
                    Icon(
                        Icons.Filled.SkipPrevious,
                        contentDescription = "上一首",
                        tint = TextPrimary,
                        modifier = Modifier.size(38.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(PinkGoldBrush)
                        .clickable { controller.togglePlayPause() },
                    contentAlignment = Alignment.Center
                ) {
                    if (loading) {
                        CircularProgressIndicator(color = Color(0xFF2A1220), modifier = Modifier.size(30.dp))
                    } else {
                        Icon(
                            if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (isPlaying) "暂停" else "播放",
                            tint = Color(0xFF2A1220),
                            modifier = Modifier.size(40.dp)
                        )
                    }
                }
                IconButton(onClick = { controller.next() }) {
                    Icon(
                        Icons.Filled.SkipNext,
                        contentDescription = "下一首",
                        tint = TextPrimary,
                        modifier = Modifier.size(38.dp)
                    )
                }
                IconButton(onClick = { controller.toggleRepeatOne() }) {
                    Icon(
                        if (repeatOne) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                        contentDescription = "单曲循环",
                        tint = if (repeatOne) GoldAccent else TextMuted
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun LyricsView(
    lines: List<app.boss.musicplayer.model.LyricLine>,
    positionMs: Long,
    accent: Color,
    accent2: Color
) {
    if (lines.isEmpty()) {
        Text("暂无歌词", color = TextMuted, fontSize = 15.sp)
        return
    }
    val posSec = positionMs / 1000.0
    val currentIndex = remember(lines, positionMs) {
        var idx = 0
        for (i in lines.indices) {
            if (lines[i].timeSec <= posSec) idx = i else break
        }
        idx
    }
    val listState = rememberLazyListState()
    LaunchedEffect(currentIndex) {
        if (currentIndex > 2) {
            runCatching { listState.animateScrollToItem(currentIndex - 2) }
        } else {
            runCatching { listState.animateScrollToItem(0) }
        }
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        itemsIndexed(lines) { index, line ->
            if (index == currentIndex) {
                // Karaoke fill: gradient stops sweep across the current line
                // in proportion to progress toward the next line's timestamp.
                val start = line.timeSec
                val end = lines.getOrNull(index + 1)?.timeSec ?: (start + 4.0)
                val fraction = if (end > start) {
                    ((posSec - start) / (end - start)).toFloat().coerceIn(0f, 1f)
                } else 1f
                val brush = Brush.horizontalGradient(
                    colorStops = arrayOf(
                        0f to accent,
                        fraction.coerceIn(0.001f, 0.999f) to accent2,
                        fraction.coerceIn(0.002f, 1f) to Color.White.copy(alpha = 0.45f),
                        1f to Color.White.copy(alpha = 0.45f)
                    )
                )
                Text(
                    line.text,
                    style = TextStyle(
                        brush = brush,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                Text(
                    line.text,
                    color = TextMuted.copy(alpha = 0.75f),
                    fontSize = 16.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

private suspend fun loadBitmap(context: android.content.Context, url: String): Bitmap? {
    return withContext(Dispatchers.IO) {
        runCatching {
            val loader = ImageLoader(context)
            val request = ImageRequest.Builder(context)
                .data(url)
                .allowHardware(false)
                .build()
            val result = loader.execute(request)
            ((result as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
        }.getOrNull()
    }
}
