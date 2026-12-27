import Foundation
import CryptoKit

/// Persists songs, queue, and score records in Application Support, and manages the
/// portable `Documents/WildKTV/` folder (100% compatible with Android WildKTV USB format:
/// `<stem>.mp4`, `<stem>_backing.wav`, `<stem>.lrc`, `<stem>.jpg`, `<stem>.meta.json`).
final class LibraryStore {
    static let portableFolderName = "WildKTV"
    private static let videoExtensions: Set<String> = ["mp4", "m4v", "mov", "mkv", "webm", "ts"]
    private static let audioExtensions: Set<String> = ["mp3", "m4a", "wav", "aac", "flac", "aiff"]
    private static let playableExtensions: Set<String> = videoExtensions.union(audioExtensions)
    private static let excludedDirs: Set<String> = [
        "system volume information",
        "$recycle.bin",
        "recycler",
        "lost.dir",
        "found.000",
        "android",
        "node_modules",
        "__pycache__"
    ]

    static func isAudioFile(_ pathOrName: String?) -> Bool {
        guard let raw = pathOrName, !raw.isEmpty else { return false }
        let ext = URL(fileURLWithPath: raw).pathExtension.lowercased()
        return audioExtensions.contains(ext)
    }

    static func stableMediaId(relativePath: String) -> String {
        let norm = relativePath.replacingOccurrences(of: "\\", with: "/").lowercased()
        let digest = SHA256.hash(data: Data(norm.utf8))
        let hex = digest.prefix(6).map { String(format: "%02x", $0) }.joined()
        return "local_m_\(hex)"
    }

    private let fm = FileManager.default
    private let encoder: JSONEncoder = {
        let e = JSONEncoder()
        e.outputFormatting = [.prettyPrinted, .sortedKeys]
        return e
    }()
    private let decoder = JSONDecoder()

    let songsDir: URL
    private let stateDir: URL
    private let songsDbURL: URL
    private let queueDbURL: URL
    private let scoresDbURL: URL

    private let usbBookmarkKey = "wildktv_usb_bookmark_v1"
    private let storageTargetKey = "wildktv_storage_target_v1"
    private let usbLock = NSLock()
    private var activeUsbAccessURL: URL?
    private var activeUsbRootURL: URL?
    private var activeUsbLibraryURL: URL?

    init() {
        let docs = fm.urls(for: .documentDirectory, in: .userDomainMask).first!
        self.songsDir = docs.appendingPathComponent(Self.portableFolderName, isDirectory: true)
        let appSupport = fm.urls(for: .applicationSupportDirectory, in: .userDomainMask).first!
        self.stateDir = appSupport.appendingPathComponent("WildKTVState", isDirectory: true)
        self.songsDbURL = stateDir.appendingPathComponent("songs.json")
        self.queueDbURL = stateDir.appendingPathComponent("queue.json")
        self.scoresDbURL = stateDir.appendingPathComponent("scores.json")

        try? fm.createDirectory(at: songsDir, withIntermediateDirectories: true)
        try? fm.createDirectory(at: stateDir, withIntermediateDirectories: true)
    }

    // MARK: - Safe Key & Dedup Helpers

    static func safeKeyForId(_ id: String) -> String {
        let allowed = CharacterSet(charactersIn: "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_-")
        return String(id.unicodeScalars.map { allowed.contains($0) ? Character($0) : "_" })
    }

    static func normalizeDedupKey(title: String, artist: String) -> String {
        let stripSet = CharacterSet.whitespacesAndNewlines
            .union(.punctuationCharacters)
            .union(CharacterSet(charactersIn: "【】（）《》「」·—_-"))
        let normTitle = String(title.lowercased().unicodeScalars.filter { !stripSet.contains($0) })
        let normArtist = String(artist.lowercased().unicodeScalars.filter { !stripSet.contains($0) })
        if normArtist.isEmpty || normArtist == "本地曲库" || normArtist == "u盘曲库" || normArtist == "外部导入" {
            return normTitle
        }
        return "\(normTitle)|\(normArtist)"
    }

    // MARK: - Portable .meta.json (100% compatible with Android WildKTV/ USB format)

    struct PortableMeta: Codable {
        let id: String
        let title: String
        let artist: String
        let durationSec: Int
        let coverUrl: String
        let sourceBvid: String
        let isKtvTrack: Bool
        let lyricsOffsetMs: Int64
        let addedAt: Int64
    }

