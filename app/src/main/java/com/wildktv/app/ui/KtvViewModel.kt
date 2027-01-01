package com.wildktv.app.ui

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.provider.OpenableColumns
import androidx.annotation.OptIn
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.avi.AviExtractor
import com.wildktv.app.WildKtvApp
import com.wildktv.app.audio.LiveScoringState
import com.wildktv.app.audio.LyricLine
import com.wildktv.app.audio.LyricsParser
import com.wildktv.app.data.AiSeparationState
import com.wildktv.app.data.DanmakuMessage
import com.wildktv.app.data.DownloadTaskState
import com.wildktv.app.data.MigrationState
import com.wildktv.app.data.OnlineTrack
import com.wildktv.app.data.OplusOtgState
import com.wildktv.app.data.PinyinHelper
import com.wildktv.app.data.PortableLibraryHelper
import com.wildktv.app.data.QueueItemEntity
import com.wildktv.app.data.ScoreRecordEntity
import com.wildktv.app.data.ScoreSummary
import com.wildktv.app.data.ScoringMode
import com.wildktv.app.data.SearchCategory
import com.wildktv.app.data.SongEntity
import com.wildktv.app.data.StorageTarget
import com.wildktv.app.data.UsbVolumeInfo
import com.wildktv.app.data.VocalMode
import com.wildktv.app.network.BiliAccountInfo
import com.wildktv.app.network.BiliQrSession
import com.wildktv.app.network.BilibiliApi
import com.wildktv.app.server.KtvHttpServer
import com.wildktv.app.server.KtvRemoteBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import kotlin.math.pow

enum class KtvTab(val label: String) {
    LOCAL("离线曲库"),
    ONLINE("联网下载"),
    QUEUE("已点/排行"),
    HOTSPOT("扫码/设置")
}

data class NowPlayingUi(
    val songId: String = "",
    val title: String = "",
    val artist: String = "",
    val isOfflineFile: Boolean = false,
    val isAudioOnly: Boolean = false,
    val hasAiBacking: Boolean = false,
    val isPlaying: Boolean = false,
    val isLoading: Boolean = false,
    val durationMs: Long = 0L,
    val vocalMode: VocalMode = VocalMode.ORIGINAL,
    val keyShift: Int = 0,               // -4 .. +4 semitones
    val lyricsOffsetMs: Long = 0L,
    val lyrics: List<LyricLine> = emptyList(),
    val showLyricsOverlay: Boolean = false
)

@OptIn(UnstableApi::class)
class KtvViewModel(application: Application) : AndroidViewModel(application), KtvRemoteBridge {

    private val app = application as WildKtvApp
    private val dao = app.database.ktvDao()
    private val bilibiliApi = app.bilibiliApi
    private val lyricsApi = app.lyricsApi
    private val downloader = app.downloader
    private val backingMatcher = app.backingMatcher
    private val scoringEngine = app.scoringEngine
    private val usbStorageManager = app.usbStorageManager

    val player: ExoPlayer
    private val mediaSourceFactory: DefaultMediaSourceFactory

    private val httpServer = KtvHttpServer(this, 18899)

    // --- Flows from Room, USB Expansion Library & Downloader ---
    val downloadedSongs: StateFlow<List<SongEntity>> = dao.observeDownloadedSongs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val usbSongs: StateFlow<List<SongEntity>> = usbStorageManager.usbSongs

