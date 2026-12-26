package com.wildktv.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.wildktv.app.data.DownloadTaskState
import com.wildktv.app.data.OnlineTrack
import com.wildktv.app.data.SearchCategory
import com.wildktv.app.data.StorageTarget
import com.wildktv.app.data.UsbVolumeInfo
import com.wildktv.app.ui.theme.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val HOT_KEYWORDS = listOf(
    "周杰伦 晴天", "陈奕迅 十年", "Beyond 海阔天空", "邓紫棋 泡沫",
    "凤凰传奇 月亮之上", "林俊杰 江南", "王菲 匆匆那年", "五月天 倔强",
    "刀郎 2002年的第一场雪", "粤语经典老歌"
)

@Composable
fun OnlineSearchPane(
    query: String,
    category: SearchCategory,
    results: List<OnlineTrack>,
    isSearching: Boolean,
    isLoadingMore: Boolean,
    hasMore: Boolean,
    errorText: String?,
    isOnline: Boolean,
    downloadedIds: Set<String>,
    activeDownloads: Map<String, DownloadTaskState>,
    storageTarget: StorageTarget,
    activeUsbVolume: UsbVolumeInfo?,
    isFullScreenOverlay: Boolean = false,
    onQueryChange: (String) -> Unit,
    onCategoryChange: (SearchCategory) -> Unit,
    onSearch: (String) -> Unit,
    onLoadMore: () -> Unit,
    onPlayNow: (OnlineTrack) -> Unit,
    onEnqueueAndDownload: (OnlineTrack) -> Unit,
    onDownloadOnly: (OnlineTrack) -> Unit,
    onCancelDownload: (String) -> Unit
) {
    val gridState = rememberLazyGridState()
    val coroutineScope = rememberCoroutineScope()
    val searchFocusRequester = remember { FocusRequester() }
    val loadMoreFocusRequester = remember { FocusRequester() }
    val buttonFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }

    // Remember the exact card button focused in the online results grid so Back jumps to search bar
    // and pressing Down on the search bar jumps right back to that exact button.
    var isFocusInList by remember { mutableStateOf(false) }
    var lastFocusedListTarget by remember { mutableStateOf<Pair<String, Int>?>(null) }
    var savedSearchReturnTarget by remember { mutableStateOf<Pair<String, Int>?>(null) }
    var gridNavJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(query, category) {
        savedSearchReturnTarget = null
    }

    BackHandler(enabled = !isFullScreenOverlay && isFocusInList) {
        savedSearchReturnTarget = lastFocusedListTarget
        runCatching { searchFocusRequester.requestFocus() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        // Search bar row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TvSearchTextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = "按确认键输入歌名搜索（例：晴天 周杰伦 / 海阔天空）...",
                accentColor = KtvNeonPink,
                modifier = Modifier.weight(1f),
                imeAction = ImeAction.Search,
                onImeAction = {
                    savedSearchReturnTarget = null
                    onSearch(query)
                },
                focusRequester = searchFocusRequester,
                onDownKey = {
                    val saved = savedSearchReturnTarget
                    if (saved == null || results.isEmpty()) {
                        savedSearchReturnTarget = null
                        return@TvSearchTextField false
                    }
                    val (targetId, targetSlot) = saved
                    if (targetId == "__LOAD_MORE__") {
                        savedSearchReturnTarget = null
                        val loadMoreIdx = results.size
                        val isVisible = gridState.layoutInfo.visibleItemsInfo.any { it.index == loadMoreIdx }
                        if (isVisible) {
                            val ok = runCatching {
                                loadMoreFocusRequester.requestFocus()
                                true
                            }.getOrDefault(false)
                            if (ok) return@TvSearchTextField true
                        }
                        coroutineScope.launch {
                            gridState.scrollToItem(loadMoreIdx)
                            delay(60)
                            runCatching { loadMoreFocusRequester.requestFocus() }
                        }
                        return@TvSearchTextField true
                    }
                    val targetIdx = results.indexOfFirst { it.id == targetId }
                    if (targetIdx >= 0) {
                        savedSearchReturnTarget = null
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

            val canSearch = !isSearching && query.isNotBlank()
            Box(
                modifier = Modifier
                    .tvFocusable(
                        shape = RoundedCornerShape(12.dp),
                        enabled = canSearch,
                        onClick = { onSearch(query) }
                    )
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (canSearch) KtvNeonPink else KtvSurfaceElevated)
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "搜歌",
                    color = if (canSearch) Color.White else KtvTextSecondary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        // Category filter + Storage Target Badge + Quick Hot KTV Picks
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val savingToUsb = storageTarget == StorageTarget.USB && activeUsbVolume != null
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (savingToUsb) KtvNeonCyan.copy(alpha = 0.18f) else KtvSurfaceElevated)
                    .border(
                        1.dp,
                        if (savingToUsb) KtvNeonCyan.copy(alpha = 0.6f) else Color.White.copy(alpha = 0.12f),
                        RoundedCornerShape(16.dp)
                    )
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    if (savingToUsb) Icons.Default.Usb else Icons.Default.PhoneAndroid,
                    contentDescription = null,
                    tint = if (savingToUsb) KtvNeonCyan else KtvTextSecondary,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    if (savingToUsb) "缓存至：U盘" else "缓存至：本机",
                    color = if (savingToUsb) KtvNeonCyan else KtvTextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            SearchCategory.entries.forEach { cat ->
                val selected = cat == category
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(if (selected) KtvNeonCyan else KtvSurfaceElevated)
                        .tvFocusable(shape = RoundedCornerShape(18.dp), onClick = { onCategoryChange(cat) })
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        cat.label,
                        color = if (selected) Color(0xFF04121D) else Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(Modifier.width(4.dp))
            Text("热唱：", color = KtvTextSecondary, fontSize = 12.sp)

            HOT_KEYWORDS.forEach { kw ->
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(KtvSurface)
                        .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(16.dp))
                        .tvFocusable(shape = RoundedCornerShape(16.dp), onClick = { onSearch(kw) })
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(kw, color = Color.White.copy(alpha = 0.9f), fontSize = 12.sp)
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // Active downloads strip
        if (activeDownloads.isNotEmpty()) {
            val first = activeDownloads.values.first()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (first.isFailed) Color(0xFF3A1628) else KtvSurfaceElevated)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    if (first.isFailed) Icons.Default.ErrorOutline else Icons.Default.Downloading,
                    contentDescription = null,
                    tint = if (first.isFailed) KtvGold else KtvNeonCyan,
                    modifier = Modifier.size(18.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        if (first.isFailed) {
                            "缓存失败：${first.title}（${first.statusText}）"
                        } else {
                            "正在缓存 ${activeDownloads.size} 首：${first.title}（${first.statusText}）"
                        },
                        fontSize = 12.sp,
                        color = if (first.isFailed) KtvGold else Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!first.isFailed) {
                        Spacer(Modifier.height(4.dp))
                        LinearProgressIndicator(
                            progress = { first.progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(RoundedCornerShape(4.dp)),
                            color = KtvNeonCyan,
                            trackColor = Color.White.copy(alpha = 0.12f)
                        )
                    }
                }
                Icon(
                    Icons.Default.Close,
                    contentDescription = "关闭",
                    tint = KtvTextSecondary,
                    modifier = Modifier
                        .size(18.dp)
                        .clickable { onCancelDownload(first.songId) }
                )
            }
            Spacer(Modifier.height(8.dp))
        }

        // Results / Empty / Loading state
        when {
            !isOnline -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(16.dp))
                        .background(KtvSurface),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.WifiOff, contentDescription = null, tint = KtvGold, modifier = Modifier.size(44.dp))
                        Spacer(Modifier.height(8.dp))
                        Text("当前处于离线状态", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        Spacer(Modifier.height(4.dp))
                        Text("请切换左侧「离线曲库」直接播放本地缓存的 KTV MV", fontSize = 13.sp, color = KtvTextSecondary)
                    }
                }
            }
            isSearching -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = KtvNeonPink)
                        Spacer(Modifier.height(10.dp))
                        Text("正在搜索高清 KTV MV 与伴奏...", color = KtvTextSecondary, fontSize = 13.sp)
                    }
                }
            }
            errorText != null -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(errorText, color = KtvGold, fontSize = 14.sp)
                }
            }
            results.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(16.dp))
                        .background(KtvSurface.copy(alpha = 0.6f)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.CloudDownload, contentDescription = null, tint = KtvNeonCyan, modifier = Modifier.size(48.dp))
                        Spacer(Modifier.height(10.dp))
                        Text("输入歌名或点击上方「热唱」标签立即搜歌", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        Spacer(Modifier.height(4.dp))
                        Text("支持在线直接唱，或一键下载 MV + 歌词永久离线缓存，户外断网也能唱！", fontSize = 12.sp, color = KtvTextSecondary)
                    }
                }
            }
            else -> {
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
                                val visible = gridState.layoutInfo.visibleItemsInfo
                                val colCount = ((visible.maxOfOrNull { it.column } ?: 0) + 1).coerceAtLeast(1)
                                val prevIdx = if (current.first == "__LOAD_MORE__") {
                                    results.lastIndex
                                } else {
                                    val currentIdx = results.indexOfFirst { it.id == current.first }
                                    if (currentIdx < 0) -1 else currentIdx - colCount
                                }
                                if (prevIdx >= 0 && prevIdx < results.size) {
                                    val prevTrack = results[prevIdx]
                                    val slot = if (current.first == "__LOAD_MORE__") 0 else current.second
                                    lastFocusedListTarget = prevTrack.id to slot
                                    val prevInfo = visible.firstOrNull { it.index == prevIdx }
                                    val isFullyVisible = prevInfo != null && prevInfo.offset.y >= 0
                                    if (isFullyVisible) {
                                        gridNavJob?.cancel()
                                        val moved = runCatching {
                                            (buttonFocusRequesters["${prevTrack.id}|$slot"]
                                                ?: buttonFocusRequesters["${prevTrack.id}|0"])?.requestFocus()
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
                                            (buttonFocusRequesters["${prevTrack.id}|$slot"]
                                                ?: buttonFocusRequesters["${prevTrack.id}|0"])?.requestFocus()
                                            true
                                        }.getOrDefault(false)
                                        if (!ok) {
                                            delay(45)
                                            runCatching {
                                                (buttonFocusRequesters["${prevTrack.id}|$slot"]
                                                    ?: buttonFocusRequesters["${prevTrack.id}|0"])?.requestFocus()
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
                    items(results, key = { it.id }) { track ->
                        val playNowRequester = remember(track.id) {
                            buttonFocusRequesters.getOrPut("${track.id}|0") { FocusRequester() }
                        }
                        val enqueueRequester = remember(track.id) {
                            buttonFocusRequesters.getOrPut("${track.id}|1") { FocusRequester() }
                        }
                        val downloadRequester = remember(track.id) {
                            buttonFocusRequesters.getOrPut("${track.id}|2") { FocusRequester() }
                        }
                        OnlineTrackCard(
                            track = track,
                            isDownloaded = downloadedIds.contains(track.id),
                            downloadState = activeDownloads[track.id],
                            playNowFocusRequester = playNowRequester,
                            enqueueFocusRequester = enqueueRequester,
                            downloadFocusRequester = downloadRequester,
                            onButtonFocused = { slot ->
                                lastFocusedListTarget = track.id to slot
                            },
                            onPlayNow = { onPlayNow(track) },
                            onEnqueueAndDownload = { onEnqueueAndDownload(track) },
                            onDownloadOnly = { onDownloadOnly(track) },
                            onCancelDownload = { onCancelDownload(track.id) }
                        )
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            when {
                                isLoadingMore -> {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        CircularProgressIndicator(
                                            color = KtvNeonCyan,
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp
                                        )
                                        Text("正在加载下一页歌曲...", color = KtvTextSecondary, fontSize = 12.sp)
                                    }
                                }
                                hasMore -> {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .focusRequester(loadMoreFocusRequester)
                                                .clip(RoundedCornerShape(20.dp))
                                                .background(KtvSurfaceElevated)
                                                .border(1.dp, KtvNeonCyan.copy(alpha = 0.5f), RoundedCornerShape(20.dp))
                                                .tvFocusable(
                                                    shape = RoundedCornerShape(20.dp),
                                                    onFocused = { lastFocusedListTarget = "__LOAD_MORE__" to 0 },
                                                    onClick = onLoadMore
                                                )
                                                .padding(horizontal = 24.dp, vertical = 9.dp)
                                        ) {
                                            Text(
                                                "加载更多结果（当前已显示 ${results.size} 首）",
                                                color = KtvNeonCyan,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                        Text(
                                            "若当前分类结果偏少，可切换上方「综合搜歌」扩大范围",
                                            color = KtvTextSecondary,
                                            fontSize = 11.sp
                                        )
                                    }
                                }
                                else -> {
                                    Text(
                                        "已加载全部 ${results.size} 条结果 · 没找到想要的版本可点上方「综合搜歌」",
                                        color = KtvTextSecondary,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OnlineTrackCard(
    track: OnlineTrack,
    isDownloaded: Boolean,
    downloadState: DownloadTaskState?,
    playNowFocusRequester: FocusRequester,
    enqueueFocusRequester: FocusRequester,
    downloadFocusRequester: FocusRequester,
    onButtonFocused: (Int) -> Unit,
    onPlayNow: () -> Unit,
    onEnqueueAndDownload: () -> Unit,
    onDownloadOnly: () -> Unit,
    onCancelDownload: () -> Unit
) {
    var hasChildFocus by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged { hasChildFocus = it.hasFocus }
            .clip(RoundedCornerShape(14.dp))
            .background(if (hasChildFocus) Color(0xFF281F4D) else KtvSurface)
            .border(
                width = if (hasChildFocus) 2.5.dp else 1.dp,
                color = if (hasChildFocus) TvFocusHighlightColor.copy(alpha = 0.92f) else Color.White.copy(alpha = 0.08f),
                shape = RoundedCornerShape(14.dp)
            )
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(width = 92.dp, height = 62.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF2D1657), Color(0xFF13293D))))
        ) {
            AsyncImage(
                model = track.coverUrl,
                contentDescription = track.cleanTitle,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            if (track.isKtvLikely) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(KtvNeonPink.copy(alpha = 0.9f))
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                ) {
                    Text("KTV", fontSize = 9.sp, color = Color.White, fontWeight = FontWeight.ExtraBold)
                }
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(3.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 4.dp, vertical = 1.dp)
            ) {
                Text(formatSec(track.durationSec), fontSize = 10.sp, color = Color.White)
            }
        }

        Spacer(Modifier.width(10.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                track.cleanTitle,
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                "${track.artist} ${if (track.playCountText.isNotBlank()) "· ${track.playCountText}" else ""}",
                color = KtvTextSecondary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(Modifier.height(6.dp))

            if (downloadState != null && !downloadState.isFailed) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    LinearProgressIndicator(
                        progress = { downloadState.progress },
                        modifier = Modifier
                            .weight(1f)
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = KtvNeonCyan,
                        trackColor = Color.White.copy(alpha = 0.14f)
                    )
                    Text("${(downloadState.progress * 100).toInt()}%", fontSize = 10.sp, color = KtvNeonCyan)
                    Icon(
                        Icons.Default.Close,
                        contentDescription = "取消",
                        tint = KtvTextSecondary,
                        modifier = Modifier
                            .size(16.dp)
                            .clickable { onCancelDownload() }
                    )
                }
            } else {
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
                        onClick = onEnqueueAndDownload
                    )
                    if (isDownloaded) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(KtvGreen.copy(alpha = 0.2f))
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text("已缓存", color = KtvGreen, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        SmallPillButton(
                            text = "缓存离线",
                            color = Color(0xFF0284C7),
                            modifier = Modifier.focusRequester(downloadFocusRequester),
                            onFocused = { onButtonFocused(2) },
                            onClick = onDownloadOnly
                        )
                    }
                }
            }
        }
    }
}

fun formatSec(sec: Int): String {
    if (sec <= 0) return "--:--"
    return String.format("%d:%02d", sec / 60, sec % 60)
}