    @discardableResult
    func writeMetaJson(in dir: URL, safeKey: String, song: SongItem) -> URL? {
        try? fm.createDirectory(at: dir, withIntermediateDirectories: true)
        let meta = PortableMeta(
            id: song.id,
            title: song.title,
            artist: song.artist,
            durationSec: song.durationSec,
            coverUrl: song.coverUrl,
            sourceBvid: song.sourceBvid ?? "",
            isKtvTrack: song.isKtvTrack,
            lyricsOffsetMs: song.lyricsOffsetMs,
            addedAt: song.addedAt
        )
        let metaURL = dir.appendingPathComponent("\(safeKey).meta.json")
        guard let data = try? encoder.encode(meta) else { return nil }
        try? data.write(to: metaURL, options: .atomic)
        return metaURL
    }

    func updateMetaOffset(song: SongItem, newOffsetMs: Int64) {
        guard let videoPath = song.localVideoPath else { return }
        let videoURL = URL(fileURLWithPath: videoPath)
        let stem = videoURL.deletingPathExtension().lastPathComponent
        var updated = song
        updated.lyricsOffsetMs = newOffsetMs
        writeMetaJson(in: videoURL.deletingLastPathComponent(), safeKey: stem, song: updated)
    }

    // MARK: - Load / Save State

    func loadSongs() -> [SongItem] {
        var dbSongs: [SongItem] = []
        if let data = try? Data(contentsOf: songsDbURL),
           let decoded = try? decoder.decode([SongItem].self, from: data) {
            dbSongs = decoded.filter { $0.hasVideoFile }
        }
        // Also scan Documents/WildKTV/ so any songs copied via Files app or iTunes/Apple Devices show up immediately!
        let scanned = scanDirectory(songsDir)
        let merged = mergeSongs(primary: dbSongs, scanned: scanned)
        saveSongs(merged)
        return merged
    }

    func saveSongs(_ songs: [SongItem]) {
        if let data = try? encoder.encode(songs) {
            try? data.write(to: songsDbURL, options: .atomic)
        }
    }

    func loadQueue() -> [QueueItem] {
        guard let data = try? Data(contentsOf: queueDbURL),
              let decoded = try? decoder.decode([QueueItem].self, from: data) else {
            return []
        }
        // Filter legacy auto-dumped loop items just like Android's clearLegacyLoopItems()
        return decoded
            .filter { $0.orderedBy != "随机循环" && $0.orderedBy != "循环队列" }
            .sorted { $0.position < $1.position }
    }

    func saveQueue(_ queue: [QueueItem]) {
        if let data = try? encoder.encode(queue) {
            try? data.write(to: queueDbURL, options: .atomic)
        }
    }

    func loadScores() -> [ScoreRecord] {
        guard let data = try? Data(contentsOf: scoresDbURL),
              let decoded = try? decoder.decode([ScoreRecord].self, from: data) else {
            return []
        }
        return decoded.sorted { $0.score > $1.score }
    }

    func saveScores(_ scores: [ScoreRecord]) {
        let trimmed = Array(scores.sorted { $0.score > $1.score }.prefix(100))
        if let data = try? encoder.encode(trimmed) {
            try? data.write(to: scoresDbURL, options: .atomic)
        }
    }

    // MARK: - USB Direct Mount (Security-Scoped Bookmark, Zero-Copy Playback & Cross-Device WildKTV/)

    func loadSavedStorageTarget() -> StorageTarget {
        guard let raw = UserDefaults.standard.string(forKey: storageTargetKey),
              let parsed = StorageTarget(rawValue: raw) else {
            return .internalStorage
        }
        return parsed
    }

    func saveStorageTarget(_ target: StorageTarget) {
        UserDefaults.standard.set(target.rawValue, forKey: storageTargetKey)
    }

    func mountUsbFolder(_ pickedURL: URL) -> UsbMountInfo? {
        usbLock.lock()
        defer { usbLock.unlock() }
        releaseUsbSecurityScopeLocked()
        let accessed = pickedURL.startAccessingSecurityScopedResource()
        if accessed {
            activeUsbAccessURL = pickedURL
        }
        if let bookmark = try? pickedURL.bookmarkData(options: [], includingResourceValuesForKeys: nil, relativeTo: nil) {
            UserDefaults.standard.set(bookmark, forKey: usbBookmarkKey)
        }
        return activateUsbURLLocked(pickedURL)
    }

