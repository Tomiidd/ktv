import Foundation
import SwiftUI
import Network
import UIKit

@MainActor
final class KtvViewModel: ObservableObject {
    // MARK: - Core Services
    let store = LibraryStore()
    let bilibiliApi = BilibiliApi()
    lazy var lyricsApi = LyricsApi(session: bilibiliApi.session)
    lazy var downloader = SongDownloader(bilibiliApi: bilibiliApi, lyricsApi: lyricsApi, store: store)
    lazy var backingMatcher = BackingTrackMatcher(bilibiliApi: bilibiliApi, downloader: downloader)
    let player = DualTrackPlayer()
    let scoringEngine = ScoringEngine()
    private var httpServer: KtvHttpServer?
    private let pathMonitor = NWPathMonitor()

    // MARK: - Published UI State
    @Published var selectedTab: Int = 0 // Launch directly into 离线曲库!
    @Published var isOnline: Bool = true
    @Published var songs: [SongItem] = []
    @Published var queue: [QueueItem] = []
    @Published var scores: [ScoreRecord] = []
    @Published var sortOrder: LibrarySortOrder = .byTime
    @Published var localFilter: String = ""

    // Online Search
    @Published var onlineKeyword: String = ""
    @Published var searchCategory: SearchCategory = .ktv
    @Published var searchResults: [OnlineTrack] = []
    @Published var isSearching: Bool = false
    @Published var isLoadingMore: Bool = false
    @Published var searchPage: Int = 1
    @Published var hasMoreSearch: Bool = false
    @Published var searchError: String? = nil

    // Downloads & Backing Matching
    @Published var downloads: [String: DownloadTaskState] = [:]
    @Published var backingMatches: [String: BackingMatchState] = [:]

    // Bilibili Account & QR Login
    @Published var biliAccount: BiliAccountInfo = BiliAccountInfo()
    @Published var showBiliLoginModal: Bool = false
    @Published var biliQrUrl: String? = nil
    @Published var biliQrStatus: String = "正在获取登录二维码..."
    private var biliQrPollTask: Task<Void, Never>?

    // Player & Lyrics & Scoring
    @Published var nowPlaying = NowPlayingState()
    @Published var playbackPositionMs: Int64 = 0
    @Published var showPlayerOverlay: Bool = false
    @Published var scoringMode: ScoringMode = .ambientMic
    @Published var liveScoring = LiveScoringState()
    @Published var scoreSummary: ScoreSummary? = nil

    // Hidden Shuffle-Loop Bag (decoupled from user queue!)
    @Published var isLoopEnabled: Bool = false
    @Published var shufflePreview: [SongItem] = []
    private var shuffleBag: [SongItem] = []
    private var nextQueueId: Int64 = 1
    private var nextScoreId: Int64 = 1

    // Remote QR Server & Danmaku
    @Published var serverRunning: Bool = false
    @Published var serverPort: Int = 18899
    @Published var hostIps: [String] = []
    @Published var danmakuList: [DanmakuMessage] = []

    // Toast & External Folder Import
    @Published var toastMessage: String? = nil
    @Published var isImportingFolder: Bool = false
    private var toastTask: Task<Void, Never>?

    var remoteUrl: String {
        let ip = hostIps.first ?? "192.168.1.1"
        return "http://\(ip):\(serverPort)"
    }

    var totalCacheBytes: Int64 {
        store.totalCacheBytes(for: songs)
    }

    var downloadedIds: Set<String> {
        Set(songs.map { $0.id })
    }

    var filteredLocalSongs: [SongItem] {
        let q = localFilter.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let filtered: [SongItem]
        if q.isEmpty {
            filtered = songs
        } else {
            filtered = songs.filter {
                $0.title.lowercased().contains(q)
                || $0.artist.lowercased().contains(q)
                || $0.pinyinInitials.lowercased().contains(q)
            }
        }
        switch sortOrder {
        case .byTime:
            return filtered.sorted { $0.addedAt > $1.addedAt }
        case .byName:
            return filtered.sorted { PinyinHelper.compareChinese($0.title, $1.title) }
        }
    }

