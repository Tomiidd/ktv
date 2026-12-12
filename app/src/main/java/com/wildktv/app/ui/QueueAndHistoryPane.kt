package com.wildktv.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wildktv.app.data.QueueItemEntity
import com.wildktv.app.data.ScoreRecordEntity
import com.wildktv.app.ui.theme.*

@Composable
fun QueueAndHistoryPane(
    queue: List<QueueItemEntity>,
    topScores: List<ScoreRecordEntity>,
    isLoopEnabled: Boolean,
    onPin: (Long) -> Unit,
    onRemove: (Long) -> Unit,
    onClearQueue: () -> Unit,
    onSkipNext: () -> Unit,
    onShuffleOffline: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Left: Up-Next Queue
        Column(
            modifier = Modifier
                .weight(1.1f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(16.dp))
                .background(KtvSurface)
                .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.QueueMusic, contentDescription = null, tint = KtvNeonPink)
                    Text("已点歌曲队列（${queue.size}）", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallPillButton(
                        if (isLoopEnabled) "随机循环:开" else "离线随机循环",
                        if (isLoopEnabled) KtvNeonCyan.copy(alpha = 0.85f) else KtvNeonPink,
                        onClick = onShuffleOffline
                    )
                    SmallPillButton("切歌", KtvViolet, onClick = onSkipNext)
                    if (queue.isNotEmpty()) {
                        SmallPillButton("清空", Color(0xFF475569), onClick = onClearQueue)
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            if (queue.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        if (isLoopEnabled) {
                            "当前处于「离线随机循环」中 · 随时点新歌将自动优先插播！"
                        } else {
                            "队列为空，去「离线曲库」或「联网下载」点歌吧！"
                        },
                        color = if (isLoopEnabled) KtvNeonCyan else KtvTextSecondary,
                        fontSize = 13.sp
                    )
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(queue, key = { _, item -> item.queueId }) { index, item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(KtvSurfaceElevated)
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(if (index == 0) KtvNeonPink else Color.White.copy(alpha = 0.12f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "${index + 1}",
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    item.title,
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    "${item.artist} · ${item.orderedBy}",
                                    color = KtvTextSecondary,
                                    fontSize = 11.sp,
                                    maxLines = 1
                                )
                            }
                            TvFocusIconButton(onClick = { onPin(item.queueId) }, size = 32.dp) {
                                Icon(Icons.Default.VerticalAlignTop, contentDescription = "置顶", tint = KtvNeonCyan, modifier = Modifier.size(18.dp))
                            }
                            TvFocusIconButton(onClick = { onRemove(item.queueId) }, size = 32.dp) {
                                Icon(Icons.Default.Close, contentDescription = "移除", tint = KtvTextSecondary, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }

        // Right: KTV High Score Leaderboard
        Column(
            modifier = Modifier
                .weight(0.9f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(16.dp))
                .background(KtvSurface)
                .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                .padding(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Default.EmojiEvents, contentDescription = null, tint = KtvGold)
                Text("户外歌神高分榜", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }

            Spacer(Modifier.height(10.dp))

            if (topScores.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.Mic, contentDescription = null, tint = KtvGold.copy(alpha = 0.5f), modifier = Modifier.size(36.dp))
                        Spacer(Modifier.height(8.dp))
                        Text("唱完一首歌后自动上榜！", color = KtvTextSecondary, fontSize = 13.sp)
                    }
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(topScores, key = { _, r -> r.recordId }) { idx, rec ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(KtvSurfaceElevated)
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "#${idx + 1}",
                                color = if (idx < 3) KtvGold else KtvTextSecondary,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 14.sp,
                                modifier = Modifier.width(30.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    rec.songTitle,
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    "音准 ${rec.pitchScore} · 节奏 ${rec.rhythmScore} · ${rec.scoringMode}",
                                    color = KtvTextSecondary,
                                    fontSize = 10.sp
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    "${rec.score}分",
                                    color = KtvGold,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                Text(
                                    rec.rank,
                                    color = KtvNeonPink,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