    func restoreSavedUsbMount() -> UsbMountInfo? {
        usbLock.lock()
        defer { usbLock.unlock() }
        if let existing = activeUsbRootURL, fm.fileExists(atPath: existing.path) {
            return buildUsbMountInfo(rootURL: existing, libraryURL: activeUsbLibraryURL ?? existing)
        }
        releaseUsbSecurityScopeLocked()
        guard let data = UserDefaults.standard.data(forKey: usbBookmarkKey) else { return nil }
        var isStale = false
        guard let resolved = try? URL(
            resolvingBookmarkData: data,
            options: [],
            relativeTo: nil,
            bookmarkDataIsStale: &isStale
        ) else {
            return nil
        }
        let accessed = resolved.startAccessingSecurityScopedResource()
        if accessed {
            activeUsbAccessURL = resolved
        }
        guard fm.fileExists(atPath: resolved.path) else {
            releaseUsbSecurityScopeLocked()
            return nil
        }
        if isStale, let fresh = try? resolved.bookmarkData(options: [], includingResourceValuesForKeys: nil, relativeTo: nil) {
            UserDefaults.standard.set(fresh, forKey: usbBookmarkKey)
        }
        return activateUsbURLLocked(resolved)
    }

    func currentUsbMountInfoIfAccessible() -> UsbMountInfo? {
        usbLock.lock()
        defer { usbLock.unlock() }
        return currentUsbMountInfoIfAccessibleLocked()
    }

    private func currentUsbMountInfoIfAccessibleLocked() -> UsbMountInfo? {
        guard let root = activeUsbRootURL, let lib = activeUsbLibraryURL else { return nil }
        var isDir: ObjCBool = false
        guard fm.fileExists(atPath: root.path, isDirectory: &isDir), isDir.boolValue else {
            releaseUsbSecurityScopeLocked()
            return nil
        }
        // Probe directory listing to detect cleanly if external USB drive was physically unplugged
        guard (try? fm.contentsOfDirectory(atPath: root.path)) != nil else {
            releaseUsbSecurityScopeLocked()
            return nil
        }
        return buildUsbMountInfo(rootURL: root, libraryURL: lib)
    }

    func unmountUsb(clearBookmark: Bool) {
        usbLock.lock()
        defer { usbLock.unlock() }
        releaseUsbSecurityScopeLocked()
        if clearBookmark {
            UserDefaults.standard.removeObject(forKey: usbBookmarkKey)
        }
    }

    private func releaseUsbSecurityScopeLocked() {
        if let url = activeUsbAccessURL {
            url.stopAccessingSecurityScopedResource()
        }
        activeUsbAccessURL = nil
        activeUsbRootURL = nil
        activeUsbLibraryURL = nil
    }

    private func activateUsbURLLocked(_ url: URL) -> UsbMountInfo? {
        var isDir: ObjCBool = false
        guard fm.fileExists(atPath: url.path, isDirectory: &isDir), isDir.boolValue else {
            releaseUsbSecurityScopeLocked()
            return nil
        }
        let rootURL = url
        let libraryURL: URL
        if url.lastPathComponent.caseInsensitiveCompare(Self.portableFolderName) == .orderedSame {
            libraryURL = url
        } else {
            libraryURL = url.appendingPathComponent(Self.portableFolderName, isDirectory: true)
        }
        activeUsbRootURL = rootURL
        activeUsbLibraryURL = libraryURL
        return buildUsbMountInfo(rootURL: rootURL, libraryURL: libraryURL)
    }

    private func buildUsbMountInfo(rootURL: URL, libraryURL: URL) -> UsbMountInfo {
        let vals = try? rootURL.resourceValues(forKeys: [
            .volumeNameKey,
            .volumeAvailableCapacityForImportantUsageKey,
            .volumeAvailableCapacityKey,
            .volumeTotalCapacityKey
        ])
        let label = (vals?.volumeName?.isEmpty == false ? vals?.volumeName : nil) ?? rootURL.lastPathComponent
        let freeBytes: Int64 = vals?.volumeAvailableCapacityForImportantUsage
            ?? vals?.volumeAvailableCapacity.map { Int64($0) }
            ?? 0
        let totalBytes: Int64 = vals?.volumeTotalCapacity.map { Int64($0) } ?? 0
        return UsbMountInfo(
            name: label.isEmpty ? "外接 U 盘" : label,
            rootPath: rootURL.path,
            libraryPath: libraryURL.path,
            freeBytes: freeBytes,
            totalBytes: totalBytes
        )
    }

