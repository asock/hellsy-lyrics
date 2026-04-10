package net.hellsy.lyrics.overlay

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.hellsy.lyrics.data.LrcLine
import net.hellsy.lyrics.data.api.LyricResult
import net.hellsy.lyrics.media.NowPlaying

// ─── Colors ───────────────────────────────────────────────────────────────────

private val BgOverlay = Color(0xCC0A0A0F)      // ~80% opaque near-black
private val AccentPurple = Color(0xFF9B7FFF)
private val ActiveLine = Color(0xFFFFFFFF)
private val InactiveLine = Color(0x99FFFFFF)    // 60% white
private val SubText = Color(0x66FFFFFF)         // 40% white

// ─── Entry point ─────────────────────────────────────────────────────────────

@Composable
fun LyricsOverlay(
    nowPlaying: NowPlaying?,
    lyricResult: LyricResult?,
    lrcLines: List<LrcLine>,
    isLoading: Boolean,
    isCollapsed: Boolean,
    onToggleCollapse: () -> Unit
) {
    if (nowPlaying == null) return   // nothing playing — stay invisible

    val hasLrc = lrcLines.isNotEmpty()
    val hasPlain = !lyricResult?.plainLyrics.isNullOrBlank()

    AnimatedVisibility(
        visible = true,
        enter = fadeIn() + slideInVertically(initialOffsetY = { it / 2 }),
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 200.dp, max = 320.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(BgOverlay)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // ─── Header / drag handle ─────────────────────────────────────────
            TrackHeader(nowPlaying, isCollapsed, onToggleCollapse)

            // ─── Lyrics body ─────────────────────────────────────────────────
            AnimatedVisibility(
                visible = !isCollapsed,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                when {
                    isLoading -> LoadingDots()
                    hasLrc -> SyncedLyrics(lines = lrcLines, posMs = nowPlaying.positionMs)
                    hasPlain -> PlainLyrics(text = lyricResult!!.plainLyrics!!)
                    lyricResult != null -> NoLyricsFound()
                    else -> Spacer(Modifier.height(4.dp))
                }
            }
        }
    }
}

// ─── Track header ─────────────────────────────────────────────────────────────

@Composable
private fun TrackHeader(np: NowPlaying, collapsed: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onToggle() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = np.title,
                color = ActiveLine,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = np.artist,
                color = SubText,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        // Collapse chevron
        Text(
            text = if (collapsed) "▾" else "▴",
            color = AccentPurple,
            fontSize = 12.sp,
            modifier = Modifier.padding(start = 8.dp)
        )
    }
    Spacer(Modifier.height(8.dp))
    Divider(color = Color(0x22FFFFFF), thickness = 0.5.dp)
    Spacer(Modifier.height(8.dp))
}

// ─── Synced LRC lyrics ────────────────────────────────────────────────────────

@Composable
private fun SyncedLyrics(lines: List<LrcLine>, posMs: Long) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    // Recompute active index every second (MediaSession position isn't a Flow, so poll)
    var currentPosMs by remember { mutableLongStateOf(posMs) }
    LaunchedEffect(posMs) {
        currentPosMs = posMs
        while (true) {
            delay(500)
            currentPosMs += 500
        }
    }

    val activeIdx = remember(currentPosMs) {
        net.hellsy.lyrics.data.LrcParser.activeIndex(lines, currentPosMs)
    }

    // Auto-scroll to active line
    LaunchedEffect(activeIdx) {
        if (activeIdx >= 0) {
            scope.launch {
                listState.animateScrollToItem(
                    index = maxOf(0, activeIdx - 1),
                    scrollOffset = 0
                )
            }
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.heightIn(max = 180.dp),
        contentPadding = PaddingValues(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        itemsIndexed(lines) { idx, line ->
            if (line.isEmpty) return@itemsIndexed
            val isActive = idx == activeIdx
            val alpha by animateFloatAsState(
                targetValue = if (isActive) 1f else 0.45f,
                animationSpec = tween(300),
                label = "lineAlpha"
            )
            val scale by animateFloatAsState(
                targetValue = if (isActive) 1f else 0.92f,
                animationSpec = spring(stiffness = Spring.StiffnessLow),
                label = "lineScale"
            )
            Text(
                text = line.text,
                color = if (isActive) ActiveLine else InactiveLine,
                fontSize = (13 * scale).sp,
                fontWeight = if (isActive) FontWeight.Medium else FontWeight.Normal,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(alpha)
            )
        }
    }
}

// ─── Plain (non-synced) lyrics ────────────────────────────────────────────────

@Composable
private fun PlainLyrics(text: String) {
    val lines = remember(text) { text.lines().filter { it.isNotBlank() } }
    val listState = rememberLazyListState()

    LazyColumn(
        state = listState,
        modifier = Modifier.heightIn(max = 180.dp),
        contentPadding = PaddingValues(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        items(lines.size) { idx ->
            Text(
                text = lines[idx],
                color = InactiveLine,
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

// ─── Loading indicator ────────────────────────────────────────────────────────

@Composable
private fun LoadingDots() {
    val infiniteTransition = rememberInfiniteTransition(label = "dots")
    val offset by infiniteTransition.animateFloat(
        initialValue = 0f, targetValue = 3f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "dotOffset"
    )
    val dots = "⠋⠙⠹⠸⠼⠴⠦⠧⠇⠏"
    Text(
        text = dots[offset.toInt().coerceIn(0, dots.length - 1)].toString(),
        color = AccentPurple,
        fontSize = 16.sp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        textAlign = TextAlign.Center
    )
}

// ─── No lyrics ────────────────────────────────────────────────────────────────

@Composable
private fun NoLyricsFound() {
    Text(
        text = "no lyrics found",
        color = SubText,
        fontSize = 11.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
    )
}
