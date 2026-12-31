package com.wildktv.app.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.wildktv.app.audio.LiveScoringState
import com.wildktv.app.audio.LyricLine
import com.wildktv.app.audio.LyricsParser
import com.wildktv.app.data.AiSeparationState
import com.wildktv.app.data.DanmakuMessage
import com.wildktv.app.data.QueueItemEntity
import com.wildktv.app.data.ScoreSummary
import com.wildktv.app.data.ScoringMode
import com.wildktv.app.data.SongEntity
import com.wildktv.app.data.VocalMode
import com.wildktv.app.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

private val PlayerDarkChipBg = Color(0xFF1E1838)
private val PlayerBrightCyan = Color(0xFF00E5FF)

@Composable
fun PlayerOverlayScreen(
    player: ExoPlayer,
    nowPlaying: NowPlayingUi,
    playbackPositionMsFlow: StateFlow<Long>,
    upcomingQueue: List<QueueItemEntity>,
    shufflePreview: List<SongEntity>,
    isLoopEnabled: Boolean,
    liveScoringFlow: StateFlow<LiveScoringState>,
    scoringMode: ScoringMode,
    aiState: AiSeparationState?,
    danmakuList: List<DanmakuMessage>,
    scoreSummary: ScoreSummary?,
    qrUrl: String?,
    generateQr: (String) -> Bitmap?,
    onExitFullScreen: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkip: () -> Unit,
    onReplay: () -> Unit,
    onSeek: (Long) -> Unit,
    onCycleVocalMode: () -> Unit,
    onTriggerAiSeparate: () -> Unit,
    onToggleLyrics: () -> Unit,
    onAdjustLyricsOffset: (Long) -> Unit,
    onManualSearchLyrics: (String) -> Unit,
    onCycleScoringMode: () -> Unit,
    onDismissScoreNext: () -> Unit,
    onDismissScoreReplay: () -> Unit
) {
    var showControls by remember { mutableStateOf(true) }
    var lastTouchTime by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var showLyricSearchDialog by remember { mutableStateOf(false) }
    var lyricQueryInput by remember(nowPlaying.songId) {
        mutableStateOf(com.wildktv.app.network.LyricsApi.cleanForLyrics(nowPlaying.title))
    }
    val qrImageBitmap = remember(qrUrl) { qrUrl?.let { generateQr(it)?.asImageBitmap() } }

    val rootFocusRequester = remember { FocusRequester() }
    val playPauseFocusRequester = remember { FocusRequester() }
    val consoleButtonFocusRequester = remember { FocusRequester() }
    var isBottomBarFocused by remember { mutableStateOf(false) }
    var consumedBackKeyDown by remember { mutableStateOf(false) }

    // Only extend auto-hide timer when navigating buttons; NEVER re-open a closing bar!
    val touchControlsTimer = {
        lastTouchTime = System.currentTimeMillis()
    }
    val openControls = {
        showControls = true
        lastTouchTime = System.currentTimeMillis()
    }
    val hideControls = {
        showControls = false
        isBottomBarFocused = false
        runCatching { rootFocusRequester.requestFocus() }
        Unit
    }
    val handleBackAction = {
        when {
            showLyricSearchDialog -> showLyricSearchDialog = false
            scoreSummary != null -> onDismissScoreNext()
            showControls -> hideControls()
            else -> onExitFullScreen()
        }
    }

    // Handles phone swipe-back gestures and fallback Back dispatch
    BackHandler(enabled = true) {
        handleBackAction()
    }

    // Auto-hide controls after 8s of inactivity while playing (kept alive while navigating with TV remote)
    LaunchedEffect(showControls, lastTouchTime, nowPlaying.isPlaying, showLyricSearchDialog, scoreSummary) {
        if (showControls && nowPlaying.isPlaying && !showLyricSearchDialog && scoreSummary == null) {
            delay(8000)
            if (System.currentTimeMillis() - lastTouchTime >= 7900) {
                hideControls()
            }
        }
    }

    // Route TV remote focus cleanly between the Play/Pause button and the fullscreen root
    LaunchedEffect(showControls, showLyricSearchDialog, scoreSummary) {
        if (showLyricSearchDialog || scoreSummary != null) return@LaunchedEffect
        if (showControls) {
            delay(80)
            runCatching { playPauseFocusRequester.requestFocus() }
        } else {
            isBottomBarFocused = false
            runCatching { rootFocusRequester.requestFocus() }
        }
    }

    // CRITICAL: onPreviewKeyEvent MUST be placed BEFORE focusRequester/focusable so it intercepts
    // keys whether rootFocusRequester OR any child button holds focus!
    // Use pointerInput(detectTapGestures) instead of clickable() so the root never gets a duplicate focusTarget.
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { keyEvent ->
                val k = keyEvent.key
                // Intercept physical TV remote Back / Escape immediately on KeyDown (and consume matching KeyUp)
                if (k == Key.Back || k == Key.Escape) {
                    if (keyEvent.type == KeyEventType.KeyDown) {
                        if (keyEvent.nativeKeyEvent.repeatCount == 0) {
                            consumedBackKeyDown = true
                            handleBackAction()
                        }
                        return@onPreviewKeyEvent true
                    } else if (keyEvent.type == KeyEventType.KeyUp && consumedBackKeyDown) {
                        consumedBackKeyDown = false
                        return@onPreviewKeyEvent true
                    }
                }
                if (showLyricSearchDialog || scoreSummary != null) return@onPreviewKeyEvent false
                if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val isNavOrOk = k == Key.DirectionUp || k == Key.DirectionDown ||
                    k == Key.DirectionLeft || k == Key.DirectionRight ||
                    k == Key.DirectionCenter || k == Key.Enter || k == Key.NumPadEnter ||
                    k == Key.Menu || k == Key.MediaPlayPause || k == Key.Spacebar
                if (isNavOrOk) {
                    if (!showControls) {
                        openControls()
                        return@onPreviewKeyEvent true
                    } else {
                        touchControlsTimer()
                        when {
                            k == Key.DirectionDown && isBottomBarFocused -> {
                                hideControls()
                                return@onPreviewKeyEvent true
                            }
                            k == Key.DirectionDown && !isBottomBarFocused -> {
                                runCatching { playPauseFocusRequester.requestFocus() }
                                return@onPreviewKeyEvent true
                            }
                            k == Key.DirectionUp && isBottomBarFocused -> {
                                runCatching { consoleButtonFocusRequester.requestFocus() }
                                return@onPreviewKeyEvent true
                            }
                            k == Key.Menu -> {
                                runCatching { playPauseFocusRequester.requestFocus() }
                                return@onPreviewKeyEvent true
                            }
                        }
                    }
                }
                false
            }
            .focusRequester(rootFocusRequester)
            .focusable()
            .pointerInput(Unit) {
                detectTapGestures {
                    if (showControls) hideControls() else openControls()
                }
            }
    ) {
        // 1. Full-screen ExoPlayer Video Surface (never steal TV D-pad focus)
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    keepScreenOn = true
                    isFocusable = false
                    isFocusableInTouchMode = false
                    this.player = player
                }
            },
            update = { view ->
                if (view.player != player) view.player = player
            },
            modifier = Modifier.fillMaxSize()
        )

        // 1.5. Sleek KTV audio stage backdrop for pure audio files (MP3/FLAC/M4A/WAV)
        if (nowPlaying.isAudioOnly) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(Color(0xFF2E145E), Color(0xFF120C28), Color(0xFF070712))
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(horizontal = 40.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(92.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.linearGradient(listOf(KtvNeonPink, KtvViolet, KtvNeonCyan))
                            )
                            .border(2.dp, Color.White.copy(alpha = 0.35f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.MusicNote,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(48.dp)
                        )
                    }
                    Text(
                        text = nowPlaying.title.ifBlank { "纯音频播放" },
                        color = Color.White,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (nowPlaying.artist.isNotBlank()) {
                        Text(
                            text = nowPlaying.artist,
                            color = KtvNeonCyan,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (!nowPlaying.showLyricsOverlay) {
                        Text(
                            text = "纯音频播放中 · 可在底部控制栏开启同步歌词",
                            color = KtvTextSecondary,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }

        // Subtle top & bottom gradient scrims for readability
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(100.dp)
                .align(Alignment.TopCenter)
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent)))
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(160.dp)
                .align(Alignment.BottomCenter)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))))
        )

        // 2. Loading spinner
        if (nowPlaying.isLoading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = KtvNeonPink)
                    Spacer(Modifier.height(8.dp))
                    Text("正在缓冲高清 MV...", color = Color.White, fontSize = 13.sp)
                }
            }
        }

        // 3. Top KTV HUD: Song info + Upcoming 5 Queue + Live Scoring + Always-on Scan-to-Order QR
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(horizontal = 18.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            // Left: Back to Console + Title + Next 5 Songs Queue
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        modifier = Modifier
                            .focusRequester(consoleButtonFocusRequester)
                            .focusProperties { canFocus = showControls }
                            .clip(RoundedCornerShape(22.dp))
                            .background(KtvNeonPink)
                            .tvFocusable(
                                shape = RoundedCornerShape(22.dp),
                                onFocused = { touchControlsTimer() },
                                onClick = onExitFullScreen
                            )
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(Icons.Default.QueueMusic, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                            Text("点歌台", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            nowPlaying.title.ifBlank { "未播放" },
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    when {
                                        nowPlaying.isAudioOnly -> KtvGold.copy(alpha = 0.25f)
                                        nowPlaying.isOfflineFile -> KtvGreen.copy(alpha = 0.25f)
                                        else -> KtvNeonCyan.copy(alpha = 0.25f)
                                    }
                                )
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                when {
                                    nowPlaying.isAudioOnly -> "离线音频"
                                    nowPlaying.isOfflineFile -> "离线MV"
                                    else -> "在线流"
                                },
                                color = when {
                                    nowPlaying.isAudioOnly -> KtvGold
                                    nowPlaying.isOfflineFile -> KtvGreen
                                    else -> KtvNeonCyan
                                },
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        if (isLoopEnabled) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(KtvGold.copy(alpha = 0.24f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    "循环中",
                                    color = KtvGold,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                // Upcoming 5 Songs List (User-ordered queue first; falls back to hidden shuffle preview)
                Column(
                    modifier = Modifier
                        .widthIn(min = 210.dp, max = 320.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.Black.copy(alpha = 0.48f))
                        .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    if (upcomingQueue.isNotEmpty()) {
                        Text(
                            if (isLoopEnabled) {
                                "接下来优先播（已点 ${upcomingQueue.size} 首 · 播完继续随机）"
                            } else {
                                "接下来播放（按顺序前 ${upcomingQueue.size} 首）"
                            },
                            color = KtvNeonCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                        upcomingQueue.take(5).forEachIndexed { idx, item ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Text(
                                    "${idx + 1}.",
                                    color = if (idx == 0) KtvGold else KtvTextSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                Text(
                                    if (item.artist.isNotBlank()) "${item.title} - ${item.artist}" else item.title,
                                    color = if (idx == 0) Color.White else Color.White.copy(alpha = 0.78f),
                                    fontSize = 11.sp,
                                    fontWeight = if (idx == 0) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    } else if (isLoopEnabled) {
                        Text(
                            "离线随机循环（随时点新歌将自动优先插播）",
                            color = KtvGold,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                        shufflePreview.take(5).forEachIndexed { idx, song ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Text(
                                    "${idx + 1}.",
                                    color = if (idx == 0) KtvGold else KtvTextSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                Text(
                                    if (song.artist.isNotBlank()) "${song.title} - ${song.artist}" else song.title,
                                    color = if (idx == 0) Color.White else Color.White.copy(alpha = 0.78f),
                                    fontSize = 11.sp,
                                    fontWeight = if (idx == 0) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    } else {
                        Text(
                            "接下来：待点歌（微信扫码或点左上角点歌）",
                            color = Color.White.copy(alpha = 0.72f),
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Right: Live KTV Scoring Dashboard + Always-on Scan-to-Order QR Code
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (scoringMode != ScoringMode.OFF) {
                    LiveScoringHud(liveScoringFlow = liveScoringFlow)
                }
                if (qrImageBitmap != null) {
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.Black.copy(alpha = 0.65f))
                            .border(1.dp, KtvNeonCyan.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                            .padding(6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .size(74.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.White)
                                .padding(4.dp)
                        ) {
                            Image(
                                bitmap = qrImageBitmap,
                                contentDescription = "扫码点歌",
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            "扫码点歌",
                            color = KtvNeonCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // 4. Floating Danmaku Cheers from Friends' Phones
        if (danmakuList.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 124.dp, end = 20.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalAlignment = Alignment.End
            ) {
                danmakuList.takeLast(4).forEach { dm ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color.Black.copy(alpha = 0.65f))
                            .border(1.dp, Color(dm.colorHex).copy(alpha = 0.7f), RoundedCornerShape(20.dp))
                            .padding(horizontal = 12.dp, vertical = 5.dp)
                    ) {
                        Text(
                            "${dm.sender}：${dm.text}",
                            color = Color(dm.colorHex),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // 5. KTV Dual-Line Color-Wiping Lyrics Overlay
        if (nowPlaying.showLyricsOverlay) {
            if (nowPlaying.lyrics.isNotEmpty()) {
                KtvDualLineLyrics(
                    lyrics = nowPlaying.lyrics,
                    playbackPositionMsFlow = playbackPositionMsFlow,
                    lyricsOffsetMs = nowPlaying.lyricsOffsetMs,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = if (showControls) 108.dp else 28.dp, start = 40.dp, end = 40.dp)
                )
            } else if (!nowPlaying.isLoading) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = if (showControls) 114.dp else 32.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.Black.copy(alpha = 0.55f))
                        .clickable { showLyricSearchDialog = true }
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Text(
                        "暂未匹配到同步歌词 · 点击此处或底部「搜词」手动绑定",
                        color = KtvTextSecondary,
                        fontSize = 12.sp
                    )
                }
            }
        }

        // 6. Bottom KTV Control Deck
        AnimatedVisibility(
            visible = showControls,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .focusProperties { canFocus = showControls }
                    .onFocusChanged { isBottomBarFocused = it.hasFocus }
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color(0xEB0B0718))
                        )
                    )
                    .padding(horizontal = 18.dp, vertical = 10.dp)
            ) {
                // Progress slider (isolated recomposition scope for 10Hz position updates)
                PlayerProgressRow(
                    playbackPositionMsFlow = playbackPositionMsFlow,
                    durationMs = nowPlaying.durationMs,
                    onTouch = { lastTouchTime = System.currentTimeMillis() },
                    onSeek = onSeek
                )

                Spacer(Modifier.height(4.dp))

                // KTV Console Action Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Left group: Play/Pause, Skip, Replay
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        KtvControlChip(
                            icon = if (nowPlaying.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            label = if (nowPlaying.isPlaying) "暂停" else "播放",
                            highlight = KtvNeonPink,
                            modifier = Modifier.focusRequester(playPauseFocusRequester),
                            onFocused = { touchControlsTimer() },
                            onClick = { touchControlsTimer(); onTogglePlayPause() }
                        )
                        KtvControlChip(
                            icon = Icons.Default.SkipNext,
                            label = "切歌",
                            onFocused = { touchControlsTimer() },
                            onClick = { touchControlsTimer(); onSkip() }
                        )
                        KtvControlChip(
                            icon = Icons.Default.Replay,
                            label = "重唱",
                            onFocused = { touchControlsTimer() },
                            onClick = { touchControlsTimer(); onReplay() }
                        )
                    }

                    // Center group: 2-Mode Original / Pure Accompaniment
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        val isBacking = nowPlaying.vocalMode == VocalMode.ACCOMPANIMENT
                        val vocalLabel = when {
                            !isBacking -> "原唱"
                            nowPlaying.hasAiBacking -> "纯伴奏"
                            else -> "消原音"
                        }
                        KtvControlChip(
                            icon = Icons.Default.RecordVoiceOver,
                            label = vocalLabel,
                            highlight = if (isBacking) PlayerBrightCyan else PlayerDarkChipBg,
                            textColor = if (isBacking) Color(0xFF04121D) else Color.White,
                            onFocused = { touchControlsTimer() },
                            onClick = { touchControlsTimer(); onCycleVocalMode() }
                        )

                        if (!nowPlaying.hasAiBacking && nowPlaying.isOfflineFile) {
                            val sepProgress = if (aiState?.songId == nowPlaying.songId && !aiState.isFailed) {
                                "${(aiState.progress * 100).toInt()}%"
                            } else null
                            SmallPillButton(
                                text = sepProgress?.let { "配伴奏 $it" } ?: "3秒配纯伴奏",
                                color = if (sepProgress != null) Color(0xFFD97706) else Color(0xFF0284C7),
                                onFocused = { touchControlsTimer() }
                            ) {
                                touchControlsTimer()
                                onTriggerAiSeparate()
                            }
                        }
                    }

                    // Right group: Lyrics toggle/offset + Scoring mode
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        KtvControlChip(
                            icon = Icons.Default.Subtitles,
                            label = if (nowPlaying.showLyricsOverlay) "歌词开" else "歌词关",
                            highlight = if (nowPlaying.showLyricsOverlay) KtvViolet else PlayerDarkChipBg,
                            onFocused = { touchControlsTimer() },
                            onClick = { touchControlsTimer(); onToggleLyrics() }
                        )
                        SmallPillButton("搜词", Color(0xFF0284C7), onFocused = { touchControlsTimer() }) {
                            touchControlsTimer()
                            showLyricSearchDialog = true
                        }
                        if (nowPlaying.showLyricsOverlay && nowPlaying.lyrics.isNotEmpty()) {
                            SmallPillButton("-0.5s", PlayerDarkChipBg, onFocused = { touchControlsTimer() }) {
                                touchControlsTimer()
                                onAdjustLyricsOffset(-500L)
                            }
                            SmallPillButton("+0.5s", PlayerDarkChipBg, onFocused = { touchControlsTimer() }) {
                                touchControlsTimer()
                                onAdjustLyricsOffset(500L)
                            }
                        }
                        KtvControlChip(
                            icon = Icons.Default.GraphicEq,
                            label = when (scoringMode) {
                                ScoringMode.AMBIENT_MIC -> "评分:收音"
                                ScoringMode.LINE_IN -> "评分:内录"
                                ScoringMode.OFF -> "评分:关"
                            },
                            highlight = if (scoringMode == ScoringMode.OFF) PlayerDarkChipBg else Color(0xFFD97706),
                            onFocused = { touchControlsTimer() },
                            onClick = { touchControlsTimer(); onCycleScoringMode() }
                        )
                    }
                }

                Spacer(Modifier.height(4.dp))
                Text(
                    "遥控器：左右选按钮 · 确认键操作 · 再按↓或返回键隐藏本栏 · 隐藏后再按返回回点歌台",
                    color = Color.White.copy(alpha = 0.55f),
                    fontSize = 10.sp,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                )
            }
        }

        // 7. End-of-Song Celebration Score Modal
        if (scoreSummary != null) {
            ScoreCelebrationModal(
                summary = scoreSummary,
                onReplay = onDismissScoreReplay,
                onNext = onDismissScoreNext
            )
        }

        // 8. Manual Lyrics Search & Bind Dialog
        if (showLyricSearchDialog) {
            AlertDialog(
                onDismissRequest = { showLyricSearchDialog = false },
                containerColor = KtvSurface,
                title = { Text("搜索并绑定同步歌词", color = KtvTextPrimary, fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "输入歌名和歌手（如：邓紫棋 泡沫），绑定后将永久缓存在本地离线可用。",
                            color = KtvTextSecondary,
                            fontSize = 12.sp
                        )
                        TvSearchTextField(
                            value = lyricQueryInput,
                            onValueChange = { lyricQueryInput = it },
                            placeholder = "按确认键输入歌名 歌手...",
                            accentColor = KtvNeonPink,
                            modifier = Modifier.fillMaxWidth(),
                            onImeAction = {
                                showLyricSearchDialog = false
                                onManualSearchLyrics(lyricQueryInput)
                            }
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            showLyricSearchDialog = false
                            onManualSearchLyrics(lyricQueryInput)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = KtvNeonPink)
                    ) {
                        Text("匹配歌词")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showLyricSearchDialog = false }) {
                        Text("取消", color = KtvTextSecondary)
                    }
                }
            )
        }
    }
}

@Composable
private fun PlayerProgressRow(
    playbackPositionMsFlow: StateFlow<Long>,
    durationMs: Long,
    onTouch: () -> Unit,
    onSeek: (Long) -> Unit
) {
    val positionMs by playbackPositionMsFlow.collectAsState()
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(formatMs(positionMs), color = Color.White, fontSize = 11.sp)
        Slider(
            value = if (durationMs > 0) {
                (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            } else 0f,
            onValueChange = { frac ->
                onTouch()
                if (durationMs > 0) onSeek((frac * durationMs).toLong())
            },
            modifier = Modifier
                .weight(1f)
                .height(22.dp)
                .focusProperties { canFocus = false },
            colors = SliderDefaults.colors(
                thumbColor = KtvNeonPink,
                activeTrackColor = KtvNeonPink,
                inactiveTrackColor = Color.White.copy(alpha = 0.25f)
            )
        )
        Text(formatMs(durationMs), color = KtvTextSecondary, fontSize = 11.sp)
    }
}

@Composable
private fun LiveScoringHud(liveScoringFlow: StateFlow<LiveScoringState>) {
    val liveScoring by liveScoringFlow.collectAsState()
    val animLevel by animateFloatAsState(targetValue = liveScoring.vocalLevel, label = "lvl")
    val animPitch by animateFloatAsState(targetValue = liveScoring.pitchAccuracy, label = "pitch")

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black.copy(alpha = 0.65f))
            .border(1.dp, KtvGold.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Score & Combo
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = if (liveScoring.hasMicPermission) "${liveScoring.currentScore}" else "--",
                color = KtvGold,
                fontSize = 24.sp,
                fontWeight = FontWeight.Black
            )
            Text(
                text = if (liveScoring.combo >= 2) "COMBO x${liveScoring.combo}" else "实时评分",
                color = if (liveScoring.combo >= 2) KtvNeonPink else KtvTextSecondary,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )
        }

        // Pitch bar + Mic level bar
        Column(modifier = Modifier.width(120.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    if (liveScoring.lastRating.isNotBlank()) liveScoring.lastRating else "音高 ${liveScoring.detectedNote}",
                    color = when (liveScoring.lastRating) {
                        "PERFECT!" -> KtvGold
                        "GREAT!" -> KtvNeonCyan
                        else -> Color.White
                    },
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    if (liveScoring.mode == ScoringMode.LINE_IN) "内录" else "收音",
                    color = KtvTextSecondary,
                    fontSize = 10.sp
                )
            }

            // Live pitch indicator bar
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(Color.White.copy(alpha = 0.14f))
            ) {
                // Target zone
                val tx = size.width * liveScoring.targetPitchPos
                drawRect(
                    color = KtvNeonCyan.copy(alpha = 0.45f),
                    topLeft = Offset((tx - 14f).coerceAtLeast(0f), 0f),
                    size = androidx.compose.ui.geometry.Size(28f, size.height)
                )
                // Singer pitch dot
                val sx = size.width * animPitch.coerceIn(0.05f, 0.95f)
                drawCircle(
                    color = KtvNeonPink,
                    radius = size.height * 0.5f,
                    center = Offset(sx, size.height / 2f)
                )
            }

            // Live vocal volume bar
            LinearProgressIndicator(
                progress = { animLevel },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp)),
                color = KtvGreen,
                trackColor = Color.White.copy(alpha = 0.12f)
            )
        }
    }
}