    val offlineSongs: StateFlow<List<SongEntity>> = combine(downloadedSongs, usbSongs) { local, usb ->
        PortableLibraryHelper.mergeWithoutDuplicates(local, usb)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val storageTarget: StateFlow<StorageTarget> = usbStorageManager.storageTarget
    val hasStoragePermission: StateFlow<Boolean> = usbStorageManager.hasStoragePermission
    val activeUsbVolume: StateFlow<UsbVolumeInfo?> = usbStorageManager.activeUsbVolume
    val migrationState: StateFlow<MigrationState?> = usbStorageManager.migrationState
    val oplusOtgState: StateFlow<OplusOtgState> = usbStorageManager.oplusOtgState

    private var usbBurstScanJob: Job? = null
    private var otgKeepAliveJob: Job? = null
    private var isAppInForeground: Boolean = false

    val biliAccount: StateFlow<BiliAccountInfo> = bilibiliApi.accountState

    private val _biliQrSession = MutableStateFlow<BiliQrSession?>(null)
    val biliQrSession: StateFlow<BiliQrSession?> = _biliQrSession.asStateFlow()

    private val _biliQrStatus = MutableStateFlow("")
    val biliQrStatus: StateFlow<String> = _biliQrStatus.asStateFlow()

    private var biliQrPollJob: Job? = null

    val queue: StateFlow<List<QueueItemEntity>> = dao.observeQueue()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val topScores: StateFlow<List<ScoreRecordEntity>> = dao.observeTopScores()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeDownloads: StateFlow<Map<String, DownloadTaskState>> = downloader.activeTasks

    val aiSeparationState: StateFlow<AiSeparationState?> = backingMatcher.state

    val liveScoring: StateFlow<LiveScoringState> = scoringEngine.state

    // --- UI States ---
    private val _selectedTab = MutableStateFlow(KtvTab.LOCAL)
    val selectedTab: StateFlow<KtvTab> = _selectedTab.asStateFlow()

    private val _isFullScreenPlayer = MutableStateFlow(false)
    val isFullScreenPlayer: StateFlow<Boolean> = _isFullScreenPlayer.asStateFlow()

    private val _isLoopEnabled = MutableStateFlow(false)
    val isLoopEnabled: StateFlow<Boolean> = _isLoopEnabled.asStateFlow()

    // Hidden shuffle bag for Offline Shuffle-Loop so the user's ordered queue stays completely clean
    private val shuffleBag = ArrayDeque<SongEntity>()
    private val _shufflePreview = MutableStateFlow<List<SongEntity>>(emptyList())
    val shufflePreview: StateFlow<List<SongEntity>> = _shufflePreview.asStateFlow()

    private val _nowPlaying = MutableStateFlow(NowPlayingUi())
    val nowPlaying: StateFlow<NowPlayingUi> = _nowPlaying.asStateFlow()

    // Isolated 10Hz playback clock so only progress bar & active lyrics recompose during playback
    private val _playbackPositionMs = MutableStateFlow(0L)
    val playbackPositionMs: StateFlow<Long> = _playbackPositionMs.asStateFlow()

    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private val prefs = application.getSharedPreferences("wildktv_prefs", Context.MODE_PRIVATE)

    private val _isLightTheme = MutableStateFlow(prefs.getBoolean("is_light_theme", false))
    val isLightTheme: StateFlow<Boolean> = _isLightTheme.asStateFlow()

    private val _scoringMode = MutableStateFlow(
        runCatching {
            val saved = prefs.getString("scoring_mode", null)
            if (saved != null) ScoringMode.valueOf(saved) else ScoringMode.OFF
        }.getOrDefault(ScoringMode.OFF)
    )
    val scoringMode: StateFlow<ScoringMode> = _scoringMode.asStateFlow()

    private val _hasMicPermission = MutableStateFlow(false)
    val hasMicPermission: StateFlow<Boolean> = _hasMicPermission.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchCategory = MutableStateFlow(SearchCategory.KTV)
    val searchCategory: StateFlow<SearchCategory> = _searchCategory.asStateFlow()

    private val _searchResults = MutableStateFlow<List<OnlineTrack>>(emptyList())
    val searchResults: StateFlow<List<OnlineTrack>> = _searchResults.asStateFlow()

    private val _isSearching = MutableStateFlow(false)
    val isSearching: StateFlow<Boolean> = _isSearching.asStateFlow()

    private val _isLoadingMoreSearch = MutableStateFlow(false)
    val isLoadingMoreSearch: StateFlow<Boolean> = _isLoadingMoreSearch.asStateFlow()

    private val _hasMoreSearch = MutableStateFlow(false)
    val hasMoreSearch: StateFlow<Boolean> = _hasMoreSearch.asStateFlow()

    private var currentSearchPage = 1

    private val _searchError = MutableStateFlow<String?>(null)
    val searchError: StateFlow<String?> = _searchError.asStateFlow()

    private val _localFilter = MutableStateFlow("")
    val localFilter: StateFlow<String> = _localFilter.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private val _scoreSummary = MutableStateFlow<ScoreSummary?>(null)
    val scoreSummary: StateFlow<ScoreSummary?> = _scoreSummary.asStateFlow()

    private val _danmakuList = MutableStateFlow<List<DanmakuMessage>>(emptyList())
    val danmakuList: StateFlow<List<DanmakuMessage>> = _danmakuList.asStateFlow()

    private val _isServerRunning = MutableStateFlow(false)
    val isServerRunning: StateFlow<Boolean> = _isServerRunning.asStateFlow()

    private val _hostUrls = MutableStateFlow<List<String>>(emptyList())
    val hostUrls: StateFlow<List<String>> = _hostUrls.asStateFlow()

    private val _isOnline = MutableStateFlow(true)
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val _cacheSizeMb = MutableStateFlow(0f)
    val cacheSizeMb: StateFlow<Float> = _cacheSizeMb.asStateFlow()

    private var currentSongEntity: SongEntity? = null
    private var currentQueueId: Long? = null

    init {
        val okHttpFactory = OkHttpDataSource.Factory(bilibiliApi.okHttpClient)
            .setDefaultRequestProperties(
                mapOf(
                    "User-Agent" to BilibiliApi.USER_AGENT,
                    "Referer" to BilibiliApi.REFERER
                )
            )
        val dataSourceFactory = DefaultDataSource.Factory(application, okHttpFactory)
        val defaultExtractorsFactory = DefaultExtractorsFactory()
        val safeExtractorsFactory = object : ExtractorsFactory {
            override fun createExtractors(): Array<Extractor> =
                prioritizeAviExtractor(defaultExtractorsFactory.createExtractors())

            override fun createExtractors(
                uri: Uri,
                responseHeaders: MutableMap<String, MutableList<String>>
            ): Array<Extractor> =
                prioritizeAviExtractor(defaultExtractorsFactory.createExtractors(uri, responseHeaders))

            private fun prioritizeAviExtractor(extractors: Array<Extractor>): Array<Extractor> {
                // AviExtractor only matches the strict 12-byte "RIFF....AVI " signature (zero false positives).
                // Placing it ahead of Mp3Extractor ensures KTV USB AVI files bulk-renamed to .mp4
                // are properly demuxed with video+audio instead of being hijacked by Mp3Extractor.
                val avi = extractors.filterIsInstance<AviExtractor>()
                if (avi.isEmpty()) return extractors
                val others = extractors.filterNot { it is AviExtractor }
                return (avi + others).toTypedArray()
            }
        }
        mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory, safeExtractorsFactory)

        val renderersFactory = object : DefaultRenderersFactory(application) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setAudioProcessors(arrayOf(app.audioProcessor))
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .build()
            }
        }.setEnableDecoderFallback(true)

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                15_000, // minBufferMs (leaner RAM on 32-bit TV vs 50s default)
                30_000, // maxBufferMs
                1_000,  // bufferForPlaybackMs (faster song start)
                2_000   // bufferForPlaybackAfterRebufferMs
            )
            .build()

        player = ExoPlayer.Builder(application, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .build()

        player.addListener(object : Player.Listener {
            override fun onTracksChanged(tracks: Tracks) {
                applyVocalTrackSelection(_nowPlaying.value.vocalMode)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _nowPlaying.update { it.copy(isPlaying = isPlaying) }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> _nowPlaying.update { it.copy(isLoading = true) }
                    Player.STATE_READY -> {
                        _nowPlaying.update {
                            it.copy(
                                isLoading = false,
                                durationMs = player.duration.coerceAtLeast(0L)
                            )
                        }
                    }
                    Player.STATE_ENDED -> {
                        onSongFinishedNaturally()
                    }
                    else -> Unit
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                _nowPlaying.update { it.copy(isLoading = false, isPlaying = false) }
                showToast("播放出错：${error.errorCodeName}，请检查网络或尝试缓存到本地")
            }
        })

        // Start hotspot HTTP server & startup scans asynchronously off the Main Thread
        // (USB scan is triggered cleanly by MainActivity.onResume() to avoid duplicate startup scans)
        startHttpServer()
        recoverOrphanedLocalSongs()
        refreshCacheSize()
        refreshNetworkStatus()
        registerNetworkCallback()
        viewModelScope.launch { bilibiliApi.refreshAccountProfile() }

        // High-frequency playback + lyrics + scoring heartbeat (100ms)
        // Updates isolated _playbackPositionMs so the rest of the UI stays at 0Hz recomposition!
        viewModelScope.launch {
            while (isActive) {
                if (player.isPlaying) {
                    val pos = player.currentPosition.coerceAtLeast(0L)
                    val dur = player.duration.coerceAtLeast(0L)
                    _playbackPositionMs.value = pos
                    val np = _nowPlaying.value
                    if (dur > 0L && dur != np.durationMs) {
                        _nowPlaying.update { it.copy(durationMs = dur) }
                    }

                    // Feed lyric context to scoring engine (O(log N) binary search)
                    if (_scoringMode.value != ScoringMode.OFF) {
                        val adjPos = pos + np.lyricsOffsetMs
                        if (np.lyrics.isNotEmpty()) {
                            val activeIdx = LyricsParser.findActiveLineIndex(np.lyrics, adjPos)
                            val activeLine = np.lyrics.getOrNull(activeIdx)
                            val inPhrase = activeLine != null && adjPos in activeLine.startMs..activeLine.endMs
                            scoringEngine.updateLyricContext(inPhrase, activeIdx)
                        } else {
                            // Even for baked-in KTV videos without separate LRC, assume active singing after 10s intro
                            val inSong = pos > 10_000L && (dur == 0L || pos < dur - 8_000L)
                            scoringEngine.updateLyricContext(inSong, (pos / 6000L).toInt())
                        }
                    }
                }
                // Prune old danmaku (> 9s) only when non-empty
                val currentDanmaku = _danmakuList.value
                if (currentDanmaku.isNotEmpty()) {
                    val now = System.currentTimeMillis()
                    if (currentDanmaku.any { now - it.createdAt > 9000L }) {
                        _danmakuList.update { list -> list.filter { now - it.createdAt <= 9000L } }
                    }
                }
                delay(100)
            }
        }
    }

    fun selectTab(tab: KtvTab) {
        _selectedTab.value = tab
        if (tab == KtvTab.HOTSPOT) refreshHostIps()
    }

    fun setFullScreenPlayer(full: Boolean) {
        _isFullScreenPlayer.value = full
    }

    fun updateMicPermission(granted: Boolean) {
        _hasMicPermission.value = granted
    }

    // --- Bilibili Optional QR Login (Unlocks 1080P HD) ---
    fun startBiliQrLogin() {
        biliQrPollJob?.cancel()
        _biliQrSession.value = null
        _biliQrStatus.value = "正在向 B 站请求登录二维码..."
        biliQrPollJob = viewModelScope.launch {
            val session = bilibiliApi.generateLoginQr()
            if (session == null) {
                _biliQrStatus.value = "获取二维码失败，请检查网络连接后重试"
                return@launch
            }
            _biliQrSession.value = session
            _biliQrStatus.value = "请打开手机「哔哩哔哩」App 扫一扫上方二维码"

            while (isActive) {
                delay(2000)
                val poll = bilibiliApi.pollLoginQr(session.qrKey)
                _biliQrStatus.value = poll.message
                if (poll.code == 0) {
                    val name = poll.account?.uname?.ifBlank { "B站用户" } ?: "B站用户"
                    showToast("B 站登录成功（$name）！已解锁 1080P 超清画质")
                    delay(800)
                    _biliQrSession.value = null
                    _biliQrStatus.value = ""
                    break
                } else if (poll.code == 86038) {
                    // Expired - wait for user to tap refresh
                    break
                }
            }
        }
    }

    fun cancelBiliQrLogin() {
        biliQrPollJob?.cancel()
        biliQrPollJob = null
        _biliQrSession.value = null
        _biliQrStatus.value = ""
    }

    fun logoutBiliAccount() {
        bilibiliApi.logout()
        showToast("已退出 B 站账号，将使用免登录 720P 画质")
    }

    // --- External USB Expansion Library & Storage Target ---
    fun buildStoragePermissionIntent() = usbStorageManager.buildPermissionSettingsIntent()
    fun buildOtgSettingsIntent() = usbStorageManager.buildOtgSettingsIntent()

    fun setStorageTarget(target: StorageTarget) {
        usbStorageManager.setStorageTarget(target)
        if (target == StorageTarget.USB) {
            when {
                !usbStorageManager.checkStoragePermission() ->
                    showToast("已切到「存 U 盘」，请先点击上方授予 U 盘读写权限")
                activeUsbVolume.value == null ->
                    showToast("已切到「存 U 盘」，下载前请插上 U 盘")
                else ->
                    showToast("已切换：后续新下载将直接保存到 U 盘 WildKTV/")
            }
        } else {
            showToast("已切换：后续新下载将保存到本机存储")
        }
    }

    /**
     * Called from MainActivity.onResume().
     * Handles BOTH user orders seamlessly with minimal overhead:
     * 1. U-drive plugged in BEFORE opening app: fast-path scan (<1ms if unchanged), auto-enables OTG
     *    if permitted, and runs a bounded burst rescan to catch drives still mounting.
     * 2. App opened BEFORE plugging in U-drive: enables OTG upfront and keeps ColorOS/realme's
     *    10-minute OTG auto-off timer refreshed passively every 8 minutes while foregrounded.
     */
    fun onAppForegrounded() {
        isAppInForeground = true
        viewModelScope.launch {
            val currentVol = refreshUsbStorageInternal(announce = false, forceRescan = false)
            if (currentVol != null) {
                usbBurstScanJob?.cancel()
                usbBurstScanJob = null
                otgKeepAliveJob?.cancel()
                otgKeepAliveJob = null
                return@launch
            }
            if (usbStorageManager.supportsOplusOtgSwitch) {
                val state = usbStorageManager.tryEnableOplusOtg(refreshTimerIfAlreadyOn = false)
                if (state.isEnabled) {
                    scheduleUsbRescanDelayed(announce = false)
                    startOtgKeepAliveIfNeeded()
                }
            }
        }
    }

    /**
     * Called from MainActivity.onStop(). Immediately stops OTG keepalive & burst scans so background
     * CPU/battery overhead is strictly zero, then pauses media playback.
     */
    fun onAppBackgrounded() {
        isAppInForeground = false
        usbBurstScanJob?.cancel()
        usbBurstScanJob = null
        otgKeepAliveJob?.cancel()
        otgKeepAliveJob = null
        pauseForBackground()
    }

    fun onReturnedFromOtgSettings() {
        viewModelScope.launch {
            val otg = withContext(Dispatchers.IO) { usbStorageManager.refreshOplusOtgState() }
            val vol = refreshUsbStorageInternal(announce = true, forceRescan = true)
            if (vol == null && otg.isEnabled) {
                scheduleUsbRescanDelayed(announce = true)
                startOtgKeepAliveIfNeeded()
            }
        }
    }

    fun requestEnableOtg(onOpenSettingsFallback: () -> Unit) {
        viewModelScope.launch {
            val state = usbStorageManager.tryEnableOplusOtg(refreshTimerIfAlreadyOn = false)
            if (state.isEnabled) {
                showToast("OTG 已开启，正在检测外接 U 盘...")
                val vol = refreshUsbStorageInternal(announce = true, forceRescan = true)
                if (vol == null) {
                    scheduleUsbRescanDelayed(announce = true)
                    startOtgKeepAliveIfNeeded()
                }
            } else {
                showToast("请在系统设置中搜索并打开「OTG 连接」，返回后将自动识别 U 盘")
                onOpenSettingsFallback()
            }
        }
    }

    fun onUsbVolumeMounted() {
        usbBurstScanJob?.cancel()
        usbBurstScanJob = null
        otgKeepAliveJob?.cancel()
        otgKeepAliveJob = null
        refreshUsbStorage(announce = true, forceRescan = true)
    }

    fun onUsbVolumeUnmounted() {
        viewModelScope.launch {
            refreshUsbStorageInternal(announce = false, forceRescan = true)
            if (isAppInForeground && activeUsbVolume.value == null && usbStorageManager.supportsOplusOtgSwitch) {
                startOtgKeepAliveIfNeeded()
            }
        }
    }

    private fun startOtgKeepAliveIfNeeded() {
        if (!isAppInForeground ||
            !usbStorageManager.supportsOplusOtgSwitch ||
            !usbStorageManager.canWriteSecureSettings() ||
            activeUsbVolume.value != null
        ) {
            return
        }
        if (otgKeepAliveJob?.isActive == true) return
        otgKeepAliveJob = viewModelScope.launch {
            while (isActive && isAppInForeground && activeUsbVolume.value == null) {
                // Passive coroutine sleep (0% CPU): refresh 2 minutes before ColorOS's 10-min auto-off
                delay(8L * 60L * 1000L)
                if (!isAppInForeground || activeUsbVolume.value != null) break
                val state = usbStorageManager.tryEnableOplusOtg(refreshTimerIfAlreadyOn = true)
                if (!state.isEnabled) break
            }
        }
    }

    fun refreshUsbStorage(announce: Boolean = false, forceRescan: Boolean = true) {
        viewModelScope.launch {
            refreshUsbStorageInternal(announce = announce, forceRescan = forceRescan)
        }
    }

    private suspend fun refreshUsbStorageInternal(
        announce: Boolean,
        forceRescan: Boolean
    ): UsbVolumeInfo? {
        val (prevId, currentVol) = usbStorageManager.refreshAndScan(forceRescan = forceRescan)
        val usbCount = usbStorageManager.usbSongs.value.size
        val permOk = usbStorageManager.hasStoragePermission.value

        when {
            currentVol != null && (prevId == null || announce) -> {
                if (permOk) {
                    showToast("已加载 U 盘曲库（${currentVol.label}）：发现 $usbCount 首歌曲")
                } else {
                    showToast("检测到外接 U 盘，请前往「扫码/设置」授予存储访问权限")
                }
            }
            prevId != null && currentVol == null -> {
                val cancelledUsbDl = downloader.cancelUsbDownloads()
                val wasUsbTarget = storageTarget.value == StorageTarget.USB
                if (wasUsbTarget) {
                    usbStorageManager.setStorageTarget(StorageTarget.INTERNAL)
                }
                val unplugMsg = when {
                    cancelledUsbDl > 0 && wasUsbTarget -> "外接 U 盘已拔出，已取消正在写入 U 盘的下载并自动切回「存本机」"
                    wasUsbTarget -> "外接 U 盘已拔出，下载存储已自动切回「存本机」"
                    else -> "外接 U 盘已拔出，已切换回本机曲库"
                }
                showToast(unplugMsg)
                if (currentSongEntity?.isUsbStorage == true) {
                    player.stop()
                    scoringEngine.stopSession()
                    currentSongEntity = null
                    _isFullScreenPlayer.value = false
                    _playbackPositionMs.value = 0L
                    _nowPlaying.update {
                        it.copy(
                            songId = "",
                            title = "",
                            artist = "",
                            isPlaying = false,
                            isLoading = false,
                            durationMs = 0L,
                            lyrics = emptyList()
                        )
                    }
                }
                // Drop unplugged USB songs from hidden shuffle preview
                if (shuffleBag.isNotEmpty()) {
                    shuffleBag.removeAll { it.isUsbStorage }
                    _shufflePreview.value = shuffleBag.take(5)
                }
            }
            currentVol == null -> {
                if (storageTarget.value == StorageTarget.USB) {
                    usbStorageManager.setStorageTarget(StorageTarget.INTERNAL)
                }
                if (announce) {
                    showToast("未检测到外接 U 盘，下载存储已保持为「存本机」")
                }
            }
        }
        return currentVol
    }

    fun scheduleUsbRescanDelayed(announce: Boolean = true) {
        usbBurstScanJob?.cancel()
        usbBurstScanJob = viewModelScope.launch {
            val intervals = longArrayOf(1200L, 2200L, 3000L)
            for (waitMs in intervals) {
                delay(waitMs)
                if (!isAppInForeground) break
                val vol = refreshUsbStorageInternal(announce = announce, forceRescan = true)
                if (vol != null) {
                    otgKeepAliveJob?.cancel()
                    otgKeepAliveJob = null
                    break
                }
            }
        }
    }

    fun migrateLocalSongsToUsb() {
        if (migrationState.value != null) {
            showToast("正在迁移中，请稍候...")
            return
        }
        viewModelScope.launch {
            val localList = dao.getDownloadedSongsSync()
            if (localList.isEmpty()) {
                showToast("本机目前没有需要迁移的离线歌曲")
                return@launch
            }
            val result = usbStorageManager.migrateLocalToUsb(localList) { deletedSong ->
                dao.deleteSongById(deletedSong.id)
            }
            refreshCacheSize()
            val freedMb = result.freedBytes / (1024f * 1024f)
            if (result.errorMessage != null) {
                showToast(result.errorMessage)
            } else {
                val msg = buildString {
                    append("迁移完成：新增 ${result.migratedCount} 首")
                    if (result.skippedDuplicateCount > 0) {
                        append("，去重跳过 ${result.skippedDuplicateCount} 首")
                    }
                    if (result.failedCount > 0) {
                        append("，失败 ${result.failedCount} 首")
                    }
                    append(String.format("，已释放本机 %.1f MB", freedMb))
                }
                showToast(msg)
            }
        }
    }

    fun setLightTheme(light: Boolean) {
        if (_isLightTheme.value == light) return
        _isLightTheme.value = light
        prefs.edit().putBoolean("is_light_theme", light).apply()
        showToast(if (light) "已切换为清爽白皮肤" else "已切换为暗夜黑皮肤")
    }

    fun setScoringMode(mode: ScoringMode) {
        _scoringMode.value = mode
        prefs.edit().putString("scoring_mode", mode.name).apply()
        if (_nowPlaying.value.songId.isNotBlank() && _nowPlaying.value.isPlaying) {
            scoringEngine.startSession(mode, _hasMicPermission.value)
        } else if (mode == ScoringMode.OFF) {
            scoringEngine.stopSession()
        }
        showToast("已切换：${mode.label}")
    }

    fun setSearchQuery(q: String) {
        _searchQuery.value = q
    }

    fun setSearchCategory(cat: SearchCategory) {
        _searchCategory.value = cat
        if (_searchQuery.value.isNotBlank()) {
            performOnlineSearch(_searchQuery.value)
        }
    }

    fun setLocalFilter(filter: String) {
        _localFilter.value = filter
    }

    fun performOnlineSearch(query: String = _searchQuery.value) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        _searchQuery.value = trimmed
        currentSearchPage = 1
        _hasMoreSearch.value = false
        viewModelScope.launch {
            _isSearching.value = true
            _searchError.value = null
            try {
                val results = bilibiliApi.searchTracks(trimmed, _searchCategory.value, page = 1)
                _searchResults.value = results
                _hasMoreSearch.value = results.isNotEmpty()
                if (results.isEmpty()) {
                    _searchError.value = "未搜到相关视频，试试切到上方「综合搜歌」或换个关键词"
                }
            } catch (e: Exception) {
                _searchError.value = "网络搜索失败（离线时请切到「离线曲库」畅唱）"
            } finally {
                _isSearching.value = false
            }
        }
    }

    fun loadMoreOnlineSearch() {
        val q = _searchQuery.value.trim()
        if (q.isEmpty() || _isSearching.value || _isLoadingMoreSearch.value || !_hasMoreSearch.value) return
        val nextPage = currentSearchPage + 1
        if (nextPage > 8) {
            _hasMoreSearch.value = false
            return
        }
        viewModelScope.launch {
            _isLoadingMoreSearch.value = true
            try {
                val more = bilibiliApi.searchTracks(q, _searchCategory.value, page = nextPage)
                val existingIds = _searchResults.value.map { it.bvid }.toHashSet()
                val uniqueNew = more.filter { it.bvid !in existingIds }
                if (uniqueNew.isEmpty()) {
                    _hasMoreSearch.value = false
                    showToast("已经到底了，没有更多结果（可试试「综合搜歌」）")
                } else {
                    currentSearchPage = nextPage
                    _searchResults.value = _searchResults.value + uniqueNew
                    _hasMoreSearch.value = nextPage < 8
                }
            } catch (e: Exception) {
                showToast("加载更多失败，请稍后重试")
            } finally {
                _isLoadingMoreSearch.value = false
            }
        }
    }

    fun downloadTrack(track: OnlineTrack, autoEnqueue: Boolean = false) {
        if (!_isOnline.value) {
            showToast("当前未联网，无法下载新歌")
            return
        }
        val useUsb = storageTarget.value == StorageTarget.USB
        var usbTargetDir: File? = null
        if (useUsb) {
            if (!usbStorageManager.checkStoragePermission()) {
                showToast("当前设为存到 U 盘，请先在「扫码/设置」授予 U 盘读写权限")
                return
            }
            usbTargetDir = usbStorageManager.getWritableUsbLibraryDir()
            if (usbTargetDir == null) {
                usbStorageManager.setStorageTarget(StorageTarget.INTERNAL)
                refreshUsbStorage(announce = false)
                showToast("未检测到 U 盘，已自动切回「存本机」，请再点一次缓存确认存到本机")
                return
            }
        }
        val destLabel = if (useUsb) "U 盘 WildKTV/" else "本机"
        showToast("开始缓存《${track.cleanTitle}》到 $destLabel...")
        downloader.startDownload(
            track = track,
            targetDirOverride = usbTargetDir,
            isUsbTarget = useUsb
        ) { saved ->
            viewModelScope.launch {
                if (useUsb) {
                    usbStorageManager.refreshAndScan()
                } else {
                    refreshCacheSize()
                }
                showToast("《${saved.title}》缓存完成，正在极速匹配对齐纯伴奏...")
                triggerAiSeparation(saved)
                if (autoEnqueue) {
                    enqueueSong(saved, "自动入队")
                }
            }
        }
    }

    fun triggerAiSeparation(song: SongEntity) {
        if (song.localVideoPath.isNullOrBlank()) {
            showToast("请先缓存歌曲到本地或 U 盘，再匹配双轨纯伴奏")
            return
        }
        if (!song.localBackingPath.isNullOrBlank() && File(song.localBackingPath).exists()) {
            showToast("《${song.title}》已有双轨纯伴奏")
            return
        }
        backingMatcher.enqueueMatch(song) { doneSongId, backingPath ->
            viewModelScope.launch(Dispatchers.Main) {
                if (song.isUsbStorage) {
                    usbStorageManager.refreshAndScan()
                } else {
                    refreshCacheSize()
                }
                showToast("《${song.title}》双轨纯伴奏已对齐！点击「纯伴奏」无缝切换")
                if (currentSongEntity?.id == doneSongId) {
                    val updated = resolveLatestSong(doneSongId, currentSongEntity)
                        ?.let { if (it.localBackingPath.isNullOrBlank()) it.copy(localBackingPath = backingPath) else it }
                    if (updated != null) {
                        hotUpgradeCurrentToDualTrack(updated)
                    }
                }
            }
        }
    }

    fun triggerAiSeparationForCurrent() {
        val cur = currentSongEntity
        if (cur == null) {
            showToast("当前未播放歌曲")
            return
        }
        if (!cur.isDownloaded || cur.localVideoPath.isNullOrBlank()) {
            showToast("在线流无法直接配伴奏，请先在「联网下载」点「缓存离线」")
            return
        }
        showToast("正在极速匹配纯伴奏：《${cur.title}》")
        triggerAiSeparation(cur)
    }

    fun cancelDownload(songId: String) {
        downloader.cancelDownload(songId)
        showToast("已取消下载")
    }

    private suspend fun resolveLatestSong(songId: String, fallback: SongEntity?): SongEntity? {
        val fromUsb = usbSongs.value.firstOrNull {
            it.id == songId || (!fallback?.sourceBvid.isNullOrBlank() && it.sourceBvid == fallback?.sourceBvid)
        }
        if (fromUsb != null && fromUsb.localVideoPath?.let { File(it).exists() } == true) {
            return fromUsb
        }
        val fromDb = dao.getSongById(songId)
        if (fromDb != null && (!fromDb.isDownloaded || fromDb.localVideoPath?.let { File(it).exists() } == true)) {
            return fromDb
        }
        return fallback
    }

    fun playOrEnqueueOnline(
        track: OnlineTrack,
        playImmediately: Boolean,
        alsoDownload: Boolean,
        orderedBy: String = "主机点歌"
    ) {
        viewModelScope.launch {
            // Check if already downloaded on USB or local storage first!
            val existingUsb = usbSongs.value.firstOrNull {
                it.id == track.id || (!track.bvid.isBlank() && it.sourceBvid == track.bvid)
            }?.takeIf { it.localVideoPath != null && File(it.localVideoPath).exists() }
            val existingLocal = dao.getSongById(track.id)
                ?.takeIf { it.isDownloaded && it.localVideoPath != null && File(it.localVideoPath).exists() }
            val existing = existingUsb ?: existingLocal

            if (existing != null) {
                if (playImmediately) {
                    playSongEntity(existing)
                } else {
                    enqueueSong(existing, orderedBy)
                }
                return@launch
            }

            // Upsert metadata record so queue & player can reference it
            val entity = SongEntity(
                id = track.id,
                title = track.cleanTitle,
                artist = track.artist,
                pinyinInitials = PinyinHelper.toInitials("${track.cleanTitle} ${track.artist}"),
                durationSec = track.durationSec,
                coverUrl = track.coverUrl,
                sourceType = "bilibili",
                sourceBvid = track.bvid,
                isDownloaded = false,
                isKtvTrack = track.isKtvLikely
            )
            dao.upsertSong(entity)

            if (alsoDownload) {
                downloadTrack(track, autoEnqueue = false)
            }

            if (playImmediately) {
                playSongEntity(entity)
            } else {
                enqueueSong(entity, orderedBy)
            }
        }
    }

    fun enqueueSong(song: SongEntity, orderedBy: String = "主机点歌") {
        viewModelScope.launch {
            dao.insertQueueItem(
                QueueItemEntity(
                    songId = song.id,
                    title = song.title,
                    artist = song.artist,
                    coverUrl = song.localCoverPath ?: song.coverUrl,
                    durationSec = song.durationSec,
                    sourceBvid = song.sourceBvid,
                    orderedBy = orderedBy,
                    position = System.currentTimeMillis()
                )
            )
            showToast("已加入点歌队列：《${song.title}》")
        }
    }

    fun playLocalSongNow(song: SongEntity) {
        viewModelScope.launch {
            playSongEntity(song)
        }
    }

    fun deleteLocalSong(song: SongEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            downloader.deleteLocalFiles(song)
            if (song.isUsbStorage) {
                usbStorageManager.refreshAndScan()
                showToast("已从 U 盘删除：《${song.title}》")
            } else {
                dao.deleteSongById(song.id)
                refreshCacheSize()
                showToast("已删除本地缓存：《${song.title}》")
            }
        }
    }

    fun pinQueueItem(queueId: Long) {
        viewModelScope.launch {
            val currentList = dao.getQueueSync()
            val minPos = currentList.minOfOrNull { it.position } ?: System.currentTimeMillis()
            dao.updateQueuePosition(queueId, minPos - 1000L)
            showToast("已置顶，下一首播放")
        }
    }

    fun removeQueueItem(queueId: Long) {
        viewModelScope.launch {
            dao.deleteQueueItem(queueId)
        }
    }

    fun clearQueue() {
        viewModelScope.launch {
            dao.clearQueue()
            showToast("已清空已点歌单")
        }
    }

    /**
     * Toggles Offline Shuffle-Loop WITHOUT polluting the user's ordered queue.
     * User-ordered songs always play first; whenever the queue becomes empty, the hidden
     * shuffle bag automatically feeds the next random offline song endlessly.
     */
    fun shuffleOfflineLibraryToQueue() {
        viewModelScope.launch {
            if (_isLoopEnabled.value) {
                _isLoopEnabled.value = false
                shuffleBag.clear()
                _shufflePreview.value = emptyList()
                dao.clearLegacyLoopItems()
                showToast("已关闭离线随机循环")
                return@launch
            }
            val allOffline = withContext(Dispatchers.IO) {
                PortableLibraryHelper.mergeWithoutDuplicates(dao.getDownloadedSongsSync(), usbSongs.value)
            }
            if (allOffline.isEmpty()) {
                showToast("离线曲库暂无歌曲，请先插 U 盘或下载歌曲")
                return@launch
            }
            // Remove any leftover queue entries from older builds without touching user-ordered songs
            dao.clearLegacyLoopItems()
            refillShuffleBag(allOffline, excludeFirstId = currentSongEntity?.id)
            _isLoopEnabled.value = true
            showToast("已开启离线随机循环（共 ${allOffline.size} 首，新点歌曲优先播）")
            if (_nowPlaying.value.songId.isBlank()) {
                playNextFromQueue(showScoreModalIfEligible = false)
            }
        }
    }

    private fun refillShuffleBag(allOffline: List<SongEntity>, excludeFirstId: String?) {
        shuffleBag.clear()
        val shuffled = allOffline.shuffled().let { list ->
            if (!excludeFirstId.isNullOrBlank() && list.size > 1 && list.first().id == excludeFirstId) {
                list.drop(1) + list.first()
            } else {
                list
            }
        }
        shuffleBag.addAll(shuffled)
        _shufflePreview.value = shuffleBag.take(5)
    }

    private suspend fun drawNextShuffleSong(excludeSongId: String?): SongEntity? {
        val allOffline = withContext(Dispatchers.IO) {
            PortableLibraryHelper.mergeWithoutDuplicates(dao.getDownloadedSongsSync(), usbSongs.value)
        }
        if (allOffline.isEmpty()) {
            shuffleBag.clear()
            _shufflePreview.value = emptyList()
            return null
        }
        val validById = allOffline.associateBy { it.id }

        // Pop the first still-valid song from the current shuffle round
        var picked: SongEntity? = null
        while (shuffleBag.isNotEmpty()) {
            val candidate = shuffleBag.removeFirst()
            val fresh = validById[candidate.id]
            if (fresh != null) {
                picked = fresh
                break
            }
        }

        // Current round finished -> start a fresh shuffled round without back-to-back repeat
        if (picked == null) {
            refillShuffleBag(allOffline, excludeFirstId = excludeSongId)
            picked = if (shuffleBag.isNotEmpty()) shuffleBag.removeFirst() else null
        }

        // Pre-refill preview if bag ran empty so HUD always shows upcoming random songs
        if (shuffleBag.isEmpty() && allOffline.size > 1) {
            refillShuffleBag(allOffline, excludeFirstId = picked?.id)
        } else {
            _shufflePreview.value = shuffleBag.take(5)
        }
        return picked
    }

    fun playNextFromQueue(showScoreModalIfEligible: Boolean = false, isAutoAdvance: Boolean = false) {
        viewModelScope.launch {
            val cur = currentSongEntity
            if (showScoreModalIfEligible && cur != null) {
                finalizeCurrentScore(cur)
            } else {
                scoringEngine.stopSession()
            }

            // Priority 1: Always play user-ordered queue items first!
            val items = dao.getQueueSync()
            if (items.isNotEmpty()) {
                val nextItem = items.first()
                dao.deleteQueueItem(nextItem.queueId)
                currentQueueId = nextItem.queueId

                val song = resolveLatestSong(nextItem.songId, null) ?: SongEntity(
                    id = nextItem.songId,
                    title = nextItem.title,
                    artist = nextItem.artist,
                    pinyinInitials = PinyinHelper.toInitials("${nextItem.title} ${nextItem.artist}"),
                    durationSec = nextItem.durationSec,
                    coverUrl = nextItem.coverUrl,
                    sourceBvid = nextItem.sourceBvid
                )
                playSongEntity(song)
                return@launch
            }

            // Priority 2: User queue is empty -> if Offline Shuffle-Loop is ON, draw from hidden shuffle bag
            var emptyQueueToast = "已点队列全部唱完啦，快来点新歌！"
            if (_isLoopEnabled.value) {
                val nextRandom = drawNextShuffleSong(excludeSongId = cur?.id)
                if (nextRandom != null) {
                    currentQueueId = null
                    if (cur != null && nextRandom.id == cur.id && isAutoAdvance) {
                        replayCurrent()
                    } else {
                        playSongEntity(nextRandom)
                    }
                    return@launch
                } else {
                    _isLoopEnabled.value = false
                    emptyQueueToast = "离线曲库暂无可播放歌曲，已自动关闭随机循环"
                }
            }

            player.stop()
            currentSongEntity = null
            currentQueueId = null
            _isFullScreenPlayer.value = false
            _playbackPositionMs.value = 0L
            _nowPlaying.update {
                it.copy(
                    songId = "",
                    title = "",
                    artist = "",
                    isPlaying = false,
                    isLoading = false,
                    durationMs = 0L,
                    lyrics = emptyList()
                )
            }
            showToast(emptyQueueToast)
        }
    }

    private suspend fun playSongEntity(song: SongEntity) {
        // Always refresh from USB scan or DB so we pick up newly matched backing / lyrics
        val latestSong = resolveLatestSong(song.id, song) ?: song
        currentSongEntity = latestSong
        _scoreSummary.value = null

        val (localFile, backingFile) = withContext(Dispatchers.IO) {
            val lf = latestSong.localVideoPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0 }
            val bf = latestSong.localBackingPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 44 }
            lf to bf
        }
        val isOffline = localFile != null
        val isAudioOnly = isOffline && PortableLibraryHelper.isAudioFile(localFile?.name)
        val hasAiBacking = isOffline && backingFile != null

        // Default to ORIGINAL vocal and lyrics overlay OFF when entering playback
        val defaultVocal = VocalMode.ORIGINAL
        app.audioProcessor.vocalMode = VocalMode.ORIGINAL
        _playbackPositionMs.value = 0L

        _nowPlaying.value = NowPlayingUi(
            songId = latestSong.id,
            title = latestSong.title,
            artist = latestSong.artist,
            isOfflineFile = isOffline,
            isAudioOnly = isAudioOnly,
            hasAiBacking = hasAiBacking,
            isPlaying = false,
            isLoading = true,
            vocalMode = defaultVocal,
            keyShift = 0,
            lyricsOffsetMs = latestSong.lyricsOffsetMs,
            lyrics = emptyList(),
            showLyricsOverlay = false
        )
        _isFullScreenPlayer.value = true

        // Load lyrics asynchronously (from local .lrc first; if missing & online, auto-fetch & save permanently!)
        viewModelScope.launch(Dispatchers.IO) {
            val existingLocal = latestSong.localLyricsPath?.let { p ->
                File(p).takeIf { it.exists() && it.length() > 20 }?.readText()
            }
            val rawLyrics = existingLocal ?: if (_isOnline.value) {
                val durSec = latestSong.durationSec.takeIf { it > 0 }
                    ?: (_nowPlaying.value.durationMs / 1000L).toInt().coerceAtLeast(0)
                val fetched = lyricsApi.fetchLyrics(latestSong.title, latestSong.artist, durSec)
                if (!fetched.isNullOrBlank() && latestSong.isDownloaded) {
                    runCatching {
                        val videoFile = latestSong.localVideoPath?.let { File(it) }
                        val targetDir = videoFile?.parentFile?.takeIf { it.exists() && it.canWrite() }
                            ?: downloader.songsDir
                        val stem = videoFile?.nameWithoutExtension?.ifBlank { null }
                            ?: PortableLibraryHelper.safeKeyForId(latestSong.id)
                        val lrcFile = File(targetDir, "$stem.lrc")
                        lrcFile.writeText(fetched)
                        if (latestSong.isUsbStorage) {
                            usbStorageManager.refreshAndScan()
                        } else {
                            dao.updateLocalLyricsPath(latestSong.id, lrcFile.absolutePath)
                        }
                    }
                }
                fetched
            } else null
            val parsed = LyricsParser.parse(rawLyrics)
            if (currentSongEntity?.id == latestSong.id) {
                _nowPlaying.update { it.copy(lyrics = parsed) }
            }
        }

        // Resolve playback source: offline local/USB file OR online DASH HD (1080P/720P) / MP4 stream
        var onlineDash: BilibiliApi.DashStreamInfo? = null
        val mediaUri: Uri? = if (localFile != null) {
            Uri.fromFile(localFile)
        } else {
            val bvid = latestSong.sourceBvid
            if (bvid.isNullOrBlank()) {
                showToast("本地文件不存在")
                null
            } else if (!_isOnline.value) {
                showToast("当前离线且该歌曲未缓存，请播放「离线曲库」里的歌曲")
                null
            } else {
                onlineDash = withContext(Dispatchers.IO) {
                    runCatching { bilibiliApi.resolveBestDashStream(bvid) }.getOrNull()
                }
                if (onlineDash != null) {
                    Uri.parse(onlineDash.videoUrl)
                } else {
                    val stream = withContext(Dispatchers.IO) {
                        runCatching { bilibiliApi.resolveMp4Stream(bvid) }.getOrNull()
                    }
                    stream?.mp4Url?.let { Uri.parse(it) }
                }
            }
        }

        if (mediaUri == null) {
            _nowPlaying.update { it.copy(isLoading = false) }
            return
        }

        if (!latestSong.isUsbStorage) {
            dao.incrementPlayCount(latestSong.id)
        }

        player.stop()
        player.clearMediaItems()
        player.playbackParameters = PlaybackParameters(1.0f, 1.0f)

        if (hasAiBacking && backingFile != null) {
            val videoSource = mediaSourceFactory.createMediaSource(MediaItem.fromUri(mediaUri))
            val backingSource = mediaSourceFactory.createMediaSource(MediaItem.fromUri(Uri.fromFile(backingFile)))
            val merged = MergingMediaSource(true, true, videoSource, backingSource)
            player.setMediaSource(merged)
        } else if (onlineDash != null) {
            val vSrc = mediaSourceFactory.createMediaSource(MediaItem.fromUri(Uri.parse(onlineDash.videoUrl)))
            val aSrc = mediaSourceFactory.createMediaSource(MediaItem.fromUri(Uri.parse(onlineDash.audioUrl)))
            val merged = MergingMediaSource(true, true, vSrc, aSrc)
            player.setMediaSource(merged)
        } else {
            player.setMediaItem(MediaItem.fromUri(mediaUri))
        }
        player.prepare()
        player.playWhenReady = true

        // Start real-time scoring engine
        scoringEngine.startSession(_scoringMode.value, _hasMicPermission.value)
    }

    private fun hotUpgradeCurrentToDualTrack(updatedSong: SongEntity) {
        val localFile = updatedSong.localVideoPath?.let { File(it) }?.takeIf { it.exists() } ?: return
        val backingFile = updatedSong.localBackingPath?.let { File(it) }?.takeIf { it.exists() } ?: return
        val savedPos = player.currentPosition.coerceAtLeast(0L)
        val wasPlaying = player.isPlaying
        val currentKey = _nowPlaying.value.keyShift
        val currentVocal = _nowPlaying.value.vocalMode

        currentSongEntity = updatedSong
        _nowPlaying.update { it.copy(hasAiBacking = true) }

        val videoSource = mediaSourceFactory.createMediaSource(MediaItem.fromUri(Uri.fromFile(localFile)))
        val backingSource = mediaSourceFactory.createMediaSource(MediaItem.fromUri(Uri.fromFile(backingFile)))
        val merged = MergingMediaSource(true, true, videoSource, backingSource)
        player.setMediaSource(merged, savedPos)
        player.playbackParameters = PlaybackParameters(1.0f, 2.0.pow(currentKey / 12.0).toFloat())
        player.prepare()
        player.playWhenReady = wasPlaying
        applyVocalTrackSelection(currentVocal)
    }

    private fun onSongFinishedNaturally() {
        viewModelScope.launch {
            val cur = currentSongEntity
            if (cur != null) {
                val summary = finalizeCurrentScore(cur)
                if (summary != null) {
                    if (_isLoopEnabled.value) {
                        // In loop mode, log the score & auto-advance so continuous playback never stalls
                        _scoreSummary.value = null
                        showToast("《${cur.title}》得分 ${summary.totalScore}（${summary.rank}）· 循环下一首")
                        playNextFromQueue(showScoreModalIfEligible = false, isAutoAdvance = true)
                        return@launch
                    }
                    // Pause on celebration modal so singer can tap "再唱一遍" or "下一首"
                    return@launch
                }
            }
            playNextFromQueue(showScoreModalIfEligible = false, isAutoAdvance = true)
        }
    }

    private suspend fun finalizeCurrentScore(song: SongEntity): ScoreSummary? {
        val summary = scoringEngine.finishAndSummarize(song.id, song.title, song.artist)
        if (summary != null) {
            _scoreSummary.value = summary
            dao.insertScoreRecord(
                ScoreRecordEntity(
                    songId = summary.songId,
                    songTitle = summary.songTitle,
                    artist = summary.artist,
                    score = summary.totalScore,
                    rank = summary.rank,
                    pitchScore = summary.pitchScore,
                    rhythmScore = summary.rhythmScore,
                    stabilityScore = summary.stabilityScore,
                    scoringMode = _scoringMode.value.label
                )
            )
        }
        return summary
    }

    fun dismissScoreAndNext() {
        _scoreSummary.value = null
        playNextFromQueue(showScoreModalIfEligible = false)
    }

    fun dismissScoreAndReplay() {
        _scoreSummary.value = null
        replayCurrent()
    }

    // --- Player Controls ---
    fun pauseForBackground() {
        if (player.isPlaying) {
            player.pause()
        }
        scoringEngine.stopSession()
    }

    fun stopPlaybackCompletely() {
        player.stop()
        scoringEngine.stopSession()
    }

    fun togglePlayPause() {
        if (_nowPlaying.value.songId.isBlank()) {
            playNextFromQueue(showScoreModalIfEligible = false)
            return
        }
        if (player.isPlaying) {
            player.pause()
            scoringEngine.stopSession()
        } else {
            player.play()
            if (_scoringMode.value != ScoringMode.OFF) {
                scoringEngine.startSession(_scoringMode.value, _hasMicPermission.value)
            }
        }
    }

    fun replayCurrent() {
        val cur = currentSongEntity ?: return
        _playbackPositionMs.value = 0L
        player.seekTo(0L)
        player.play()
        scoringEngine.startSession(_scoringMode.value, _hasMicPermission.value)
        showToast("重新演唱：《${cur.title}》")
    }

    fun seekTo(ms: Long) {
        val target = ms.coerceAtLeast(0L)
        _playbackPositionMs.value = target
        player.seekTo(target)
    }

    fun cycleVocalMode() {
        val next = _nowPlaying.value.vocalMode.next()
        setVocalMode(next)
    }

    fun setVocalMode(mode: VocalMode) {
        _nowPlaying.update { it.copy(vocalMode = mode) }
        applyVocalTrackSelection(mode)
        val hasAi = _nowPlaying.value.hasAiBacking
        val msg = when {
            mode == VocalMode.ORIGINAL -> "已切回：原唱领唱"
            hasAi -> "已切换：双轨 100% 纯伴奏"
            else -> "已切换：实时消原音（点「3秒配纯伴奏」可对齐无损纯伴奏）"
        }
        showToast(msg)
    }

    private fun applyVocalTrackSelection(mode: VocalMode) {
        val hasAi = _nowPlaying.value.hasAiBacking
        val audioGroups = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        if (hasAi && audioGroups.size >= 2) {
            // True Dual-Track Switching (0ms sync, zero artificial DSP distortion)
            app.audioProcessor.vocalMode = VocalMode.ORIGINAL
            val targetIdx = if (mode == VocalMode.ORIGINAL) 0 else 1
            val targetGroup = audioGroups[targetIdx].mediaTrackGroup
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                .setOverrideForType(TrackSelectionOverride(targetGroup, 0))
                .build()
        } else {
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                .build()
            app.audioProcessor.vocalMode = mode
        }
    }

    fun adjustKeyShift(delta: Int) {
        val newKey = (_nowPlaying.value.keyShift + delta).coerceIn(-4, 4)
        val pitchFactor = 2.0.pow(newKey / 12.0).toFloat()
        player.playbackParameters = PlaybackParameters(1.0f, pitchFactor)
        _nowPlaying.update { it.copy(keyShift = newKey) }
        val sign = if (newKey > 0) "+$newKey" else "$newKey"
        showToast("升降调：$sign 半音")
    }

    fun toggleLyricsOverlay() {
        _nowPlaying.update { it.copy(showLyricsOverlay = !it.showLyricsOverlay) }
    }

    fun adjustLyricsOffset(deltaMs: Long) {
        val newOffset = (_nowPlaying.value.lyricsOffsetMs + deltaMs).coerceIn(-60_000L, 60_000L)
        applyLyricsOffset(newOffset, String.format("歌词同步偏移：%+.1f 秒", newOffset / 1000f))
    }

    fun alignLyricsToLine(lineStartMs: Long, lineText: String) {
        val currentPos = player.currentPosition.coerceAtLeast(0L)
        // Add +250ms human reaction compensation: when you hear the first word and tap, ~0.25s has elapsed
        val newOffset = (lineStartMs - currentPos + 250L).coerceIn(-60_000L, 60_000L)
        val shortLabel = lineText.trim().take(8)
        applyLyricsOffset(newOffset, String.format("已对齐到「%s」(%+.1fs)", shortLabel, newOffset / 1000f))
    }

    private fun applyLyricsOffset(newOffset: Long, toastText: String) {
        _nowPlaying.update { it.copy(lyricsOffsetMs = newOffset) }
        currentSongEntity = currentSongEntity?.copy(lyricsOffsetMs = newOffset)
        currentSongEntity?.let { cur ->
            viewModelScope.launch(Dispatchers.IO) {
                if (cur.isUsbStorage) {
                    cur.localVideoPath?.let { PortableLibraryHelper.updateMetaOffset(it, cur, newOffset) }
                    usbStorageManager.refreshAndScan()
                } else {
                    dao.updateLyricsOffset(cur.id, newOffset)
                    cur.localVideoPath?.let { PortableLibraryHelper.updateMetaOffset(it, cur, newOffset) }
                }
            }
        }
        showToast(toastText)
    }

    fun manualFetchLyrics(customQuery: String) {
        val song = currentSongEntity ?: return
        val q = customQuery.trim()
        if (q.isEmpty()) return
        val durSec = song.durationSec.takeIf { it > 0 }
            ?: (_nowPlaying.value.durationMs / 1000L).toInt().coerceAtLeast(0)
        viewModelScope.launch(Dispatchers.IO) {
            showToast("正在搜索歌词：$q ...")
            val fetched = lyricsApi.fetchLyrics(q, "", durSec)
            val parsed = LyricsParser.parse(fetched)
            if (parsed.isNotEmpty() && !fetched.isNullOrBlank()) {
                val videoFile = song.localVideoPath?.let { File(it) }
                val targetDir = videoFile?.parentFile?.takeIf { it.exists() && it.canWrite() }
                    ?: downloader.songsDir
                val stem = videoFile?.nameWithoutExtension?.ifBlank { null }
                    ?: PortableLibraryHelper.safeKeyForId(song.id)
                val lrcFile = File(targetDir, "$stem.lrc")
                runCatching {
                    lrcFile.writeText(fetched)
                    if (song.isUsbStorage) {
                        usbStorageManager.refreshAndScan()
                    } else {
                        dao.updateLocalLyricsPath(song.id, lrcFile.absolutePath)
                    }
                }
                _nowPlaying.update { it.copy(lyrics = parsed, showLyricsOverlay = true) }
                showToast("歌词已绑定并缓存到${if (song.isUsbStorage) " U 盘" else "本地"}！")
            } else {
                showToast("未找到「$q」的同步歌词，换个纯歌名试试")
            }
        }
    }

    // --- Import Local Video/Audio File (from phone storage / USB OTG) ---
    fun importLocalMediaUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val cr = getApplication<Application>().contentResolver
                var displayName = "本地歌曲_${System.currentTimeMillis() % 10000}.mp4"
                cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        c.getString(0)?.takeIf { it.isNotBlank() }?.let { displayName = it }
                    }
                }
                val baseName = displayName.substringBeforeLast(".")
                val ext = displayName.substringAfterLast(".", "mp4")
                val id = "local_${System.currentTimeMillis()}"
                val useUsb = storageTarget.value == StorageTarget.USB && usbStorageManager.getWritableUsbLibraryDir() != null
                val destDir = if (useUsb) usbStorageManager.getWritableUsbLibraryDir()!! else downloader.songsDir
                val dest = File(destDir, "$id.$ext")
                cr.openInputStream(uri)?.use { input ->
                    FileOutputStream(dest).use { output -> input.copyTo(output) }
                } ?: throw IllegalStateException("无法读取文件")

                val parts = baseName.split("-", "—", "_").map { it.trim() }.filter { it.isNotEmpty() }
                val (artist, title) = if (parts.size >= 2) parts[0] to parts[1] else "本地曲库" to baseName

                val entity = SongEntity(
                    id = id,
                    title = title,
                    artist = artist,
                    pinyinInitials = PinyinHelper.toInitials("$title $artist"),
                    durationSec = 0,
                    localVideoPath = dest.absolutePath,
                    sourceType = if (useUsb) "usb" else "local",
                    fileSizeBytes = dest.length(),
                    isDownloaded = true,
                    isKtvTrack = false
                )
                runCatching { PortableLibraryHelper.writeMetaJson(destDir, id, entity) }
                if (useUsb) {
                    usbStorageManager.refreshAndScan()
                    showToast("导入成功：《$title》已保存到 U 盘 WildKTV/，正在后台匹配纯伴奏")
                } else {
                    dao.upsertSong(entity)
                    refreshCacheSize()
                    showToast("导入成功：《$title》已加入离线曲库，正在后台匹配纯伴奏")
                }
                triggerAiSeparation(entity)
            }.onFailure {
                showToast("导入失败：${it.message}")
            }
        }
    }

    // --- Hotspot HTTP Server ---
    fun startHttpServer() {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = httpServer.start()
            _isServerRunning.value = ok
            val ips = httpServer.detectHostIps()
            _hostUrls.value = ips.map { "http://$it:${httpServer.port}" }
        }
    }

    fun toggleHttpServer() {
        if (httpServer.isRunning) {
            viewModelScope.launch(Dispatchers.IO) {
                httpServer.stop()
                _isServerRunning.value = false
            }
            showToast("已关闭手机扫码点歌服务")
        } else {
            startHttpServer()
            showToast("已开启扫码点歌服务")
        }
    }

    fun refreshHostIps() {
        viewModelScope.launch(Dispatchers.IO) {
            val ips = httpServer.detectHostIps()
            _hostUrls.value = ips.map { "http://$it:${httpServer.port}" }
        }
    }

    fun generateQr(url: String) = httpServer.generateQrBitmap(url)

    // --- KtvRemoteBridge implementation (called from KtvHttpServer on IO threads) ---
    override fun getNowPlayingJson(): JSONObject {
        val np = _nowPlaying.value
        return JSONObject()
            .put("songId", np.songId)
            .put("title", np.title)
            .put("artist", np.artist)
            .put("isPlaying", np.isPlaying)
            .put("vocalMode", np.vocalMode.shortLabel)
            .put("keyShift", np.keyShift)
            .put("loopEnabled", _isLoopEnabled.value)
            .put("score", liveScoring.value.currentScore)
    }

    override suspend fun getQueueList(): List<QueueItemEntity> = dao.getQueueSync()

    override suspend fun getLocalSongs(): List<SongEntity> {
        return PortableLibraryHelper.mergeWithoutDuplicates(dao.getDownloadedSongsSync(), usbSongs.value)
    }

    override suspend fun searchOnline(keyword: String, page: Int, allMode: Boolean): List<OnlineTrack> {
        val cat = if (allMode) SearchCategory.ALL else SearchCategory.KTV
        return bilibiliApi.searchTracks(keyword, cat, page = page)
    }

    override suspend fun enqueueLocal(songId: String, orderedBy: String) {
        val song = resolveLatestSong(songId, null) ?: return
        withContext(Dispatchers.Main) {
            enqueueSong(song, orderedBy)
        }
    }

    override suspend fun enqueueOnline(track: OnlineTrack, orderedBy: String, autoDownload: Boolean) {
        withContext(Dispatchers.Main) {
            playOrEnqueueOnline(track, playImmediately = false, alsoDownload = autoDownload, orderedBy = orderedBy)
            postDanmaku("点了一首《${track.cleanTitle}》", orderedBy)
        }
    }

    override suspend fun onRemotePinQueueItem(queueId: Long) {
        withContext(Dispatchers.Main) { pinQueueItem(queueId) }
    }

    override suspend fun onRemoteRemoveQueueItem(queueId: Long) {
        withContext(Dispatchers.Main) { removeQueueItem(queueId) }
    }

    override fun remoteControl(action: String) {
        viewModelScope.launch(Dispatchers.Main) {
            when (action) {
                "start_play" -> {
                    if (_nowPlaying.value.songId.isBlank()) {
                        playNextFromQueue(showScoreModalIfEligible = false)
                    } else if (!player.isPlaying) {
                        togglePlayPause()
                    }
                }
                "toggle_pause" -> togglePlayPause()
                "skip" -> playNextFromQueue(showScoreModalIfEligible = false)
                "replay" -> replayCurrent()
                "vocal_mode" -> cycleVocalMode()
                "shuffle_offline" -> shuffleOfflineLibraryToQueue()
                "key_up" -> adjustKeyShift(1)
                "key_down" -> adjustKeyShift(-1)
            }
        }
    }

    override fun postDanmaku(text: String, sender: String) {
        val colors = longArrayOf(0xFF00E5FF, 0xFFFF2E93, 0xFFFFC93C, 0xFF4ADE80, 0xFFC084FC)
        val color = colors[(System.nanoTime().toInt() and 0x7FFFFFFF) % colors.size]
        _danmakuList.update { list ->
            (list + DanmakuMessage(text = text, sender = sender, colorHex = color)).takeLast(12)
        }
    }

    fun showToast(msg: String) {
        _toastMessage.value = msg
        viewModelScope.launch {
            delay(2400)
            if (_toastMessage.value == msg) _toastMessage.value = null
        }
    }

    private fun recoverOrphanedLocalSongs() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val scanned = PortableLibraryHelper.scanLibraryDir(downloader.songsDir, maxDepth = 2)
                if (scanned.isEmpty()) return@runCatching
                val existing = dao.getDownloadedSongsSync()
                val existingIds = existing.mapTo(HashSet()) { it.id }
                val existingPaths = existing.mapNotNullTo(HashSet()) { it.localVideoPath }
                var recoveredCount = 0
                for (song in scanned) {
                    val vPath = song.localVideoPath ?: continue
                    if (song.id in existingIds || vPath in existingPaths) continue
                    val fixedArtist = when (song.artist) {
                        "U盘曲库", "U盘视频", "U盘音频" -> "本地曲库"
                        else -> song.artist
                    }
                    dao.upsertSong(
                        song.copy(
                            artist = fixedArtist,
                            sourceType = if (!song.sourceBvid.isNullOrBlank()) "bilibili" else "local",
                            isDownloaded = true
                        )
                    )
                    recoveredCount++
                }
                if (recoveredCount > 0) {
                    _cacheSizeMb.value = downloader.totalCacheSizeBytes() / (1024f * 1024f)
                }
            }
        }
    }

    private fun refreshCacheSize() {
        viewModelScope.launch(Dispatchers.IO) {
            _cacheSizeMb.value = downloader.totalCacheSizeBytes() / (1024f * 1024f)
        }
    }

    private fun registerNetworkCallback() {
        runCatching {
            val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    refreshNetworkStatus()
                    refreshHostIps()
                }

                override fun onLost(network: Network) {
                    refreshNetworkStatus()
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    refreshNetworkStatus()
                }
            }
            val req = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(req, cb)
            networkCallback = cb
        }
    }

    private fun refreshNetworkStatus() {
        val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        _isOnline.value = caps != null && (
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            )
    }

    override fun onCleared() {
        super.onCleared()
        networkCallback?.let { cb ->
            runCatching {
                val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                cm.unregisterNetworkCallback(cb)
            }
        }
        networkCallback = null
        scoringEngine.stopSession()
        httpServer.stop()
        player.release()
    }
}
