package app.boss.musicplayer.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MusicOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.boss.musicplayer.model.Song
import coil.compose.AsyncImage
import kotlinx.coroutines.delay

/**
 * Unified design tokens (design §2, matching iOS).
 * One screen = at most one gradient (the primary action / player play key);
 * everything else is a solid token colour. Gradient surfaces always carry
 * dark [OnGradient] text/icons for contrast.
 */
object FoliaTokens {
    val Canvas = Color(0xFF101014)
    val Card = Color(0xFF1C1C23)
    val Overlay = Color(0xFF292932)
    val TextPrimary = Color(0xFFF7F4F5)
    val TextSecondary = Color(0xFFBCB9C3)
    val Accent = Color(0xFFFF7997)
    val Gold = Color(0xFFF4C77D)
    val OnGradient = Color(0xFF171118)
    val Success = Color(0xFF75D5B3)
    val Warning = Color(0xFFF4C77D)
    val Error = Color(0xFFFF9292)

    // 4-based spacing; screen edge 20 (16 on compact widths via caller choice).
    val Space4 = 4.dp
    val Space8 = 8.dp
    val Space12 = 12.dp
    val Space16 = 16.dp
    val Space20 = 20.dp
    val Space24 = 24.dp
    val ScreenEdge = 20.dp
    val ScreenEdgeCompact = 16.dp
    val GroupGap = 24.dp

    val RadiusCover = 10.dp
    val RadiusCard = 16.dp
    val RadiusSheet = 24.dp
    val RadiusPill = 999.dp

    val TouchMin = 48.dp
    val SongRowMinHeight = 68.dp
    val MiniPlayerMinHeight = 64.dp

    // Stack side-by-side layouts from 1.15 up: the 1.15-1.29 range is
    // already too narrow for paired cards/buttons on a 360dp screen, so
    // it gets the same stacked layout as large fonts (review §5.1-4).
    const val StackFontScale = 1.15f

    // Motion: A enter/return, B exit, C same-layer switch (§2.4).
    val EaseEnter = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val EaseExit = CubicBezierEasing(0.4f, 0f, 1f, 1f)
    val EaseSwitch = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)
}

// Legacy names kept so call sites stay readable; values are the tokens above.
val BgDark = FoliaTokens.Canvas
val BgCard = FoliaTokens.Card
val BgCardLight = FoliaTokens.Overlay
val PinkAccent = FoliaTokens.Accent
val GoldAccent = FoliaTokens.Gold
val TextPrimary = FoliaTokens.TextPrimary
val TextMuted = FoliaTokens.TextSecondary
val SuccessGreen = FoliaTokens.Success
val DangerRed = FoliaTokens.Error
val OnGradient = FoliaTokens.OnGradient

val PinkGoldBrush: Brush
    get() = Brush.horizontalGradient(listOf(FoliaTokens.Accent, FoliaTokens.Gold))

/** Generic channel label only — never a platform brand in UI. */
fun platformName(platform: String): String = when (platform.lowercase()) {
    "kw" -> "渠道二"
    "kg" -> "渠道四"
    "tx" -> "渠道三"
    "wy" -> "渠道一"
    "mg" -> "渠道五"
    "local" -> "本地"
    else -> "渠道"
}

// Only channels with a real search implementation (PlatformSearch: wy, kw).
// kg/tx/mg return empty lists there, so they must not be offered as chips.
val PLATFORMS = listOf("wy", "kw")

/** The one onboarding wording used on every surface (steps 1-3). */
const val ONBOARDING_STEPS = "1 导入脚本　2 确认并启用　3 搜歌播放"

fun formatDuration(sec: Int): String {
    if (sec <= 0) return "--:--"
    return "%d:%02d".format(sec / 60, sec % 60)
}

fun formatMs(ms: Long): String {
    if (ms <= 0) return "0:00"
    val totalSec = (ms / 1000).toInt()
    return "%d:%02d".format(totalSec / 60, totalSec % 60)
}

/** Press micro-interaction: 80ms to 0.97, 140ms ease-A back (§2.4). */
@Composable
fun Modifier.pressScale(interactionSource: MutableInteractionSource): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = tween(
            durationMillis = if (pressed) 80 else 140,
            easing = FoliaTokens.EaseEnter
        ),
        label = "pressScale"
    )
    return this.scale(scale)
}

/**
 * Original identity motif: two concentric record-groove arcs with a 36°
 * gap at 2 o'clock and a warm-gold dot in the gap (§2.1). Decorative.
 *
 * 64-canvas spec (§5.1-5, same on both platforms): outer arc path
 * diameter 60, inner 42, outer stroke 3, visible outer diameter 63
 * (path + stroke), gap 36°, gold dot at -60°, inner/outer ratio 0.70.
 */
