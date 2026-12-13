import Foundation
import AVFoundation

struct LiveScoringState: Equatable {
    var isActive: Bool = false
    var mode: ScoringMode = .ambientMic
    var currentScore: Int = 0
    var detectedHz: Float = 0
    var detectedNote: String = "--"
    var vocalLevel: Float = 0
    var pitchAccuracy: Float = 0
    var targetPitchPos: Float = 0.5
    var combo: Int = 0
    var lastRating: String = ""
    var lastRatingSeq: Int64 = 0
    var hasMicPermission: Bool = true
}

/// Real-time KTV Scoring Engine powered by AVAudioEngine + YIN pitch detector (82Hz-980Hz)
/// + synthesized victory chord fanfare chime.
final class ScoringEngine {
    var onStateChanged: ((LiveScoringState) -> Void)?

    private let engine = AVAudioEngine()
    private var isTapInstalled = false
    private var chimePlayer: AVAudioPlayer?

    private let stateLock = NSLock()
    private var currentState = LiveScoringState()

    private var isCurrentlyInLyricPhrase = false
    private var currentLyricIndex = -1

    private var activeLyricFrames = 0
    private var sungFrames = 0
    private var pitchAccSum = 0.0
    private var stabilityAccSum = 0.0
    private var prevMidi = -1.0
    private var phraseHitFrames = 0
    private var phraseTotalFrames = 0
    private var currentCombo = 0
    private var maxCombo = 0
    private var noiseFloorRms: Float = 0.015
    private var frameCounter = 0

    // Preallocated YIN buffers (zero per-frame GC)
    private let frameSize = 1024
    private let targetSampleRate = 16000
    private var sampleBuffer: [Float] = []
    private var yinDiff: [Float] = []
    private var yinCmnd: [Float] = []

    private let noteNames = ["C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"]

    init() {
        let maxTau = min(targetSampleRate / 82, frameSize / 2 - 1)
        yinDiff = [Float](repeating: 0, count: maxTau + 1)
        yinCmnd = [Float](repeating: 0, count: maxTau + 1)
        sampleBuffer.reserveCapacity(frameSize * 2)
    }

    func updateLyricContext(inActivePhrase: Bool, lineIndex: Int) {
        stateLock.lock()
        if lineIndex != currentLyricIndex && currentLyricIndex >= 0 && phraseTotalFrames >= 8 {
            evaluateCompletedPhraseLocked()
        }
        isCurrentlyInLyricPhrase = inActivePhrase
        currentLyricIndex = lineIndex
        stateLock.unlock()
    }

    func startSession(mode: ScoringMode) {
        stopSession()
        resetStats()

        if mode == .off {
            publish(LiveScoringState(isActive: false, mode: .off, hasMicPermission: true))
            return
        }

        let permission = AVAudioSession.sharedInstance().recordPermission
        switch permission {
        case .granted:
            beginCapture(mode: mode)
        case .undetermined:
            AVAudioSession.sharedInstance().requestRecordPermission { [weak self] granted in
                DispatchQueue.main.async {
                    if granted {
                        self?.beginCapture(mode: mode)
                    } else {
                        self?.publish(LiveScoringState(isActive: false, mode: mode, hasMicPermission: false))
                    }
                }
            }
        case .denied:
            publish(LiveScoringState(isActive: false, mode: mode, hasMicPermission: false))
        @unknown default:
            publish(LiveScoringState(isActive: false, mode: mode, hasMicPermission: false))
        }
    }

