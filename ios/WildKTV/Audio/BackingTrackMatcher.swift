import Foundation
import AVFoundation

struct BackingMatchOutcome {
    let success: Bool
    let backingWavPath: String?
    let offsetMs: Int
    let psr: Float
    let message: String
}

/// 3-second dual-source pure backing track matcher:
/// Searches Bilibili for studio pure backing -> downloads lightweight DASH audio ->
/// decodes MV + backing to 44.1kHz stereo Int16 PCM via AVAssetReader ->
/// aligns to +-1ms with AudioAligner -> writes `<stem>_backing.wav`.
final class BackingTrackMatcher {
    private let bilibiliApi: BilibiliApi
    private let downloader: SongDownloader
    private let fm = FileManager.default

    init(bilibiliApi: BilibiliApi, downloader: SongDownloader) {
        self.bilibiliApi = bilibiliApi
        self.downloader = downloader
    }

    func matchPureBacking(
        for song: SongItem,
        onProgress: @escaping @Sendable (Float, String) -> Void
    ) async -> BackingMatchOutcome {
        guard let videoPath = song.localVideoPath, fm.fileExists(atPath: videoPath) else {
            return BackingMatchOutcome(success: false, backingWavPath: nil, offsetMs: 0, psr: 0, message: "找不到本地视频文件")
        }

        let videoURL = URL(fileURLWithPath: videoPath)
        let dir = videoURL.deletingLastPathComponent()
        let stem = videoURL.deletingPathExtension().lastPathComponent
        let outWavURL = dir.appendingPathComponent("\(stem)_backing.wav")
        let tmpDir = fm.temporaryDirectory.appendingPathComponent("wildktv_align_\(UUID().uuidString)", isDirectory: true)
        try? fm.createDirectory(at: tmpDir, withIntermediateDirectories: true)
        defer { try? fm.removeItem(at: tmpDir) }

        onProgress(0.08, "正在搜索原版纯伴奏...")
        let cleanQuery = LyricsApi.cleanForLyrics("\(song.title) \(song.artist)")
        let candidates = await bilibiliApi.searchBackingTracks(
            cleanQuery: cleanQuery.isEmpty ? song.title : cleanQuery,
            excludeBvid: song.sourceBvid,
            targetDurationSec: song.durationSec
        )
        guard !candidates.isEmpty else {
            return BackingMatchOutcome(success: false, backingWavPath: nil, offsetMs: 0, psr: 0, message: "未搜到匹配的纯伴奏资源")
        }

        onProgress(0.22, "正在解码原 MV 音轨...")
        let mvPcmURL = tmpDir.appendingPathComponent("mv.pcm")
        guard let mvFrames = await decodeToStereo44100Pcm(mediaURL: videoURL, outPcmURL: mvPcmURL), mvFrames > AudioAligner.sampleRate * 10 else {
            return BackingMatchOutcome(success: false, backingWavPath: nil, offsetMs: 0, psr: 0, message: "解码 MV 音轨失败")
        }

        var bestPsr: Float = 0
        for (idx, cand) in candidates.enumerated() {
            let baseProgress = 0.30 + Float(idx) * 0.16
            onProgress(baseProgress, "尝试伴奏候选 \(idx + 1)/\(candidates.count): \(cand.cleanTitle)...")

            guard let stream = await bilibiliApi.resolveAudioOnlyStream(bvid: cand.bvid) else { continue }
            let bkMediaURL = tmpDir.appendingPathComponent("bk_\(idx).m4a")
            let ok = await downloader.downloadAnyUrl(urls: stream.allCandidateUrls, to: bkMediaURL) { _, _ in }
            guard ok else { continue }

            onProgress(baseProgress + 0.08, "波形 FFT 毫秒级精准对齐中...")
            let bkPcmURL = tmpDir.appendingPathComponent("bk_\(idx).pcm")
            guard let bkFrames = await decodeToStereo44100Pcm(mediaURL: bkMediaURL, outPcmURL: bkPcmURL),
                  bkFrames > AudioAligner.sampleRate * 10 else {
                continue
            }

            let tmpWav = dir.appendingPathComponent("\(stem)_backing.wav.part")
            if let res = try? AudioAligner.alignPcmFilesAndWriteWav(
                mvPcmURL: mvPcmURL,
                mvTotalFrames: mvFrames,
                backingPcmURL: bkPcmURL,
                backingTotalFrames: bkFrames,
                outWavURL: tmpWav
            ) {
                bestPsr = max(bestPsr, res.psr)
                if res.matched {
                    try? fm.removeItem(at: outWavURL)
                    try? fm.moveItem(at: tmpWav, to: outWavURL)
                    onProgress(1.0, "纯伴奏对齐成功！(误差 ±1ms)")
                    return BackingMatchOutcome(
                        success: true,
                        backingWavPath: outWavURL.path,
                        offsetMs: res.offsetMs,
                        psr: res.psr,
                        message: "已配好原版纯伴奏（偏移 \(res.offsetMs)ms，置信度 \(String(format: "%.1f", res.psr))）"
                    )
                } else {
                    try? fm.removeItem(at: tmpWav)
                }
            }
        }

        return BackingMatchOutcome(
            success: false,
            backingWavPath: nil,
            offsetMs: 0,
            psr: bestPsr,
            message: "候选伴奏与当前 MV 编曲不一致（最高置信度 \(String(format: "%.1f", bestPsr))），已跳过防错配"
        )
    }

    private func decodeToStereo44100Pcm(mediaURL: URL, outPcmURL: URL) async -> Int? {
        let asset = AVURLAsset(url: mediaURL)
        do {
            let audioTracks = try await asset.loadTracks(withMediaType: .audio)
            guard !audioTracks.isEmpty else { return nil }

            let reader = try AVAssetReader(asset: asset)
            let settings: [String: Any] = [
                AVFormatIDKey: kAudioFormatLinearPCM,
                AVSampleRateKey: AudioAligner.sampleRate,
                AVNumberOfChannelsKey: 2,
                AVLinearPCMBitDepthKey: 16,
                AVLinearPCMIsBigEndianKey: false,
                AVLinearPCMIsFloatKey: false,
                AVLinearPCMIsNonInterleaved: false
            ]
            let output = AVAssetReaderAudioMixOutput(audioTracks: audioTracks, audioSettings: settings)
            output.alwaysCopiesSampleData = false
            guard reader.canAdd(output) else { return nil }
            reader.add(output)
            guard reader.startReading() else { return nil }

            try? fm.removeItem(at: outPcmURL)
            fm.createFile(atPath: outPcmURL.path, contents: nil)
            let handle = try FileHandle(forWritingTo: outPcmURL)
            defer { try? handle.close() }

            var totalBytes = 0
            while reader.status == .reading {
                guard let sampleBuf = output.copyNextSampleBuffer() else { break }
                if let block = CMSampleBufferGetDataBuffer(sampleBuf) {
                    var length = 0
                    var dataPtr: UnsafeMutablePointer<Int8>?
                    if CMBlockBufferGetDataPointer(block, atOffset: 0, lengthAtOffsetOut: nil, totalLengthOut: &length, dataPointerOut: &dataPtr) == kCMBlockBufferNoErr,
                       let ptr = dataPtr, length > 0 {
                        let data = Data(bytesNoCopy: ptr, count: length, deallocator: .none)
                        try handle.write(contentsOf: data)
                        totalBytes += length
                    }
                }
                CMSampleBufferInvalidate(sampleBuf)
            }
            return totalBytes / 4
        } catch {
            return nil
        }
    }
}