    func writableUsbLibraryDir() -> URL? {
        usbLock.lock()
        let lib = activeUsbLibraryURL
        let accessible = (currentUsbMountInfoIfAccessibleLocked() != nil)
        usbLock.unlock()
        guard let lib = lib, accessible else { return nil }
        if !fm.fileExists(atPath: lib.path) {
            do {
                try fm.createDirectory(at: lib, withIntermediateDirectories: true)
            } catch {
                return nil
            }
        }
        return fm.isWritableFile(atPath: lib.path) ? lib : nil
    }

    func scanMountedUsb() -> [SongItem] {
        usbLock.lock()
        let root = activeUsbRootURL
        let lib = activeUsbLibraryURL
        let accessible = (currentUsbMountInfoIfAccessibleLocked() != nil)
        usbLock.unlock()
        guard let root = root, let lib = lib, accessible else {
            return []
        }
        var results: [SongItem] = []
        var seenIds = Set<String>()
        var seenPaths = Set<String>()

        // Phase 1: Scan WildKTV/ first so app-downloaded songs keep full .meta.json / backing / lyrics / cover
        if fm.fileExists(atPath: lib.path) {
            let wildSongs = scanDirectory(lib, maxDepth: 3, sourceTypeOverride: "usb", labelPrefix: "U盘")
            for s in wildSongs {
                if seenIds.insert(s.id).inserted {
                    if let vp = s.localVideoPath { seenPaths.insert(URL(fileURLWithPath: vp).standardizedFileURL.path) }
                    results.append(s)
                }
            }
        }

        // Phase 2: Scan rest of mounted USB volume for any playable MP4/MOV/MP3/M4A/FLAC/WAV files
        if root.standardizedFileURL.path != lib.standardizedFileURL.path {
            let extraSongs = scanDirectory(
                root,
                maxDepth: 5,
                sourceTypeOverride: "usb",
                labelPrefix: "U盘",
                extraSkipDirs: [Self.portableFolderName.lowercased()]
            )
            for s in extraSongs {
                let normPath = s.localVideoPath.map { URL(fileURLWithPath: $0).standardizedFileURL.path } ?? ""
                if !normPath.isEmpty && !seenPaths.insert(normPath).inserted { continue }
                if seenIds.insert(s.id).inserted {
                    results.append(s)
                }
            }
        }
        return results.sorted { $0.addedAt > $1.addedAt }
    }

    func mergeLocalAndUsb(local: [SongItem], usb: [SongItem]) -> [SongItem] {
        if usb.isEmpty { return local.sorted { $0.addedAt > $1.addedAt } }
        if local.isEmpty { return usb.sorted { $0.addedAt > $1.addedAt } }

        var seenIds = Set<String>()
        var seenBvids = Set<String>()
        var seenKeys = Set<String>()
        var merged: [SongItem] = []

        for s in usb {
            seenIds.insert(s.id)
            if let bv = s.sourceBvid, !bv.isEmpty { seenBvids.insert(bv) }
            let k = Self.normalizeDedupKey(title: s.title, artist: s.artist)
            if !k.isEmpty { seenKeys.insert(k) }
            merged.append(s)
        }
        for s in local {
            let bvDup = s.sourceBvid.map { !$0.isEmpty && seenBvids.contains($0) } ?? false
            let k = Self.normalizeDedupKey(title: s.title, artist: s.artist)
            let kDup = !k.isEmpty && seenKeys.contains(k)
            if !seenIds.contains(s.id) && !bvDup && !kDup {
                seenIds.insert(s.id)
                merged.append(s)
            }
        }
        return merged.sorted { $0.addedAt > $1.addedAt }
    }

    struct UsbMigrationResult {
        let migratedCount: Int
        let skippedDuplicateCount: Int
        let failedCount: Int
        let freedBytes: Int64
        let errorMessage: String?
    }