    /// Upcoming 5 songs for the player HUD: user-ordered queue first, then hidden shuffle preview.
    var upcomingFiveTitles: [(title: String, badge: String)] {
        var list: [(String, String)] = queue.prefix(5).map { ($0.title, $0.orderedBy) }
        if isLoopEnabled && list.count < 5 {
            let need = 5 - list.count
            for s in shufflePreview.prefix(need) {
                list.append((s.title, "随机循环"))
            }
        }
        return list
    }

    init() {
        loadInitialData()
        setupPlayerCallbacks()
        setupScoringCallback()
        startNetworkMonitor()
        startHttpServer()

        Task {
            biliAccount = bilibiliApi.loadSavedAccount()
            if biliAccount.isLoggedIn {
                biliAccount = await bilibiliApi.refreshAccountProfile()
            }
        }
    }

    private func loadInitialData() {
        songs = store.loadSongs()
        queue = store.loadQueue()
        scores = store.loadScores()
        nextQueueId = (queue.map { $0.queueId }.max() ?? 0) + 1
        nextScoreId = (scores.map { $0.recordId }.max() ?? 0) + 1
    }

    private func setupPlayerCallbacks() {
        player.onPositionUpdate = { [weak self] posMs, durMs, isPlaying, isBuffering in
            guard let self = self else { return }
            self.playbackPositionMs = posMs
            if durMs > 0 && self.nowPlaying.durationMs != durMs {
                self.nowPlaying.durationMs = durMs
            }
            if self.nowPlaying.isPlaying != isPlaying {
                self.nowPlaying.isPlaying = isPlaying
            }
            if self.nowPlaying.isBuffering != isBuffering {
                self.nowPlaying.isBuffering = isBuffering
            }

            // Update lyric phrase context for live scoring
            let lyrics = self.nowPlaying.lyrics
            if !lyrics.isEmpty {
                let adjMs = posMs + self.nowPlaying.lyricsOffsetMs
                let idx = LyricsParser.findActiveLineIndex(lyrics: lyrics, positionMs: adjMs)
                let inPhrase = idx >= 0 && adjMs >= lyrics[idx].startMs && adjMs <= lyrics[idx].endMs
                self.scoringEngine.updateLyricContext(inActivePhrase: inPhrase, lineIndex: idx)
            } else {
                self.scoringEngine.updateLyricContext(inActivePhrase: isPlaying && posMs > 5000, lineIndex: Int(posMs / 4000))
            }
        }

        player.onFinished = { [weak self] in
            guard let self = self else { return }
            self.playNextFromQueue(showScoreModalIfEligible: true)
        }
    }

    private func setupScoringCallback() {
        scoringEngine.onStateChanged = { [weak self] state in
            self?.liveScoring = state
        }
    }

    private func startNetworkMonitor() {
        pathMonitor.pathUpdateHandler = { [weak self] path in
            let online = path.status == .satisfied
            let ips = KtvHttpServer.detectHostIps()
            Task { @MainActor [weak self] in
                self?.isOnline = online
                self?.hostIps = ips
            }
        }
        pathMonitor.start(queue: DispatchQueue(label: "com.wildktv.netmon"))
        hostIps = KtvHttpServer.detectHostIps()
    }

    func startHttpServer() {
        let srv = KtvHttpServer(bridge: self)
        self.httpServer = srv
        srv.start { [weak self] ok, boundPort in
            guard let self = self else { return }
            self.serverRunning = ok
            self.serverPort = boundPort
            self.hostIps = KtvHttpServer.detectHostIps()
        }
    }

    func refreshHostIps() {
        hostIps = KtvHttpServer.detectHostIps()
        if !serverRunning {
            startHttpServer()
        }
    }

    // MARK: - Scene Lifecycle (Auto-pause when backgrounded)

    func handleBackgrounded() {
        if nowPlaying.isPlaying {
            player.pause()
            nowPlaying.isPlaying = false
            scoringEngine.stopSession()
        }
    }

    func refreshLocalLibrary() {
        let fresh = store.loadSongs()
        songs = fresh
        rebuildShufflePreview()
    }

    // MARK: - Toast

    func showToast(_ message: String) {
        toastTask?.cancel()
        toastMessage = message
        toastTask = Task {
            try? await Task.sleep(nanoseconds: 2_600_000_000)
            if !Task.isCancelled {
                toastMessage = nil
            }
        }
    }

