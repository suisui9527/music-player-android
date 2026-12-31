package app.boss.musicplayer.ui

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
                // The player screen's single gradient: cover ambience only,
                // 12-22% over canvas so text contrast holds (§2.2).
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            listOf(
                                palettePrimary.copy(alpha = 0.22f),
                                BgDark.copy(alpha = 0.92f),
                                paletteSecondary.copy(alpha = 0.12f)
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
                Box(Modifier.fillMaxSize().background(BgDark.copy(alpha = 0.72f)))
            }
            PlayerTheme.MINIMAL -> {
                Box(Modifier.fillMaxSize().background(BgDark))
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(horizontal = FoliaTokens.ScreenEdge, vertical = FoliaTokens.Space12),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top bar: close + theme chips + quality.
            // Compact single-line layout sized for 360dp screens: fixed
            // 40dp close button, three equal-weight theme chips, short
            // quality label (320K / FLAC / 128K; full name in the menu).
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(FoliaTokens.Space8)
            ) {
                IconButton(onClick = onClose, modifier = Modifier.size(FoliaTokens.TouchMin)) {
                    Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "收起", tint = TextPrimary)
                }
                Row(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(FoliaTokens.Space8)
                ) {
                    PlayerTheme.values().forEach { t ->
                        val selected = t == theme
                        val chipInteraction = remember { MutableInteractionSource() }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = FoliaTokens.TouchMin)
                                .pressScale(chipInteraction)
                                .clip(RoundedCornerShape(FoliaTokens.RadiusPill))
                                // Solid selected state; gradient is saved for
                                // the play key / cover ambience only.
                                .background(if (selected) PinkAccent else BgCardLight)
                                .clickable(interactionSource = chipInteraction, indication = null) { theme = t }
                                .padding(horizontal = FoliaTokens.Space4, vertical = FoliaTokens.Space8),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                t.label,
                                color = if (selected) OnGradient else TextPrimary,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                Box {
                    Text(
                        shortQualityLabel(quality),
                        color = GoldAccent,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .heightIn(min = FoliaTokens.TouchMin)
                            .clip(RoundedCornerShape(FoliaTokens.RadiusPill))
                            .background(BgCardLight)
                            .clickable { qualityMenuOpen = true }
                            .padding(horizontal = FoliaTokens.Space12, vertical = FoliaTokens.Space12)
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

            Spacer(Modifier.height(FoliaTokens.Space16))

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
                        onBackToDisc = { showLyrics = false }
                    )
                } else {
                    // Disc diameter: min(74% of width, remaining height, 320);
                    // below 168 fall back to a 96dp square cover so transport
                    // controls always survive small/landscape screens (§2.3).
                    BoxWithConstraints(
                        Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        val discSize = minOf(maxWidth * 0.74f, maxHeight - 48.dp, 320.dp)
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            if (discSize < 168.dp) {
                                CoverImage(cover = current.cover, size = 96.dp)
                            } else {
                                Box(contentAlignment = Alignment.Center) {
                                    // Vinyl: 18s/rev, rotates only while playing,
                                    // angle is preserved on pause.
                                    Box(
                                        modifier = Modifier
                                            .size(discSize)
                                            .rotate(rotation)
                                            .clip(CircleShape)
                                            .background(
                                                Brush.sweepGradient(
                                                    listOf(
                                                        Color(0xFF17171C), FoliaTokens.Overlay,
                                                        Color(0xFF17171C), FoliaTokens.Overlay,
                                                        Color(0xFF17171C)
                                                    )
                                                )
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        CoverImage(
                                            cover = current.cover,
                                            size = discSize * 0.64f,
                                            corner = discSize * 0.32f
                                        )
                                    }
                                    // Identity motif ring around the disc.
                                    ArcGoldMotif(
                                        Modifier.size(discSize + 16.dp),
                                        arcColor = TextMuted.copy(alpha = 0.55f)
                                    )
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
                            }
                            Spacer(Modifier.height(FoliaTokens.Space12))
                            Text(
                                if (loading) "正在为你准备播放，失败会自动换源重试…"
                                else "上滑下一首 · 下滑上一首 · 点按看歌词",
                                color = TextMuted, fontSize = 13.sp, lineHeight = 18.sp,
                                textAlign = TextAlign.Center, maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // Title / artist / favorite
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        current.title,
                        color = TextPrimary,
                        fontSize = 22.sp,
                        lineHeight = 30.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        listOf(current.artist, current.album).filter { it.isNotBlank() }
                            .joinToString(" · "),
                        color = TextMuted,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                FavoriteButton(
                    isFavorite = isFavorite,
                    onToggle = { onToggleFavorite(current) },
                    iconSize = 28.dp
                )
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
                    thumbColor = GoldAccent,
                    activeTrackColor = PinkAccent,
                    inactiveTrackColor = BgCardLight
                ),
                modifier = Modifier.fillMaxWidth().heightIn(min = FoliaTokens.TouchMin)
            )
            Row(Modifier.fillMaxWidth()) {
                Text(
                    formatMs(if (scrubbing != null && durationMs > 0) (scrubbing!! * durationMs).toLong() else positionMs),
                    color = TextMuted, fontSize = 13.sp, lineHeight = 18.sp,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
                Spacer(Modifier.weight(1f))
                Text(
                    formatMs(durationMs), color = TextMuted, fontSize = 13.sp,
                    lineHeight = 18.sp,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
            }

            Spacer(Modifier.height(FoliaTokens.Space8))

            // Transport: 64dp gradient play key (32dp glyph, dark on
            // gradient), every other target >=48dp (§2.2/2.4).
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(
                    onClick = { controller.toggleShuffle() },
                    modifier = Modifier.size(FoliaTokens.TouchMin)
                ) {
                    Icon(
                        Icons.Filled.Shuffle,
                        contentDescription = if (shuffle) "随机播放开" else "随机播放关",
                        tint = if (shuffle) GoldAccent else TextMuted,
                        modifier = Modifier.size(24.dp)
                    )
                }
                IconButton(
                    onClick = { controller.previous() },
                    modifier = Modifier.size(56.dp)
                ) {
                    Icon(
                        Icons.Filled.SkipPrevious,
                        contentDescription = "上一首",
                        tint = TextPrimary,
                        modifier = Modifier.size(36.dp)
                    )
                }
                val playInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .pressScale(playInteraction)
                        .clip(CircleShape)
                        .background(PinkGoldBrush)
                        .clickable(interactionSource = playInteraction, indication = null) {
                            controller.togglePlayPause()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    if (loading) {
                        CircularProgressIndicator(color = OnGradient, modifier = Modifier.size(30.dp))
                    } else {
                        Icon(
                            if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (isPlaying) "暂停" else "播放",
                            tint = OnGradient,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                }
                IconButton(
                    onClick = { controller.next() },
                    modifier = Modifier.size(56.dp)
                ) {
                    Icon(
                        Icons.Filled.SkipNext,
                        contentDescription = "下一首",
                        tint = TextPrimary,
                        modifier = Modifier.size(36.dp)
                    )
                }
                IconButton(
                    onClick = { controller.toggleRepeatOne() },
                    modifier = Modifier.size(FoliaTokens.TouchMin)
                ) {
                    Icon(
                        if (repeatOne) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                        contentDescription = if (repeatOne) "单曲循环开" else "单曲循环关",
                        tint = if (repeatOne) GoldAccent else TextMuted,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
            Spacer(Modifier.height(FoliaTokens.Space20))
        }
    }
}

@Composable
private fun LyricsView(
    lines: List<app.boss.musicplayer.model.LyricLine>,
    positionMs: Long,
    onBackToDisc: () -> Unit
) {
    if (lines.isEmpty()) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            ArcGoldMotif(Modifier.size(64.dp))
            Spacer(Modifier.height(FoliaTokens.Space16))
            Text(
                "这首歌还没有同步歌词", color = TextPrimary,
                fontSize = 18.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(FoliaTokens.Space8))
            Text(
                "播放不受影响", color = TextMuted,
                fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(FoliaTokens.Space16))
            SecondaryButton("返回唱片") { onBackToDisc() }
        }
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
    // Current 26/38 semibold, neighbours 18/28 solid secondary (no stacked
    // alpha), left-aligned so long lines wrap readably (§2.2). The gold dot
    // marks the current line; no extra gradient on this screen.
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().padding(horizontal = FoliaTokens.Space4),
        verticalArrangement = Arrangement.spacedBy(FoliaTokens.Space16)
    ) {
        itemsIndexed(lines) { index, line ->
            if (index == currentIndex) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier.size(9.dp).clip(CircleShape).background(GoldAccent)
                    )
                    Spacer(Modifier.size(FoliaTokens.Space12))
                    Text(
                        line.text,
                        color = TextPrimary,
                        fontSize = 26.sp,
                        lineHeight = 38.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Start,
                        modifier = Modifier.weight(1f)
                    )
                }
            } else {
                Text(
                    line.text,
                    color = TextMuted,
                    fontSize = 18.sp,
                    lineHeight = 28.sp,
                    textAlign = TextAlign.Start,
                    modifier = Modifier.fillMaxWidth().padding(start = 21.dp)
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