    func migrateLocalSongsToUsb(
        localSongs: [SongItem],
        onProgress: @escaping @Sendable (String) -> Void
    ) -> (result: UsbMigrationResult, deletedLocalIds: Set<String>) {
        guard let targetDir = writableUsbLibraryDir() else {
            return (
                UsbMigrationResult(
                    migratedCount: 0,
                    skippedDuplicateCount: 0,
                    failedCount: localSongs.count,
                    freedBytes: 0,
                    errorMessage: "未检测到可写入的 U 盘，请确认 U 盘已连接且格式为 exFAT/FAT32（NTFS 在 iPadOS 上仅只读）"
                ),
                []
            )
        }

        let existingUsb = scanDirectory(targetDir, maxDepth: 3, sourceTypeOverride: "usb", labelPrefix: "U盘")
        var usbIds = Set(existingUsb.map { $0.id })
        var usbBvids = Set(existingUsb.compactMap { $0.sourceBvid }.filter { !$0.isEmpty })
        var usbKeys = Set(existingUsb.map { Self.normalizeDedupKey(title: $0.title, artist: $0.artist) }.filter { !$0.isEmpty })

        var migrated = 0
        var skipped = 0
        var failed = 0
        var freedBytes: Int64 = 0
        var deletedIds = Set<String>()

        let total = localSongs.count
        for (idx, song) in localSongs.enumerated() {
            onProgress("正在迁移到 U 盘 (\(idx + 1)/\(total))：\(song.title)")
            guard let srcVideoPath = song.localVideoPath, fm.fileExists(atPath: srcVideoPath) else {
                deletedIds.insert(song.id)
                continue
            }
            let srcVideoURL = URL(fileURLWithPath: srcVideoPath)
            let songBytes = max(0, song.fileSizeBytes)

            let key = Self.normalizeDedupKey(title: song.title, artist: song.artist)
            let isDup = usbIds.contains(song.id)
                || (song.sourceBvid.map { !$0.isEmpty && usbBvids.contains($0) } ?? false)
                || (!key.isEmpty && usbKeys.contains(key))
            if isDup {
                deleteSongFiles(song)
                deletedIds.insert(song.id)
                skipped += 1
                freedBytes += songBytes
                continue
            }

            let safeStem = Self.safeKeyForId(song.id)
            let ext = srcVideoURL.pathExtension.isEmpty ? "mp4" : srcVideoURL.pathExtension
            let dstVideoURL = targetDir.appendingPathComponent("\(safeStem).\(ext)")
            do {
                if fm.fileExists(atPath: dstVideoURL.path) { try fm.removeItem(at: dstVideoURL) }
                try fm.copyItem(at: srcVideoURL, to: dstVideoURL)

                var dstBacking: String? = nil
                if let bp = song.localBackingPath, fm.fileExists(atPath: bp) {
                    let dst = targetDir.appendingPathComponent("\(safeStem)_backing.wav")
                    try? fm.removeItem(at: dst)
                    if (try? fm.copyItem(at: URL(fileURLWithPath: bp), to: dst)) != nil { dstBacking = dst.path }
                }
                var dstLyrics: String? = nil
                if let lp = song.localLyricsPath, fm.fileExists(atPath: lp) {
                    let dst = targetDir.appendingPathComponent("\(safeStem).lrc")
                    try? fm.removeItem(at: dst)
                    if (try? fm.copyItem(at: URL(fileURLWithPath: lp), to: dst)) != nil { dstLyrics = dst.path }
                }
                var dstCover: String? = nil
                if let cp = song.localCoverPath, fm.fileExists(atPath: cp) {
                    let cExt = URL(fileURLWithPath: cp).pathExtension
                    let dst = targetDir.appendingPathComponent("\(safeStem).\(cExt.isEmpty ? "jpg" : cExt)")
                    try? fm.removeItem(at: dst)
                    if (try? fm.copyItem(at: URL(fileURLWithPath: cp), to: dst)) != nil { dstCover = dst.path }
                }

                var copied = song
                copied.localVideoPath = dstVideoURL.path
                copied.localBackingPath = dstBacking
                copied.localLyricsPath = dstLyrics
                copied.localCoverPath = dstCover
                copied.sourceType = "usb"
                writeMetaJson(in: targetDir, safeKey: safeStem, song: copied)

                deleteSongFiles(song)
                deletedIds.insert(song.id)
                usbIds.insert(song.id)
                if let bv = song.sourceBvid, !bv.isEmpty { usbBvids.insert(bv) }
                if !key.isEmpty { usbKeys.insert(key) }
                migrated += 1
                freedBytes += songBytes
            } catch {
                failed += 1
            }
        }

        return (
            UsbMigrationResult(
                migratedCount: migrated,
                skippedDuplicateCount: skipped,
                failedCount: failed,
                freedBytes: freedBytes,
                errorMessage: nil
            ),
            deletedIds
        )
    }

    // MARK: - Scan Portable WildKTV/ or Full External USB Directory

