package com.wildktv.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.wildktv.app.data.AiSeparationState
import com.wildktv.app.data.SongEntity
import com.wildktv.app.data.UsbVolumeInfo
import com.wildktv.app.ui.theme.*
import java.io.File
import java.text.Collator
import java.util.Locale

@Composable
fun LocalLibraryPane(
    songs: List<SongEntity>,
    filter: String,
    cacheSizeMb: Float,
    aiState: AiSeparationState?,
    activeUsbVolume: UsbVolumeInfo?,
    usbSongCount: Int,
    hasStoragePermission: Boolean,
    onFilterChange: (String) -> Unit,
    onPlayNow: (SongEntity) -> Unit,
    onEnqueue: (SongEntity) -> Unit,
    onAiSeparate: (SongEntity) -> Unit,
    onDelete: (SongEntity) -> Unit,
    onImportLocalClick: () -> Unit,
    onRequestStoragePermission: () -> Unit,
    onGoToOnline: () -> Unit
) {
    var sortByName by remember { mutableStateOf(false) }
    var pendingDeleteSong by remember { mutableStateOf<SongEntity?>(null) }

    val filtered = remember(songs, filter, sortByName) {
        val q = filter.trim().lowercase()
        val matched = if (q.isEmpty()) songs
        else songs.filter {
            it.title.lowercase().contains(q) ||
                it.artist.lowercase().contains(q) ||
                it.pinyinInitials.lowercase().contains(q)
        }
        if (sortByName) {
            val zhCollator = Collator.getInstance(Locale.CHINA)
            matched.sortedWith { a, b ->
                val cmp = zhCollator.compare(a.title, b.title)
                if (cmp != 0) cmp else b.addedAt.compareTo(a.addedAt)
            }
        } else {
            matched.sortedByDescending { it.addedAt }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        // Search & Action Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            TvSearchTextField(
                value = filter,
                onValueChange = onFilterChange,
                placeholder = "按确认键搜歌名 / 歌手 / 拼音首字母 (如 ZJL、QT)...",
                accentColor = KtvNeonCyan,
                modifier = Modifier.weight(1f)
            )

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(KtvSurfaceElevated)
                    .tvFocusable(
                        shape = RoundedCornerShape(12.dp),
                        onClick = { sortByName = !sortByName }
                    )
                    .padding(horizontal = 12.dp, vertical = 14.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        if (sortByName) Icons.Default.SortByAlpha else Icons.Default.Schedule,
                        contentDescription = null,
                        tint = KtvNeonCyan,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        if (sortByName) "按名称排序" else "按时间排序",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
            }

            Button(
                onClick = onImportLocalClick,
                colors = ButtonDefaults.buttonColors(containerColor = KtvSurfaceElevated),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp)
            ) {
                Icon(Icons.Default.FolderOpen, contentDescription = null, tint = KtvGold, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("导入本地MV", fontSize = 13.sp, color = Color.White)
            }
        }

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val summaryText = if (activeUsbVolume != null && hasStoragePermission) {
                "离线曲库共 ${songs.size} 首（含 U 盘 $usbSongCount 首，插上即唱）"
            } else {
                "离线已缓存 ${songs.size} 首（户外断网随时畅唱）"
            }
            Text(
                text = summaryText,
                color = KtvTextSecondary,
                fontSize = 12.sp
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (activeUsbVolume != null) {
                    val freeGb = activeUsbVolume.freeBytes / (1024.0 * 1024.0 * 1024.0)
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(KtvNeonCyan.copy(alpha = 0.16f))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            Icons.Default.Usb,
                            contentDescription = null,
                            tint = KtvNeonCyan,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = String.format("U盘已连接 · 剩 %.1f GB", freeGb),
                            color = KtvNeonCyan,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Text(
                    text = String.format("本机：%.1f MB", cacheSizeMb),
                    color = KtvTextSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        if (activeUsbVolume != null && !hasStoragePermission) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF332210))
                    .border(1.dp, KtvGold.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Usb, contentDescription = null, tint = KtvGold, modifier = Modifier.size(18.dp))
                    Text(
                        "检测到外接 U 盘，请授予一次存储访问权限，以后插上即可自动识别 WildKTV/ 曲库",
                        color = KtvGold,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(Modifier.width(10.dp))
                SmallPillButton("去授权", KtvNeonPink, onClick = onRequestStoragePermission)
            }
        }

        Spacer(Modifier.height(8.dp))

        if (aiState != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (aiState.isFailed) Color(0xFF3A1628) else Color(0xFF152238))
                    .border(1.dp, KtvNeonCyan.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    Icons.Default.AutoAwesome,
                    contentDescription = null,
                    tint = if (aiState.isFailed) KtvGold else KtvNeonCyan,
                    modifier = Modifier.size(18.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "${aiState.title} · ${aiState.statusText}",
                        color = if (aiState.isFailed) KtvGold else Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!aiState.isFailed) {
                        Spacer(Modifier.height(4.dp))
                        LinearProgressIndicator(
                            progress = { aiState.progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = KtvNeonCyan,
                            trackColor = Color.White.copy(alpha = 0.14f)
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        if (filtered.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(18.dp))
                    .background(KtvSurface.copy(alpha = 0.65f))
                    .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(18.dp)),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.Default.LibraryMusic,
                        contentDescription = null,
                        tint = KtvNeonPink.copy(alpha = 0.7f),
                        modifier = Modifier.size(52.dp)
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        if (songs.isEmpty()) "离线曲库还没有歌曲" else "没有找到匹配的本地歌曲",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "联网时去「联网下载」一键缓存喜欢的 KTV MV，拉去户外没网也能唱！",
                        fontSize = 13.sp,
                        color = KtvTextSecondary
                    )
                    Spacer(Modifier.height(14.dp))
                    Button(
                        onClick = onGoToOnline,
                        colors = ButtonDefaults.buttonColors(containerColor = KtvNeonPink),
                        shape = RoundedCornerShape(24.dp)
                    ) {
                        Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("去联网搜歌缓存", fontWeight = FontWeight.Bold)
                    }
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 290.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(filtered, key = { it.id }) { song ->
                    LocalSongCard(
                        song = song,
                        isSeparating = aiState?.songId == song.id && !aiState.isFailed,
                        onPlayNow = { onPlayNow(song) },
                        onEnqueue = { onEnqueue(song) },
                        onAiSeparate = { onAiSeparate(song) },
                        onDelete = { pendingDeleteSong = song }
                    )
                }
            }
        }
    }

    pendingDeleteSong?.let { target ->
        val cancelFocusRequester = remember { FocusRequester() }
        AlertDialog(
            onDismissRequest = { pendingDeleteSong = null },
            containerColor = KtvSurface,
            title = {
                Text(
                    "确认删除歌曲？",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp
                )
            },
            text = {
                val loc = if (target.isUsbStorage) "U 盘" else "本机"
                Text(
                    "确定要删除《${target.title}》吗？\n删除后将同时清理${loc}中该歌曲的视频、伴奏与歌词文件。",
                    color = KtvTextSecondary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
            },
            dismissButton = {
                val windowInfo = LocalWindowInfo.current
                LaunchedEffect(windowInfo.isWindowFocused) {
                    if (windowInfo.isWindowFocused) {
                        kotlinx.coroutines.delay(30)
                        runCatching { cancelFocusRequester.requestFocus() }
                    }
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(KtvSurfaceElevated)
                        .focusRequester(cancelFocusRequester)
                        .tvFocusable(
                            shape = RoundedCornerShape(10.dp),
                            onClick = { pendingDeleteSong = null }
                        )
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text("取消", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            },
            confirmButton = {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFFDC2626))
                        .tvFocusable(
                            shape = RoundedCornerShape(10.dp),
                            onClick = {
                                val toDelete = target
                                pendingDeleteSong = null
                                onDelete(toDelete)
                            }
                        )
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text("确认删除", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
        )
    }
}

@Composable
private fun LocalSongCard(
    song: SongEntity,
    isSeparating: Boolean,
    onPlayNow: () -> Unit,
    onEnqueue: () -> Unit,
    onAiSeparate: () -> Unit,
    onDelete: () -> Unit
) {
    // Avoid synchronous File.exists() USB stat() syscalls on Main Thread while scrolling;
    // passing the model directly lets Coil AsyncImage downsample to exact card pixel constraints.
    val coverModel: Any? = remember(song.localCoverPath, song.coverUrl) {
        song.localCoverPath?.takeIf { it.isNotBlank() }?.let { File(it) }
            ?: song.coverUrl.takeIf { it.isNotBlank() }
    }
    val hasAiBacking = !song.localBackingPath.isNullOrBlank()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(KtvSurface)
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(14.dp))
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(width = 78.dp, height = 54.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(
                    Brush.linearGradient(listOf(Color(0xFF2B1454), Color(0xFF102A43)))
                ),
            contentAlignment = Alignment.Center
        ) {
            if (coverModel != null) {
                AsyncImage(
                    model = coverModel,
                    contentDescription = song.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(Icons.Default.MusicVideo, contentDescription = null, tint = KtvNeonCyan)
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(3.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 4.dp, vertical = 1.dp)
            ) {
                Text(
                    if (song.isUsbStorage) "U盘" else "离线",
                    fontSize = 9.sp,
                    color = if (song.isUsbStorage) KtvNeonCyan else KtvGreen,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Spacer(Modifier.width(10.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    song.title,
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                TvFocusIconButton(
                    onClick = onDelete,
                    size = 26.dp
                ) {
                    Icon(
                        Icons.Default.DeleteOutline,
                        contentDescription = "删除缓存",
                        tint = KtvTextSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            val mb = song.fileSizeBytes / (1024f * 1024f)
            val lrcTag = if (!song.localLyricsPath.isNullOrBlank()) " · 含歌词" else ""
            Text(
                "${song.artist} · ${String.format("%.1fMB", mb)}$lrcTag",
                color = KtvTextSecondary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                SmallPillButton("立即唱", KtvNeonPink, onClick = onPlayNow)
                SmallPillButton("+点歌", KtvViolet, onClick = onEnqueue)
                if (!hasAiBacking) {
                    if (isSeparating) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(KtvGold.copy(alpha = 0.2f))
                                .padding(horizontal = 7.dp, vertical = 4.dp)
                        ) {
                            Text("配伴奏中...", color = KtvGold, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        SmallPillButton("配伴奏", Color(0xFF0284C7), onClick = onAiSeparate)
                    }
                }
            }
        }
    }
}

@Composable
fun SmallPillButton(
    text: String,
    color: Color,
    onFocused: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color)
            .tvFocusable(
                shape = RoundedCornerShape(8.dp),
                onFocused = onFocused,
                onClick = onClick
            )
            .padding(horizontal = 10.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}