    private func beginCapture(mode: ScoringMode) {
        let session = AVAudioSession.sharedInstance()
        do {
            try session.setCategory(
                .playAndRecord,
                mode: mode == .lineIn ? .measurement : .default,
                options: [.defaultToSpeaker, .allowBluetoothA2DP, .allowAirPlay, .mixWithOthers]
            )
            try session.setActive(true)
        } catch {
            // Continue even if session is already active from AVPlayer
        }

        let inputNode = engine.inputNode
        let hwFormat = inputNode.outputFormat(forBus: 0)
        guard hwFormat.sampleRate > 0 && hwFormat.channelCount > 0 else {
            publish(LiveScoringState(isActive: false, mode: mode, hasMicPermission: true))
            return
        }

        let ratio = max(1, Int((hwFormat.sampleRate / Double(targetSampleRate)).rounded()))
        publish(LiveScoringState(isActive: true, mode: mode, currentScore: 0, hasMicPermission: true))

        inputNode.installTap(onBus: 0, bufferSize: 2048, format: hwFormat) { [weak self] buffer, _ in
            guard let self = self, let channelData = buffer.floatChannelData else { return }
            let count = Int(buffer.frameLength)
            let samples = channelData[0]
            self.ingestSamples(samples, count: count, decimation: ratio, mode: mode)
        }
        isTapInstalled = true

        do {
            try engine.start()
        } catch {
            stopSession()
        }
    }

    private func ingestSamples(_ ptr: UnsafePointer<Float>, count: Int, decimation: Int, mode: ScoringMode) {
        stateLock.lock()
        var i = 0
        while i < count {
            sampleBuffer.append(ptr[i])
            i += decimation
        }
        while sampleBuffer.count >= frameSize {
            let chunk = Array(sampleBuffer.prefix(frameSize))
            sampleBuffer.removeFirst(frameSize)
            processFrameLocked(chunk, mode: mode)
        }
        stateLock.unlock()
    }

    private func processFrameLocked(_ floats: [Float], mode: ScoringMode) {
        var sumSq = 0.0
        for v in floats { sumSq += Double(v * v) }
        let rms = Float(sqrt(sumSq / Double(floats.count)))

        if !isCurrentlyInLyricPhrase || rms < noiseFloorRms * 1.1 {
            noiseFloorRms = noiseFloorRms * 0.96 + min(0.12, max(0.004, rms)) * 0.04
        }

        let threshold: Float = (mode == .lineIn) ? 0.012 : max(0.018, noiseFloorRms * 1.45)
        let isVoiced = rms > threshold
        let yinThreshold: Float = (mode == .lineIn) ? 0.16 : 0.28
        let hz: Float = isVoiced ? detectPitchYinLocked(floats, threshold: yinThreshold) : 0

        var noteStr = "--"
        var framePitchScore = 0.0
        var frameStability = 0.0
        var pitchBarPos: Float = 0.5

        if hz >= 82 && hz <= 980 {
            let midi = 69.0 + 12.0 * log(Double(hz) / 440.0) / log(2.0)
            let nearestMidi = Int(midi.rounded())
            let centsOff = abs(midi - Double(nearestMidi)) * 100.0
            let noteIdx = ((nearestMidi % 12) + 12) % 12
            let octave = (nearestMidi / 12) - 1
            noteStr = "\(noteNames[noteIdx])\(octave)"

            framePitchScore = (1.0 - min(1.0, max(0.0, centsOff / 50.0))) * 0.65 + 0.35
            if prevMidi > 0 {
                let jump = abs(midi - prevMidi)
                if jump < 0.45 { frameStability = 1.0 }
                else if jump < 1.5 { frameStability = 0.85 }
                else if jump < 4.0 { frameStability = 0.65 }
                else { frameStability = 0.45 }
            } else {
                frameStability = 0.8
            }
            prevMidi = midi
            pitchBarPos = Float(min(0.92, max(0.08, (midi - 45.0) / 31.0)))
        } else if isVoiced && mode == .ambientMic {
            framePitchScore = 0.72
            frameStability = 0.72
            pitchBarPos = 0.5 + sin(Float(frameCounter) * 0.25) * 0.15
        }

        if isCurrentlyInLyricPhrase {
            activeLyricFrames += 1
            phraseTotalFrames += 1
            if isVoiced {
                sungFrames += 1
                phraseHitFrames += 1
                pitchAccSum += framePitchScore
                stabilityAccSum += frameStability
            }
        }

        frameCounter += 1
        let liveScore = computeLiveScoreLocked()
        let normLevel = min(1.0, max(0.0, (rms - noiseFloorRms * 0.5) / 0.18))
        let targetPos = min(0.82, max(0.18, 0.5 + 0.22 * sin(Float(frameCounter) * 0.08)))

        var next = currentState
        next.isActive = true
        next.mode = mode
        next.currentScore = liveScore
        next.detectedHz = hz
        next.detectedNote = noteStr
        next.vocalLevel = normLevel
        next.pitchAccuracy = isVoiced ? pitchBarPos : next.pitchAccuracy * 0.85
        next.targetPitchPos = targetPos
        next.combo = currentCombo
        currentState = next

        let callback = onStateChanged
        DispatchQueue.main.async {
            callback?(next)
        }
    }