    func scanDirectory(
        _ rootDir: URL,
        maxDepth: Int = 5,
        sourceTypeOverride: String = "local",
        labelPrefix: String = "本地",
        extraSkipDirs: Set<String> = []
    ) -> [SongItem] {
        var results: [SongItem] = []
        var seenIds = Set<String>()
        var seenPaths = Set<String>()
        let basePath = rootDir.standardizedFileURL.path
        let skipDirs = Self.excludedDirs.union(extraSkipDirs)

        func walk(_ dir: URL, depth: Int) {
            guard depth <= maxDepth, results.count < 2500 else { return }
            guard let children = try? fm.contentsOfDirectory(
                at: dir,
                includingPropertiesForKeys: [.isDirectoryKey, .fileSizeKey, .contentModificationDateKey],
                options: [.skipsHiddenFiles]
            ) else { return }

            var siblingMap: [String: URL] = [:]
            for child in children {
                let isDir = (try? child.resourceValues(forKeys: [.isDirectoryKey]).isDirectory) ?? false
                if !isDir {
                    siblingMap[child.lastPathComponent] = child
                }
            }

            for child in children {
                guard results.count < 2500 else { return }
                let vals = try? child.resourceValues(forKeys: [.isDirectoryKey, .fileSizeKey, .contentModificationDateKey])
                let name = child.lastPathComponent
                let lowerName = name.lowercased()
                if vals?.isDirectory == true {
                    if skipDirs.contains(lowerName) { continue }
                    walk(child, depth: depth + 1)
                    continue
                }
                if lowerName.hasSuffix(".part")
                    || lowerName.hasSuffix("_backing.wav")
                    || lowerName.hasSuffix(".backing.wav") {
                    continue
                }
                let ext = child.pathExtension.lowercased()
                guard Self.playableExtensions.contains(ext) else { continue }
                let size = Int64(vals?.fileSize ?? 0)
                guard size > 1024 else { continue }
                let absPath = child.standardizedFileURL.path
                guard seenPaths.insert(absPath).inserted else { continue }

                let relPath: String
                if absPath.hasPrefix(basePath) {
                    relPath = String(absPath.dropFirst(basePath.count)).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
                } else {
                    relPath = name
                }

                if let item = parseVideoFile(
                    child,
                    relativePath: relPath,
                    baseRoot: rootDir,
                    fileSize: size,
                    modDate: vals?.contentModificationDate,
                    siblingMap: siblingMap,
                    sourceTypeOverride: sourceTypeOverride,
                    labelPrefix: labelPrefix
                ), seenIds.insert(item.id).inserted {
                    results.append(item)
                }
            }
        }

        walk(rootDir, depth: 0)
        return results.sorted { $0.addedAt > $1.addedAt }
    }

