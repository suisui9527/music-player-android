package app.boss.musicplayer.ui

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MusicOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.palette.graphics.Palette
import app.boss.musicplayer.model.Song
import app.boss.musicplayer.player.LyricsState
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
    val lyricsState by controller.lyricsState.collectAsState()
    val currentUnavailable by controller.currentUnavailable.collectAsState()
    val failureReason by controller.currentFailureReason.collectAsState()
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
    val textMeasurer = rememberTextMeasurer()

    // Palette colours from the cover; pink/gold fallback.
    val context = LocalContext.current
    var palettePrimary by remember(current.uniqueKey) { mutableStateOf(PinkAccent) }
    LaunchedEffect(current.uniqueKey, current.cover) {
        val cover = current.cover
        if (cover.isNullOrBlank()) return@LaunchedEffect
        val bitmap = loadBitmap(context, cover) ?: return@LaunchedEffect
        val palette = withContext(Dispatchers.Default) {
            runCatching { Palette.from(bitmap).generate() }.getOrNull()
        } ?: return@LaunchedEffect
        palette.vibrantSwatch?.rgb?.let { palettePrimary = Color(it) }
            ?: palette.dominantSwatch?.rgb?.let { palettePrimary = Color(it) }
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
    // Density-independent 60dp swipe threshold (was a raw 140px, which
    // meant 70dp on 2x screens and 35dp on 4x).
    val swipeThresholdPx = with(LocalDensity.current) { 60.dp.toPx() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
            .pointerInput(current.uniqueKey, showLyrics) {
                // In lyrics view vertical drags scroll the lyrics; the
                // swipe-to-change-track gesture lives on the disc view.
                if (showLyrics) return@pointerInput
                detectDragGestures(
                    onDragStart = { dragTotalY = 0f },
                    onDragEnd = {
                        when {
                            dragTotalY < -swipeThresholdPx -> {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                controller.next()
                            }
                            dragTotalY > swipeThresholdPx -> {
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
                // Solid low-contrast cover tint over the blurred cover:
                // the play key below is this screen's only UI gradient
                // (review §5.1-1). Mostly canvas, so text contrast holds:
                // worst case (white cover, white palette) secondary text
                // is still ≈5.56:1 (§5.1-3, verified).
                Box(
                    Modifier.fillMaxSize().background(
                        lerp(BgDark, palettePrimary, 0.12f).copy(alpha = 0.92f)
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
                // 78% (was 72%): muted lyric text on a white cover
                // goes from ~3.97:1 to ~4.98:1 (review §3.2).
                Box(Modifier.fillMaxSize().background(BgDark.copy(alpha = 0.78f)))
            }
            PlayerTheme.MINIMAL -> {
                Box(Modifier.fillMaxSize().background(BgDark))
            }
        }

        // Short-page re-layout (§5.1-1): below 480dp of height
        // (landscape phones) decorative spacing and the disc shrink
        // first, and the hint/text area scrolls instead of pushing
        // the controls off-screen.
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(horizontal = FoliaTokens.ScreenEdge, vertical = FoliaTokens.Space12)
        ) {
            val shortPage = maxHeight < 480.dp
            // Landscape re-layout (§5.1-1): maxWidth/maxHeight here are
            // the real space after the system bars (statusBarsPadding
            // above), not the raw screen size. When the width allows,
            // theme + quality leave the top bar for a side column next
            // to the controls, so the disc/lyrics column keeps the full
            // body height and the empty-state return area + one line of
            // text (reserved first, >= 82dp — see LyricsView) always
            // fit; decoration shrinks before they do.
            val useSideLayout = maxWidth > maxHeight && maxWidth >= 560.dp
            val sideColumnWidth = minOf(320.dp, maxWidth * 0.48f)
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
            // Top bar: close + theme chips + quality. One row at normal
            // font; from the stacking threshold (1.15) up, the theme
            // chips move to their own row so nothing squeezes/truncates.
            val closeButton: @Composable () -> Unit = {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(FoliaTokens.TouchMin)
                        .clip(CircleShape)
                        .background(FoliaTokens.Canvas.copy(alpha = 0.55f))
                ) {
                    Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "收起", tint = TextPrimary)
                }
            }
            val themeChips: @Composable (Modifier) -> Unit = { chipsModifier ->
                Row(
                    chipsModifier,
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
                                // Solid selected state; the screen's one
                                // gradient is saved for the play key only.
                                .background(if (selected) PinkAccent else BgCardLight)
                                .selectable(
                                    selected = selected,
                                    interactionSource = chipInteraction,
                                    indication = null,
                                    role = Role.RadioButton
                                ) { theme = t }
                                .padding(horizontal = FoliaTokens.Space4, vertical = FoliaTokens.Space8),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                t.label,
                                color = if (selected) OnGradient else TextPrimary,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
            val qualityButton: @Composable () -> Unit = {
                Box {
                    Text(
                        shortQualityLabel(quality),
                        color = GoldAccent,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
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
            if (useSideLayout) {
                // Landscape side layout: only the close button stays up
                // here; theme + quality live in the side column (§5.1-1).
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    closeButton()
                }
            } else if (LocalDensity.current.fontScale >= FoliaTokens.StackFontScale) {
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        closeButton()
                        qualityButton()
                    }
                    Spacer(Modifier.height(FoliaTokens.Space8))
                    themeChips(Modifier.fillMaxWidth())
                }
            } else {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(FoliaTokens.Space8)
                ) {
                    closeButton()
                    themeChips(Modifier.weight(1f))
                    qualityButton()
                }
            }

            Spacer(Modifier.height(if (shortPage) FoliaTokens.Space8 else FoliaTokens.Space16))

            // Disc / lyrics area (tap toggles), shared by the portrait
            // column and the landscape side layout (§5.1-1); only the
            // outer Box differs between the two.
            val discOrLyrics: @Composable () -> Unit = {
                if (showLyrics) {
                    LyricsView(
                        lines = lyrics,
                        lyricsState = lyricsState,
                        failureReason = if (currentUnavailable) failureReason else null,
                        positionMs = positionMs,
                        onBackToDisc = { showLyrics = false }
                    )
                } else {
                    // Failure reason first, then pending, then gestures.
                    // previous(): >3s in restarts this track, otherwise
                    // goes to the previous track.
                    val hintText = when {
                        currentUnavailable ->
                            (failureReason ?: "暂无音源") + " · 点重试播放"
                        loading -> "正在为你准备播放…"
                        else -> "上滑下一首 · 下滑上一首（播放超过 3 秒则回到开头）· 点按看歌词"
                    }
                    // Disc diameter from the hint's measured height plus
                    // the outer ring, not a fixed 48dp reserve: a hint
                    // wrapping to two lines at large font used to push
                    // the column past the available height (§3.1).
                    BoxWithConstraints(
                        Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        val density = LocalDensity.current
                        val hintStyle = TextStyle(fontSize = 13.sp, lineHeight = 18.sp)
                        val hintTextHeight = with(density) {
                            textMeasurer.measure(
                                text = hintText,
                                style = hintStyle,
                                constraints = Constraints(
                                    maxWidth = (maxWidth - FoliaTokens.Space12 * 2)
                                        .coerceAtLeast(0.dp).roundToPx()
                                )
                            ).size.height.toDp()
                        }
                        // Hint pill vertical padding + spacer below disc.
                        val hintReserve = hintTextHeight + FoliaTokens.Space4 * 2 +
                            FoliaTokens.Space12
                        // Outer ring adds 16dp around the disc itself.
                        // 1dp rounding guard so the exact-fit column
                        // never clips by a pixel.
                        val discSize = minOf(
                            maxWidth * 0.74f,
                            maxHeight - hintReserve - 16.dp - 1.dp,
                            320.dp
                        ).coerceAtLeast(0.dp)
                        // Capture constraints: nested ColumnScope
                        // shadows the BoxWithConstraints receiver.
                        val boxMaxWidth = maxWidth
                        val boxMaxHeight = maxHeight
                        Column(
                            // Short page: the disc/hint column scrolls
                            // within the middle area instead of pushing
                            // the controls off-screen; capped at the
                            // area height so it stays centred when it fits.
                            modifier = if (shortPage) {
                                Modifier.heightIn(max = boxMaxHeight)
                                    .verticalScroll(rememberScrollState())
                            } else Modifier,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            // Short page: the disc shrinks to the small
                            // cover first, before anything else is cut.
                            if (shortPage || discSize < 168.dp) {
                                // Small cover, shrunk further if even it
                                // plus the measured hint would not fit,
                                // so the hint always stays readable.
                                val coverSize = minOf(
                                    96.dp,
                                    boxMaxWidth * 0.74f,
                                    boxMaxHeight - hintReserve
                                ).coerceAtLeast(0.dp)
                                CoverImage(cover = current.cover, size = coverSize)
                            } else {
                                Box(contentAlignment = Alignment.Center) {
                                    // Vinyl: 18s/rev, rotates only while playing,
                                    // angle is preserved on pause.
                                    Box(
                                        modifier = Modifier
                                            .size(discSize)
                                            .rotate(rotation)
                                            .clip(CircleShape)
                                            // Solid vinyl; no sweep gradient
                                            // competing with the play key.
                                            .background(Color(0xFF17171C)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        CoverImage(
                                            cover = current.cover,
                                            size = discSize * 0.64f,
                                            corner = discSize * 0.32f
                                        )
                                    }
                                    // Thin 1.5dp ring around the disc
                                    // (§5.1-5): the full double-arc motif
                                    // stays only for placeholders.
                                    Box(
                                        Modifier.size(discSize + 16.dp)
                                            .border(
                                                1.5.dp,
                                                TextMuted.copy(alpha = 0.55f),
                                                CircleShape
                                            )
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
                                hintText,
                                color = TextPrimary, style = hintStyle,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(FoliaTokens.RadiusPill))
                                    .background(FoliaTokens.Canvas.copy(alpha = 0.65f))
                                    .padding(
                                        horizontal = FoliaTokens.Space12,
                                        vertical = FoliaTokens.Space4
                                    )
                            )
                        }
                    }
                }
            }

            // Bottom controls (title / slider / transport), shared by
            // the portrait column and the landscape side layout (§5.1-1).
            val bottomControls: @Composable () -> Unit = {
            // Bottom controls sit on a dark scrim over cover-derived
            // backgrounds: 80% canvas keeps secondary text ≈5.36:1 even
            // on a white cover (§5.1-3, verified). Minimal theme is
            // already solid canvas.
            Column(
                modifier = if (theme != PlayerTheme.MINIMAL) {
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(FoliaTokens.RadiusCard))
                        .background(FoliaTokens.Canvas.copy(alpha = 0.80f))
                        .padding(if (shortPage) FoliaTokens.Space12 else FoliaTokens.Space16)
                } else {
                    Modifier.fillMaxWidth()
                }
            ) {
                // Title / artist / favorite
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            current.title,
                            color = TextPrimary,
                            fontSize = 22.sp,
                            lineHeight = 30.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = if (shortPage) 1 else 3,
                            overflow = TextOverflow.Ellipsis
                        )
                        // Termination failure reason rides the existing
                        // singer sub-line when lyrics are kept (§5.1-2);
                        // with no lyrics the empty-lyrics page already
                        // carries the reason as its title.
                        val showFailureInSubline =
                            currentUnavailable && failureReason != null && lyrics.isNotEmpty()
                        val sublineText = if (showFailureInSubline) failureReason.orEmpty()
                        else listOf(current.artist, current.album).filter { it.isNotBlank() }
                            .joinToString(" · ")
                        Text(
                            sublineText,
                            color = if (showFailureInSubline) DangerRed else TextMuted,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            maxLines = if (shortPage) 1 else 2,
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
                        // #686875, not #292932: the unplayed track was
                        // 1.32:1 on the minimal background and 1.20:1 on
                        // the light-cover bottom; this is ~3.46:1 and
                        // ~3.14:1 there (§5.1-4). Pink played segment and
                        // gold thumb are unchanged, so the two segments
                        // still read apart (pink vs grey ≈2.2:1 plus the
                        // gold thumb on the boundary).
                        inactiveTrackColor = Color(0xFF686875)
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

                Spacer(Modifier.height(if (shortPage) FoliaTokens.Space4 else FoliaTokens.Space8))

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
                    // Buffering/pending shows the spinner and reads as
                    // the next action (暂停 cancels pending playback);
                    // a terminally failed track offers an explicit
                    // 重试播放, not a plain 播放; only a truly paused
                    // track offers 播放. Action lives in this one
                    // semantic; the glyph and spinner are decorative.
                    val playAction = when {
                        currentUnavailable -> "重试播放"
                        loading || isPlaying -> "暂停"
                        else -> "播放"
                    }
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .pressScale(playInteraction)
                            .clip(CircleShape)
                            .background(PinkGoldBrush)
                            .semantics { contentDescription = playAction }
                            .clickable(interactionSource = playInteraction, indication = null) {
                                controller.togglePlayPause()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        if (loading) {
                            CircularProgressIndicator(color = OnGradient, modifier = Modifier.size(30.dp))
                        } else {
                            // The glyph matches the spoken action: a
                            // terminally failed track reads 重试播放, so it
                            // shows the retry icon, not a play triangle.
                            Icon(
                                when {
                                    isPlaying -> Icons.Filled.Pause
                                    currentUnavailable -> Icons.Filled.Refresh
                                    else -> Icons.Filled.PlayArrow
                                },
                                contentDescription = null,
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
            }
            }
            // Render middle + controls per layout (§5.1-1). Landscape:
            // disc/lyrics keep the full body height on the left, theme
            // + quality + controls sit in the side column on the right
            // (scrollable if the font scale makes them taller than the
            // body, so nothing truncates or overlaps).
            if (useSideLayout) {
                Row(
                    Modifier.fillMaxWidth().weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clickable { showLyrics = !showLyrics },
                        contentAlignment = Alignment.Center
                    ) {
                        discOrLyrics()
                    }
                    Spacer(Modifier.width(FoliaTokens.Space12))
                    Column(
                        modifier = Modifier
                            .width(sideColumnWidth)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (LocalDensity.current.fontScale >= FoliaTokens.StackFontScale) {
                            qualityButton()
                            Spacer(Modifier.height(FoliaTokens.Space8))
                            themeChips(Modifier.fillMaxWidth())
                        } else {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(FoliaTokens.Space8)
                            ) {
                                themeChips(Modifier.weight(1f))
                                qualityButton()
                            }
                        }
                        Spacer(Modifier.height(FoliaTokens.Space8))
                        bottomControls()
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clickable { showLyrics = !showLyrics },
                    contentAlignment = Alignment.Center
                ) {
                    discOrLyrics()
                }
                bottomControls()
                Spacer(Modifier.height(if (shortPage) FoliaTokens.Space4 else FoliaTokens.Space20))
            }
            }
        }
    }
}

@Composable
private fun LyricsView(
    lines: List<app.boss.musicplayer.model.LyricLine>,
    lyricsState: LyricsState,
    failureReason: String?,
    positionMs: Long,
    onBackToDisc: () -> Unit
) {
    if (lines.isEmpty()) {
        // Priority: playback failure reason, then loading, then the
        // confirmed-empty vs unknown distinction. No state claims
        // playback is unaffected (review §5.2-2). Visible text carries
        // the state for screen readers; no duplicate stateDescription.
        val title: String
        val subtitle: String?
        when {
            failureReason != null -> {
                title = failureReason
                subtitle = "检查网络后点重试播放"
            }
            lyricsState == LyricsState.LOADING -> {
                title = "歌词加载中…"
                subtitle = null
            }
            lyricsState == LyricsState.EMPTY -> {
                title = "无歌词"
                subtitle = "这首歌还没有同步歌词"
            }
            else -> {
                // Unknown state says only this one line (§5.1-5):
                // no repeated explanation of what it does not mean.
                title = "暂未获取到歌词"
                subtitle = null
            }
        }
        // Empty-state reserve (§5.1-1): the return area plus one line
        // of title text is reserved FIRST, before any decoration.
        // Default 48dp button + 8dp gap + 26dp title line + 8dp bottom
        // margin = 90dp, above the 82dp floor; at larger font scales
        // it uses the actual button height (label measured at the real
        // font scale, incl. margins) plus the measured one line.
        val textMeasurer = rememberTextMeasurer()
        val returnLabelStyle = TextStyle(
            fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold
        )
        val titleStyle = TextStyle(
            fontSize = 18.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold
        )
        val subtitleStyle = TextStyle(fontSize = 14.sp, lineHeight = 20.sp)
        val reserve = with(LocalDensity.current) {
            val labelHeight = textMeasurer.measure(
                text = "返回唱片", style = returnLabelStyle
            ).size.height.toDp()
            val buttonHeight = maxOf(48.dp, labelHeight + FoliaTokens.Space24)
            val titleLineHeight = textMeasurer.measure(
                text = title, style = titleStyle
            ).size.height.toDp()
            maxOf(
                82.dp,
                buttonHeight + FoliaTokens.Space8 + titleLineHeight +
                    FoliaTokens.Space8
            )
        }
        // Return + one title line are pinned below the scrollable
        // column, so they stay visible at any font size; the column
        // itself gets the same scroll protection as the lyrics body
        // (§5.2-1). Decoration shrinks first: the arc motif drops
        // from 64dp towards hidden as space tightens, before the
        // return area or the title line is ever touched.
        Column(Modifier.fillMaxSize()) {
            BoxWithConstraints(
                Modifier.fillMaxWidth().weight(1f)
            ) {
                val viewportHeight = maxHeight
                val subtitleHeight = subtitle?.let {
                    with(LocalDensity.current) {
                        textMeasurer.measure(
                            text = it,
                            style = subtitleStyle,
                            constraints = Constraints(
                                maxWidth = (maxWidth - FoliaTokens.Space16 * 2)
                                    .coerceAtLeast(0.dp).roundToPx()
                            )
                        ).size.height.toDp()
                    }
                } ?: 0.dp
                val subtitleBlock =
                    if (subtitle != null) FoliaTokens.Space8 + subtitleHeight else 0.dp
                val motifSize = (viewportHeight - FoliaTokens.Space16 * 2 -
                    subtitleBlock).coerceIn(0.dp, 64.dp)
                Column(
                    Modifier.fillMaxSize()
                        .verticalScroll(rememberScrollState())
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth()
                            .heightIn(min = viewportHeight)
                            .padding(FoliaTokens.Space16),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        when {
                            failureReason != null -> Icon(
                                Icons.Filled.MusicOff,
                                contentDescription = null,
                                tint = DangerRed,
                                modifier = Modifier.size(40.dp)
                            )
                            lyricsState == LyricsState.LOADING ->
                                CircularProgressIndicator(
                                    color = PinkAccent,
                                    modifier = Modifier.size(40.dp)
                                )
                            motifSize >= 24.dp -> ArcGoldMotif(Modifier.size(motifSize))
                        }
                        if (subtitle != null) {
                            Spacer(Modifier.height(FoliaTokens.Space8))
                            Text(
                                subtitle, color = TextMuted,
                                fontSize = 14.sp, lineHeight = 20.sp,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
            Column(
                Modifier.fillMaxWidth()
                    .heightIn(min = reserve)
                    .padding(horizontal = FoliaTokens.Space16)
                    .padding(bottom = FoliaTokens.Space8),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    title,
                    color = TextPrimary,
                    fontSize = 18.sp, lineHeight = 26.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(FoliaTokens.Space8))
                SecondaryButton("返回唱片") { onBackToDisc() }
            }
        }
        return
    }
    val posSec = positionMs / 1000.0
    // -1 before the first timestamp: during the intro no line is current,
    // so the first line must not light up early.
    val currentIndex = remember(lines, positionMs) {
        var idx = -1
        for (i in lines.indices) {
            if (lines[i].timeSec <= posSec) idx = i else break
        }
        idx
    }
    // Measured-height centering: every line reports its real top/height
    // (wrapped multi-line lines included) and the viewport its real
    // height, then we scroll so the current line's centre sits at the
    // viewport centre. Half-viewport spacers let first/last lines centre
    // too. No fixed line-height arithmetic, so large fonts stay centred.
    val scrollState = rememberScrollState()
    var viewportHeightPx by remember { mutableStateOf(0) }
    val itemTopsPx = remember(lines) { mutableStateMapOf<Int, Int>() }
    val itemHeightsPx = remember(lines) { mutableStateMapOf<Int, Int>() }
    val density = LocalDensity.current
    LaunchedEffect(
        currentIndex, viewportHeightPx,
        itemTopsPx[currentIndex], itemHeightsPx[currentIndex]
    ) {
        if (viewportHeightPx <= 0) return@LaunchedEffect
        if (currentIndex < 0) {
            scrollState.animateScrollTo(0)
            return@LaunchedEffect
        }
        val top = itemTopsPx[currentIndex] ?: return@LaunchedEffect
        val height = itemHeightsPx[currentIndex] ?: return@LaunchedEffect
        val target = (top + height / 2 - viewportHeightPx / 2)
            .coerceIn(0, scrollState.maxValue)
        scrollState.animateScrollTo(target)
    }
    Box(
        Modifier.fillMaxSize().onSizeChanged { viewportHeightPx = it.height }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(horizontal = FoliaTokens.Space4),
            verticalArrangement = Arrangement.spacedBy(FoliaTokens.Space16)
        ) {
            Spacer(Modifier.height(with(density) { (viewportHeightPx / 2).toDp() }))
            lines.forEachIndexed { index, line ->
                val measure = Modifier.onGloballyPositioned { coords ->
                    itemTopsPx[index] = coords.positionInParent().y.toInt()
                    itemHeightsPx[index] = coords.size.height
                }
                if (index == currentIndex) {
                    Row(
                        measure.fillMaxWidth()
                            .semantics { stateDescription = "当前歌词" },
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
                        modifier = measure.fillMaxWidth().padding(start = 21.dp)
                    )
                }
            }
            Spacer(Modifier.height(with(density) { (viewportHeightPx / 2).toDp() }))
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
