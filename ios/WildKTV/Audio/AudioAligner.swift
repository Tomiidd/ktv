import Foundation

struct AlignmentResult {
    let matched: Bool
    let offsetMs: Int
    let offsetFrames: Int
    let psr: Float
}

/// Hardware-independent Swift audio waveform aligner (exact algorithmic parity with Android AudioAligner):
/// 1. Extracts 100Hz vocal-immune Bass (<240Hz) + Onset Flux envelopes from first 90s
/// 2. Runs Radix-2 FFT cross-correlation across +-25s lag range
/// 3. Validates match confidence via Peak-to-Sidelobe Ratio (PSR >= 5.5)
/// 4. Refines to +-1ms using 1000Hz bass-band (<220Hz) correlation around coarse peak
/// 5. Streams exact MV-length aligned 44.1kHz stereo 16-bit WAV to disk (0.00ms sync drift)
enum AudioAligner {
    static let sampleRate = 44100
    private static let coarseFps = 100
    private static let coarseHop = sampleRate / coarseFps // 441
    private static let fineFps = 1000
    private static let fineHop = sampleRate / fineFps     // 44
    private static let analysisSec = 90
    private static let maxLagSec = 25
    static let minMatchPsr: Float = 5.5

    static func alignPcmFilesAndWriteWav(
        mvPcmURL: URL,
        mvTotalFrames: Int,
        backingPcmURL: URL,
        backingTotalFrames: Int,
        outWavURL: URL
    ) throws -> AlignmentResult {
        let mvEnv = try extractCoarseEnvelope(pcmURL: mvPcmURL, totalFrames: mvTotalFrames)
        let bkEnv = try extractCoarseEnvelope(pcmURL: backingPcmURL, totalFrames: backingTotalFrames)

        let coarse = findCoarseLag(mvEnvelope100Hz: mvEnv, backingEnvelope100Hz: bkEnv)
        guard coarse.matched else { return coarse }

        let fineLagMs = (try? refineLagMs(
            mvPcmURL: mvPcmURL, mvTotalFrames: mvTotalFrames,
            backingPcmURL: backingPcmURL, backingTotalFrames: backingTotalFrames,
            coarseLagMs: coarse.offsetMs
        )) ?? coarse.offsetMs

        let fineFrames = Int(Double(fineLagMs) * Double(sampleRate) / 1000.0)
        try writeAlignedWav(
            backingPcmURL: backingPcmURL,
            backingTotalFrames: backingTotalFrames,
            mvTotalFrames: mvTotalFrames,
            offsetFrames: fineFrames,
            outWavURL: outWavURL
        )

        return AlignmentResult(matched: true, offsetMs: fineLagMs, offsetFrames: fineFrames, psr: coarse.psr)
    }

    static func findCoarseLag(mvEnvelope100Hz: [Float], backingEnvelope100Hz: [Float]) -> AlignmentResult {
        let lenA = mvEnvelope100Hz.count
        let lenB = backingEnvelope100Hz.count
        guard lenA >= 500, lenB >= 500 else {
            return AlignmentResult(matched: false, offsetMs: 0, offsetFrames: 0, psr: 0)
        }

        let normA = zNormalize(mvEnvelope100Hz)
        let normB = zNormalize(backingEnvelope100Hz)

        var fftN = 1
        while fftN < lenA + lenB { fftN <<= 1 }

        var aRe = [Float](repeating: 0, count: fftN)
        var aIm = [Float](repeating: 0, count: fftN)
        var bRe = [Float](repeating: 0, count: fftN)
        var bIm = [Float](repeating: 0, count: fftN)
        for i in 0..<lenA { aRe[i] = normA[i] }
        for i in 0..<lenB { bRe[i] = normB[i] }

        fftRadix2(&aRe, &aIm, inverse: false)
        fftRadix2(&bRe, &bIm, inverse: false)

        for i in 0..<fftN {
            let ar = aRe[i], ai = aIm[i]
            let br = bRe[i], bi = -bIm[i]
            aRe[i] = ar * br - ai * bi
            aIm[i] = ar * bi + ai * br
        }
        fftRadix2(&aRe, &aIm, inverse: true)

        let maxLagSteps = min(maxLagSec * coarseFps, min(lenA, lenB) / 2)
        var bestLag = 0
        var bestVal = -Float.infinity
        var sum = 0.0
        var sumSq = 0.0
        var count = 0

        for lag in (-maxLagSteps)...maxLagSteps {
            let idx = lag >= 0 ? lag : fftN + lag
            let overlap = min(lenA, lenB + lag) - max(0, lag)
            if overlap < 300 { continue }
            let v = aRe[idx] / Float(overlap)
            sum += Double(v)
            sumSq += Double(v) * Double(v)
            count += 1
            if v > bestVal {
                bestVal = v
                bestLag = lag
            }
        }

        guard count >= 20 else {
            return AlignmentResult(matched: false, offsetMs: 0, offsetFrames: 0, psr: 0)
        }
        let mean = Float(sum / Double(count))
        let variance = max(1e-12, (sumSq / Double(count)) - Double(mean) * Double(mean))
        let std = Float(sqrt(variance))
        let psr = (bestVal - mean) / std

        let lagMs = bestLag * (1000 / coarseFps)
        let lagFrames = Int(Double(lagMs) * Double(sampleRate) / 1000.0)
        return AlignmentResult(
            matched: psr >= minMatchPsr && bestVal > 0.12,
            offsetMs: lagMs,
            offsetFrames: lagFrames,
            psr: psr
        )
    }