    // MARK: - Library Management & External WildKTV/ Folder Import

    func toggleSortOrder() {
        sortOrder = (sortOrder == .byTime) ? .byName : .byTime
    }

    func deleteSong(_ song: SongItem) {
        if nowPlaying.songId == song.id {
            stopPlayback()
        }
        store.deleteSongFiles(song)
        songs.removeAll { $0.id == song.id }
        store.saveSongs(songs)
        queue.removeAll { $0.songId == song.id }
        store.saveQueue(queue)
        shuffleBag.removeAll { $0.id == song.id }
        rebuildShufflePreview()
        showToast("已删除：\(song.title)")
    }

    func importExternalFolder(_ url: URL) {
        guard !isImportingFolder else { return }
        isImportingFolder = true
        let currentSongs = self.songs
        let storeRef = self.store
        Task.detached(priority: .userInitiated) {
            let result = storeRef.importFromExternalFolder(url, existingSongs: currentSongs)
            await MainActor.run { [weak self] in
                guard let self = self else { return }
                self.isImportingFolder = false
                if !result.imported.isEmpty {
                    self.songs = (result.imported + self.songs).sorted { $0.addedAt > $1.addedAt }
                    self.store.saveSongs(self.songs)
                    self.rebuildShufflePreview()
                    self.showToast("已导入 \(result.imported.count) 首歌曲（自动去重跳过 \(result.skipped) 首）")
                } else if result.skipped > 0 {
                    self.showToast("所选目录中的 \(result.skipped) 首歌已全部在本地曲库中")
                } else {
                    self.showToast("未在所选文件夹中找到可导入的 KTV 视频")
                }
            }
        }
    }

    // MARK: - Online Search

    func searchOnline(keyword: String? = nil, category: SearchCategory? = nil, loadMore: Bool = false) {
        let kw = (keyword ?? onlineKeyword).trimmingCharacters(in: .whitespacesAndNewlines)
        let cat = category ?? searchCategory
        guard !kw.isEmpty else { return }

        onlineKeyword = kw
        searchCategory = cat
        searchError = nil

        if loadMore {
            guard !isLoadingMore && !isSearching else { return }
            isLoadingMore = true
            let nextPage = searchPage + 1
            Task {
                let more = await bilibiliApi.searchTracks(keyword: kw, category: cat, page: nextPage)
                let seen = Set(searchResults.map { $0.bvid })
                let unique = more.filter { !seen.contains($0.bvid) }
                searchResults.append(contentsOf: unique)
                searchPage = nextPage
                hasMoreSearch = !unique.isEmpty && nextPage < 8
                isLoadingMore = false
                if unique.isEmpty {
                    showToast("已经到底了，没有更多结果")
                }
            }
        } else {
            isSearching = true
            searchPage = 1
            searchResults = []
            Task {
                let list = await bilibiliApi.searchTracks(keyword: kw, category: cat, page: 1)
                searchResults = list
                hasMoreSearch = !list.isEmpty
                isSearching = false
                if list.isEmpty {
                    searchError = "未找到相关视频，试试切换「综合搜歌」或更换关键词"
                }
            }
        }
    }

    // MARK: - Download & 3-Second Pure Backing Match

    func downloadTrack(_ track: OnlineTrack, playWhenDone: Bool = false, orderedBy: String? = nil) {
        if let existing = songs.first(where: { $0.id == track.id && $0.hasVideoFile }) {
            if playWhenDone {
                playLocalSong(existing)
            } else if let who = orderedBy {
                enqueueLocalSong(existing, orderedBy: who)
            } else {
                showToast("「\(existing.title)」已在离线曲库中")
            }
            return
        }
        guard downloads[track.id] == nil || downloads[track.id]?.isFailed == true else {
            showToast("正在缓存中，请稍候...")
            return
        }

        downloads[track.id] = DownloadTaskState(
            songId: track.id, title: track.cleanTitle,
            progress: 0.01, downloadedMb: 0, totalMb: 0,
            statusText: "准备下载..."
        )

        Task {
            let saved = await downloader.downloadTrack(track) { [weak self] state in
                Task { @MainActor [weak self] in
                    self?.downloads[track.id] = state
                }
            }
            if let song = saved {
                songs.removeAll { $0.id == song.id }
                songs.insert(song, at: 0)
                store.saveSongs(songs)
                rebuildShufflePreview()
                downloads.removeValue(forKey: track.id)
                showToast("已离线缓存：\(song.title)")

                if playWhenDone {
                    playLocalSong(song)
                } else if let who = orderedBy {
                    enqueueLocalSong(song, orderedBy: who)
                }
            }
        }
    }

