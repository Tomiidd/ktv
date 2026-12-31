package com.wildktv.app.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wildktv.app.data.ScoringMode
import com.wildktv.app.ui.theme.*

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun KtvMainScreen(
    vm: KtvViewModel,
    onImportLocalClick: () -> Unit,
    onRequestMicPermission: () -> Unit,
    onRequestStoragePermission: () -> Unit,
    onRequestEnableOtg: () -> Unit
) {
    val selectedTab by vm.selectedTab.collectAsState()
    val isFullScreen by vm.isFullScreenPlayer.collectAsState()
    val isLoopEnabled by vm.isLoopEnabled.collectAsState()
    val shufflePreview by vm.shufflePreview.collectAsState()
    val nowPlaying by vm.nowPlaying.collectAsState()
    val downloadedSongs by vm.downloadedSongs.collectAsState()
    val usbSongs by vm.usbSongs.collectAsState()
    val offlineSongs by vm.offlineSongs.collectAsState()
    val storageTarget by vm.storageTarget.collectAsState()
    val hasStoragePermission by vm.hasStoragePermission.collectAsState()
    val activeUsbVolume by vm.activeUsbVolume.collectAsState()
    val migrationState by vm.migrationState.collectAsState()
    val oplusOtgState by vm.oplusOtgState.collectAsState()
    val biliAccount by vm.biliAccount.collectAsState()
    val biliQrSession by vm.biliQrSession.collectAsState()
    val biliQrStatus by vm.biliQrStatus.collectAsState()
    val queue by vm.queue.collectAsState()
    val topScores by vm.topScores.collectAsState()
    val activeDownloads by vm.activeDownloads.collectAsState()
    val aiSeparationState by vm.aiSeparationState.collectAsState()
    val scoringMode by vm.scoringMode.collectAsState()
    val hasMicPermission by vm.hasMicPermission.collectAsState()
    val searchQuery by vm.searchQuery.collectAsState()
    val searchCategory by vm.searchCategory.collectAsState()
    val searchResults by vm.searchResults.collectAsState()
    val isSearching by vm.isSearching.collectAsState()
    val isLoadingMoreSearch by vm.isLoadingMoreSearch.collectAsState()
    val hasMoreSearch by vm.hasMoreSearch.collectAsState()
    val searchError by vm.searchError.collectAsState()
    val localFilter by vm.localFilter.collectAsState()
    val toastMessage by vm.toastMessage.collectAsState()
    val scoreSummary by vm.scoreSummary.collectAsState()
    val danmakuList by vm.danmakuList.collectAsState()
    val isServerRunning by vm.isServerRunning.collectAsState()
    val hostUrls by vm.hostUrls.collectAsState()
    val isOnline by vm.isOnline.collectAsState()
    val cacheSizeMb by vm.cacheSizeMb.collectAsState()
    val isLightTheme by vm.isLightTheme.collectAsState()

    val downloadedIds = remember(offlineSongs) {
        buildSet {
            offlineSongs.forEach { s ->
                add(s.id)
                s.sourceBvid?.takeIf { it.isNotBlank() }?.let { add("bili_$it") }
            }
        }
    }
    val upcomingQueue = remember(queue) { queue.take(5) }

    val showFullScreenOverlay = isFullScreen && nowPlaying.songId.isNotBlank()
    val localTabFocusRequester = remember { FocusRequester() }
    var wasFullScreen by remember { mutableStateOf(false) }
    var lastPlayedSongId by remember { mutableStateOf<String?>(null) }
    var localFocusRestoreTick by remember { mutableIntStateOf(0) }

    // Remember whichever song is playing so exiting fullscreen returns focus right to its card
    LaunchedEffect(nowPlaying.songId) {
        if (nowPlaying.songId.isNotBlank()) {
            lastPlayedSongId = nowPlaying.songId
        }
    }

    // Whenever exiting fullscreen player (song ended, Back key, or Skip on last song), restore TV focus
    // directly to that song's "立即唱" button in LocalLibraryPane (falling back to the Local tab if unavailable)
    LaunchedEffect(showFullScreenOverlay) {
        if (wasFullScreen && !showFullScreenOverlay) {
            if (selectedTab == KtvTab.LOCAL && !lastPlayedSongId.isNullOrBlank()) {
                localFocusRestoreTick++
            } else {
                kotlinx.coroutines.delay(60)
                runCatching { localTabFocusRequester.requestFocus() }
            }
        }
        wasFullScreen = showFullScreenOverlay
    }

    val context = LocalContext.current
    var lastBackPressMs by remember { mutableLongStateOf(0L) }
    BackHandler(enabled = !showFullScreenOverlay) {
        val now = System.currentTimeMillis()
        if (now - lastBackPressMs <= 2500L) {
            (context as? Activity)?.finish()
        } else {
            lastBackPressMs = now
            vm.showToast("再按一次返回退出到桌面")
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(listOf(KtvBgDeep, KtvBgMid, KtvBgEnd))
            )
    ) {
        // Main Landscape KTV Console Layout (block TV focus from leaking behind fullscreen player)
        Row(
            modifier = Modifier
                .fillMaxSize()
                .focusProperties {
                    if (showFullScreenOverlay) {
                        enter = { FocusRequester.Cancel }
                    }
                }
        ) {
            // Left Navigation Rail
            Column(
                modifier = Modifier
                    .width(90.dp)
                    .fillMaxHeight()
                    .background(KtvRailBg)
                    .border(1.dp, KtvBorderSubtle)
                    .padding(vertical = 6.dp, horizontal = 7.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                // Brand Mark
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Brush.linearGradient(listOf(KtvNeonPink, KtvViolet))),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Mic, contentDescription = null, tint = Color.White, modifier = Modifier.size(19.dp))
                    }
                    Spacer(Modifier.height(2.dp))
                    Text("星野KTV", color = KtvTextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Black)
                    Text("V3 双轨纯伴奏", color = KtvNeonCyan, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                }

                // Navigation Tabs
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    RailTabItem(
                        icon = Icons.Default.LibraryMusic,
                        label = KtvTab.LOCAL.label,
                        selected = selectedTab == KtvTab.LOCAL,
                        badgeCount = offlineSongs.size,
                        modifier = Modifier.focusRequester(localTabFocusRequester),
                        onClick = { vm.selectTab(KtvTab.LOCAL) }
                    )
                    RailTabItem(
                        icon = Icons.Default.CloudDownload,
                        label = KtvTab.ONLINE.label,
                        selected = selectedTab == KtvTab.ONLINE,
                        badgeCount = activeDownloads.size,
                        onClick = { vm.selectTab(KtvTab.ONLINE) }
                    )
                    RailTabItem(
                        icon = Icons.Default.QueueMusic,
                        label = KtvTab.QUEUE.label,
                        selected = selectedTab == KtvTab.QUEUE,
                        badgeCount = queue.size,
                        onClick = { vm.selectTab(KtvTab.QUEUE) }
                    )
                    RailTabItem(
                        icon = Icons.Default.QrCode2,
                        label = KtvTab.HOTSPOT.label,
                        selected = selectedTab == KtvTab.HOTSPOT,
                        badgeCount = 0,
                        onClick = { vm.selectTab(KtvTab.HOTSPOT) }
                    )
                }

                // Fullscreen MV Jump Button
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (nowPlaying.songId.isNotBlank()) {
                                Brush.horizontalGradient(listOf(KtvNeonPink, Color(0xFFFF6B35)))
                            } else {
                                Brush.horizontalGradient(listOf(KtvSurfaceElevated, KtvSurfaceElevated))
                            }
                        )
                        .tvFocusable(
                            shape = RoundedCornerShape(10.dp),
                            onClick = {
                                if (nowPlaying.songId.isNotBlank()) vm.setFullScreenPlayer(true)
                                else vm.showToast("请先点一首歌开始演唱")
                            }
                        )
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        val mvFg = if (nowPlaying.songId.isNotBlank()) Color.White else KtvTextPrimary
                        Icon(Icons.Default.LiveTv, contentDescription = null, tint = mvFg, modifier = Modifier.size(18.dp))
                        Text("全屏MV", color = mvFg, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            // Right Area: Top Mini-Player Status Bar + Tab Content
            Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                // Top Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .background(KtvTopBarBg)
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    // Left: Mini Now Playing Strip
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(KtvSurfaceElevated)
                            .tvFocusable(
                                shape = RoundedCornerShape(12.dp),
                                focusedScale = 1.01f,
                                onClick = {
                                    if (nowPlaying.songId.isNotBlank()) vm.setFullScreenPlayer(true)
                                }
                            )
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            if (nowPlaying.isPlaying) Icons.Default.GraphicEq else Icons.Default.MusicNote,
                            contentDescription = null,
                            tint = if (nowPlaying.isPlaying) KtvNeonPink else KtvTextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = if (nowPlaying.songId.isNotBlank()) {
                                "正在唱：${nowPlaying.title} - ${nowPlaying.artist}"
                            } else {
                                "当前空闲 · 联网搜歌下载或打开「离线曲库」点歌"
                            },
                            color = KtvTextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (nowPlaying.songId.isNotBlank()) {
                            SmallPillButton(nowPlaying.vocalMode.shortLabel, KtvNeonCyan.copy(alpha = 0.85f)) {
                                vm.cycleVocalMode()
                            }
                            TvFocusIconButton(onClick = { vm.togglePlayPause() }, size = 28.dp) {
                                Icon(
                                    if (nowPlaying.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = "播放暂停",
                                    tint = KtvTextPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            TvFocusIconButton(onClick = { vm.playNextFromQueue(false) }, size = 28.dp) {
                                Icon(
                                    Icons.Default.SkipNext,
                                    contentDescription = "切歌",
                                    tint = KtvTextPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    Spacer(Modifier.width(12.dp))

                    // Right: Online/Offline Status Pill
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (isOnline) KtvGreen.copy(alpha = 0.18f) else KtvGold.copy(alpha = 0.2f))
                            .border(
                                1.dp,
                                if (isOnline) KtvGreen.copy(alpha = 0.6f) else KtvGold.copy(alpha = 0.6f),
                                RoundedCornerShape(18.dp)
                            )
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (isOnline) KtvGreen else KtvGold)
                        )
                        Text(
                            if (isOnline) "联网可下载" else "离线畅唱模式",
                            color = if (isOnline) KtvGreen else KtvGold,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                // Active Tab Body
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when (selectedTab) {
                        KtvTab.LOCAL -> LocalLibraryPane(
                            songs = offlineSongs,
                            filter = localFilter,
                            cacheSizeMb = cacheSizeMb,
                            aiState = aiSeparationState,
                            activeUsbVolume = activeUsbVolume,
                            usbSongCount = usbSongs.size,
                            hasStoragePermission = hasStoragePermission,
                            oplusOtgState = oplusOtgState,
                            isFullScreenOverlay = showFullScreenOverlay,
                            focusRestoreSongId = lastPlayedSongId,
                            focusRestoreTick = localFocusRestoreTick,
                            onFocusRestoreFallback = { runCatching { localTabFocusRequester.requestFocus() } },
                            onFilterChange = vm::setLocalFilter,
                            onPlayNow = { song ->
                                lastPlayedSongId = song.id
                                vm.playLocalSongNow(song)
                            },
                            onEnqueue = { vm.enqueueSong(it) },
                            onAiSeparate = vm::triggerAiSeparation,
                            onDelete = vm::deleteLocalSong,
                            onImportLocalClick = onImportLocalClick,
                            onRequestStoragePermission = onRequestStoragePermission,
                            onRequestEnableOtg = onRequestEnableOtg,
                            onGoToOnline = { vm.selectTab(KtvTab.ONLINE) }
                        )
                        KtvTab.ONLINE -> OnlineSearchPane(
                            query = searchQuery,
                            category = searchCategory,
                            results = searchResults,
                            isSearching = isSearching,
                            isLoadingMore = isLoadingMoreSearch,
                            hasMore = hasMoreSearch,
                            errorText = searchError,
                            isOnline = isOnline,
                            downloadedIds = downloadedIds,
                            activeDownloads = activeDownloads,
                            storageTarget = storageTarget,
                            activeUsbVolume = activeUsbVolume,
                            isFullScreenOverlay = showFullScreenOverlay,
                            onQueryChange = vm::setSearchQuery,
                            onCategoryChange = vm::setSearchCategory,
                            onSearch = vm::performOnlineSearch,
                            onLoadMore = vm::loadMoreOnlineSearch,
                            onPlayNow = { vm.playOrEnqueueOnline(it, playImmediately = true, alsoDownload = false) },
                            onEnqueueAndDownload = { vm.playOrEnqueueOnline(it, playImmediately = false, alsoDownload = true) },
                            onDownloadOnly = { vm.downloadTrack(it, autoEnqueue = false) },
                            onCancelDownload = vm::cancelDownload
                        )
                        KtvTab.QUEUE -> QueueAndHistoryPane(
                            queue = queue,
                            topScores = topScores,
                            isLoopEnabled = isLoopEnabled,
                            onPin = vm::pinQueueItem,
                            onRemove = vm::removeQueueItem,
                            onClearQueue = vm::clearQueue,
                            onSkipNext = { vm.playNextFromQueue(showScoreModalIfEligible = false) },
                            onShuffleOffline = vm::shuffleOfflineLibraryToQueue
                        )
                        KtvTab.HOTSPOT -> HotspotQrPane(
                            isServerRunning = isServerRunning,
                            hostUrls = hostUrls,
                            isLightTheme = isLightTheme,
                            scoringMode = scoringMode,
                            hasMicPermission = hasMicPermission,
                            storageTarget = storageTarget,
                            hasStoragePermission = hasStoragePermission,
                            activeUsbVolume = activeUsbVolume,
                            oplusOtgState = oplusOtgState,
                            usbSongCount = usbSongs.size,
                            localSongCount = downloadedSongs.size,
                            migrationState = migrationState,
                            biliAccount = biliAccount,
                            biliQrSession = biliQrSession,
                            biliQrStatus = biliQrStatus,
                            generateQr = vm::generateQr,
                            onToggleServer = vm::toggleHttpServer,
                            onRefreshIp = vm::refreshHostIps,
                            onSelectLightTheme = vm::setLightTheme,
                            onSelectScoringMode = vm::setScoringMode,
                            onRequestMicPermission = onRequestMicPermission,
                            onSelectStorageTarget = vm::setStorageTarget,
                            onRequestStoragePermission = onRequestStoragePermission,
                            onRequestEnableOtg = onRequestEnableOtg,
                            onRefreshUsb = { vm.refreshUsbStorage(announce = true, forceRescan = true) },
                            onMigrateLocalToUsb = vm::migrateLocalSongsToUsb,
                            onStartBiliQrLogin = vm::startBiliQrLogin,
                            onCancelBiliQrLogin = vm::cancelBiliQrLogin,
                            onLogoutBili = vm::logoutBiliAccount
                        )
                    }
                }
            }
        }

        // Fullscreen MV Stage Overlay (keeps ExoPlayer surface smooth when singing)
        if (showFullScreenOverlay) {
            PlayerOverlayScreen(
                player = vm.player,
                nowPlaying = nowPlaying,
                playbackPositionMsFlow = vm.playbackPositionMs,
                upcomingQueue = upcomingQueue,
                shufflePreview = shufflePreview,
                isLoopEnabled = isLoopEnabled,
                liveScoringFlow = vm.liveScoring,
                scoringMode = scoringMode,
                aiState = aiSeparationState,
                danmakuList = danmakuList,
                scoreSummary = scoreSummary,
                qrUrl = if (isServerRunning) hostUrls.firstOrNull() else null,
                generateQr = vm::generateQr,
                onExitFullScreen = { vm.setFullScreenPlayer(false) },
                onTogglePlayPause = vm::togglePlayPause,
                onSkip = { vm.playNextFromQueue(showScoreModalIfEligible = true) },
                onReplay = vm::replayCurrent,
                onSeek = vm::seekTo,
                onCycleVocalMode = vm::cycleVocalMode,
                onTriggerAiSeparate = vm::triggerAiSeparationForCurrent,
                onToggleLyrics = vm::toggleLyricsOverlay,
                onAdjustLyricsOffset = vm::adjustLyricsOffset,
                onManualSearchLyrics = vm::manualFetchLyrics,
                onCycleScoringMode = {
                    val all = ScoringMode.entries
                    vm.setScoringMode(all[(scoringMode.ordinal + 1) % all.size])
                },
                onDismissScoreNext = vm::dismissScoreAndNext,
                onDismissScoreReplay = vm::dismissScoreAndReplay
            )
        }

        // Floating Toast Banner
        if (toastMessage != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 14.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(KtvToastBg)
                    .border(1.dp, KtvNeonCyan.copy(alpha = 0.7f), RoundedCornerShape(24.dp))
                    .padding(horizontal = 18.dp, vertical = 8.dp)
            ) {
                Text(
                    toastMessage.orEmpty(),
                    color = if (isKtvLightTheme) Color.White else KtvNeonCyan,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun RailTabItem(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    badgeCount: Int,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .tvFocusable(
                shape = RoundedCornerShape(12.dp),
                onClick = onClick
            )
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) KtvNeonPink.copy(alpha = 0.22f) else Color.Transparent)
            .border(
                1.dp,
                if (selected) KtvNeonPink.copy(alpha = 0.8f) else Color.Transparent,
                RoundedCornerShape(12.dp)
            )
            .padding(vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box {
                Icon(
                    icon,
                    contentDescription = label,
                    tint = if (selected) KtvNeonPink else KtvTextSecondary,
                    modifier = Modifier.size(18.dp)
                )
                if (badgeCount > 0) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 8.dp, y = (-4).dp)
                            .clip(CircleShape)
                            .background(KtvNeonCyan)
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    ) {
                        Text(
                            if (badgeCount > 99) "99+" else "$badgeCount",
                            color = if (isKtvLightTheme) Color.White else Color(0xFF04121D),
                            fontSize = 8.sp,
                            fontWeight = FontWeight.Black
                        )
                    }
                }
            }
            Spacer(Modifier.height(3.dp))
            Text(
                label,
                color = if (selected) KtvTextPrimary else KtvTextSecondary,
                fontSize = 10.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
            )
        }
    }
}