    private func evaluateCompletedPhraseLocked() {
        let ratio = Float(phraseHitFrames) / Float(max(1, phraseTotalFrames))
        let rating: String
        if ratio >= 0.55 {
            currentCombo += 1
            maxCombo = max(maxCombo, currentCombo)
            rating = "PERFECT!"
        } else if ratio >= 0.35 {
            currentCombo += 1
            maxCombo = max(maxCombo, currentCombo)
            rating = "GREAT!"
        } else if ratio >= 0.18 {
            rating = "GOOD"
        } else {
            currentCombo = 0
            rating = "MISS"
        }
        phraseHitFrames = 0
        phraseTotalFrames = 0

        currentState.combo = currentCombo
        currentState.lastRating = rating
        currentState.lastRatingSeq += 1
        let snapshot = currentState
        let callback = onStateChanged
        DispatchQueue.main.async {
            callback?(snapshot)
        }
    }

    private func computeLiveScoreLocked() -> Int {
        guard activeLyricFrames >= 10 else { return 0 }
        let participation = min(1.0, max(0.0, Double(sungFrames) / Double(activeLyricFrames)))
        let rhythmScore = min(1.0, max(0.0, participation / 0.65)) * 100.0
        let pitchScore = sungFrames > 0 ? (pitchAccSum / Double(sungFrames)) * 100.0 : 0.0
        let stabilityScore = sungFrames > 0 ? (stabilityAccSum / Double(sungFrames)) * 100.0 : 0.0
        let comboBonus = min(6.0, Double(maxCombo) * 0.8)
        let raw = rhythmScore * 0.42 + pitchScore * 0.36 + stabilityScore * 0.22 + comboBonus
        return min(99, max(0, Int(raw.rounded())))
    }

    func finishAndSummarize(songId: String, songTitle: String, artist: String) -> ScoreSummary? {
        stateLock.lock()
        let mode = currentState.mode
        let hadEnough = activeLyricFrames >= 20
        let participation = activeLyricFrames > 0 ? min(1.0, max(0.0, Double(sungFrames) / Double(activeLyricFrames))) : 0.0
        let rhythm = min(100, max(0, Int((min(1.0, participation / 0.65) * 100.0).rounded())))
        let pitch = sungFrames > 0 ? min(100, max(0, Int(((pitchAccSum / Double(sungFrames)) * 100.0).rounded()))) : 0
        let stability = sungFrames > 0 ? min(100, max(0, Int(((stabilityAccSum / Double(sungFrames)) * 100.0).rounded()))) : 0
        let total = computeLiveScoreLocked()
        let bestCombo = maxCombo
        stateLock.unlock()

        stopSession()
        guard mode != .off && hadEnough else { return nil }

        let (rank, comment): (String, String)
        if total >= 95 { (rank, comment) = ("SSS", "天籁歌神！全场为你沸腾！") }
        else if total >= 90 { (rank, comment) = ("SS", "实力唱将！这首直接拿捏！") }
        else if total >= 85 { (rank, comment) = ("S", "发挥超稳！绝对麦霸水准！") }
        else if total >= 75 { (rank, comment) = ("A", "唱得不错！再来一首热热场！") }
        else if total >= 60 { (rank, comment) = ("B", "节奏在线，再放开声音更棒！") }
        else { (rank, comment) = ("C", "刚才是不是在聊天呀？再来挑战一次！") }

        if total >= 75 {
            playCelebrationChime()
        }

        return ScoreSummary(
            songId: songId, songTitle: songTitle, artist: artist,
            totalScore: total, rank: rank,
            pitchScore: pitch, rhythmScore: rhythm, stabilityScore: stability,
            maxCombo: bestCombo, comment: comment
        )
    }