    private func parseVideoFile(
        _ videoURL: URL,
        relativePath: String,
        baseRoot: URL,
        fileSize: Int64,
        modDate: Date?,
        siblingMap: [String: URL],
        sourceTypeOverride: String,
        labelPrefix: String
    ) -> SongItem? {
        let stem = videoURL.deletingPathExtension().lastPathComponent
        let isAudioOnly = Self.audioExtensions.contains(videoURL.pathExtension.lowercased())
        let metaURL = siblingMap["\(stem).meta.json"]
        let meta: PortableMeta? = metaURL.flatMap { url in
            guard let data = try? Data(contentsOf: url), data.count <= 65536 else { return nil }
            return try? decoder.decode(PortableMeta.self, from: data)
        }

        let backingURL = (siblingMap["\(stem)_backing.wav"] ?? siblingMap["\(stem).backing.wav"]).flatMap { url in
            let sz = (try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0
            return sz > 44 ? url : nil
        }
        let lyricsURL = siblingMap["\(stem).lrc"].flatMap { url in
            let sz = (try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0
            return sz > 10 ? url : nil
        }
        let coverURL = (siblingMap["\(stem).jpg"] ?? siblingMap["\(stem).jpeg"] ?? siblingMap["\(stem).png"]).flatMap { url in
            let sz = (try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0
            return sz > 100 ? url : nil
        }

        let backingSize: Int64 = {
            guard let url = backingURL, let vals = try? url.resourceValues(forKeys: [.fileSizeKey]) else { return 0 }
            return Int64(vals.fileSize ?? 0)
        }()
        let defaultAddedAt = Int64((modDate ?? Date()).timeIntervalSince1970 * 1000.0)

        let id: String
        let title: String
        let artist: String
        let durationSec: Int
        let coverUrlStr: String
        let sourceBvid: String?
        let isKtvTrack: Bool
        let lyricsOffsetMs: Int64
        let addedAt: Int64

        if let m = meta {
            id = m.id.isEmpty ? Self.stableMediaId(relativePath: relativePath) : m.id
            title = m.title.isEmpty ? stem : m.title
            artist = m.artist.isEmpty ? "\(labelPrefix)曲库" : m.artist
            durationSec = m.durationSec
            coverUrlStr = m.coverUrl
            sourceBvid = m.sourceBvid.isEmpty ? nil : m.sourceBvid
            isKtvTrack = m.isKtvTrack
            lyricsOffsetMs = m.lyricsOffsetMs
            addedAt = m.addedAt > 0 ? m.addedAt : defaultAddedAt
        } else {
            let parts = stem.components(separatedBy: CharacterSet(charactersIn: "-—_"))
                .map { $0.trimmingCharacters(in: .whitespaces) }
                .filter { !$0.isEmpty }
            if parts.count >= 2 {
                artist = parts[0]
                title = parts.dropFirst().joined(separator: " - ")
            } else {
                let parent = videoURL.deletingLastPathComponent()
                let parentName = parent.lastPathComponent
                if parent.standardizedFileURL.path != baseRoot.standardizedFileURL.path
                    && parentName.caseInsensitiveCompare(Self.portableFolderName) != .orderedSame {
                    artist = "\(labelPrefix) · \(parentName)"
                } else {
                    artist = isAudioOnly ? "\(labelPrefix)音频" : "\(labelPrefix)视频"
                }
                title = stem
            }
            id = Self.stableMediaId(relativePath: relativePath)
            durationSec = 0
            coverUrlStr = ""
            sourceBvid = extractBvid(from: stem)
            isKtvTrack = !isAudioOnly
            lyricsOffsetMs = 0
            addedAt = defaultAddedAt
        }

        return SongItem(
            id: id,
            title: title,
            artist: artist,
            pinyinInitials: PinyinHelper.toInitials("\(title) \(artist)"),
            durationSec: durationSec,
            coverUrl: coverUrlStr,
            localVideoPath: videoURL.path,
            localBackingPath: backingURL?.path,
            localCoverPath: coverURL?.path,
            localLyricsPath: lyricsURL?.path,
            sourceType: sourceTypeOverride,
            sourceBvid: sourceBvid,
            fileSizeBytes: fileSize + backingSize,
            isDownloaded: true,
            isKtvTrack: isKtvTrack,
            lyricsOffsetMs: lyricsOffsetMs,
            playCount: 0,
            addedAt: addedAt
        )
    }

    private func extractBvid(from text: String) -> String? {
        guard let regex = try? NSRegularExpression(pattern: "BV[0-9A-Za-z]{10}"),
              let match = regex.firstMatch(in: text, range: NSRange(text.startIndex..., in: text)),
              let range = Range(match.range, in: text) else {
            return nil
        }
        return String(text[range])
    }

    private func mergeSongs(primary: [SongItem], scanned: [SongItem]) -> [SongItem] {
        var result: [SongItem] = []
        var byId: [String: Int] = [:]
        var byPath: [String: Int] = [:]

        for var s in primary {
            if let bp = s.localBackingPath, !fm.fileExists(atPath: bp) {
                s.localBackingPath = nil
            }
            byId[s.id] = result.count
            if let vp = s.localVideoPath { byPath[vp] = result.count }
            result.append(s)
        }

        for s in scanned {
            if let idx = byId[s.id] ?? s.localVideoPath.flatMap({ byPath[$0] }) {
                // Refresh sidecar paths (e.g. if user copied _backing.wav / .lrc alongside video)
                if result[idx].localBackingPath == nil, let bp = s.localBackingPath {
                    result[idx].localBackingPath = bp
                }
                if result[idx].localLyricsPath == nil, let lp = s.localLyricsPath {
                    result[idx].localLyricsPath = lp
                }
                if result[idx].localCoverPath == nil, let cp = s.localCoverPath {
                    result[idx].localCoverPath = cp
                }
                result[idx].fileSizeBytes = max(result[idx].fileSizeBytes, s.fileSizeBytes)
            } else {
                byId[s.id] = result.count
                if let vp = s.localVideoPath { byPath[vp] = result.count }
                result.append(s)
            }
        }
        return result.sorted { $0.addedAt > $1.addedAt }
    }

    /// Imports songs from a user-selected external folder (e.g. USB drive `WildKTV/` picked via iPadOS Files app)
    /// into `Documents/WildKTV/` with automatic deduplication!
    func importFromExternalFolder(_ folderURL: URL, existingSongs: [SongItem]) -> (imported: [SongItem], skipped: Int) {
        let accessed = folderURL.startAccessingSecurityScopedResource()
        defer { if accessed { folderURL.stopAccessingSecurityScopedResource() } }

        let candidates = scanDirectory(folderURL, maxDepth: 5)
        var existingIds = Set(existingSongs.map { $0.id })
        var existingBvids = Set(existingSongs.compactMap { $0.sourceBvid }.filter { !$0.isEmpty })
        var existingKeys = Set(existingSongs.map { Self.normalizeDedupKey(title: $0.title, artist: $0.artist) })

        var imported: [SongItem] = []
        var skipped = 0

        for cand in candidates {
            let key = Self.normalizeDedupKey(title: cand.title, artist: cand.artist)
            let isDup = existingIds.contains(cand.id)
                || (cand.sourceBvid.map { existingBvids.contains($0) } ?? false)
                || (!key.isEmpty && existingKeys.contains(key))
            if isDup {
                skipped += 1
                continue
            }
            guard let srcVideoPath = cand.localVideoPath else { continue }
            let srcVideoURL = URL(fileURLWithPath: srcVideoPath)
            let safeStem = Self.safeKeyForId(cand.id)
            let dstVideoURL = songsDir.appendingPathComponent("\(safeStem).\(srcVideoURL.pathExtension.isEmpty ? "mp4" : srcVideoURL.pathExtension)")

            do {
                if fm.fileExists(atPath: dstVideoURL.path) {
                    try fm.removeItem(at: dstVideoURL)
                }
                try fm.copyItem(at: srcVideoURL, to: dstVideoURL)

                var dstBacking: String? = nil
                if let bp = cand.localBackingPath {
                    let dst = songsDir.appendingPathComponent("\(safeStem)_backing.wav")
                    try? fm.removeItem(at: dst)
                    if (try? fm.copyItem(at: URL(fileURLWithPath: bp), to: dst)) != nil {
                        dstBacking = dst.path
                    }
                }
                var dstLyrics: String? = nil
                if let lp = cand.localLyricsPath {
                    let dst = songsDir.appendingPathComponent("\(safeStem).lrc")
                    try? fm.removeItem(at: dst)
                    if (try? fm.copyItem(at: URL(fileURLWithPath: lp), to: dst)) != nil {
                        dstLyrics = dst.path
                    }
                }
                var dstCover: String? = nil
                if let cp = cand.localCoverPath {
                    let ext = URL(fileURLWithPath: cp).pathExtension
                    let dst = songsDir.appendingPathComponent("\(safeStem).\(ext.isEmpty ? "jpg" : ext)")
                    try? fm.removeItem(at: dst)
                    if (try? fm.copyItem(at: URL(fileURLWithPath: cp), to: dst)) != nil {
                        dstCover = dst.path
                    }
                }

                var copied = cand
                copied.localVideoPath = dstVideoURL.path
                copied.localBackingPath = dstBacking
                copied.localLyricsPath = dstLyrics
                copied.localCoverPath = dstCover
                copied.sourceType = "local"
                writeMetaJson(in: songsDir, safeKey: safeStem, song: copied)

                existingIds.insert(copied.id)
                if let bv = copied.sourceBvid, !bv.isEmpty { existingBvids.insert(bv) }
                if !key.isEmpty { existingKeys.insert(key) }
                imported.append(copied)
            } catch {
                continue
            }
        }
        return (imported, skipped)
    }

    @discardableResult
    func deleteSongFiles(_ song: SongItem) -> Bool {
        let paths = [song.localVideoPath, song.localBackingPath, song.localLyricsPath, song.localCoverPath].compactMap { $0 }
        for p in paths {
            try? fm.removeItem(atPath: p)
        }
        if let vp = song.localVideoPath {
            let vURL = URL(fileURLWithPath: vp)
            let metaURL = vURL.deletingLastPathComponent().appendingPathComponent("\(vURL.deletingPathExtension().lastPathComponent).meta.json")
            try? fm.removeItem(at: metaURL)
            if fm.fileExists(atPath: vp) {
                return false
            }
        }
        return true
    }

    func totalCacheBytes(for songs: [SongItem]) -> Int64 {
        songs.reduce(0) { $0 + max(0, $1.fileSizeBytes) }
    }
}
