package com.wildktv.app.ui

import android.app.Activity
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wildktv.app.data.DownloadTaskState
import com.wildktv.app.data.MigrationState
import com.wildktv.app.data.OnlineTrack
import com.wildktv.app.data.OplusOtgState
import com.wildktv.app.data.QueueItemEntity
import com.wildktv.app.data.ScoreRecordEntity
import com.wildktv.app.data.ScoringMode
import com.wildktv.app.data.SearchCategory
import com.wildktv.app.data.SongEntity
import com.wildktv.app.data.StorageTarget
import com.wildktv.app.data.UsbVolumeInfo
import com.wildktv.app.data.VocalMode
import com.wildktv.app.network.BiliAccountInfo
import com.wildktv.app.network.BiliQrSession
import com.wildktv.app.ui.theme.*
import java.text.Collator
import java.util.Locale

// Dynamic palette supporting both Dark ("暗夜黑") and Light ("清爽白") skins
internal val PhoneBgDeep: Color get() = if (isKtvLightTheme) Color(0xFFF3F5FA) else Color(0xFF0B0818)
internal val PhoneHeaderStart: Color get() = if (isKtvLightTheme) Color(0xFFFFFFFF) else Color(0xFF25104D)
internal val PhoneHeaderEnd: Color get() = if (isKtvLightTheme) Color(0xFFEFF6FF) else Color(0xFF0F172A)
internal val PhoneTabBarBg: Color get() = if (isKtvLightTheme) Color(0xFFE2E8F0) else Color(0xFF141029)
internal val PhoneCardBg: Color get() = if (isKtvLightTheme) Color(0xFFFFFFFF) else Color(0xFF16112B)
internal val PhoneInputBg: Color get() = if (isKtvLightTheme) Color(0xFFFFFFFF) else Color(0xFF1A1533)
internal val PhoneCtrlTileBg: Color get() = if (isKtvLightTheme) Color(0xFFFFFFFF) else Color(0xFF1D1738)
internal val PhoneSecBtnBg: Color get() = if (isKtvLightTheme) Color(0xFFE2E8F0) else Color(0xFF241E42)
internal val PhoneSecBtnText: Color get() = if (isKtvLightTheme) Color(0xFF0F172A) else Color(0xFFE2E8F0)
internal val PhonePinkBrush = Brush.horizontalGradient(listOf(Color(0xFFEC4899), Color(0xFF8B5CF6)))
internal val PhoneCyanBrush = Brush.horizontalGradient(listOf(Color(0xFF06B6D4), Color(0xFF3B82F6)))
internal val PhoneBrandBrush = Brush.horizontalGradient(listOf(Color(0xFFE11D74), Color(0xFF0284C7)))

private val SENIOR_HOT_KEYWORDS = listOf(
    "经典老歌", "邓丽君", "经典红歌", "粤语怀旧", "凤凰传奇",
    "刀郎", "周杰伦 晴天", "陈奕迅 十年", "Beyond 海阔天空"
)

private enum class PhoneTab(val label: String) {
    LOCAL("离线曲库"),
    ONLINE("联网搜歌"),
    QUEUE("已点队列"),
    CONTROLS("播控")
}