    private static func extractCoarseEnvelope(pcmURL: URL, totalFrames: Int) throws -> [Float] {
        let framesToRead = min(totalFrames, analysisSec * sampleRate)
        let numSteps = framesToRead / coarseHop
        guard numSteps > 0 else { return [] }

        var bassRms = [Float](repeating: 0, count: numSteps)
        var fullRms = [Float](repeating: 0, count: numSteps)

        let lpAlpha = Float(1.0 - exp(-2.0 * Double.pi * 240.0 / Double(sampleRate)))
        var lpState: Float = 0
        let invScale: Float = 0.5 / 32768.0
        let bytesPerStep = coarseHop * 4

        let handle = try FileHandle(forReadingFrom: pcmURL)
        defer { try? handle.close() }

        let totalBytes = numSteps * bytesPerStep
        guard let data = try handle.read(upToCount: totalBytes), data.count >= bytesPerStep else {
            return []
        }
        let actualSteps = min(numSteps, data.count / bytesPerStep)

        data.withUnsafeBytes { rawBuf in
            let shorts = rawBuf.bindMemory(to: Int16.self)
            var idx = 0
            for s in 0..<actualSteps {
                var sumBass = 0.0
                var sumFull = 0.0
                for _ in 0..<coarseHop {
                    let l = Float(Int16(littleEndian: shorts[idx]))
                    let r = Float(Int16(littleEndian: shorts[idx + 1]))
                    idx += 2
                    let mono = (l + r) * invScale
                    lpState += lpAlpha * (mono - lpState)
                    sumBass += Double(lpState * lpState)
                    sumFull += Double(mono * mono)
                }
                bassRms[s] = Float(sqrt(sumBass / Double(coarseHop)))
                fullRms[s] = Float(sqrt(sumFull / Double(coarseHop)))
            }
        }

        var combined = [Float](repeating: 0, count: actualSteps)
        var prevBass: Float = 0
        var prevFull: Float = 0
        for s in 0..<actualSteps {
            let onsetBass = max(0, bassRms[s] - prevBass)
            let onsetFull = max(0, fullRms[s] - prevFull)
            combined[s] = bassRms[s] * 0.45 + onsetBass * 2.5 + onsetFull * 1.2
            prevBass = bassRms[s]
            prevFull = fullRms[s]
        }
        return combined
    }

