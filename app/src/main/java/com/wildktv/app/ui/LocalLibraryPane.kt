package com.wildktv.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.wildktv.app.data.AiSeparationState
import com.wildktv.app.data.OplusOtgState
import com.wildktv.app.data.PortableLibraryHelper
import com.wildktv.app.data.SongEntity
import com.wildktv.app.data.UsbVolumeInfo
import com.wildktv.app.ui.theme.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
    oplusOtgState: OplusOtgState = OplusOtgState(),
    isFullScreenOverlay: Boolean = false,
    focusRestoreSongId: String? = null,
    focusRestoreTick: Int = 0,
    onFocusRestoreFallback: () -> Unit = {},
    onFilterChange: (String) -> Unit,
    onPlayNow: (SongEntity) -> Unit,
    onEnqueue: (SongEntity) -> Unit,
    onAiSeparate: (SongEntity) -> Unit,
    onDelete: (SongEntity) -> Unit,
    onImportLocalClick: () -> Unit,
    onRequestStoragePermission: () -> Unit,
    onRequestEnableOtg: () -> Unit = {},
    onGoToOnline: () -> Unit
) {
    var sortByName by remember { mutableStateOf(false) }
    var pendingDeleteSong by remember { mutableStateOf<SongEntity?>(null) }
    val gridState = rememberLazyGridState()
    val coroutineScope = rememberCoroutineScope()
    val searchFocusRequester = remember { FocusRequester() }
    val buttonFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }

    // Remember the exact card button focused inside the list so pressing Back jumps straight
    // to the search bar, and pressing Down on the search bar jumps right back to that button.
    var isFocusInList by remember { mutableStateOf(false) }
    var lastFocusedListTarget by remember { mutableStateOf<Pair<String, Int>?>(null) }
    var savedSearchReturnTarget by remember { mutableStateOf<Pair<String, Int>?>(null) }
    var gridNavJob by remember { mutableStateOf<Job?>(null) }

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

    // Clear saved Down-return target if user changes the filter text so Down lands on fresh results
    LaunchedEffect(filter) {
        savedSearchReturnTarget = null
    }

    // While browsing songs in the list, a single Back press jumps focus straight to the search bar
    BackHandler(enabled = !isFullScreenOverlay && isFocusInList && pendingDeleteSong == null) {
        savedSearchReturnTarget = lastFocusedListTarget
        runCatching { searchFocusRequester.requestFocus() }
    }

    // Restore TV focus directly onto the "立即唱" button of the song that just finished playing
    LaunchedEffect(focusRestoreTick) {
        if (focusRestoreTick <= 0) return@LaunchedEffect
        val targetId = focusRestoreSongId
        val targetIdx = if (!targetId.isNullOrBlank()) {
            filtered.indexOfFirst { it.id == targetId }
        } else -1
        if (targetIdx >= 0 && targetId != null) {
            val isVisible = gridState.layoutInfo.visibleItemsInfo.any { it.index == targetIdx }
            if (!isVisible) {
                gridState.scrollToItem(targetIdx)
            }
            delay(80)
            var restored = runCatching {
                buttonFocusRequesters["$targetId|0"]?.requestFocus()
                true
            }.getOrDefault(false)
            if (!restored) {
                delay(80)
                restored = runCatching {
                    buttonFocusRequesters["$targetId|0"]?.requestFocus()
                    true
                }.getOrDefault(false)
            }
            if (!restored) onFocusRestoreFallback()
        } else {
            delay(60)
            onFocusRestoreFallback()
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
                modifier = Modifier.weight(1f),
                focusRequester = searchFocusRequester,
                onDownKey = {
                    val saved = savedSearchReturnTarget
                    val targetIdx = if (saved != null) filtered.indexOfFirst { it.id == saved.first } else -1
                    if (saved != null && targetIdx >= 0) {
                        savedSearchReturnTarget = null
                        val (targetId, targetSlot) = saved
                        val isVisible = gridState.layoutInfo.visibleItemsInfo.any { it.index == targetIdx }
                        if (isVisible) {
                            val ok = runCatching {
                                (buttonFocusRequesters["$targetId|$targetSlot"]
                                    ?: buttonFocusRequesters["$targetId|0"])?.requestFocus()
                                true
                            }.getOrDefault(false)
                            if (ok) return@TvSearchTextField true
                        }
                        coroutineScope.launch {
                            gridState.scrollToItem(targetIdx)
                            delay(60)
                            runCatching {
                                (buttonFocusRequesters["$targetId|$targetSlot"]
                                    ?: buttonFocusRequesters["$targetId|0"])?.requestFocus()
                            }
                        }
                        true
                    } else {
                        savedSearchReturnTarget = null
                        false
                    }
                }
            )

            Box(
                modifier = Modifier
                    .tvFocusable(
                        shape = RoundedCornerShape(12.dp),
                        onClick = { sortByName = !sortByName }
                    )
                    .clip(RoundedCornerShape(12.dp))
                    .background(KtvSurfaceElevated)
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
                        color = KtvTextPrimary
                    )
                }
            }

            Box(
                modifier = Modifier
                    .tvFocusable(
                        shape = RoundedCornerShape(12.dp),
                        onClick = onImportLocalClick
                    )
                    .clip(RoundedCornerShape(12.dp))
                    .background(KtvSurfaceElevated)
                    .padding(horizontal = 14.dp, vertical = 14.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, tint = KtvGold, modifier = Modifier.size(18.dp))
                    Text("导入本地MV", fontSize = 13.sp, color = KtvTextPrimary, fontWeight = FontWeight.Bold)
                }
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

        if (activeUsbVolume == null && oplusOtgState.isSupported && !oplusOtgState.isEnabled) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(KtvUsbBannerBg)
                    .border(1.dp, KtvNeonCyan.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Usb, contentDescription = null, tint = KtvNeonCyan, modifier = Modifier.size(18.dp))
                    Text(
                        "手机 OTG 开关未开启，如需读取外接 U 盘请点右侧开启「OTG 连接」",
                        color = KtvNeonCyan,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(Modifier.width(8.dp))
                SmallPillButton("开启 OTG", KtvNeonCyan, onClick = onRequestEnableOtg)
            }
        }

        if (activeUsbVolume != null && !hasStoragePermission) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(KtvWarnBannerBg)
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
                    .background(if (aiState.isFailed) KtvWarnBannerBg else KtvUsbBannerBg)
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
                        color = if (aiState.isFailed) KtvGold else KtvTextPrimary,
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
                    .background(KtvSurface.copy(alpha = 0.85f))
                    .border(1.dp, KtvBorderSubtle, RoundedCornerShape(18.dp)),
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
                        color = KtvTextPrimary
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "联网时去「联网下载」一键缓存喜欢的 KTV MV，拉去户外没网也能唱！",
                        fontSize = 13.sp,
                        color = KtvTextSecondary
                    )
                    Spacer(Modifier.height(14.dp))
                    Box(
                        modifier = Modifier
                            .tvFocusable(
                                shape = RoundedCornerShape(24.dp),
                                onClick = onGoToOnline
                            )
                            .clip(RoundedCornerShape(24.dp))
                            .background(KtvNeonPink)
                            .padding(horizontal = 20.dp, vertical = 10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Default.CloudDownload, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                            Text("去联网搜歌缓存", color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        } else {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(minSize = 290.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .onPreviewKeyEvent { keyEvent ->
                        if (keyEvent.type == KeyEventType.KeyDown && keyEvent.key == Key.DirectionUp) {
                            val current = lastFocusedListTarget ?: return@onPreviewKeyEvent false
                            val currentIdx = filtered.indexOfFirst { it.id == current.first }
                            if (currentIdx < 0) return@onPreviewKeyEvent false
                            val visible = gridState.layoutInfo.visibleItemsInfo
                            val colCount = ((visible.maxOfOrNull { it.column } ?: 0) + 1).coerceAtLeast(1)
                            val prevIdx = currentIdx - colCount
                            if (prevIdx >= 0) {
                                // Still have songs above this row: scroll up to the previous row in the
                                // same column instead of letting Compose focus escape to the search bar!
                                val prevSong = filtered[prevIdx]
                                val slot = current.second
                                lastFocusedListTarget = prevSong.id to slot
                                val prevInfo = visible.firstOrNull { it.index == prevIdx }
                                val isFullyVisible = prevInfo != null && prevInfo.offset.y >= 0
                                if (isFullyVisible) {
                                    gridNavJob?.cancel()
                                    val moved = runCatching {
                                        (buttonFocusRequesters["${prevSong.id}|$slot"]
                                            ?: buttonFocusRequesters["${prevSong.id}|0"])?.requestFocus()
                                        true
                                    }.getOrDefault(false)
                                    if (moved) return@onPreviewKeyEvent true
                                }
                                gridNavJob?.cancel()
                                gridNavJob = coroutineScope.launch {
                                    val rowStart = prevIdx - (prevIdx % colCount)
                                    gridState.scrollToItem(rowStart)
                                    delay(35)
                                    val ok = runCatching {
                                        (buttonFocusRequesters["${prevSong.id}|$slot"]
                                            ?: buttonFocusRequesters["${prevSong.id}|0"])?.requestFocus()
                                        true
                                    }.getOrDefault(false)
                                    if (!ok) {
                                        delay(45)
                                        runCatching {
                                            (buttonFocusRequesters["${prevSong.id}|$slot"]
                                                ?: buttonFocusRequesters["${prevSong.id}|0"])?.requestFocus()
                                        }
                                    }
                                }
                                return@onPreviewKeyEvent true
                            }
                        }
                        false
                    }
                    .onFocusChanged { isFocusInList = it.hasFocus }
            ) {
                items(filtered, key = { it.id }) { song ->
                    val playNowRequester = remember(song.id) {
                        buttonFocusRequesters.getOrPut("${song.id}|0") { FocusRequester() }
                    }
                    val enqueueRequester = remember(song.id) {
                        buttonFocusRequesters.getOrPut("${song.id}|1") { FocusRequester() }
                    }
                    val deleteRequester = remember(song.id) {
                        buttonFocusRequesters.getOrPut("${song.id}|2") { FocusRequester() }
                    }
                    LocalSongCard(
                        song = song,
                        playNowFocusRequester = playNowRequester,
                        enqueueFocusRequester = enqueueRequester,
                        deleteFocusRequester = deleteRequester,
                        onButtonFocused = { slot ->
                            lastFocusedListTarget = song.id to slot
                        },
                        onPlayNow = { onPlayNow(song) },
                        onEnqueue = { onEnqueue(song) },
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
                    color = KtvTextPrimary,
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
                        .focusRequester(cancelFocusRequester)
                        .tvFocusable(
                            shape = RoundedCornerShape(10.dp),
                            onClick = { pendingDeleteSong = null }
                        )
                        .clip(RoundedCornerShape(10.dp))
                        .background(KtvSurfaceElevated)
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text("取消", color = KtvTextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            },
            confirmButton = {
                Box(
                    modifier = Modifier
                        .tvFocusable(
                            shape = RoundedCornerShape(10.dp),
                            onClick = {
                                val toDelete = target
                                pendingDeleteSong = null
                                onDelete(toDelete)
                            }
                        )
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFFDC2626))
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
    playNowFocusRequester: FocusRequester,
    enqueueFocusRequester: FocusRequester,
    deleteFocusRequester: FocusRequester,
    onButtonFocused: (Int) -> Unit,
    onPlayNow: () -> Unit,
    onEnqueue: () -> Unit,
    onDelete: () -> Unit
) {
    // Avoid synchronous File.exists() USB stat() syscalls on Main Thread while scrolling;
    // passing the model directly lets Coil AsyncImage downsample to exact card pixel constraints.
    val coverModel: Any? = remember(song.localCoverPath, song.coverUrl) {
        song.localCoverPath?.takeIf { it.isNotBlank() }?.let { File(it) }
            ?: song.coverUrl.takeIf { it.isNotBlank() }
    }
    val isAudioOnly = remember(song.localVideoPath) {
        PortableLibraryHelper.isAudioFile(song.localVideoPath)
    }
    val extLabel = remember(song.localVideoPath) {
        song.localVideoPath?.substringAfterLast('.', "")?.uppercase()?.takeIf { it.length in 2..4 }
    }
    var hasChildFocus by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged { hasChildFocus = it.hasFocus }
            .clip(RoundedCornerShape(14.dp))
            .background(if (hasChildFocus) KtvCardFocusedBg else KtvSurface)
            .border(
                width = if (hasChildFocus) 2.5.dp else 1.dp,
                color = if (hasChildFocus) TvFocusHighlightColor.copy(alpha = 0.92f) else KtvBorderSubtle,
                shape = RoundedCornerShape(14.dp)
            )
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(width = 78.dp, height = 54.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(
                    if (isAudioOnly) {
                        Brush.linearGradient(listOf(Color(0xFF4C1D95), Color(0xFF831843)))
                    } else {
                        Brush.linearGradient(listOf(Color(0xFF2B1454), Color(0xFF102A43)))
                    }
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
                Icon(
                    if (isAudioOnly) Icons.Default.MusicNote else Icons.Default.MusicVideo,
                    contentDescription = null,
                    tint = if (isAudioOnly) KtvGold else KtvNeonCyan
                )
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
            Text(
                song.title,
                color = KtvTextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(2.dp))
            val mb = song.fileSizeBytes / (1024f * 1024f)
            val fmtTag = if (isAudioOnly && extLabel != null) " · $extLabel" else ""
            val lrcTag = if (!song.localLyricsPath.isNullOrBlank()) " · 含歌词" else ""
            Text(
                "${song.artist}$fmtTag · ${String.format("%.1fMB", mb)}$lrcTag",
                color = KtvTextSecondary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                SmallPillButton(
                    text = "立即唱",
                    color = KtvNeonPink,
                    modifier = Modifier.focusRequester(playNowFocusRequester),
                    onFocused = { onButtonFocused(0) },
                    onClick = onPlayNow
                )
                SmallPillButton(
                    text = "+点歌",
                    color = KtvViolet,
                    modifier = Modifier.focusRequester(enqueueFocusRequester),
                    onFocused = { onButtonFocused(1) },
                    onClick = onEnqueue
                )
                SmallPillButton(
                    text = "删除",
                    color = Color(0xFF7F1D1D),
                    modifier = Modifier.focusRequester(deleteFocusRequester),
                    onFocused = { onButtonFocused(2) },
                    onClick = onDelete
                )
            }
        }
    }
}

@Composable
fun SmallPillButton(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    onFocused: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    val labelColor = if (color == KtvSurfaceElevated) KtvTextPrimary else Color.White
    Box(
        modifier = modifier
            .tvFocusable(
                shape = RoundedCornerShape(8.dp),
                onFocused = onFocused,
                onClick = onClick
            )
            .clip(RoundedCornerShape(8.dp))
            .background(color)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = labelColor, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}