    func matchPureBacking(for song: SongItem) {
        guard backingMatches[song.id] == nil || backingMatches[song.id]?.isFailed == true else {
            showToast("正在匹配纯伴奏中...")
            return
        }
        backingMatches[song.id] = BackingMatchState(
            songId: song.id, title: song.title, progress: 0.05, statusText: "正在匹配纯伴奏..."
        )

        Task {
            let outcome = await backingMatcher.matchPureBacking(for: song) { [weak self] p, msg in
                Task { @MainActor [weak self] in
                    self?.backingMatches[song.id] = BackingMatchState(
                        songId: song.id, title: song.title, progress: p, statusText: msg
                    )
                }
            }
            if outcome.success, let wavPath = outcome.backingWavPath {
                if let idx = songs.firstIndex(where: { $0.id == song.id }) {
                    songs[idx].localBackingPath = wavPath
                    let vSize = Int64((try? FileManager.default.attributesOfItem(atPath: songs[idx].localVideoPath ?? "")[.size] as? Int64) ?? 0)
                    let bSize = Int64((try? FileManager.default.attributesOfItem(atPath: wavPath)[.size] as? Int64) ?? 0)
                    songs[idx].fileSizeBytes = vSize + bSize
                    store.saveSongs(songs)

                    if nowPlaying.songId == song.id {
                        let pos = playbackPositionMs
                        let mode = nowPlaying.vocalMode
                        let updatedSong = songs[idx]
                        await reloadCurrentSongWithBacking(updatedSong, seekMs: pos, mode: mode)
                    }
                }
                backingMatches.removeValue(forKey: song.id)
                showToast(outcome.message)
            } else {
                backingMatches[song.id] = BackingMatchState(
                    songId: song.id, title: song.title, progress: 0, statusText: outcome.message, isFailed: true
                )
                showToast(outcome.message)
                try? await Task.sleep(nanoseconds: 4_000_000_000)
                if backingMatches[song.id]?.isFailed == true {
                    backingMatches.removeValue(forKey: song.id)
                }
            }
        }
    }

    private func reloadCurrentSongWithBacking(_ song: SongItem, seekMs: Int64, mode: VocalMode) async {
        guard let vPath = song.localVideoPath else { return }
        let bkURL = song.localBackingPath.map { URL(fileURLWithPath: $0) }
        _ = await player.loadAndPlay(videoURL: URL(fileURLWithPath: vPath), backingWavURL: bkURL, vocalMode: mode)
        player.seek(toMs: seekMs)
        nowPlaying.hasPureBacking = song.hasBackingTrack
        nowPlaying.activeSong = song
    }

    // MARK: - Playback Control (Defaults: Original Vocal + Lyrics OFF)