@Composable
fun ArcGoldMotif(modifier: Modifier = Modifier, arcColor: Color = FoliaTokens.TextSecondary) {
    Canvas(modifier = modifier.semantics { contentDescription = "" }) {
        val stroke = (size.minDimension * (3f / 64f)).coerceAtLeast(1.5f)
        // Outer arc (diameter 60/64 of the canvas) and inner arc
        // (42/64), gap centred at -60° (2 o'clock).
        listOf(30f / 64f, 21f / 64f).forEach { ratio ->
            val diameter = size.minDimension * ratio * 2f
            val topLeft = Offset(
                (size.width - diameter) / 2f,
                (size.height - diameter) / 2f
            )
            drawArc(
                color = arcColor,
                startAngle = -42f,
                sweepAngle = 324f,
                useCenter = false,
                topLeft = topLeft,
                size = Size(diameter, diameter),
                style = Stroke(width = stroke, cap = StrokeCap.Round)
            )
        }
        val dotRadius = size.minDimension * (3f / 24f) / 2f
        val orbit = size.minDimension * (30f / 64f)
        val angle = Math.toRadians(-60.0)
        drawCircle(
            color = FoliaTokens.Gold,
            radius = dotRadius.coerceAtLeast(2f),
            center = Offset(
                size.width / 2f + (orbit * kotlin.math.cos(angle)).toFloat(),
                size.height / 2f + (orbit * kotlin.math.sin(angle)).toFloat()
            )
        )
    }
}

@Composable
fun CoverImage(
    cover: String?,
    size: Dp = 48.dp,
    corner: Dp = FoliaTokens.RadiusCover,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(FoliaTokens.Overlay),
        contentAlignment = Alignment.Center
    ) {
        // No-cover placeholder is the arc+gold-dot motif, not a gradient.
        ArcGoldMotif(Modifier.size(size * 0.62f))
        if (!cover.isNullOrBlank()) {
            AsyncImage(
                model = cover,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize()
            )
        }
    }
}

/** Favorite toggle with 180ms 1 -> 1.12 -> 1 pop on becoming favorite. */
@Composable
fun FavoriteButton(
    isFavorite: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    iconSize: Dp = 24.dp
) {
    var pop by remember { mutableStateOf(false) }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(isFavorite) {
        if (first) {
            first = false
        } else if (isFavorite) {
            pop = true
            delay(90)
            pop = false
        }
    }
    val scale by animateFloatAsState(
        targetValue = if (pop) 1.12f else 1f,
        animationSpec = tween(90, easing = FoliaTokens.EaseEnter),
        label = "favoritePop"
    )
    IconButton(
        onClick = onToggle,
        modifier = modifier.size(FoliaTokens.TouchMin)
            .semantics { selected = isFavorite; stateDescription = if (isFavorite) "已收藏" else "未收藏" }
    ) {
        Icon(
            if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
            contentDescription = if (isFavorite) "取消收藏" else "收藏",
            tint = if (isFavorite) FoliaTokens.Accent else FoliaTokens.TextSecondary,
            modifier = Modifier.size(iconSize).scale(scale)
        )
    }
}

