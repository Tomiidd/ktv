package com.wildktv.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.wildktv.app.audio.LiveScoringState
import com.wildktv.app.data.AiSeparationState
import com.wildktv.app.data.QueueItemEntity
import com.wildktv.app.data.ScoreSummary
import com.wildktv.app.data.ScoringMode
import com.wildktv.app.data.VocalMode
import com.wildktv.app.ui.theme.*
import kotlinx.coroutines.flow.StateFlow

@Composable
fun PhonePortraitPlayer(
    player: ExoPlayer,
    nowPlaying: NowPlayingUi,
    playbackPositionMsFlow: StateFlow<Long>,
    upcomingQueue: List<QueueItemEntity>,
    liveScoringFlow: StateFlow<LiveScoringState>,
    scoringMode: ScoringMode,
    aiState: AiSeparationState?,
    scoreSummary: ScoreSummary?,
    onBackToConsole: () -> Unit,
    onSwitchToLandscape: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkip: () -> Unit,
    onReplay: () -> Unit,
    onSeek: (Long) -> Unit,
    onCycleVocalMode: () -> Unit,
    onTriggerAiSeparate: () -> Unit,
    onToggleLyrics: () -> Unit,
    onAdjustLyricsOffset: (Long) -> Unit,
    onManualSearchLyrics: (String) -> Unit,
    onDismissScoreNext: () -> Unit,
    onDismissScoreReplay: () -> Unit
) {
    var showLyricSearchDialog by remember { mutableStateOf(false) }
    var lyricQueryInput by remember(nowPlaying.songId) {
        mutableStateOf("${nowPlaying.title} ${nowPlaying.artist}".trim())
    }
    val liveScoring by liveScoringFlow.collectAsState()

    BackHandler(enabled = !showLyricSearchDialog && scoreSummary == null) {
        onBackToConsole()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(PhoneBgDeep)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
        ) {
            // 1. Top Bar: Back + Title/Artist + Landscape Fullscreen Switch
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Brush.linearGradient(listOf(PhoneHeaderStart, PhoneHeaderEnd)))
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(PhoneSecBtnBg)
                        .clickable(onClick = onBackToConsole)
                        .padding(horizontal = 12.dp, vertical = 9.dp)
                ) {
                    Text("← 选歌", color = PhoneSecBtnText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }

                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = nowPlaying.title.ifBlank { "正在播放" },
                        color = KtvTextPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (nowPlaying.artist.isNotBlank()) {
                        Text(
                            text = nowPlaying.artist,
                            color = KtvTextSecondary,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(PhoneSecBtnBg)
                        .clickable(onClick = onSwitchToLandscape)
                        .padding(horizontal = 12.dp, vertical = 9.dp)
                ) {
                    Text("⛶ 横屏", color = KtvNeonCyan, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            }

            // 2. 16:9 MV Video Stage
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            useController = false
                            keepScreenOn = true
                            this.player = player
                        }
                    },
                    update = { view ->
                        if (view.player != player) view.player = player
                    },
                    modifier = Modifier.fillMaxSize()
                )

                if (nowPlaying.isAudioOnly) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.radialGradient(
                                    listOf(Color(0xFF2E145E), Color(0xFF120C28), Color(0xFF070712))
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .background(PhonePinkBrush),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Default.MusicNote,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(34.dp)
                                )
                            }
                            Text("纯音频伴唱中", color = KtvNeonCyan, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                if (nowPlaying.isLoading) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = KtvNeonPink)
                        Spacer(Modifier.height(6.dp))
                        Text("正在缓冲高清 MV...", color = Color.White, fontSize = 13.sp)
                    }
                }

                // Compact live score chip in top-right corner of video when scoring active
                if (scoringMode != ScoringMode.OFF && liveScoring.isActive) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(10.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.Black.copy(alpha = 0.65f))
                            .border(1.dp, KtvGold.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "实时评分 ${liveScoring.currentScore}",
                            color = KtvGold,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Black
                        )
                    }
                }
            }

            // 3. Interactive Progress Slider
            PhoneSeekBar(
                playbackPositionMsFlow = playbackPositionMsFlow,
                durationMs = nowPlaying.durationMs,
                onSeek = onSeek
            )

            // 4. Giant Dual-Line Lyrics & Next-Up Area
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (nowPlaying.showLyricsOverlay && nowPlaying.lyrics.isNotEmpty()) {
                    KtvDualLineLyrics(
                        lyrics = nowPlaying.lyrics,
                        playbackPositionMsFlow = playbackPositionMsFlow,
                        lyricsOffsetMs = nowPlaying.lyricsOffsetMs,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        MiniChipButton("慢 0.5s") { onAdjustLyricsOffset(-500L) }
                        MiniChipButton("快 0.5s") { onAdjustLyricsOffset(500L) }
                        MiniChipButton("重新搜词") { showLyricSearchDialog = true }
                    }
                } else if (nowPlaying.showLyricsOverlay) {
                    Text("暂未匹配到同步歌词", color = KtvTextSecondary, fontSize = 15.sp)
                    Spacer(Modifier.height(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(PhoneCyanBrush)
                            .clickable { showLyricSearchDialog = true }
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text("手动搜索绑定歌词", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                } else {
                    Text(
                        text = if (nowPlaying.lyrics.isNotEmpty()) "歌词叠加已关闭（MV 自带字幕）" else "点击下方「歌词」可开启大字歌词",
                        color = KtvTextSecondary,
                        fontSize = 14.sp
                    )
                }

                Spacer(Modifier.height(10.dp))
                val nextItem = upcomingQueue.firstOrNull()
                Text(
                    text = if (nextItem != null) "下一首：${nextItem.title} - ${nextItem.artist}" else "队列空闲 · 唱完返回选歌",
                    color = KtvTextSecondary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // 5. Bottom Senior Tactile Control Dock (Hero Vocal Switch + 2x2 Grid)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(KtvSurface)
                    .border(1.dp, KtvBorderSubtle)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val isBacking = nowPlaying.vocalMode == VocalMode.ACCOMPANIMENT
                val heroText = when {
                    !isBacking -> "🎤 当前：原唱（点此切纯伴奏）"
                    nowPlaying.hasAiBacking -> "🎙 当前：纯伴奏（点此切回原唱）"
                    else -> "🎙 当前：消原音伴唱（点此切回原唱）"
                }

                // Hero Primary Action Button
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (isBacking) PhoneCyanBrush else PhonePinkBrush)
                        .clickable(onClick = onCycleVocalMode)
                        .padding(vertical = 15.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = heroText,
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }

                // Optional 3-second pure backing fetcher for offline songs without backing track
                if (!nowPlaying.hasAiBacking && nowPlaying.isOfflineFile) {
                    val sepProgress = if (aiState?.songId == nowPlaying.songId && !aiState.isFailed) {
                        "正在匹配纯伴奏 ${(aiState.progress * 100).toInt()}%..."
                    } else null
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (sepProgress != null) Color(0xFFD97706) else Color(0xFF0284C7))
                            .clickable(enabled = sepProgress == null, onClick = onTriggerAiSeparate)
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = sepProgress ?: "⚡ 3 秒自动配纯伴奏音轨",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                // 2x2 Tactile Controls
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    PortraitPlayerTile(
                        text = if (nowPlaying.isPlaying) "⏸ 暂停演唱" else "▶ 继续演唱",
                        modifier = Modifier.weight(1f),
                        onClick = onTogglePlayPause
                    )
                    PortraitPlayerTile(
                        text = "⏭ 切下一首",
                        modifier = Modifier.weight(1f),
                        onClick = onSkip
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    PortraitPlayerTile(
                        text = "🔁 重唱这首",
                        modifier = Modifier.weight(1f),
                        onClick = onReplay
                    )
                    PortraitPlayerTile(
                        text = if (nowPlaying.showLyricsOverlay) "💬 歌词：开" else "💬 歌词：关",
                        highlighted = nowPlaying.showLyricsOverlay,
                        modifier = Modifier.weight(1f),
                        onClick = onToggleLyrics
                    )
                }
            }
        }

        // Portrait-friendly End-of-Song Score Modal
        if (scoreSummary != null) {
            PhoneScoreCelebrationModal(
                summary = scoreSummary,
                onReplay = onDismissScoreReplay,
                onNext = onDismissScoreNext
            )
        }

        // Manual Lyrics Search Dialog
        if (showLyricSearchDialog) {
            AlertDialog(
                onDismissRequest = { showLyricSearchDialog = false },
                containerColor = PhoneCardBg,
                title = { Text("搜索同步歌词", color = KtvTextPrimary, fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "输入歌名和歌手，匹配后将永久缓存在本地。",
                            color = KtvTextSecondary,
                            fontSize = 13.sp
                        )
                        OutlinedTextField(
                            value = lyricQueryInput,
                            onValueChange = { lyricQueryInput = it },
                            singleLine = true,
                            placeholder = { Text("例：邓丽君 甜蜜蜜", color = KtvTextSecondary) },
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = KtvNeonPink,
                                unfocusedBorderColor = KtvBorderSubtle,
                                focusedContainerColor = PhoneInputBg,
                                unfocusedContainerColor = PhoneInputBg,
                                focusedTextColor = KtvTextPrimary,
                                unfocusedTextColor = KtvTextPrimary
                            )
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
                        Text("匹配歌词", fontWeight = FontWeight.Bold)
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
private fun PhoneSeekBar(
    playbackPositionMsFlow: StateFlow<Long>,
    durationMs: Long,
    onSeek: (Long) -> Unit
) {
    val posMs by playbackPositionMsFlow.collectAsState()
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    val safeDuration = durationMs.coerceAtLeast(1L)
    val currentFraction = if (isDragging) dragFraction else (posMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
    val displayPosMs = if (isDragging) (dragFraction * safeDuration).toLong() else posMs

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(KtvSurface)
            .padding(horizontal = 14.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(formatTimeMs(displayPosMs), color = KtvTextSecondary, fontSize = 12.sp)
        Slider(
            value = currentFraction,
            onValueChange = {
                isDragging = true
                dragFraction = it
            },
            onValueChangeFinished = {
                isDragging = false
                onSeek((dragFraction * safeDuration).toLong())
            },
            modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(
                thumbColor = KtvNeonCyan,
                activeTrackColor = KtvNeonPink,
                inactiveTrackColor = KtvBorderSubtle
            )
        )
        Text(formatTimeMs(durationMs), color = KtvTextSecondary, fontSize = 12.sp)
    }
}

@Composable
private fun PortraitPlayerTile(
    text: String,
    highlighted: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val tileBg = when {
        highlighted -> KtvViolet.copy(alpha = if (isKtvLightTheme) 0.16f else 0.35f)
        isKtvLightTheme -> PhoneSecBtnBg
        else -> PhoneCtrlTileBg
    }
    val tileTextColor = if (highlighted && isKtvLightTheme) KtvViolet else KtvTextPrimary
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(tileBg)
            .border(
                1.dp,
                if (highlighted) KtvViolet else KtvBorderSubtle,
                RoundedCornerShape(14.dp)
            )
            .clickable(onClick = onClick)
            .padding(vertical = 15.dp, horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = tileTextColor,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun MiniChipButton(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(PhoneSecBtnBg)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(label, color = PhoneSecBtnText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun PhoneScoreCelebrationModal(
    summary: ScoreSummary,
    onReplay: () -> Unit,
    onNext: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.8f))
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF1F113B), Color(0xFF0E1B33))))
                .border(2.dp, KtvGold.copy(alpha = 0.85f), RoundedCornerShape(24.dp))
                .padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "《${summary.songTitle}》",
                color = Color.White,
                fontSize = 20.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Box(
                modifier = Modifier
                    .size(116.dp)
                    .clip(CircleShape)
                    .background(Brush.radialGradient(listOf(KtvGold.copy(alpha = 0.35f), Color.Transparent)))
                    .border(3.dp, KtvGold, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("${summary.totalScore}", color = KtvGold, fontSize = 42.sp, fontWeight = FontWeight.Black)
                    Text("评级 ${summary.rank}", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
            Text(summary.comment, color = KtvNeonCyan, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF241E42))
                        .clickable(onClick = onReplay)
                        .padding(vertical = 13.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("再唱一遍", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(PhonePinkBrush)
                        .clickable(onClick = onNext)
                        .padding(vertical = 13.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("下一首", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

private fun formatTimeMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    return String.format("%d:%02d", totalSec / 60, totalSec % 60)
}