    func playLocalSong(_ song: SongItem) {
        guard let vPath = song.localVideoPath, FileManager.default.fileExists(atPath: vPath) else {
            showToast("视频文件不存在，请重新下载")
            return
        }

        // Load lyrics from local .lrc file
        var parsedLyrics: [LyricLine] = []
        if let lp = song.localLyricsPath, let raw = try? String(contentsOfFile: lp, encoding: .utf8) {
            parsedLyrics = LyricsParser.parse(raw)
        }

        // Locked-in preferences: default ORIGINAL vocal, default LYRICS OFF!
        let defaultVocal = VocalMode.original
        nowPlaying = NowPlayingState(
            songId: song.id,
            title: song.title,
            artist: song.artist,
            coverUrl: song.coverUrl,
            isPlaying: true,
            isBuffering: true,
            durationMs: Int64(song.durationSec) * 1000,
            vocalMode: defaultVocal,
            showLyrics: false,
            lyricsOffsetMs: song.lyricsOffsetMs,
            hasPureBacking: song.hasBackingTrack,
            isLocalOffline: true,
            activeSong: song,
            lyrics: parsedLyrics
        )
        playbackPositionMs = 0
        showPlayerOverlay = true
        scoreSummary = nil

        if let idx = songs.firstIndex(where: { $0.id == song.id }) {
            songs[idx].playCount += 1
            store.saveSongs(songs)
        }

        let bkURL = song.localBackingPath.map { URL(fileURLWithPath: $0) }
        Task {
            _ = await player.loadAndPlay(videoURL: URL(fileURLWithPath: vPath), backingWavURL: bkURL, vocalMode: defaultVocal)
            scoringEngine.startSession(mode: scoringMode)

            // Lazily fetch lyrics in background if missing and online
            if parsedLyrics.isEmpty && isOnline {
                if let fetched = await lyricsApi.fetchLyrics(title: song.title, artist: song.artist), !fetched.isEmpty {
                    let vURL = URL(fileURLWithPath: vPath)
                    let lrcURL = vURL.deletingLastPathComponent().appendingPathComponent("\(vURL.deletingPathExtension().lastPathComponent).lrc")
                    try? fetched.write(to: lrcURL, atomically: true, encoding: .utf8)
                    let newParsed = LyricsParser.parse(fetched)
                    if let idx = songs.firstIndex(where: { $0.id == song.id }) {
                        songs[idx].localLyricsPath = lrcURL.path
                        store.saveSongs(songs)
                    }
                    if nowPlaying.songId == song.id {
                        nowPlaying.lyrics = newParsed
                    }
                }
            }
        }
    }

    func playOnlineTrackDirect(_ track: OnlineTrack) {
        if let local = songs.first(where: { $0.id == track.id && $0.hasVideoFile }) {
            playLocalSong(local)
            return
        }
        showToast("正在缓冲在线播放：\(track.cleanTitle)...")
        Task {
            guard let stream = await bilibiliApi.resolveMp4Stream(bvid: track.bvid),
                  let url = URL(string: stream.mp4Url) else {
                showToast("无法获取在线视频直链，请尝试先点「缓存离线」")
                return
            }
            let cookie = await bilibiliApi.ensureCookie()
            var headers = [
                "User-Agent": BilibiliApi.userAgent,
                "Referer": BilibiliApi.referer
            ]
            if !cookie.isEmpty { headers["Cookie"] = cookie }

            let defaultVocal = VocalMode.original
            nowPlaying = NowPlayingState(
                songId: track.id,
                title: track.cleanTitle,
                artist: track.artist,
                coverUrl: track.coverUrl,
                isPlaying: true,
                isBuffering: true,
                durationMs: Int64(track.durationSec) * 1000,
                vocalMode: defaultVocal,
                showLyrics: false,
                lyricsOffsetMs: 0,
                hasPureBacking: false,
                isLocalOffline: false,
                activeSong: nil,
                lyrics: []
            )
            playbackPositionMs = 0
            showPlayerOverlay = true
            scoreSummary = nil

            _ = await player.loadAndPlay(videoURL: url, backingWavURL: nil, headers: headers, vocalMode: defaultVocal)
            scoringEngine.startSession(mode: scoringMode)

            if let fetched = await lyricsApi.fetchLyrics(title: track.cleanTitle, artist: track.artist) {
                if nowPlaying.songId == track.id {
                    nowPlaying.lyrics = LyricsParser.parse(fetched)
                }
            }
        }
    }

    func togglePlayPause() {
        let playing = player.togglePlayPause()
        nowPlaying.isPlaying = playing
    }

    func replayCurrent() {
        player.replay()
        playbackPositionMs = 0
        nowPlaying.isPlaying = true
        scoringEngine.startSession(mode: scoringMode)
        showToast("重唱：\(nowPlaying.title)")
    }

    func seek(toMs ms: Int64) {
        player.seek(toMs: ms)
        playbackPositionMs = ms
    }

    func toggleVocalMode() {
        let next = nowPlaying.vocalMode.next()
        nowPlaying.vocalMode = next
        player.setVocalMode(next)
        if next == .accompaniment && !nowPlaying.hasPureBacking {
            showToast("已切至智能消音伴奏（可在曲库点「3秒配伴奏」升级原版纯伴奏）")
        } else {
            showToast("已切换：\(next.label)")
        }
    }