@Composable
fun SongRow(
    song: Song,
    isFavorite: Boolean,
    isCurrent: Boolean = false,
    // Only meaningful with isCurrent. The four current-row states must
    // look and read differently (review §5.1-5): a loading row is never
    // announced with the previous playing/paused value, a failed row
    // reads 暂无音源 instead of 已暂停, and a paused row is never
    // announced as playing. Priority: unavailable (failure reason
    // first) > loading/buffering > playing > genuinely paused.
    isPlaying: Boolean = false,
    isLoading: Boolean = false,
    isUnavailable: Boolean = false,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val largeFont = LocalDensity.current.fontScale >= FoliaTokens.StackFontScale
    val statusLabel = when {
        !isCurrent -> null
        isUnavailable -> "暂无音源"
        isLoading -> "加载中"
        isPlaying -> "正在播放"
        else -> "已暂停"
    }
    val statusColor = when (statusLabel) {
        "加载中", "正在播放" -> FoliaTokens.Gold
        "暂无音源" -> FoliaTokens.Error
        else -> FoliaTokens.Accent
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = FoliaTokens.SongRowMinHeight)
            .background(
                if (isCurrent) statusColor.copy(alpha = 0.10f) else Color.Transparent
            )
            .pressScale(interaction)
            .clickable(interactionSource = interaction, indication = null) { onClick() }
            .padding(horizontal = FoliaTokens.ScreenEdge, vertical = FoliaTokens.Space8),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(contentAlignment = Alignment.Center) {
            CoverImage(song.cover, size = 48.dp)
            if (isCurrent) {
                // 70% black (was 45%): on a white cover the weakest
                // status glyph (pink pause) reaches ~3.4:1 (§3.2).
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(FoliaTokens.RadiusCover))
                        .background(Color.Black.copy(alpha = 0.70f)),
                    contentAlignment = Alignment.Center
                ) {
                    // Decorative: the status text/semantics below carry
                    // the state for screen readers.
                    when (statusLabel) {
                        "加载中" -> CircularProgressIndicator(
                            color = statusColor, strokeWidth = 2.dp,
                            modifier = Modifier.size(24.dp)
                        )
                        "暂无音源" -> Icon(
                            Icons.Filled.MusicOff,
                            contentDescription = null,
                            tint = statusColor
                        )
                        "正在播放" -> Icon(
                            Icons.Filled.GraphicEq,
                            contentDescription = null,
                            tint = statusColor
                        )
                        else -> Icon(
                            Icons.Filled.Pause,
                            contentDescription = null,
                            tint = statusColor
                        )
                    }
                }
            }
        }
        Spacer(Modifier.width(FoliaTokens.Space12))
        Column(
            Modifier.weight(1f).semantics(mergeDescendants = true) {
                if (statusLabel != null) {
                    // State word lives in stateDescription only; putting
                    // it in contentDescription too double-announces it.
                    contentDescription = listOf(song.title, song.artist)
                        .filter { it.isNotBlank() }.joinToString("，")
                    stateDescription = statusLabel
                    selected = true
                }
            }
        ) {
            Text(
                song.title,
                color = if (isCurrent) statusColor else FoliaTokens.TextPrimary,
                fontSize = 16.sp,
                lineHeight = 24.sp,
                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                listOf(song.artist, song.album).filter { it.isNotBlank() }.joinToString(" · "),
                color = FoliaTokens.TextSecondary,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (statusLabel != null) {
                Text(
                    statusLabel,
                    color = statusColor,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        // From the stacking threshold up, the duration yields its width
        // to the title instead of squeezing it into truncation.
        if (song.durationSec > 0 && !largeFont) {
            Spacer(Modifier.width(FoliaTokens.Space8))
            Text(
                formatDuration(song.durationSec),
                color = FoliaTokens.TextSecondary,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                style = TextStyle(fontFeatureSettings = "tnum"),
                maxLines = 1,
                softWrap = false
            )
        }
        FavoriteButton(isFavorite = isFavorite, onToggle = onToggleFavorite)
    }
}

@Composable
fun SectionTitle(title: String, modifier: Modifier = Modifier) {
    Text(
        title,
        color = FoliaTokens.TextPrimary,
        fontSize = 20.sp,
        lineHeight = 28.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = modifier.padding(
            start = FoliaTokens.ScreenEdge,
            end = FoliaTokens.ScreenEdge,
            top = FoliaTokens.GroupGap,
            bottom = FoliaTokens.Space12
        )
    )
}

/**
 * Unified empty state (§2.4): 64dp arc+gold-dot motif, 18sp title,
 * at most two lines of explanation, one primary action.
 */
@Composable
fun EmptyState(
    title: String,
    modifier: Modifier = Modifier,
    message: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    Box(
        modifier = modifier.fillMaxWidth().padding(horizontal = FoliaTokens.ScreenEdge, vertical = 32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            ArcGoldMotif(Modifier.size(64.dp))
            Spacer(Modifier.height(FoliaTokens.Space16))
            Text(
                title,
                color = FoliaTokens.TextPrimary,
                fontSize = 18.sp,
                lineHeight = 26.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center
            )
            if (!message.isNullOrBlank()) {
                Spacer(Modifier.height(FoliaTokens.Space8))
                Text(
                    message,
                    color = FoliaTokens.TextSecondary,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    textAlign = TextAlign.Center
                )
            }
            if (actionLabel != null && onAction != null) {
                Spacer(Modifier.height(FoliaTokens.Space16))
                GradientButton(actionLabel) { onAction() }
            }
        }
    }
}

@Composable
fun HealthDot(rate: Float?) {
    val (color, label) = when {
        rate == null -> FoliaTokens.TextSecondary to "暂无检测记录"
        rate >= 0.8f -> FoliaTokens.Success to "可用"
        rate >= 0.5f -> FoliaTokens.Warning to "部分可用"
        else -> FoliaTokens.Error to "需检查"
    }
    Box(
        modifier = Modifier
            .size(9.dp)
            .clip(CircleShape)
            .background(color)
            .semantics { contentDescription = label }
    )
}

/** The one gradient per screen. Dark text, >=48dp, wraps instead of clipping. */
@Composable
fun GradientButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .heightIn(min = FoliaTokens.TouchMin)
            .pressScale(interaction)
            .clip(RoundedCornerShape(FoliaTokens.RadiusPill))
            .background(PinkGoldBrush)
            .clickable(interactionSource = interaction, indication = null) { onClick() }
            .padding(horizontal = FoliaTokens.Space20, vertical = FoliaTokens.Space12),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            color = FoliaTokens.OnGradient,
            fontWeight = FontWeight.Bold,
            fontSize = 15.sp,
            lineHeight = 20.sp,
            textAlign = TextAlign.Center
        )
    }
}