    private static func refineLagMs(
        mvPcmURL: URL, mvTotalFrames: Int,
        backingPcmURL: URL, backingTotalFrames: Int,
        coarseLagMs: Int
    ) throws -> Int {
        let mvFine = try extractFineBassEnvelope(pcmURL: mvPcmURL, totalFrames: mvTotalFrames, startSec: 15, durSec: 35)
        let bkFine = try extractFineBassEnvelope(pcmURL: backingPcmURL, totalFrames: backingTotalFrames, startSec: 15, durSec: 35)
        guard mvFine.count >= 5000, bkFine.count >= 5000 else { return coarseLagMs }

        let normMv = zNormalize(mvFine)
        let normBk = zNormalize(bkFine)

        var bestLag = coarseLagMs
        var bestScore = -Float.infinity
        let searchRadius = 45

        for lagMs in (coarseLagMs - searchRadius)...(coarseLagMs + searchRadius) {
            let startA = max(0, lagMs)
            let endA = min(normMv.count, normBk.count + lagMs)
            let overlap = endA - startA
            if overlap < 2000 { continue }

            var dot = 0.0
            for i in startA..<endA {
                dot += Double(normMv[i] * normBk[i - lagMs])
            }
            let score = Float(dot / Double(overlap))
            if score > bestScore {
                bestScore = score
                bestLag = lagMs
            }
        }
        return bestLag
    }

    private static func extractFineBassEnvelope(pcmURL: URL, totalFrames: Int, startSec: Int, durSec: Int) throws -> [Float] {
        let startFrame = min(startSec * sampleRate, max(0, totalFrames - sampleRate * 5))
        let framesToRead = min(totalFrames - startFrame, durSec * sampleRate)
        let numMs = framesToRead / fineHop
        guard numMs > 0 else { return [] }

        let handle = try FileHandle(forReadingFrom: pcmURL)
        defer { try? handle.close() }
        try handle.seek(toOffset: UInt64(startFrame) * 4)

        let bytesPerMs = fineHop * 4
        guard let data = try handle.read(upToCount: numMs * bytesPerMs), data.count >= bytesPerMs else {
            return []
        }
        let actualMs = min(numMs, data.count / bytesPerMs)
        var out = [Float](repeating: 0, count: actualMs)
        let lpAlpha = Float(1.0 - exp(-2.0 * Double.pi * 220.0 / Double(sampleRate)))
        var lp: Float = 0
        let invScale: Float = 0.5 / 32768.0

        data.withUnsafeBytes { rawBuf in
            let shorts = rawBuf.bindMemory(to: Int16.self)
            var idx = 0
            for m in 0..<actualMs {
                var sq = 0.0
                for _ in 0..<fineHop {
                    let l = Float(Int16(littleEndian: shorts[idx]))
                    let r = Float(Int16(littleEndian: shorts[idx + 1]))
                    idx += 2
                    let mono = (l + r) * invScale
                    lp += lpAlpha * (mono - lp)
                    sq += Double(lp * lp)
                }
                out[m] = Float(sqrt(sq / Double(fineHop)))
            }
        }
        return out
    }