    func toggleLyrics() {
        nowPlaying.showLyrics.toggle()
    }

    func adjustLyricsOffset(_ deltaMs: Int64) {
        let updated = max(-10_000, min(10_000, nowPlaying.lyricsOffsetMs + deltaMs))
        nowPlaying.lyricsOffsetMs = updated
        if let idx = songs.firstIndex(where: { $0.id == nowPlaying.songId }) {
            songs[idx].lyricsOffsetMs = updated
            store.saveSongs(songs)
            store.updateMetaOffset(song: songs[idx], newOffsetMs: updated)
        }
        let secStr = String(format: "%+.1fs", Double(updated) / 1000.0)
        showToast("歌词偏移：\(secStr)")
    }

    func setScoringMode(_ mode: ScoringMode) {
        scoringMode = mode
        if showPlayerOverlay && !nowPlaying.songId.isEmpty {
            scoringEngine.startSession(mode: mode)
        }
        showToast("评分模式：\(mode.label)")
    }

    func stopPlayback() {
        player.stop()
        scoringEngine.stopSession()
        nowPlaying = NowPlayingState()
        playbackPositionMs = 0
        showPlayerOverlay = false
    }

    // MARK: - Queue & Decoupled Offline Shuffle-Loop

    func enqueueLocalSong(_ song: SongItem, orderedBy: String = "主机点歌") {
        let item = QueueItem(
            queueId: nextQueueId,
            songId: song.id,
            title: song.title,
            artist: song.artist,
            coverUrl: song.coverUrl,
            durationSec: song.durationSec,
            sourceBvid: song.sourceBvid,
            orderedBy: orderedBy,
            position: Int64(Date().timeIntervalSince1970 * 1000.0) + nextQueueId
        )
        nextQueueId += 1
        queue.append(item)
        store.saveQueue(queue)
        showToast("已加入队列：\(song.title)")
    }

    func enqueueOnlineTrack(_ track: OnlineTrack, orderedBy: String = "主机点歌", autoDownload: Bool = true) {
        if let existing = songs.first(where: { $0.id == track.id && $0.hasVideoFile }) {
            enqueueLocalSong(existing, orderedBy: orderedBy)
            return
        }
        let item = QueueItem(
            queueId: nextQueueId,
            songId: track.id,
            title: track.cleanTitle,
            artist: track.artist,
            coverUrl: track.coverUrl,
            durationSec: track.durationSec,
            sourceBvid: track.bvid,
            orderedBy: orderedBy,
            position: Int64(Date().timeIntervalSince1970 * 1000.0) + nextQueueId
        )
        nextQueueId += 1
        queue.append(item)
        store.saveQueue(queue)
        if autoDownload {
            downloadTrack(track, playWhenDone: false)
        }
        showToast("已点歌并开始缓存：\(track.cleanTitle)")
    }

    func pinQueueItem(_ queueId: Int64) {
        guard let idx = queue.firstIndex(where: { $0.queueId == queueId }), idx > 0 else { return }
        var item = queue.remove(at: idx)
        let minPos = (queue.first?.position ?? Int64(Date().timeIntervalSince1970 * 1000.0)) - 1000
        item.position = minPos
        queue.insert(item, at: 0)
        store.saveQueue(queue)
        showToast("已置顶：\(item.title)")
    }

    func removeQueueItem(_ queueId: Int64) {
        queue.removeAll { $0.queueId == queueId }
        store.saveQueue(queue)
    }

    func clearQueue() {
        queue.removeAll()
        store.saveQueue(queue)
        showToast("已清空点歌队列")
    }

    func toggleOfflineShuffleLoop() {
        if isLoopEnabled {
            isLoopEnabled = false
            shuffleBag.removeAll()
            shufflePreview.removeAll()
            showToast("已关闭离线随机循环")
            return
        }
        guard !songs.isEmpty else {
            showToast("离线曲库暂无歌曲，先去联网搜歌缓存几首吧")
            return
        }
        isLoopEnabled = true
        refillShuffleBag(avoidSongId: nowPlaying.songId)
        showToast("已开启离线随机循环（点新歌自动优先插播）")
        if nowPlaying.songId.isEmpty {
            playNextFromQueue(showScoreModalIfEligible: false)
        }
    }

