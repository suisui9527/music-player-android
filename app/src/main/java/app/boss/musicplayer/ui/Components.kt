package app.boss.musicplayer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.boss.musicplayer.model.Song
import coil.compose.AsyncImage

// ---- Palette: dark base, pink -> gold accent ----
val BgDark = Color(0xFF121014)
val BgCard = Color(0xFF1E1A21)
val BgCardLight = Color(0xFF2A2430)
val PinkAccent = Color(0xFFFF5C8A)
val GoldAccent = Color(0xFFF5C86B)
val TextPrimary = Color(0xFFF7F2F5)
val TextMuted = Color(0xFFB8AEB6)
val SuccessGreen = Color(0xFF4ADE80)
val DangerRed = Color(0xFFFF6B6B)

val PinkGoldBrush: Brush
    get() = Brush.horizontalGradient(listOf(PinkAccent, GoldAccent))

fun platformName(platform: String): String = when (platform.lowercase()) {
    "kw" -> "酷我"
    "kg" -> "酷狗"
    "tx" -> "QQ音乐"
    "wy" -> "网易云"
    "mg" -> "咪咕"
    "local" -> "本地"
    else -> platform.uppercase()
}

val PLATFORMS = listOf("kw", "kg", "tx", "wy", "mg")

fun formatDuration(sec: Int): String {
    if (sec <= 0) return "--:--"
    val m = sec / 60
    val s = sec % 60
    return "%d:%02d".format(m, s)
}

fun formatMs(ms: Long): String {
    if (ms <= 0) return "0:00"
    val totalSec = (ms / 1000).toInt()
    return "%d:%02d".format(totalSec / 60, totalSec % 60)
}

@Composable
fun CoverImage(
    cover: String?,
    size: Dp = 52.dp,
    corner: Dp = 10.dp,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(Brush.linearGradient(listOf(PinkAccent.copy(alpha = 0.55f), GoldAccent.copy(alpha = 0.55f)))),
        contentAlignment = Alignment.Center
    ) {
        Icon(Icons.Filled.MusicNote, contentDescription = null, tint = Color.White.copy(alpha = 0.85f))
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

@Composable
fun PlatformTag(platform: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(PinkAccent.copy(alpha = 0.18f))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            platformName(platform), color = PinkAccent, fontSize = 10.sp,
            fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false
        )
    }
}

@Composable
fun SongRow(
    song: Song,
    isFavorite: Boolean,
    isCurrent: Boolean = false,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(contentAlignment = Alignment.Center) {
            CoverImage(song.cover)
            if (isCurrent) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.Black.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = GoldAccent)
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                song.title,
                color = if (isCurrent) GoldAccent else TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    listOf(song.artist, song.album).filter { it.isNotBlank() }.joinToString(" · "),
                    color = TextMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(Modifier.width(6.dp))
                PlatformTag(song.platform)
            }
        }
        if (song.durationSec > 0) {
            Text(
                formatDuration(song.durationSec), color = TextMuted, fontSize = 12.sp,
                maxLines = 1, softWrap = false
            )
        }
        IconButton(onClick = onToggleFavorite) {
            Icon(
                if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                contentDescription = "收藏",
                tint = if (isFavorite) PinkAccent else TextMuted
            )
        }
    }
}

@Composable
fun SectionTitle(title: String, modifier: Modifier = Modifier) {
    Text(
        title,
        color = TextPrimary,
        fontSize = 18.sp,
        fontWeight = FontWeight.Bold,
        modifier = modifier.padding(horizontal = 16.dp, vertical = 12.dp)
    )
}

@Composable
fun EmptyState(text: String, modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                Icons.Filled.MusicNote,
                contentDescription = null,
                tint = TextMuted,
                modifier = Modifier.size(44.dp)
            )
            Text(text, color = TextMuted, fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp))
        }
    }
}

@Composable
fun HealthDot(rate: Float?) {
    val color = when {
        rate == null -> TextMuted
        rate >= 0.8f -> SuccessGreen
        rate >= 0.5f -> GoldAccent
        else -> DangerRed
    }
    Box(
        modifier = Modifier
            .size(9.dp)
            .clip(CircleShape)
            .background(color)
    )
}

@Composable
fun GradientButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .background(PinkGoldBrush)
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text, color = Color(0xFF2A1220), fontWeight = FontWeight.Bold,
            fontSize = 14.sp, maxLines = 1, softWrap = false
        )
    }
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = androidx.compose.material3.darkColorScheme(
            primary = PinkAccent,
            secondary = GoldAccent,
            background = BgDark,
            surface = BgCard,
            onBackground = TextPrimary,
            onSurface = TextPrimary,
            onPrimary = Color.White
        ),
        content = content
    )
}
