import Foundation
import AVFoundation
import MediaToolbox

private final class VocalCancelTapBox {
    private let lock = NSLock()
    private var _accompaniment = false
    var lpAlpha: Float = 0.0225 // ~160Hz at 44.1kHz
    var lpState: Float = 0
    var isNonInterleaved: Bool = true
    var channelsPerFrame: UInt32 = 2

    var isAccompaniment: Bool {
        get {
            lock.lock()
            let v = _accompaniment
            lock.unlock()
            return v
        }
        set {
            lock.lock()
            _accompaniment = newValue
            lock.unlock()
        }
    }
}

private let tapInitCallback: MTAudioProcessingTapInitCallback = { _, clientInfo, tapStorageOut in
    tapStorageOut.pointee = clientInfo
}

private let tapFinalizeCallback: MTAudioProcessingTapFinalizeCallback = { tap in
    let storage = MTAudioProcessingTapGetStorage(tap)
    Unmanaged<VocalCancelTapBox>.fromOpaque(storage).release()
}

private let tapPrepareCallback: MTAudioProcessingTapPrepareCallback = { tap, _, processingFormat in
    let box = Unmanaged<VocalCancelTapBox>.fromOpaque(MTAudioProcessingTapGetStorage(tap)).takeUnretainedValue()
    let fmt = processingFormat.pointee
    let sr = fmt.mSampleRate > 0 ? fmt.mSampleRate : 44100.0
    box.lpAlpha = Float(1.0 - exp(-2.0 * Double.pi * 160.0 / sr))
    box.lpState = 0
    box.channelsPerFrame = fmt.mChannelsPerFrame
    box.isNonInterleaved = (fmt.mFormatFlags & kAudioFormatFlagIsNonInterleaved) != 0
}

private let tapUnprepareCallback: MTAudioProcessingTapUnprepareCallback = { _ in }

private let tapProcessCallback: MTAudioProcessingTapProcessCallback = { tap, numberFrames, _, bufferListInOut, numberFramesOut, flagsOut in
    var sourceFlags: MTAudioProcessingTapFlags = 0
    let status = MTAudioProcessingTapGetSourceAudio(tap, numberFrames, bufferListInOut, &sourceFlags, nil, numberFramesOut)
    flagsOut.pointee = sourceFlags
    guard status == noErr else { return }

    let box = Unmanaged<VocalCancelTapBox>.fromOpaque(MTAudioProcessingTapGetStorage(tap)).takeUnretainedValue()
    guard box.isAccompaniment else { return }

    let frames = Int(numberFramesOut.pointee)
    guard frames > 0 else { return }

    let abl = UnsafeMutableAudioBufferListPointer(bufferListInOut)
    let alpha = box.lpAlpha
    var lp = box.lpState

    if box.isNonInterleaved && abl.count >= 2,
       let leftRaw = abl[0].mData,
       let rightRaw = abl[1].mData {
        let left = leftRaw.assumingMemoryBound(to: Float.self)
        let right = rightRaw.assumingMemoryBound(to: Float.self)
        for i in 0..<frames {
            let l = left[i]
            let r = right[i]
            let mid = (l + r) * 0.5
            let side = (l - r) * 0.85
            lp += alpha * (mid - lp)
            let outL = max(-1.0, min(1.0, side + lp * 0.82))
            let outR = max(-1.0, min(1.0, -side + lp * 0.82))
            left[i] = outL
            right[i] = outR
        }
    } else if abl.count >= 1, box.channelsPerFrame == 2, let raw = abl[0].mData {
        let ptr = raw.assumingMemoryBound(to: Float.self)
        for i in 0..<frames {
            let idx = i * 2
            let l = ptr[idx]
            let r = ptr[idx + 1]
            let mid = (l + r) * 0.5
            let side = (l - r) * 0.85
            lp += alpha * (mid - lp)
            ptr[idx] = max(-1.0, min(1.0, side + lp * 0.82))
            ptr[idx + 1] = max(-1.0, min(1.0, -side + lp * 0.82))
        }
    }
    box.lpState = lp
}

/// Dual-track KTV Video/Audio Player backed by AVPlayer:
/// - When `_backing.wav` exists: builds an AVMutableComposition (Video + Original Audio + Aligned Backing Audio)
///   and flips Original <-> Accompaniment with 0.00ms drift via AVMutableAudioMix volume switching.
/// - When no `_backing.wav` exists: attaches real-time center-channel vocal cancellation with <160Hz bass retention.
@MainActor
final class DualTrackPlayer {
    let player = AVPlayer()

    var onPositionUpdate: ((Int64, Int64, Bool, Bool) -> Void)?
    var onFinished: (() -> Void)?

