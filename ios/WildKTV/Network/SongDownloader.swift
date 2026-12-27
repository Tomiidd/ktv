import Foundation
import AVFoundation

/// Downloads Bilibili KTV songs to `Documents/WildKTV/`:
/// 1. Prefers high-def DASH (1080P when logged in / 720P as guest) with lossless AVAssetExportPresetPassthrough remux to `.mp4`
/// 2. Automatically falls back to progressive `.mp4` if DASH fails
/// 3. Downloads cover `.jpg`, fetches synced lyrics `.lrc`, and writes Android-compatible `.meta.json`
final class SongDownloader {
    private let bilibiliApi: BilibiliApi
    private let lyricsApi: LyricsApi
    private let store: LibraryStore
    private let fm = FileManager.default

    init(bilibiliApi: BilibiliApi, lyricsApi: LyricsApi, store: LibraryStore) {
        self.bilibiliApi = bilibiliApi
        self.lyricsApi = lyricsApi
        self.store = store
    }

    func downloadTrack(
        _ track: OnlineTrack,
        targetDir: URL? = nil,
        sourceType: String = "bilibili",
        onProgress: @escaping @Sendable (DownloadTaskState) -> Void
    ) async -> SongItem? {
        let safeKey = LibraryStore.safeKeyForId(track.id)
        let dir = targetDir ?? store.songsDir
        try? fm.createDirectory(at: dir, withIntermediateDirectories: true)

        let finalVideoURL = dir.appendingPathComponent("\(safeKey).mp4")
        let coverURL = dir.appendingPathComponent("\(safeKey).jpg")
        let lyricsURL = dir.appendingPathComponent("\(safeKey).lrc")

        onProgress(DownloadTaskState(
            songId: track.id, title: track.cleanTitle,
            progress: 0.02, downloadedMb: 0, totalMb: 0,
            statusText: "正在解析高清视频源..."
        ))

        var downloadedOk = false
        var actualDurationSec = track.durationSec

        // Tier 1: High-definition DASH (1080P/720P) + lossless passthrough remux
        if let dash = await bilibiliApi.resolveBestDashStream(bvid: track.bvid) {
            if dash.durationSec > 0 { actualDurationSec = dash.durationSec }
            let tempVideo = dir.appendingPathComponent("\(safeKey)_v.mp4")
            let tempAudio = dir.appendingPathComponent("\(safeKey)_a.m4a")
            defer {
                try? fm.removeItem(at: tempVideo)
                try? fm.removeItem(at: tempAudio)
            }

            let estTotal = max(1, dash.videoEstBytes + dash.audioEstBytes)
            let vOk = await downloadAnyUrl(
                urls: dash.allVideoUrls,
                to: tempVideo
            ) { written, expected in
                let total = max(expected > 0 ? expected + dash.audioEstBytes : estTotal, written)
                let p = min(0.72, Float(written) / Float(max(1, total)) * 0.85)
                onProgress(DownloadTaskState(
                    songId: track.id, title: track.cleanTitle,
                    progress: max(0.05, p),
                    downloadedMb: Float(written) / 1_048_576,
                    totalMb: Float(total) / 1_048_576,
                    statusText: "正在缓存 \(dash.qualityLabel) 视频流..."
                ))
            }

            if vOk {
                let vSize = fileSize(tempVideo)
                let aOk = await downloadAnyUrl(
                    urls: dash.allAudioUrls,
                    to: tempAudio
                ) { written, expected in
                    let total = max(vSize + (expected > 0 ? expected : dash.audioEstBytes), vSize + written)
                    let p = 0.72 + min(0.16, Float(written) / Float(max(1, expected > 0 ? expected : dash.audioEstBytes)) * 0.16)
                    onProgress(DownloadTaskState(
                        songId: track.id, title: track.cleanTitle,
                        progress: p,
                        downloadedMb: Float(vSize + written) / 1_048_576,
                        totalMb: Float(total) / 1_048_576,
                        statusText: "正在缓存高清音频流..."
                    ))
                }

                if aOk {
                    onProgress(DownloadTaskState(
                        songId: track.id, title: track.cleanTitle,
                        progress: 0.90,
                        downloadedMb: Float(vSize + fileSize(tempAudio)) / 1_048_576,
                        totalMb: Float(vSize + fileSize(tempAudio)) / 1_048_576,
                        statusText: "正在无损封装 \(dash.qualityLabel) MP4..."
                    ))
                    downloadedOk = await muxLosslessMp4(videoURL: tempVideo, audioURL: tempAudio, outputURL: finalVideoURL)
                }
            }
        }

        // Tier 2: Progressive MP4 fallback
        if !downloadedOk {
            onProgress(DownloadTaskState(
                songId: track.id, title: track.cleanTitle,
                progress: 0.08, downloadedMb: 0, totalMb: 0,
                statusText: "切换标准 MP4 直链下载..."
            ))
            if let stream = await bilibiliApi.resolveMp4Stream(bvid: track.bvid) {
                if stream.durationSec > 0 { actualDurationSec = stream.durationSec }
                let tmpMp4 = dir.appendingPathComponent("\(safeKey).mp4.part")
                let ok = await downloadAnyUrl(urls: stream.allCandidateUrls, to: tmpMp4) { written, expected in
                    let total = expected > 0 ? expected : max(stream.sizeBytes, written)
                    let p = min(0.90, Float(written) / Float(max(1, total)) * 0.90)
                    onProgress(DownloadTaskState(
                        songId: track.id, title: track.cleanTitle,
                        progress: max(0.08, p),
                        downloadedMb: Float(written) / 1_048_576,
                        totalMb: Float(total) / 1_048_576,
                        statusText: "正在缓存 MV 视频..."
                    ))
                }
                if ok {
                    try? fm.removeItem(at: finalVideoURL)
                    if (try? fm.moveItem(at: tmpMp4, to: finalVideoURL)) != nil {
                        downloadedOk = true
                    }
                } else {
                    try? fm.removeItem(at: tmpMp4)
                }
            }
        }

        guard downloadedOk && fileSize(finalVideoURL) > 10_240 else {
            onProgress(DownloadTaskState(
                songId: track.id, title: track.cleanTitle,
                progress: 0, downloadedMb: 0, totalMb: 0,
                statusText: "无法获取视频直链，请检查网络或重试",
                isFailed: true
            ))
            return nil
        }

        // Cover & lyrics in parallel
        onProgress(DownloadTaskState(
            songId: track.id, title: track.cleanTitle,
            progress: 0.94,
            downloadedMb: Float(fileSize(finalVideoURL)) / 1_048_576,
            totalMb: Float(fileSize(finalVideoURL)) / 1_048_576,
            statusText: "正在匹配封面与同步歌词..."
        ))

        async let coverTask: String? = downloadCover(urlString: track.coverUrl, to: coverURL)
        async let lyricsTask: String? = fetchAndSaveLyrics(title: track.cleanTitle, artist: track.artist, to: lyricsURL)
        let (savedCover, savedLyrics) = await (coverTask, lyricsTask)

        let finalSize = fileSize(finalVideoURL)
        let song = SongItem(
            id: track.id,
            title: track.cleanTitle,
            artist: track.artist,
            pinyinInitials: PinyinHelper.toInitials("\(track.cleanTitle) \(track.artist)"),
            durationSec: actualDurationSec,
            coverUrl: track.coverUrl,
            localVideoPath: finalVideoURL.path,
            localBackingPath: nil,
            localCoverPath: savedCover,
            localLyricsPath: savedLyrics,
            sourceType: sourceType,
            sourceBvid: track.bvid,
            fileSizeBytes: finalSize,
            isDownloaded: true,
            isKtvTrack: track.isKtvLikely,
            lyricsOffsetMs: 0,
            playCount: 0,
            addedAt: Int64(Date().timeIntervalSince1970 * 1000.0)
        )
        store.writeMetaJson(in: dir, safeKey: safeKey, song: song)

        onProgress(DownloadTaskState(
            songId: track.id, title: track.cleanTitle,
            progress: 1.0,
            downloadedMb: Float(finalSize) / 1_048_576,
            totalMb: Float(finalSize) / 1_048_576,
            statusText: "缓存完成！"
        ))
        return song
    }