    private func refillShuffleBag(avoidSongId: String?) {
        var pool = songs.shuffled()
        if pool.count > 1, let avoid = avoidSongId, pool.first?.id == avoid {
            pool.append(pool.removeFirst())
        }
        shuffleBag = pool
        rebuildShufflePreview()
    }

    private func rebuildShufflePreview() {
        guard isLoopEnabled else {
            shufflePreview = []
            return
        }
        let validIds = Set(songs.map { $0.id })
        shuffleBag = shuffleBag.filter { validIds.contains($0.id) }
        if shuffleBag.isEmpty && !songs.isEmpty {
            var pool = songs.shuffled()
            if pool.count > 1, pool.first?.id == nowPlaying.songId {
                pool.append(pool.removeFirst())
            }
            shuffleBag = pool
        }
        shufflePreview = Array(shuffleBag.prefix(5))
    }

    func playNextFromQueue(showScoreModalIfEligible: Bool) {
        // Summarize score of finished song if eligible
        if showScoreModalIfEligible && !nowPlaying.songId.isEmpty {
            if let summary = scoringEngine.finishAndSummarize(
                songId: nowPlaying.songId,
                songTitle: nowPlaying.title,
                artist: nowPlaying.artist
            ) {
                scoreSummary = summary
                let rec = ScoreRecord(
                    recordId: nextScoreId,
                    songId: summary.songId,
                    songTitle: summary.songTitle,
                    artist: summary.artist,
                    score: summary.totalScore,
                    rank: summary.rank,
                    pitchScore: summary.pitchScore,
                    rhythmScore: summary.rhythmScore,
                    stabilityScore: summary.stabilityScore,
                    scoringMode: scoringMode.label,
                    timestamp: Int64(Date().timeIntervalSince1970 * 1000.0)
                )
                nextScoreId += 1
                scores.insert(rec, at: 0)
                scores.sort { $0.score > $1.score }
                store.saveScores(scores)
            }
        } else {
            scoringEngine.stopSession()
        }

        // 1. User-ordered queue ALWAYS plays first!
        if !queue.isEmpty {
            let nextItem = queue.removeFirst()
            store.saveQueue(queue)
            if let local = songs.first(where: { $0.id == nextItem.songId && $0.hasVideoFile }) {
                playLocalSong(local)
                return
            } else if let bvid = nextItem.sourceBvid, !bvid.isEmpty {
                let track = OnlineTrack(
                    id: nextItem.songId, bvid: bvid, title: nextItem.title,
                    cleanTitle: nextItem.title, artist: nextItem.artist,
                    durationSec: nextItem.durationSec, coverUrl: nextItem.coverUrl,
                    playCountText: "", isKtvLikely: true
                )
                playOnlineTrackDirect(track)
                return
            }
        }

        // 2. Hidden offline shuffle-loop bag when user queue is empty
        if isLoopEnabled {
            if songs.isEmpty {
                isLoopEnabled = false
                shuffleBag.removeAll()
                shufflePreview.removeAll()
                stopPlayback()
                showToast("离线曲库为空，已关闭随机循环")
                return
            }
            if shuffleBag.isEmpty {
                refillShuffleBag(avoidSongId: nowPlaying.songId)
            }
            if !shuffleBag.isEmpty {
                let nextSong = shuffleBag.removeFirst()
                rebuildShufflePreview()
                playLocalSong(nextSong)
                return
            }
        }

        // 3. Queue empty & shuffle OFF -> stop cleanly
        stopPlayback()
        showToast("已播完所有已点歌曲")
    }

    // MARK: - Bilibili QR Login

    func openBiliLoginModal() {
        showBiliLoginModal = true
        refreshBiliLoginQr()
    }

    func closeBiliLoginModal() {
        biliQrPollTask?.cancel()
        biliQrPollTask = nil
        showBiliLoginModal = false
    }