@Composable
internal fun KtvDualLineLyrics(
    lyrics: List<LyricLine>,
    playbackPositionMsFlow: StateFlow<Long>,
    lyricsOffsetMs: Long,
    modifier: Modifier = Modifier
) {
    val rawPosMs by playbackPositionMsFlow.collectAsState()
    val positionMs = rawPosMs + lyricsOffsetMs
    val activeIdx = remember(lyrics, positionMs) {
        LyricsParser.findActiveLineIndex(lyrics, positionMs).coerceAtLeast(0)
    }
    val currentLine = lyrics.getOrNull(activeIdx) ?: return
    val nextLine = lyrics.getOrNull(activeIdx + 1)
    val progress = LyricsParser.lineProgress(currentLine, positionMs)

    val topLine = if (activeIdx % 2 == 0) currentLine else nextLine
    val bottomLine = if (activeIdx % 2 == 0) nextLine else currentLine
    val topProgress = if (activeIdx % 2 == 0) progress else 0f
    val bottomProgress = if (activeIdx % 2 == 1) progress else 0f

    val screenHeightDp = LocalConfiguration.current.screenHeightDp
    val baseActiveSp = (screenHeightDp * 0.074f).coerceIn(25f, 44f)
    val baseInactiveSp = (baseActiveSp * 0.76f).coerceIn(19f, 34f)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color.Black.copy(alpha = 0.46f))
            .padding(horizontal = 24.dp, vertical = 12.dp)
    ) {
        val availWidthDp = maxWidth.value
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (topLine != null) {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                    WipingLyricText(
                        text = topLine.text,
                        progressProvider = { topProgress },
                        isActive = activeIdx % 2 == 0,
                        baseSp = if (activeIdx % 2 == 0) baseActiveSp else baseInactiveSp,
                        availableWidthDp = availWidthDp
                    )
                }
            }
            if (bottomLine != null) {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                    WipingLyricText(
                        text = bottomLine.text,
                        progressProvider = { bottomProgress },
                        isActive = activeIdx % 2 == 1,
                        baseSp = if (activeIdx % 2 == 1) baseActiveSp else baseInactiveSp,
                        availableWidthDp = availWidthDp
                    )
                }
            }
        }
    }
}