/** Solid secondary action; keeps the screen's single gradient for the primary. */
@Composable
fun SecondaryButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .heightIn(min = FoliaTokens.TouchMin)
            .pressScale(interaction)
            .clip(RoundedCornerShape(FoliaTokens.RadiusPill))
            .background(FoliaTokens.Overlay)
            .clickable(interactionSource = interaction, indication = null) { onClick() }
            .padding(horizontal = FoliaTokens.Space20, vertical = FoliaTokens.Space12),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            color = FoliaTokens.TextPrimary,
            fontWeight = FontWeight.Bold,
            fontSize = 15.sp,
            lineHeight = 20.sp,
            textAlign = TextAlign.Center
        )
    }
}

/**
 * Two actions side by side at normal font scale, stacked full-width
 * from [FoliaTokens.StackFontScale] up so labels wrap/stack instead of
 * truncating in the 1.15-1.29 intermediate range too.
 * Exactly one of the pair is the gradient primary unless [primaryGradient]
 * is false (both secondary, e.g. search retry + suggestion).
 */
@Composable
fun AdaptivePairedButtons(
    primaryText: String,
    onPrimary: () -> Unit,
    modifier: Modifier = Modifier,
    primaryGradient: Boolean = true,
    secondaryText: String? = null,
    onSecondary: (() -> Unit)? = null
) {
    val stack = LocalDensity.current.fontScale >= FoliaTokens.StackFontScale
    if (stack || secondaryText == null || onSecondary == null) {
        Column(modifier) {
            if (primaryGradient) {
                GradientButton(primaryText, Modifier.fillMaxWidth()) { onPrimary() }
            } else {
                SecondaryButton(primaryText, Modifier.fillMaxWidth()) { onPrimary() }
            }
            if (secondaryText != null && onSecondary != null) {
                Spacer(Modifier.height(FoliaTokens.Space12))
                SecondaryButton(secondaryText, Modifier.fillMaxWidth()) { onSecondary() }
            }
        }
    } else {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(FoliaTokens.Space12)) {
            if (primaryGradient) {
                GradientButton(primaryText, Modifier.weight(1f)) { onPrimary() }
            } else {
                SecondaryButton(primaryText, Modifier.weight(1f)) { onPrimary() }
            }
            SecondaryButton(secondaryText, Modifier.weight(1f)) { onSecondary() }
        }
    }
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = FoliaTokens.Accent,
            onPrimary = FoliaTokens.OnGradient,
            secondary = FoliaTokens.Gold,
            onSecondary = FoliaTokens.OnGradient,
            background = FoliaTokens.Canvas,
            onBackground = FoliaTokens.TextPrimary,
            surface = FoliaTokens.Card,
            onSurface = FoliaTokens.TextPrimary,
            surfaceVariant = FoliaTokens.Overlay,
            onSurfaceVariant = FoliaTokens.TextSecondary,
            error = FoliaTokens.Error,
            outline = FoliaTokens.Overlay
        ),
        typography = Typography(
            headlineLarge = TextStyle(fontSize = 28.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold),
            headlineMedium = TextStyle(fontSize = 22.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold),
            titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
            titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium),
            bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
            bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
            bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
            labelLarge = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold),
            labelMedium = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
        ),
        shapes = Shapes(
            extraSmall = RoundedCornerShape(FoliaTokens.RadiusCover),
            small = RoundedCornerShape(FoliaTokens.RadiusCard),
            medium = RoundedCornerShape(FoliaTokens.RadiusCard),
            large = RoundedCornerShape(FoliaTokens.RadiusSheet),
            extraLarge = RoundedCornerShape(FoliaTokens.RadiusSheet)
        ),
        content = content
    )
}