    private static func writeAlignedWav(
        backingPcmURL: URL,
        backingTotalFrames: Int,
        mvTotalFrames: Int,
        offsetFrames: Int,
        outWavURL: URL
    ) throws {
        let dataSize = UInt32(max(0, mvTotalFrames) * 4)
        let riffSize = UInt32(36) &+ dataSize

        var hdr = Data()
        hdr.append(contentsOf: "RIFF".utf8)
        appendLE(&hdr, riffSize)
        hdr.append(contentsOf: "WAVE".utf8)
        hdr.append(contentsOf: "fmt ".utf8)
        appendLE(&hdr, UInt32(16))
        appendLE(&hdr, UInt16(1))
        appendLE(&hdr, UInt16(2))
        appendLE(&hdr, UInt32(sampleRate))
        appendLE(&hdr, UInt32(sampleRate * 4))
        appendLE(&hdr, UInt16(4))
        appendLE(&hdr, UInt16(16))
        hdr.append(contentsOf: "data".utf8)
        appendLE(&hdr, dataSize)

        let fm = FileManager.default
        try? fm.removeItem(at: outWavURL)
        fm.createFile(atPath: outWavURL.path, contents: nil)
        let out = try FileHandle(forWritingTo: outWavURL)
        defer { try? out.close() }
        try out.write(contentsOf: hdr)

        let zeroChunk = Data(repeating: 0, count: 8192 * 4)
        var written = 0

        if offsetFrames > 0 {
            var padLeft = min(offsetFrames, mvTotalFrames)
            while padLeft > 0 {
                let batch = min(8192, padLeft)
                try out.write(contentsOf: zeroChunk.prefix(batch * 4))
                padLeft -= batch
                written += batch
            }
        }

        let srcStart = offsetFrames < 0 ? min(-offsetFrames, backingTotalFrames) : 0
        let srcAvail = max(0, backingTotalFrames - srcStart)
        let toCopy = max(0, min(srcAvail, mvTotalFrames - written))

        if toCopy > 0 {
            let src = try FileHandle(forReadingFrom: backingPcmURL)
            defer { try? src.close() }
            try src.seek(toOffset: UInt64(srcStart) * 4)

            let fadeFrames = 882 // 20ms smooth anti-click fade-in
            var copied = 0
            while copied < toCopy {
                let batch = min(16384, toCopy - copied)
                guard var chunk = try src.read(upToCount: batch * 4), !chunk.isEmpty else { break }
                let gotFrames = chunk.count / 4
                if copied < fadeFrames {
                    let limit = min(gotFrames, fadeFrames - copied)
                    chunk.withUnsafeMutableBytes { rawBuf in
                        let shorts = rawBuf.bindMemory(to: Int16.self)
                        for k in 0..<limit {
                            let gain = Float(copied + k) / Float(fadeFrames)
                            let l = Int16(max(-32768, min(32767, Int(Float(Int16(littleEndian: shorts[k * 2])) * gain))))
                            let r = Int16(max(-32768, min(32767, Int(Float(Int16(littleEndian: shorts[k * 2 + 1])) * gain))))
                            shorts[k * 2] = l.littleEndian
                            shorts[k * 2 + 1] = r.littleEndian
                        }
                    }
                }
                try out.write(contentsOf: chunk)
                copied += gotFrames
                written += gotFrames
            }
        }

        var tailLeft = max(0, mvTotalFrames - written)
        while tailLeft > 0 {
            let batch = min(8192, tailLeft)
            try out.write(contentsOf: zeroChunk.prefix(batch * 4))
            tailLeft -= batch
        }
    }

    private static func appendLE<T: FixedWidthInteger>(_ data: inout Data, _ value: T) {
        var le = value.littleEndian
        withUnsafeBytes(of: &le) { data.append(contentsOf: $0) }
    }

    private static func zNormalize(_ arr: [Float]) -> [Float] {
        var sum = 0.0
        for v in arr { sum += Double(v) }
        let mean = Float(sum / Double(arr.count))
        var sq = 0.0
        for v in arr {
            let d = Double(v - mean)
            sq += d * d
        }
        let std = Float(sqrt(max(1e-12, sq / Double(arr.count))))
        return arr.map { ($0 - mean) / std }
    }

    private static func fftRadix2(_ re: inout [Float], _ im: inout [Float], inverse: Bool) {
        let n = re.count
        var j = 0
        for i in 1..<n {
            var bit = n >> 1
            while (j & bit) != 0 {
                j ^= bit
                bit >>= 1
            }
            j ^= bit
            if i < j {
                re.swapAt(i, j)
                im.swapAt(i, j)
            }
        }
        let sign = inverse ? 1.0 : -1.0
        var len = 2
        while len <= n {
            let half = len >> 1
            let ang = sign * 2.0 * Double.pi / Double(len)
            let wLenRe = Float(cos(ang))
            let wLenIm = Float(sin(ang))
            var i = 0
            while i < n {
                var wRe: Float = 1
                var wIm: Float = 0
                for k in 0..<half {
                    let u = i + k
                    let v = u + half
                    let vr = re[v] * wRe - im[v] * wIm
                    let vi = re[v] * wIm + im[v] * wRe
                    re[v] = re[u] - vr
                    im[v] = im[u] - vi
                    re[u] += vr
                    im[u] += vi
                    let nextRe = wRe * wLenRe - wIm * wLenIm
                    wIm = wRe * wLenIm + wIm * wLenRe
                    wRe = nextRe
                }
                i += len
            }
            len <<= 1
        }
        if inverse {
            let invN = 1.0 / Float(n)
            for i in 0..<n {
                re[i] *= invN
                im[i] *= invN
            }
        }
    }
}