@Composable
private fun WipingLyricText(
    text: String,
    progressProvider: () -> Float,
    isActive: Boolean,
    baseSp: Float,
    availableWidthDp: Float
) {
    // Auto-scale down only if a very long lyric line would otherwise overflow the screen width
    val visualUnits = remember(text) {
        text.sumOf { ch -> if (ch.code > 127) 1.02 else 0.56 }.toFloat().coerceAtLeast(1f)
    }
    val fitSp = (availableWidthDp * 0.94f) / visualUnits
    val fontSize = minOf(baseSp, fitSp).coerceAtLeast(16f).sp
    val lyricShadow = remember {
        Shadow(color = Color.Black.copy(alpha = 0.9f), offset = Offset(2f, 2f), blurRadius = 6f)
    }
    Box {
        // Base white text with KTV drop shadow
        Text(
            text = text,
            color = if (isActive) Color.White else Color.White.copy(alpha = 0.72f),
            fontSize = fontSize,
            fontWeight = FontWeight.ExtraBold,
            style = TextStyle(shadow = lyricShadow),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        // Pixel-perfect horizontal color-wiping overlay (reads progress in Draw phase only)
        if (isActive) {
            Text(
                text = text,
                color = PlayerBrightCyan,
                fontSize = fontSize,
                fontWeight = FontWeight.ExtraBold,
                style = TextStyle(shadow = lyricShadow),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.drawWithContent {
                    val clamped = progressProvider().coerceIn(0f, 1f)
                    if (clamped > 0f) {
                        clipRect(right = size.width * clamped) {
                            this@drawWithContent.drawContent()
                        }
                    }
                }
            )
        }
    }
}

@Composable
private fun KtvControlChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    highlight: Color = PlayerDarkChipBg,
    textColor: Color = Color.White,
    modifier: Modifier = Modifier,
    onFocused: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .tvFocusable(
                shape = RoundedCornerShape(12.dp),
                onFocused = onFocused,
                onClick = onClick
            )
            .clip(RoundedCornerShape(12.dp))
            .background(highlight)
            .padding(horizontal = 11.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(icon, contentDescription = label, tint = textColor, modifier = Modifier.size(16.dp))
        Text(label, color = textColor, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun ScoreCelebrationModal(
    summary: ScoreSummary,
    onReplay: () -> Unit,
    onNext: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.78f)),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .width(560.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(
                    Brush.linearGradient(listOf(Color(0xFF1F113B), Color(0xFF0E1B33)))
                )
                .border(2.dp, KtvGold.copy(alpha = 0.8f), RoundedCornerShape(24.dp))
                .padding(24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            // Left: Giant Score Stamp
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.width(150.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(116.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(listOf(KtvGold.copy(alpha = 0.35f), Color.Transparent))
                        )
                        .border(3.dp, KtvGold, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            "${summary.totalScore}",
                            color = KtvGold,
                            fontSize = 42.sp,
                            fontWeight = FontWeight.Black
                        )
                        Text("总分", color = Color.White.copy(alpha = 0.75f), fontSize = 11.sp)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(KtvNeonPink)
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    Text(
                        "评级 ${summary.rank}",
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Black
                    )
                }
            }

            // Right: Breakdown & Actions
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "《${summary.songTitle}》演唱评分",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Text(summary.comment, color = KtvNeonCyan, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(12.dp))

                ScoreMetricRow("音准 Pitch", summary.pitchScore, KtvNeonPink)
                ScoreMetricRow("节奏 Rhythm", summary.rhythmScore, KtvNeonCyan)
                ScoreMetricRow("稳定 Stability", summary.stabilityScore, KtvGold)
                Text(
                    "最高连击：${summary.maxCombo} Combo",
                    color = KtvTextSecondary,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 4.dp)
                )

                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .tvFocusable(shape = RoundedCornerShape(12.dp), onClick = onReplay)
                            .clip(RoundedCornerShape(12.dp))
                            .background(PlayerDarkChipBg)
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("再唱一遍", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .tvFocusable(shape = RoundedCornerShape(12.dp), onClick = onNext)
                            .clip(RoundedCornerShape(12.dp))
                            .background(KtvNeonPink)
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("下一首", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun ScoreMetricRow(label: String, score: Int, color: Color) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(label, color = Color.White, fontSize = 12.sp, modifier = Modifier.width(88.dp))
        LinearProgressIndicator(
            progress = { (score / 100f).coerceIn(0f, 1f) },
            modifier = Modifier
                .weight(1f)
                .height(7.dp)
                .clip(RoundedCornerShape(4.dp)),
            color = color,
            trackColor = Color.White.copy(alpha = 0.14f)
        )
        Text("$score", color = color, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(28.dp))
    }
}

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    return String.format("%d:%02d", totalSec / 60, totalSec % 60)
}