@Composable
fun PhonePortraitScreen(
    vm: KtvViewModel,
    onImportLocalClick: () -> Unit,
    onRequestMicPermission: () -> Unit,
    onRequestStoragePermission: () -> Unit,
    onRequestEnableOtg: () -> Unit,
    onSetLandscapePlayer: (Boolean) -> Unit
) {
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

    var activeTab by remember { mutableStateOf(PhoneTab.LOCAL) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var manageDeleteMode by remember { mutableStateOf(false) }
    var sortByName by remember { mutableStateOf(false) }
    var pendingDeleteSong by remember { mutableStateOf<SongEntity?>(null) }
    var isLandscapePlayer by remember { mutableStateOf(false) }

    val downloadedIds = remember(offlineSongs) {
        buildSet {
            offlineSongs.forEach { s ->
                add(s.id)
                s.sourceBvid?.takeIf { it.isNotBlank() }?.let { add("bili_$it") }
            }
        }
    }
    val upcomingQueue = remember(queue) { queue.take(5) }
    val showPlayer = isFullScreen && nowPlaying.songId.isNotBlank()

    // Ensure phone returns to portrait whenever leaving the player
    LaunchedEffect(showPlayer, isLandscapePlayer) {
        if (!showPlayer && isLandscapePlayer) {
            isLandscapePlayer = false
        }
        onSetLandscapePlayer(showPlayer && isLandscapePlayer)
    }

    val context = LocalContext.current
    var lastBackPressMs by remember { mutableLongStateOf(0L) }
    BackHandler(enabled = !showPlayer && !showSettingsSheet && pendingDeleteSong == null) {
        if (activeTab != PhoneTab.LOCAL) {
            activeTab = PhoneTab.LOCAL
        } else {
            val now = System.currentTimeMillis()
            if (now - lastBackPressMs <= 2500L) {
                (context as? Activity)?.finish()
            } else {
                lastBackPressMs = now
                vm.showToast("再按一次返回退出星野KTV")
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(PhoneBgDeep)
    ) {
        if (showPlayer) {
            if (isLandscapePlayer) {
                // Fullscreen Landscape MV reuses battle-tested PlayerOverlayScreen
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
                    onExitFullScreen = {
                        isLandscapePlayer = false
                        vm.setFullScreenPlayer(false)
                    },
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
            } else {
                PhonePortraitPlayer(
                    player = vm.player,
                    nowPlaying = nowPlaying,
                    playbackPositionMsFlow = vm.playbackPositionMs,
                    upcomingQueue = upcomingQueue,
                    liveScoringFlow = vm.liveScoring,
                    scoringMode = scoringMode,
                    aiState = aiSeparationState,
                    scoreSummary = scoreSummary,
                    onBackToConsole = { vm.setFullScreenPlayer(false) },
                    onSwitchToLandscape = { isLandscapePlayer = true },
                    onTogglePlayPause = vm::togglePlayPause,
                    onSkip = { vm.playNextFromQueue(showScoreModalIfEligible = true) },
                    onReplay = vm::replayCurrent,
                    onSeek = vm::seekTo,
                    onCycleVocalMode = vm::cycleVocalMode,
                    onTriggerAiSeparate = vm::triggerAiSeparationForCurrent,
                    onToggleLyrics = vm::toggleLyricsOverlay,
                    onAdjustLyricsOffset = vm::adjustLyricsOffset,
                    onManualSearchLyrics = vm::manualFetchLyrics,
                    onDismissScoreNext = vm::dismissScoreAndNext,
                    onDismissScoreReplay = vm::dismissScoreAndReplay
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding()
            ) {
                // Sticky Header aligned with wildktv_remote.html
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Brush.linearGradient(listOf(PhoneHeaderStart, PhoneHeaderEnd)))
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "🎤 星野KTV",
                            style = TextStyle(
                                brush = PhoneBrandBrush,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Black
                            )
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (nowPlaying.songId.isNotBlank()) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(PhonePinkBrush)
                                        .clickable { vm.setFullScreenPlayer(true) }
                                        .padding(horizontal = 12.dp, vertical = 8.dp)
                                ) {
                                    Text(
                                        "正在唱 ▸",
                                        color = Color.White,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(PhoneSecBtnBg)
                                    .clickable { showSettingsSheet = true }
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    "⚙ 设置",
                                    color = PhoneSecBtnText,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    // Now Playing Status Strip
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isKtvLightTheme) Color(0xFFE9EEF6) else Color.White.copy(alpha = 0.07f))
                            .border(1.dp, KtvBorderSubtle, RoundedCornerShape(12.dp))
                            .clickable {
                                if (nowPlaying.songId.isNotBlank()) {
                                    vm.setFullScreenPlayer(true)
                                } else if (offlineSongs.isNotEmpty()) {
                                    vm.playLocalSongNow(offlineSongs.first())
                                } else {
                                    activeTab = PhoneTab.ONLINE
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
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
                                    "当前空闲，点下面歌曲马上开唱！"
                                },
                                color = KtvTextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (nowPlaying.songId.isNotBlank()) {
                            Spacer(Modifier.width(8.dp))
                            val isBacking = nowPlaying.vocalMode == VocalMode.ACCOMPANIMENT
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(KtvNeonCyan.copy(alpha = if (isBacking) 0.28f else 0.14f))
                                    .clickable { vm.cycleVocalMode() }
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = if (isBacking) "纯伴奏" else "原唱",
                                    color = KtvNeonCyan,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                // Segmented 4-Tab Bar (aligned 1:1 with wildktv_remote.html)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 12.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(PhoneTabBarBg)
                        .padding(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PhoneTab.entries.forEach { tab ->
                        val selected = activeTab == tab
                        val suffix = when (tab) {
                            PhoneTab.QUEUE -> if (queue.isNotEmpty()) "(${queue.size})" else ""
                            PhoneTab.ONLINE -> if (activeDownloads.isNotEmpty()) "(${activeDownloads.size})" else ""
                            else -> ""
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .then(
                                    if (selected) Modifier.background(PhonePinkBrush)
                                    else Modifier.background(Color.Transparent)
                                )
                                .clickable { activeTab = tab }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "${tab.label}$suffix",
                                color = if (selected) Color.White else KtvTextSecondary,
                                fontSize = 14.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // Active Tab Panel
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                ) {
                    when (activeTab) {
                        PhoneTab.LOCAL -> PhoneLocalLibraryTab(
                            songs = offlineSongs,
                            filter = localFilter,
                            sortByName = sortByName,
                            manageDeleteMode = manageDeleteMode,
                            activeUsbVolume = activeUsbVolume,
                            usbSongCount = usbSongs.size,
                            oplusOtgState = oplusOtgState,
                            onFilterChange = vm::setLocalFilter,
                            onToggleSort = { sortByName = !sortByName },
                            onPlayNow = vm::playLocalSongNow,
                            onEnqueue = { vm.enqueueSong(it) },
                            onRequestDelete = { pendingDeleteSong = it },
                            onRequestEnableOtg = onRequestEnableOtg,
                            onGoOnline = { activeTab = PhoneTab.ONLINE }
                        )
                        PhoneTab.ONLINE -> PhoneOnlineSearchTab(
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
                            onQueryChange = vm::setSearchQuery,
                            onCategoryChange = vm::setSearchCategory,
                            onSearch = vm::performOnlineSearch,
                            onLoadMore = vm::loadMoreOnlineSearch,
                            onEnqueueAndDownload = {
                                vm.playOrEnqueueOnline(it, playImmediately = false, alsoDownload = true)
                            },
                            onPlayNow = {
                                vm.playOrEnqueueOnline(it, playImmediately = true, alsoDownload = true)
                            },
                            onCancelDownload = vm::cancelDownload
                        )
                        PhoneTab.QUEUE -> PhoneQueueTab(
                            nowPlaying = nowPlaying,
                            queue = queue,
                            topScores = topScores,
                            isLoopEnabled = isLoopEnabled,
                            hasOfflineSongs = offlineSongs.isNotEmpty(),
                            onStartOrOpenPlayer = {
                                if (nowPlaying.songId.isNotBlank()) {
                                    vm.setFullScreenPlayer(true)
                                } else if (queue.isNotEmpty()) {
                                    vm.playNextFromQueue(showScoreModalIfEligible = false)
                                } else {
                                    vm.shuffleOfflineLibraryToQueue()
                                }
                            },
                            onPin = vm::pinQueueItem,
                            onRemove = vm::removeQueueItem,
                            onShuffleOffline = vm::shuffleOfflineLibraryToQueue
                        )
                        PhoneTab.CONTROLS -> PhoneControlsTab(
                            nowPlaying = nowPlaying,
                            onTogglePlayPause = vm::togglePlayPause,
                            onSkip = { vm.playNextFromQueue(showScoreModalIfEligible = false) },
                            onReplay = vm::replayCurrent,
                            onToggleVocalMode = vm::cycleVocalMode,
                            onOpenPlayer = {
                                if (nowPlaying.songId.isNotBlank()) {
                                    vm.setFullScreenPlayer(true)
                                } else if (offlineSongs.isNotEmpty()) {
                                    vm.playLocalSongNow(offlineSongs.first())
                                } else {
                                    vm.showToast("请先在「离线曲库」选一首歌")
                                }
                            },
                            onOpenSettings = { showSettingsSheet = true }
                        )
                    }
                }
            }
        }

        // Settings Bottom Sheet (Skin, USB, QR Server, Scoring, Bilibili Login, Safe Manage-Delete Switch)
        if (showSettingsSheet) {
            PhoneSettingsModal(
                isLightTheme = isLightTheme,
                onSelectLightTheme = vm::setLightTheme,
                manageDeleteMode = manageDeleteMode,
                onToggleManageDelete = {
                    manageDeleteMode = !manageDeleteMode
                    vm.showToast(
                        if (manageDeleteMode) "已开启歌单管理：曲库显示删除按钮"
                        else "已关闭歌单管理：隐藏删除按钮防误删"
                    )
                },
                cacheSizeMb = cacheSizeMb,
                isServerRunning = isServerRunning,
                hostUrls = hostUrls,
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
                onSelectScoringMode = vm::setScoringMode,
                onRequestMicPermission = onRequestMicPermission,
                onSelectStorageTarget = vm::setStorageTarget,
                onRequestStoragePermission = onRequestStoragePermission,
                onRequestEnableOtg = onRequestEnableOtg,
                onRefreshUsb = { vm.refreshUsbStorage(announce = true, forceRescan = true) },
                onMigrateLocalToUsb = vm::migrateLocalSongsToUsb,
                onImportLocalClick = {
                    showSettingsSheet = false
                    onImportLocalClick()
                },
                onStartBiliQrLogin = vm::startBiliQrLogin,
                onCancelBiliQrLogin = vm::cancelBiliQrLogin,
                onLogoutBili = vm::logoutBiliAccount,
                onDismiss = { showSettingsSheet = false }
            )
        }

        // Safe Delete Confirmation Dialog
        pendingDeleteSong?.let { target ->
            AlertDialog(
                onDismissRequest = { pendingDeleteSong = null },
                containerColor = PhoneCardBg,
                title = {
                    Text(
                        "确认删除歌曲？",
                        color = KtvTextPrimary,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    val loc = if (target.isUsbStorage) "U 盘" else "本机"
                    Text(
                        "确定要删除《${target.title}》吗？\n删除后将清理${loc}中该歌曲的视频、伴奏与歌词文件。",
                        color = KtvTextSecondary,
                        fontSize = 15.sp,
                        lineHeight = 22.sp
                    )
                },
                dismissButton = {
                    TextButton(onClick = { pendingDeleteSong = null }) {
                        Text("取消", color = KtvTextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val toDelete = target
                            pendingDeleteSong = null
                            vm.deleteLocalSong(toDelete)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626))
                    ) {
                        Text("确认删除", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                }
            )
        }

        // Floating Toast Banner
        if (toastMessage != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 24.dp, start = 20.dp, end = 20.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(KtvNeonCyan)
                    .padding(horizontal = 20.dp, vertical = 10.dp)
            ) {
                Text(
                    toastMessage.orEmpty(),
                    color = Color(0xFF08101C),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun PhoneLocalLibraryTab(
    songs: List<SongEntity>,
    filter: String,
    sortByName: Boolean,
    manageDeleteMode: Boolean,
    activeUsbVolume: UsbVolumeInfo?,
    usbSongCount: Int,
    oplusOtgState: OplusOtgState,
    onFilterChange: (String) -> Unit,
    onToggleSort: () -> Unit,
    onPlayNow: (SongEntity) -> Unit,
    onEnqueue: (SongEntity) -> Unit,
    onRequestDelete: (SongEntity) -> Unit,
    onRequestEnableOtg: () -> Unit,
    onGoOnline: () -> Unit
) {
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

    Column(modifier = Modifier.fillMaxSize()) {
        // Large Search Bar + Sort Pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = filter,
                onValueChange = onFilterChange,
                modifier = Modifier.weight(1f),
                singleLine = true,
                textStyle = TextStyle(color = KtvTextPrimary, fontSize = 16.sp),
                placeholder = {
                    Text(
                        "搜歌名 / 歌手 / 首字母...",
                        color = KtvTextSecondary,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                trailingIcon = {
                    if (filter.isNotEmpty()) {
                        IconButton(onClick = { onFilterChange("") }) {
                            Icon(Icons.Default.Clear, contentDescription = "清除", tint = KtvTextSecondary)
                        }
                    }
                },
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = KtvNeonCyan,
                    unfocusedBorderColor = KtvBorderSubtle,
                    focusedContainerColor = PhoneInputBg,
                    unfocusedContainerColor = PhoneInputBg
                )
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(PhoneSecBtnBg)
                    .clickable(onClick = onToggleSort)
                    .padding(horizontal = 12.dp, vertical = 16.dp)
            ) {
                Text(
                    text = if (sortByName) "按歌名" else "按时间",
                    color = PhoneSecBtnText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // Only show OTG prompt on OPPO/OnePlus/realme phones when OTG is off and USB not mounted
        if (oplusOtgState.isSupported && !oplusOtgState.isEnabled && activeUsbVolume == null) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(KtvGold.copy(alpha = 0.14f))
                    .border(1.dp, KtvGold.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "插入 U 盘前需开启手机 OTG 连接",
                    color = KtvGold,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(KtvGold)
                        .clickable(onClick = onRequestEnableOtg)
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text("开启OTG", color = Color(0xFF1A1200), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        Text(
            text = if (activeUsbVolume != null && usbSongCount > 0) {
                "共 ${filtered.size} 首（含 U 盘 $usbSongCount 首，插上即唱）"
            } else {
                "已离线缓存 ${filtered.size} 首（没网也能随时唱）"
            },
            color = KtvTextSecondary,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 2.dp)
        )

        Spacer(Modifier.height(8.dp))

        if (filtered.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 48.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = if (songs.isEmpty()) "曲库里还没有歌" else "没找到匹配的歌曲",
                    color = KtvTextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "去「联网搜歌」找一首喜欢的歌缓存下来吧",
                    color = KtvTextSecondary,
                    fontSize = 14.sp
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(PhonePinkBrush)
                        .clickable(onClick = onGoOnline)
                        .padding(horizontal = 24.dp, vertical = 12.dp)
                ) {
                    Text("去联网搜歌", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                items(filtered, key = { it.id }) { song ->
                    val hasBacking = !song.localBackingPath.isNullOrBlank()
                    val tagParts = buildList {
                        add(if (song.artist.isNotBlank()) song.artist else "未知歌手")
                        if (song.isUsbStorage) add("U盘")
                        if (hasBacking) add("纯伴奏")
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(PhoneCardBg)
                            .border(1.dp, KtvBorderSubtle, RoundedCornerShape(14.dp))
                            .clickable { onPlayNow(song) }
                            .padding(horizontal = 14.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = song.title,
                                color = KtvTextPrimary,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = tagParts.joinToString(" · "),
                                color = KtvTextSecondary,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(PhonePinkBrush)
                                    .clickable { onPlayNow(song) }
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                            ) {
                                Text(
                                    "立即唱",
                                    color = Color.White,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(PhoneSecBtnBg)
                                    .clickable { onEnqueue(song) }
                                    .padding(horizontal = 11.dp, vertical = 10.dp)
                            ) {
                                Text(
                                    "+点",
                                    color = PhoneSecBtnText,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            if (manageDeleteMode) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0xFFDC2626))
                                        .clickable { onRequestDelete(song) }
                                        .padding(horizontal = 10.dp, vertical = 10.dp)
                                ) {
                                    Text(
                                        "删",
                                        color = Color.White,
                                        fontSize = 15.sp,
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
}

@Composable
private fun PhoneOnlineSearchTab(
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
    onQueryChange: (String) -> Unit,
    onCategoryChange: (SearchCategory) -> Unit,
    onSearch: (String) -> Unit,
    onLoadMore: () -> Unit,
    onEnqueueAndDownload: (OnlineTrack) -> Unit,
    onPlayNow: (OnlineTrack) -> Unit,
    onCancelDownload: (String) -> Unit
) {
    val keyboardController = LocalSoftwareKeyboardController.current

    Column(modifier = Modifier.fillMaxSize()) {
        // Search Input + Search Button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier.weight(1f),
                singleLine = true,
                textStyle = TextStyle(color = KtvTextPrimary, fontSize = 16.sp),
                placeholder = {
                    Text(
                        "输入歌名或歌手（支持语音输入）",
                        color = KtvTextSecondary,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { onQueryChange("") }) {
                            Icon(Icons.Default.Clear, contentDescription = "清除", tint = KtvTextSecondary)
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        keyboardController?.hide()
                        if (query.isNotBlank()) onSearch(query)
                    }
                ),
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = KtvNeonPink,
                    unfocusedBorderColor = KtvBorderSubtle,
                    focusedContainerColor = PhoneInputBg,
                    unfocusedContainerColor = PhoneInputBg
                )
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (!isSearching && query.isNotBlank()) PhonePinkBrush else Brush.horizontalGradient(listOf(PhoneSecBtnBg, PhoneSecBtnBg)))
                    .clickable(enabled = !isSearching && query.isNotBlank()) {
                        keyboardController?.hide()
                        onSearch(query)
                    }
                    .padding(horizontal = 18.dp, vertical = 16.dp)
            ) {
                Text("搜索", color = if (!isSearching && query.isNotBlank()) Color.White else PhoneSecBtnText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }

        Spacer(Modifier.height(10.dp))

        // 2-Button Category Switcher matching wildktv_remote.html (KTV优先 / 综合全搜)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val isKtv = category != SearchCategory.ALL
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .then(if (isKtv) Modifier.background(PhonePinkBrush) else Modifier.background(PhoneSecBtnBg))
                    .clickable {
                        onCategoryChange(SearchCategory.KTV)
                        if (query.isNotBlank()) onSearch(query)
                    }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("KTV版优先", color = if (isKtv) Color.White else PhoneSecBtnText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .then(if (!isKtv) Modifier.background(PhonePinkBrush) else Modifier.background(PhoneSecBtnBg))
                    .clickable {
                        onCategoryChange(SearchCategory.ALL)
                        if (query.isNotBlank()) onSearch(query)
                    }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("综合全搜", color = if (!isKtv) Color.White else PhoneSecBtnText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }

        Spacer(Modifier.height(10.dp))

        // Senior-Friendly Quick Hot Picks
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SENIOR_HOT_KEYWORDS.forEach { kw ->
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(PhoneSecBtnBg)
                        .clickable {
                            keyboardController?.hide()
                            onQueryChange(kw)
                            onSearch(kw)
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(kw, color = PhoneSecBtnText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        if (!isOnline) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 36.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("当前未联网，可直接唱「离线曲库」中的歌曲", color = KtvGold, fontSize = 15.sp)
            }
        } else if (isSearching && results.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 48.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CircularProgressIndicator(color = KtvNeonPink)
                Text("正在全网搜索 KTV 歌曲...", color = KtvTextSecondary, fontSize = 15.sp)
            }
        } else if (!errorText.isNullOrBlank() && results.isEmpty()) {
            Text(
                text = errorText,
                color = KtvGold,
                fontSize = 15.sp,
                modifier = Modifier.padding(top = 24.dp)
            )
        } else if (results.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 36.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "点上方热门标签，或输入歌名搜歌下载离线唱",
                    color = KtvTextSecondary,
                    fontSize = 15.sp
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                items(results, key = { it.id }) { track ->
                    val isDownloaded = downloadedIds.contains(track.id) || downloadedIds.contains("bili_${track.bvid}")
                    val dlTask = activeDownloads[track.id] ?: activeDownloads["bili_${track.bvid}"]

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(PhoneCardBg)
                            .border(1.dp, KtvBorderSubtle, RoundedCornerShape(14.dp))
                            .clickable { onPlayNow(track) }
                            .padding(horizontal = 14.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = (if (track.isKtvLikely) "[KTV] " else "") + track.cleanTitle,
                                color = KtvTextPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(4.dp))
                            val dur = formatSeconds(track.durationSec)
                            Text(
                                text = "${track.artist} · $dur",
                                color = KtvTextSecondary,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        when {
                            dlTask != null && !dlTask.isFailed -> {
                                val pct = (dlTask.progress * 100).toInt().coerceIn(0, 100)
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0xFFD97706))
                                        .clickable { onCancelDownload(dlTask.songId) }
                                        .padding(horizontal = 12.dp, vertical = 10.dp)
                                ) {
                                    Text("缓存 $pct%", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            isDownloaded -> {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(KtvGreen.copy(alpha = 0.22f))
                                        .clickable { onPlayNow(track) }
                                        .padding(horizontal = 12.dp, vertical = 10.dp)
                                ) {
                                    Text("✓ 去唱", color = KtvGreen, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            else -> {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(PhoneCyanBrush)
                                        .clickable { onEnqueueAndDownload(track) }
                                        .padding(horizontal = 12.dp, vertical = 10.dp)
                                ) {
                                    Text("点歌+存", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }

                if (hasMore) {
                    item(key = "__load_more__") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(PhoneSecBtnBg)
                                .clickable(enabled = !isLoadingMore, onClick = onLoadMore)
                                .padding(vertical = 14.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (isLoadingMore) "正在加载更多..." else "加载更多结果",
                                color = PhoneSecBtnText,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhoneQueueTab(
    nowPlaying: NowPlayingUi,
    queue: List<QueueItemEntity>,
    topScores: List<ScoreRecordEntity>,
    isLoopEnabled: Boolean,
    hasOfflineSongs: Boolean,
    onStartOrOpenPlayer: () -> Unit,
    onPin: (Long) -> Unit,
    onRemove: (Long) -> Unit,
    onShuffleOffline: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        item(key = "__start_play__") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(PhoneCyanBrush)
                    .clickable(onClick = onStartOrOpenPlayer)
                    .padding(vertical = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                val label = when {
                    nowPlaying.songId.isNotBlank() -> "▶ 进入唱歌画面（${nowPlaying.title}）"
                    queue.isNotEmpty() -> "▶ 开始播放已点歌单"
                    else -> "▶ 随机循环唱离线曲库"
                }
                Text(
                    text = label,
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 12.dp)
                )
            }
        }

        if (queue.isEmpty()) {
            item(key = "__empty_queue__") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(PhoneCardBg)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = if (isLoopEnabled) "离线随机循环中 · 随时点歌自动插播" else "已点歌单目前为空",
                        color = if (isLoopEnabled) KtvNeonCyan else KtvTextSecondary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (hasOfflineSongs && !isLoopEnabled) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(PhoneSecBtnBg)
                                .clickable(onClick = onShuffleOffline)
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                        ) {
                            Text("🔀 随机循环离线曲库", color = PhoneSecBtnText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        } else {
            itemsIndexed(queue, key = { _, item -> item.queueId }) { idx, item ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(PhoneCardBg)
                        .border(1.dp, KtvBorderSubtle, RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${idx + 1}. ${item.title}",
                            color = KtvTextPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "${item.artist} · ${item.orderedBy}",
                            color = KtvTextSecondary,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (idx > 0) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(PhoneSecBtnBg)
                                    .clickable { onPin(item.queueId) }
                                    .padding(horizontal = 12.dp, vertical = 9.dp)
                            ) {
                                Text("置顶", color = KtvNeonCyan, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(PhoneSecBtnBg)
                                .clickable { onRemove(item.queueId) }
                                .padding(horizontal = 12.dp, vertical = 9.dp)
                        ) {
                            Text("移除", color = PhoneSecBtnText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        if (topScores.isNotEmpty()) {
            item(key = "__scores_header__") {
                Text(
                    "🏆 歌神高分榜",
                    color = KtvGold,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                )
            }
            itemsIndexed(topScores.take(10), key = { _, r -> r.recordId }) { idx, rec ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(PhoneCardBg)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${idx + 1}. ${rec.songTitle} · ${rec.artist}",
                        color = KtvTextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "${rec.score}分 (${rec.rank})",
                        color = KtvGold,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Black
                    )
                }
            }
        }
    }
}

@Composable
private fun PhoneControlsTab(
    nowPlaying: NowPlayingUi,
    onTogglePlayPause: () -> Unit,
    onSkip: () -> Unit,
    onReplay: () -> Unit,
    onToggleVocalMode: () -> Unit,
    onOpenPlayer: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val isBacking = nowPlaying.vocalMode == VocalMode.ACCOMPANIMENT
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Giant 2x2 Tactile Control Grid aligned with wildktv_remote.html
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            PhoneBigCtrlTile(
                text = if (nowPlaying.isPlaying) "⏸ 暂停播放" else "▶ 继续播放",
                highlighted = false,
                modifier = Modifier.weight(1f),
                onClick = onTogglePlayPause
            )
            PhoneBigCtrlTile(
                text = "⏭ 切下一首",
                highlighted = false,
                modifier = Modifier.weight(1f),
                onClick = onSkip
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            PhoneBigCtrlTile(
                text = "🔁 重唱这首",
                highlighted = false,
                modifier = Modifier.weight(1f),
                onClick = onReplay
            )
            PhoneBigCtrlTile(
                text = if (isBacking) "🎙 当前：纯伴奏" else "🎤 当前：原唱",
                highlighted = isBacking,
                modifier = Modifier.weight(1f),
                onClick = onToggleVocalMode
            )
        }

        // Open Full MV / Giant Lyrics Stage Button
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(PhonePinkBrush)
                .clickable(onClick = onOpenPlayer)
                .padding(vertical = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "📺 打开大字歌词 / MV 演唱画面",
                color = Color.White,
                fontSize = 17.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }

        // Open Settings Button
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(PhoneSecBtnBg)
                .clickable(onClick = onOpenSettings)
                .padding(vertical = 14.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "⚙ U 盘 / 扫码点歌 / 黑白皮肤设置",
                color = PhoneSecBtnText,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
        }

        // Friendly Senior Tip Card
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(PhoneCardBg)
                .border(1.dp, KtvBorderSubtle, RoundedCornerShape(14.dp))
                .padding(14.dp)
        ) {
            Text(
                "💡 唱歌小提示：把手机连上 K 歌音响（蓝牙或音频线），点「纯伴奏」拿起无线话筒就能直接开唱。",
                color = KtvTextSecondary,
                fontSize = 14.sp,
                lineHeight = 21.sp
            )
        }
    }
}

@Composable
private fun PhoneBigCtrlTile(
    text: String,
    highlighted: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (highlighted) KtvNeonCyan.copy(alpha = 0.22f) else PhoneCtrlTileBg
            )
            .border(
                width = 1.dp,
                color = if (highlighted) KtvNeonCyan else KtvBorderSubtle,
                shape = RoundedCornerShape(16.dp)
            )
            .clickable(onClick = onClick)
            .padding(vertical = 26.dp, horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = if (highlighted) KtvNeonCyan else KtvTextPrimary,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun PhoneSettingsModal(
    isLightTheme: Boolean,
    onSelectLightTheme: (Boolean) -> Unit,
    manageDeleteMode: Boolean,
    onToggleManageDelete: () -> Unit,
    cacheSizeMb: Float,
    isServerRunning: Boolean,
    hostUrls: List<String>,
    scoringMode: ScoringMode,
    hasMicPermission: Boolean,
    storageTarget: StorageTarget,
    hasStoragePermission: Boolean,
    activeUsbVolume: UsbVolumeInfo?,
    oplusOtgState: OplusOtgState,
    usbSongCount: Int,
    localSongCount: Int,
    migrationState: MigrationState?,
    biliAccount: BiliAccountInfo,
    biliQrSession: BiliQrSession?,
    biliQrStatus: String,
    generateQr: (String) -> Bitmap?,
    onToggleServer: () -> Unit,
    onRefreshIp: () -> Unit,
    onSelectScoringMode: (ScoringMode) -> Unit,
    onRequestMicPermission: () -> Unit,
    onSelectStorageTarget: (StorageTarget) -> Unit,
    onRequestStoragePermission: () -> Unit,
    onRequestEnableOtg: () -> Unit,
    onRefreshUsb: () -> Unit,
    onMigrateLocalToUsb: () -> Unit,
    onImportLocalClick: () -> Unit,
    onStartBiliQrLogin: () -> Unit,
    onCancelBiliQrLogin: () -> Unit,
    onLogoutBili: () -> Unit,
    onDismiss: () -> Unit
) {
    val primaryUrl = hostUrls.firstOrNull()
    val qrBitmap = remember(primaryUrl) { primaryUrl?.let { generateQr(it)?.asImageBitmap() } }
    val biliQrBitmap = remember(biliQrSession?.qrUrl) {
        biliQrSession?.qrUrl?.let { generateQr(it)?.asImageBitmap() }
    }

    BackHandler(onBack = onDismiss)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.7f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.86f)
                .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .background(PhoneBgDeep)
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .clickable(enabled = false) {}
                .navigationBarsPadding()
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("⚙ 高级设置（子女配置）", color = KtvTextPrimary, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(PhoneSecBtnBg)
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text("关闭", color = PhoneSecBtnText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            }

            Spacer(Modifier.height(12.dp))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 0. Theme Skin Switch (Dark / Light)
                SettingsCard(title = "界面皮肤（黑/白主题）") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .then(if (!isLightTheme) Modifier.background(PhonePinkBrush) else Modifier.background(PhoneSecBtnBg))
                                .clickable { onSelectLightTheme(false) }
                                .padding(vertical = 11.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("🌙 暗夜黑皮肤", color = if (!isLightTheme) Color.White else PhoneSecBtnText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .then(if (isLightTheme) Modifier.background(PhoneCyanBrush) else Modifier.background(PhoneSecBtnBg))
                                .clickable { onSelectLightTheme(true) }
                                .padding(vertical = 11.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("☀ 清爽白皮肤", color = if (isLightTheme) Color.White else PhoneSecBtnText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                // 1. Safe Manage-Delete Switch + Import Local MV
                SettingsCard(title = "歌单管理与本地导入") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("允许删除歌曲", color = KtvTextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            Text("默认关闭，防止老人滑动时误删曲库", color = KtvTextSecondary, fontSize = 12.sp)
                        }
                        Switch(
                            checked = manageDeleteMode,
                            onCheckedChange = { onToggleManageDelete() }
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(PhoneSecBtnBg)
                            .clickable(onClick = onImportLocalClick)
                            .padding(vertical = 11.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("📁 从手机文件导入本地 MV / 音频", color = KtvGold, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                }

                // 2. USB Expansion & Storage Target
                SettingsCard(title = "外接 U 盘与存储位置（本机缓存 ${String.format("%.0f", cacheSizeMb)} MB）") {
                    Text(
                        text = if (activeUsbVolume != null) {
                            "已连接 U 盘：${activeUsbVolume.label}（U 盘歌曲 $usbSongCount 首，本机 $localSongCount 首）"
                        } else {
                            "未检测到 U 盘（本机已缓存 $localSongCount 首）"
                        },
                        color = if (activeUsbVolume != null) KtvGreen else KtvTextSecondary,
                        fontSize = 13.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StorageTarget.entries.forEach { target ->
                            val selected = storageTarget == target
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .then(if (selected) Modifier.background(PhonePinkBrush) else Modifier.background(PhoneSecBtnBg))
                                    .clickable { onSelectStorageTarget(target) }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(target.label, color = if (selected) Color.White else PhoneSecBtnText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(PhoneSecBtnBg)
                                .clickable(onClick = onRefreshUsb)
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("重扫 U 盘", color = PhoneSecBtnText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                        if (!hasStoragePermission) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(KtvGold)
                                    .clickable(onClick = onRequestStoragePermission)
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("授存储权限", color = Color(0xFF1A1200), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                        } else if (oplusOtgState.isSupported && !oplusOtgState.isEnabled) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(KtvGold)
                                    .clickable(onClick = onRequestEnableOtg)
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("开启 OTG", color = Color(0xFF1A1200), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    if (activeUsbVolume != null && localSongCount > 0) {
                        Spacer(Modifier.height(8.dp))
                        val migText = migrationState?.let {
                            "迁移中 ${it.currentIndex}/${it.totalCount}：${it.currentTitle}"
                        } ?: "一键迁移本机 $localSongCount 首歌到 U 盘"
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(PhoneCyanBrush)
                                .clickable(enabled = migrationState == null, onClick = onMigrateLocalToUsb)
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(migText, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                // 3. Multi-Phone QR Ordering Server
                SettingsCard(title = "多人扫码点歌服务") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isServerRunning) primaryUrl ?: "服务运行中" else "点歌服务已关闭",
                            color = if (isServerRunning) KtvNeonCyan else KtvTextSecondary,
                            fontSize = 13.sp,
                            modifier = Modifier.weight(1f)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(PhoneSecBtnBg)
                                    .clickable(onClick = onRefreshIp)
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text("刷新IP", color = PhoneSecBtnText, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isServerRunning) KtvGreen else Color(0xFF64748B))
                                    .clickable(onClick = onToggleServer)
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(if (isServerRunning) "运行中" else "开启", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    if (isServerRunning && qrBitmap != null) {
                        Spacer(Modifier.height(10.dp))
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .size(148.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White)
                                .padding(8.dp)
                        ) {
                            Image(bitmap = qrBitmap, contentDescription = "扫码点歌二维码", modifier = Modifier.fillMaxSize())
                        }
                    }
                }

                // 4. Scoring Mode
                SettingsCard(title = "实时 K 歌评分模式") {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ScoringMode.entries.forEach { mode ->
                            val selected = scoringMode == mode
                            val short = when (mode) {
                                ScoringMode.AMBIENT_MIC -> "户外收音"
                                ScoringMode.LINE_IN -> "内录精准"
                                ScoringMode.OFF -> "关闭评分"
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .then(if (selected) Modifier.background(PhonePinkBrush) else Modifier.background(PhoneSecBtnBg))
                                    .clickable { onSelectScoringMode(mode) }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(short, color = if (selected) Color.White else PhoneSecBtnText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    if (!hasMicPermission && scoringMode != ScoringMode.OFF) {
                        Spacer(Modifier.height(8.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(KtvGold)
                                .clickable(onClick = onRequestMicPermission)
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("授予麦克风权限以开启评分", color = Color(0xFF1A1200), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                // 5. Bilibili Account (1080P)
                SettingsCard(title = "B 站画质解锁（登录支持 1080P）") {
                    if (biliAccount.isLoggedIn) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "已登录：${biliAccount.uname}${if (biliAccount.isVip) " (大会员)" else ""}",
                                color = KtvGreen,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(PhoneSecBtnBg)
                                    .clickable(onClick = onLogoutBili)
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text("退出", color = PhoneSecBtnText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    } else if (biliQrSession != null && biliQrBitmap != null) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(140.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color.White)
                                    .padding(8.dp)
                            ) {
                                Image(bitmap = biliQrBitmap, contentDescription = "B站扫码登录", modifier = Modifier.fillMaxSize())
                            }
                            if (biliQrStatus.isNotBlank()) {
                                Text(biliQrStatus, color = KtvNeonCyan, fontSize = 13.sp)
                            }
                            TextButton(onClick = onCancelBiliQrLogin) {
                                Text("取消扫码", color = KtvTextSecondary)
                            }
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(PhoneSecBtnBg)
                                .clickable(onClick = onStartBiliQrLogin)
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("扫码登录 B 站解锁 1080P 超清", color = KtvNeonCyan, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(PhoneCardBg)
            .border(1.dp, KtvBorderSubtle, RoundedCornerShape(16.dp))
            .padding(14.dp)
    ) {
        Text(title, color = KtvTextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        content()
    }
}

private fun formatSeconds(sec: Int): String {
    val safe = sec.coerceAtLeast(0)
    return String.format("%d:%02d", safe / 60, safe % 60)
}