    private var timeObserver: Any?
    private var endObserver: NSObjectProtocol?
    private var originalTrack: AVAssetTrack?
    private var backingTrack: AVAssetTrack?
    private var vocalCancelBox: VocalCancelTapBox?
    private var hasDualTrack = false
    private var currentMode: VocalMode = .original

    init() {
        configureAudioSession()
        player.automaticallyWaitsToMinimizeStalling = true

        let interval = CMTime(value: 1, timescale: 10) // 10 Hz
        timeObserver = player.addPeriodicTimeObserver(forInterval: interval, queue: .main) { [weak self] cmTime in
            Task { @MainActor [weak self] in
                guard let self = self else { return }
                let posSec = CMTimeGetSeconds(cmTime)
                let posMs = posSec.isFinite && posSec >= 0 ? Int64(posSec * 1000.0) : 0
                var durMs: Int64 = 0
                if let item = self.player.currentItem {
                    let d = CMTimeGetSeconds(item.duration)
                    if d.isFinite && d > 0 { durMs = Int64(d * 1000.0) }
                }
                let isPlaying = self.player.timeControlStatus == .playing
                let isBuffering = self.player.timeControlStatus == .waitingToPlayAtSpecifiedRate
                self.onPositionUpdate?(posMs, durMs, isPlaying, isBuffering)
            }
        }
    }

    deinit {
        if let obs = timeObserver {
            player.removeTimeObserver(obs)
        }
        if let endObs = endObserver {
            NotificationCenter.default.removeObserver(endObs)
        }
    }

    func configureAudioSession() {
        let session = AVAudioSession.sharedInstance()
        try? session.setCategory(
            .playAndRecord,
            mode: .default,
            options: [.defaultToSpeaker, .allowBluetoothA2DP, .allowAirPlay, .mixWithOthers]
        )
        try? session.setActive(true)
    }

    func loadAndPlay(videoURL: URL, backingWavURL: URL?, headers: [String: String]? = nil, vocalMode: VocalMode) async -> Bool {
        configureAudioSession()
        removeEndObserver()
        originalTrack = nil
        backingTrack = nil
        vocalCancelBox = nil
        hasDualTrack = false
        currentMode = vocalMode

        let options: [String: Any]? = headers.map { ["AVURLAssetHTTPHeaderFieldsKey": $0] }
        let videoAsset = AVURLAsset(url: videoURL, options: options)

        if let bkURL = backingWavURL, FileManager.default.fileExists(atPath: bkURL.path) {
            if let item = await buildDualTrackItem(videoAsset: videoAsset, backingURL: bkURL, vocalMode: vocalMode) {
                attachItemAndPlay(item)
                return true
            }
        }

        // Single-track mode (with real-time DSP vocal cancellation fallback)
        if let item = await buildSingleTrackItem(videoAsset: videoAsset, vocalMode: vocalMode) {
            attachItemAndPlay(item)
            return true
        }

        // Bare fallback for remote streams where track loading may be restricted
        let bareItem = AVPlayerItem(asset: videoAsset)
        attachItemAndPlay(bareItem)
        return true
    }

    private func buildDualTrackItem(videoAsset: AVURLAsset, backingURL: URL, vocalMode: VocalMode) async -> AVPlayerItem? {
        let backingAsset = AVURLAsset(url: backingURL)
        do {
            let vTracks = try await videoAsset.loadTracks(withMediaType: .video)
            let origATracks = try await videoAsset.loadTracks(withMediaType: .audio)
            let bkATracks = try await backingAsset.loadTracks(withMediaType: .audio)
            guard let srcV = vTracks.first, let srcOrigA = origATracks.first, let srcBkA = bkATracks.first else {
                return nil
            }
            let vDur = try await videoAsset.load(.duration)
            let bkDur = try await backingAsset.load(.duration)
            let playDur = vDur.isValid && CMTimeGetSeconds(vDur) > 0 ? vDur : bkDur
            let bkRangeDur = CMTimeMinimum(playDur, bkDur)

            let comp = AVMutableComposition()
            guard let compV = comp.addMutableTrack(withMediaType: .video, preferredTrackID: kCMPersistentTrackID_Invalid),
                  let compOrigA = comp.addMutableTrack(withMediaType: .audio, preferredTrackID: kCMPersistentTrackID_Invalid),
                  let compBkA = comp.addMutableTrack(withMediaType: .audio, preferredTrackID: kCMPersistentTrackID_Invalid) else {
                return nil
            }
            try compV.insertTimeRange(CMTimeRange(start: .zero, duration: playDur), of: srcV, at: .zero)
            try compOrigA.insertTimeRange(CMTimeRange(start: .zero, duration: playDur), of: srcOrigA, at: .zero)
            try compBkA.insertTimeRange(CMTimeRange(start: .zero, duration: bkRangeDur), of: srcBkA, at: .zero)

            let preferredTransform = try await srcV.load(.preferredTransform)
            compV.preferredTransform = preferredTransform

            self.originalTrack = compOrigA
            self.backingTrack = compBkA
            self.hasDualTrack = true

            let item = AVPlayerItem(asset: comp)
            item.audioMix = makeDualTrackAudioMix(mode: vocalMode)
            return item
        } catch {
            return nil
        }
    }