    func stopSession() {
        if isTapInstalled {
            engine.inputNode.removeTap(onBus: 0)
            isTapInstalled = false
        }
        if engine.isRunning {
            engine.stop()
        }
        stateLock.lock()
        currentState.isActive = false
        currentState.vocalLevel = 0
        currentState.detectedHz = 0
        currentState.detectedNote = "--"
        let snapshot = currentState
        stateLock.unlock()

        let callback = onStateChanged
        DispatchQueue.main.async {
            callback?(snapshot)
        }
    }

    private func resetStats() {
        stateLock.lock()
        activeLyricFrames = 0
        sungFrames = 0
        pitchAccSum = 0
        stabilityAccSum = 0
        prevMidi = -1
        phraseHitFrames = 0
        phraseTotalFrames = 0
        currentCombo = 0
        maxCombo = 0
        currentLyricIndex = -1
        isCurrentlyInLyricPhrase = false
        sampleBuffer.removeAll(keepingCapacity: true)
        stateLock.unlock()
    }

    private func publish(_ state: LiveScoringState) {
        stateLock.lock()
        currentState = state
        stateLock.unlock()
        let callback = onStateChanged
        DispatchQueue.main.async {
            callback?(state)
        }
    }

    private func detectPitchYinLocked(_ buffer: [Float], threshold: Float) -> Float {
        let half = buffer.count / 2
        let minTau = max(12, targetSampleRate / 980)
        let maxTau = min(targetSampleRate / 82, min(half - 1, yinDiff.count - 1))
        guard maxTau > minTau else { return 0 }

        for tau in 0..<minTau { yinDiff[tau] = 0 }
        for tau in minTau...maxTau {
            var sum: Float = 0
            for i in 0..<half {
                let d = buffer[i] - buffer[i + tau]
                sum += d * d
            }
            yinDiff[tau] = sum
        }

        var runningSum: Float = 0
        var bestTau = -1
        for tau in 1...maxTau {
            runningSum += yinDiff[tau]
            yinCmnd[tau] = (runningSum == 0) ? 1.0 : (yinDiff[tau] * Float(tau) / runningSum)
            if tau >= minTau && yinCmnd[tau] < threshold {
                var t = tau
                while t + 1 <= maxTau && yinCmnd[t + 1] < yinCmnd[t] {
                    t += 1
                }
                bestTau = t
                break
            }
        }
        return bestTau > 0 ? Float(targetSampleRate) / Float(bestTau) : 0
    }

    func playCelebrationChime() {
        let sr = 22050
        let notes = [523.25, 659.25, 783.99, 1046.50]
        let totalSamples = Int(Double(sr) * 0.95)
        var pcm = Data(capacity: 44 + totalSamples * 2)

        func appendLE<T: FixedWidthInteger>(_ val: T) {
            var le = val.littleEndian
            withUnsafeBytes(of: &le) { pcm.append(contentsOf: $0) }
        }
        let dataSize = UInt32(totalSamples * 2)
        pcm.append(contentsOf: "RIFF".utf8)
        appendLE(UInt32(36) + dataSize)
        pcm.append(contentsOf: "WAVE".utf8)
        pcm.append(contentsOf: "fmt ".utf8)
        appendLE(UInt32(16))
        appendLE(UInt16(1))
        appendLE(UInt16(1))
        appendLE(UInt32(sr))
        appendLE(UInt32(sr * 2))
        appendLE(UInt16(2))
        appendLE(UInt16(16))
        pcm.append(contentsOf: "data".utf8)
        appendLE(dataSize)

        for i in 0..<totalSamples {
            let t = Double(i) / Double(sr)
            var mix = 0.0
            for (nIdx, freq) in notes.enumerated() {
                let start = Double(nIdx) * 0.10
                if t >= start {
                    let dt = t - start
                    mix += sin(2.0 * Double.pi * freq * dt) * exp(-dt * 4.5) * 0.22
                }
            }
            let sample = Int16(max(-32768, min(32767, Int(mix * 32767.0))))
            appendLE(sample)
        }

        DispatchQueue.main.async { [weak self] in
            self?.chimePlayer = try? AVAudioPlayer(data: pcm)
            self?.chimePlayer?.play()
        }
    }
}