    func downloadAnyUrl(
        urls: [String],
        to destination: URL,
        onProgress: @escaping @Sendable (Int64, Int64) -> Void
    ) async -> Bool {
        let cookie = await bilibiliApi.ensureCookie()
        for urlStr in urls {
            guard let url = URL(string: urlStr) else { continue }
            var req = URLRequest(url: url)
            req.setValue(BilibiliApi.userAgent, forHTTPHeaderField: "User-Agent")
            req.setValue(BilibiliApi.referer, forHTTPHeaderField: "Referer")
            req.setValue("https://www.bilibili.com", forHTTPHeaderField: "Origin")
            if !cookie.isEmpty {
                req.setValue(cookie, forHTTPHeaderField: "Cookie")
            }

            do {
                let (asyncBytes, response) = try await bilibiliApi.session.bytes(for: req)
                guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
                    continue
                }
                let expected = http.expectedContentLength
                try? fm.removeItem(at: destination)
                fm.createFile(atPath: destination.path, contents: nil)
                let handle = try FileHandle(forWritingTo: destination)
                defer { try? handle.close() }

                var buffer = Data()
                buffer.reserveCapacity(65_536)
                var totalWritten: Int64 = 0
                var lastReport = Date()

                for try await byte in asyncBytes {
                    buffer.append(byte)
                    if buffer.count >= 65_536 {
                        try handle.write(contentsOf: buffer)
                        totalWritten += Int64(buffer.count)
                        buffer.removeAll(keepingCapacity: true)
                        let now = Date()
                        if now.timeIntervalSince(lastReport) >= 0.15 {
                            lastReport = now
                            onProgress(totalWritten, expected)
                        }
                    }
                }
                if !buffer.isEmpty {
                    try handle.write(contentsOf: buffer)
                    totalWritten += Int64(buffer.count)
                }
                onProgress(totalWritten, expected)
                if totalWritten > 4096 {
                    return true
                }
            } catch {
                try? fm.removeItem(at: destination)
                continue
            }
        }
        return false
    }

    private func muxLosslessMp4(videoURL: URL, audioURL: URL, outputURL: URL) async -> Bool {
        let composition = AVMutableComposition()
        let vAsset = AVURLAsset(url: videoURL)
        let aAsset = AVURLAsset(url: audioURL)

        do {
            let vTracks = try await vAsset.loadTracks(withMediaType: .video)
            let aTracks = try await aAsset.loadTracks(withMediaType: .audio)
            guard let srcV = vTracks.first, let srcA = aTracks.first else { return false }

            let vDur = try await vAsset.load(.duration)
            let aDur = try await aAsset.load(.duration)
            let minDur = CMTimeMinimum(vDur, aDur)
            guard minDur.isValid && CMTimeGetSeconds(minDur) > 1.0 else { return false }

            let range = CMTimeRange(start: .zero, duration: minDur)
            guard let compV = composition.addMutableTrack(withMediaType: .video, preferredTrackID: kCMPersistentTrackID_Invalid),
                  let compA = composition.addMutableTrack(withMediaType: .audio, preferredTrackID: kCMPersistentTrackID_Invalid) else {
                return false
            }
            try compV.insertTimeRange(range, of: srcV, at: .zero)
            try compA.insertTimeRange(range, of: srcA, at: .zero)

            let tmpOut = outputURL.appendingPathExtension("mux.mp4")
            try? fm.removeItem(at: tmpOut)
            guard let exporter = AVAssetExportSession(asset: composition, presetName: AVAssetExportPresetPassthrough) else {
                return false
            }
            exporter.outputURL = tmpOut
            exporter.outputFileType = .mp4
            exporter.shouldOptimizeForNetworkUse = true

            await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
                exporter.exportAsynchronously {
                    continuation.resume()
                }
            }
            guard exporter.status == .completed, fileSize(tmpOut) > 10_240 else {
                try? fm.removeItem(at: tmpOut)
                return false
            }
            try? fm.removeItem(at: outputURL)
            try fm.moveItem(at: tmpOut, to: outputURL)
            return true
        } catch {
            return false
        }
    }

    private func downloadCover(urlString: String, to destination: URL) async -> String? {
        guard let url = URL(string: urlString), !urlString.isEmpty else { return nil }
        var req = URLRequest(url: url)
        req.setValue(BilibiliApi.userAgent, forHTTPHeaderField: "User-Agent")
        req.setValue(BilibiliApi.referer, forHTTPHeaderField: "Referer")
        if let (data, resp) = try? await bilibiliApi.session.data(for: req),
           let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode),
           data.count > 200 {
            try? data.write(to: destination, options: .atomic)
            return destination.path
        }
        return nil
    }

    private func fetchAndSaveLyrics(title: String, artist: String, to destination: URL) async -> String? {
        if let lrc = await lyricsApi.fetchLyrics(title: title, artist: artist), !lrc.isEmpty {
            try? lrc.write(to: destination, atomically: true, encoding: .utf8)
            return destination.path
        }
        return nil
    }

    private func fileSize(_ url: URL) -> Int64 {
        Int64((try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0)
    }
}