    private func buildSingleTrackItem(videoAsset: AVURLAsset, vocalMode: VocalMode) async -> AVPlayerItem? {
        do {
            let audioTracks = try await videoAsset.loadTracks(withMediaType: .audio)
            let item = AVPlayerItem(asset: videoAsset)
            if let aTrack = audioTracks.first {
                let box = VocalCancelTapBox()
                box.isAccompaniment = (vocalMode == .accompaniment)
                self.vocalCancelBox = box
                self.originalTrack = aTrack

                let retained = Unmanaged.passRetained(box).toOpaque()
                var callbacks = MTAudioProcessingTapCallbacks(
                    version: kMTAudioProcessingTapCallbacksVersion_0,
                    clientInfo: retained,
                    init: tapInitCallback,
                    finalize: tapFinalizeCallback,
                    prepare: tapPrepareCallback,
                    unprepare: tapUnprepareCallback,
                    process: tapProcessCallback
                )
                var tapOut: Unmanaged<MTAudioProcessingTap>?
                let err = MTAudioProcessingTapCreate(
                    kCFAllocatorDefault,
                    &callbacks,
                    kMTAudioProcessingTapCreationFlag_PostEffects,
                    &tapOut
                )
                if err == noErr, let tap = tapOut?.takeRetainedValue() {
                    let params = AVMutableAudioMixInputParameters(track: aTrack)
                    params.audioTapProcessor = tap
                    let mix = AVMutableAudioMix()
                    mix.inputParameters = [params]
                    item.audioMix = mix
                } else {
                    Unmanaged<VocalCancelTapBox>.fromOpaque(retained).release()
                }
            }
            return item
        } catch {
            return nil
        }
    }

    private func makeDualTrackAudioMix(mode: VocalMode) -> AVMutableAudioMix {
        let mix = AVMutableAudioMix()
        var paramsList: [AVMutableAudioMixInputParameters] = []
        if let orig = originalTrack {
            let p = AVMutableAudioMixInputParameters(track: orig)
            p.setVolume(mode == .original ? 1.0 : 0.0, at: .zero)
            paramsList.append(p)
        }
        if let bk = backingTrack {
            let p = AVMutableAudioMixInputParameters(track: bk)
            p.setVolume(mode == .accompaniment ? 1.0 : 0.0, at: .zero)
            paramsList.append(p)
        }
        mix.inputParameters = paramsList
        return mix
    }

    private func attachItemAndPlay(_ item: AVPlayerItem) {
        player.replaceCurrentItem(with: item)
        endObserver = NotificationCenter.default.addObserver(
            forName: .AVPlayerItemDidPlayToEndTime,
            object: item,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor [weak self] in
                self?.onFinished?()
            }
        }
        player.play()
    }

    private func removeEndObserver() {
        if let endObs = endObserver {
            NotificationCenter.default.removeObserver(endObs)
            endObserver = nil
        }
    }

    func setVocalMode(_ mode: VocalMode) {
        currentMode = mode
        if hasDualTrack {
            player.currentItem?.audioMix = makeDualTrackAudioMix(mode: mode)
        } else {
            vocalCancelBox?.isAccompaniment = (mode == .accompaniment)
        }
    }

    func togglePlayPause() -> Bool {
        if player.timeControlStatus == .playing {
            player.pause()
            return false
        } else {
            player.play()
            return true
        }
    }

    func pause() {
        player.pause()
    }

    func replay() {
        player.seek(to: .zero, toleranceBefore: .zero, toleranceAfter: .zero)
        player.play()
    }

    func seek(toMs ms: Int64) {
        let target = CMTime(value: max(0, ms), timescale: 1000)
        player.seek(to: target, toleranceBefore: .zero, toleranceAfter: .zero)
    }

    func stop() {
        removeEndObserver()
        player.pause()
        player.replaceCurrentItem(with: nil)
        originalTrack = nil
        backingTrack = nil
        vocalCancelBox = nil
        hasDualTrack = false
    }
}