    func refreshBiliLoginQr() {
        biliQrPollTask?.cancel()
        biliQrUrl = nil
        biliQrStatus = "正在获取 B 站登录二维码..."

        biliQrPollTask = Task {
            guard let session = await bilibiliApi.generateLoginQr() else {
                biliQrStatus = "获取二维码失败，请检查网络后重试"
                return
            }
            biliQrUrl = session.qrUrl
            biliQrStatus = "请用手机「哔哩哔哩」App 扫码解锁 1080P"

            for _ in 0..<60 {
                if Task.isCancelled { return }
                try? await Task.sleep(nanoseconds: 2_500_000_000)
                if Task.isCancelled { return }
                let res = await bilibiliApi.pollLoginQr(qrKey: session.qrKey)
                biliQrStatus = res.message
                if res.code == 0 {
                    if let acc = res.account { biliAccount = acc }
                    showToast("B 站登录成功！后续缓存自动解锁 1080P")
                    try? await Task.sleep(nanoseconds: 900_000_000)
                    closeBiliLoginModal()
                    return
                } else if res.code == 86038 {
                    return
                }
            }
        }
    }

    func logoutBili() {
        bilibiliApi.logout()
        biliAccount = BiliAccountInfo()
        showToast("已退出 B 站账号")
    }

    // MARK: - Danmaku

    func addDanmaku(text: String, sender: String) {
        let palette: [UInt32] = [0x00E5FF, 0xFF2E93, 0xFFC93C, 0x22C55E, 0xA855F7]
        let color = palette[Int.random(in: 0..<palette.count)]
        let msg = DanmakuMessage(text: text, sender: sender, colorHex: color)
        danmakuList.append(msg)
        if danmakuList.count > 12 {
            danmakuList.removeFirst(danmakuList.count - 12)
        }
        Task {
            try? await Task.sleep(nanoseconds: 6_500_000_000)
            danmakuList.removeAll { $0.id == msg.id }
        }
    }
}

// MARK: - KtvRemoteBridge (HTTP :18899 Mobile QR Remote Integration)

extension KtvViewModel: KtvRemoteBridge {
    nonisolated func getNowPlayingDict() async -> [String: Any] {
        await MainActor.run {
            [
                "songId": nowPlaying.songId,
                "title": nowPlaying.title,
                "artist": nowPlaying.artist,
                "isPlaying": nowPlaying.isPlaying,
                "vocalMode": nowPlaying.vocalMode.shortLabel,
                "keyShift": 0,
                "loopEnabled": isLoopEnabled,
                "score": liveScoring.currentScore
            ]
        }
    }

    nonisolated func getQueueList() async -> [QueueItem] {
        await MainActor.run { queue }
    }

    nonisolated func getLocalSongs() async -> [SongItem] {
        await MainActor.run { songs }
    }

    nonisolated func searchOnline(keyword: String, page: Int, allMode: Bool) async -> [OnlineTrack] {
        await bilibiliApi.searchTracks(keyword: keyword, category: allMode ? .all : .ktv, page: page)
    }

    nonisolated func enqueueLocal(songId: String, orderedBy: String) async {
        await MainActor.run {
            if let song = songs.first(where: { $0.id == songId }) {
                enqueueLocalSong(song, orderedBy: orderedBy)
            }
        }
    }

    nonisolated func enqueueOnline(track: OnlineTrack, orderedBy: String, autoDownload: Bool) async {
        await MainActor.run {
            enqueueOnlineTrack(track, orderedBy: orderedBy, autoDownload: autoDownload)
        }
    }

    nonisolated func onRemotePinQueueItem(queueId: Int64) async {
        await MainActor.run { pinQueueItem(queueId) }
    }

    nonisolated func onRemoteRemoveQueueItem(queueId: Int64) async {
        await MainActor.run { removeQueueItem(queueId) }
    }

    nonisolated func remoteControl(action: String) async {
        await MainActor.run {
            switch action {
            case "start_play":
                if nowPlaying.songId.isEmpty {
                    playNextFromQueue(showScoreModalIfEligible: false)
                } else if !nowPlaying.isPlaying {
                    togglePlayPause()
                }
            case "toggle_pause":
                togglePlayPause()
            case "skip":
                playNextFromQueue(showScoreModalIfEligible: false)
            case "replay":
                replayCurrent()
            case "vocal_mode":
                toggleVocalMode()
            default:
                break
            }
        }
    }

    nonisolated func postDanmaku(text: String, sender: String) async {
        await MainActor.run {
            addDanmaku(text: text, sender: sender)
        }
    }
}
