import Foundation

struct LyricWord: Equatable, Hashable {
    let startMs: Int64
    let durationMs: Int64
    let text: String
}

struct LyricLine: Identifiable, Equatable, Hashable {
    var id: Int64 { startMs }
    let startMs: Int64
    let endMs: Int64
    let text: String
    let words: [LyricWord]
}

enum LyricsParser {
    private static let lrcTimeRegex = try! NSRegularExpression(pattern: "\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?\\]")
    private static let yrcLineRegex = try! NSRegularExpression(pattern: "^\\[(\\d+),(\\d+)\\](.*)$")
    private static let yrcWordRegex = try! NSRegularExpression(pattern: "\\((\\d+),(\\d+),\\d+\\)([^(]*)")

    static func parse(_ raw: String?) -> [LyricLine] {
        guard let raw = raw, !raw.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            return []
        }
        let lines = raw.components(separatedBy: .newlines)

        // 1. Try NetEase YRC word-by-word karaoke format
        var yrcParsed: [LyricLine] = []
        for rawLine in lines {
            let trimmed = rawLine.trimmingCharacters(in: .whitespacesAndNewlines)
            let ns = trimmed as NSString
            guard let m = yrcLineRegex.firstMatch(in: trimmed, range: NSRange(location: 0, length: ns.length)) else {
                continue
            }
            guard let startMs = Int64(ns.substring(with: m.range(at: 1))) else { continue }
            let durMs = Int64(ns.substring(with: m.range(at: 2))) ?? 3000
            let body = ns.substring(with: m.range(at: 3))
            let bodyNs = body as NSString

            var words: [LyricWord] = []
            var fullText = ""
            let wMatches = yrcWordRegex.matches(in: body, range: NSRange(location: 0, length: bodyNs.length))
            for wm in wMatches {
                let wStart = Int64(bodyNs.substring(with: wm.range(at: 1))) ?? startMs
                let wDur = Int64(bodyNs.substring(with: wm.range(at: 2))) ?? 200
                let wText = bodyNs.substring(with: wm.range(at: 3))
                if !wText.isEmpty {
                    words.append(LyricWord(startMs: wStart, durationMs: wDur, text: wText))
                    fullText += wText
                }
            }
            if !fullText.trimmingCharacters(in: .whitespaces).isEmpty {
                yrcParsed.append(LyricLine(startMs: startMs, endMs: startMs + durMs, text: fullText, words: words))
            }
        }
        if yrcParsed.count >= 3 {
            return yrcParsed.sorted { $0.startMs < $1.startMs }
        }

        // 2. Standard LRC format
        var rawEntries: [(Int64, String)] = []
        for line in lines {
            let ns = line as NSString
            let matches = lrcTimeRegex.matches(in: line, range: NSRange(location: 0, length: ns.length))
            if matches.isEmpty { continue }
            let text = lrcTimeRegex.stringByReplacingMatches(
                in: line,
                range: NSRange(location: 0, length: ns.length),
                withTemplate: ""
            ).trimmingCharacters(in: .whitespacesAndNewlines)
            if text.isEmpty { continue }

            for m in matches {
                let minVal = Int64(ns.substring(with: m.range(at: 1))) ?? 0
                let secVal = Int64(ns.substring(with: m.range(at: 2))) ?? 0
                var msVal: Int64 = 0
                let fracRange = m.range(at: 3)
                if fracRange.location != NSNotFound {
                    let frac = ns.substring(with: fracRange)
                    switch frac.count {
                    case 1: msVal = (Int64(frac) ?? 0) * 100
                    case 2: msVal = (Int64(frac) ?? 0) * 10
                    case 3: msVal = Int64(frac) ?? 0
                    default: msVal = 0
                    }
                }
                let ts = minVal * 60_000 + secVal * 1_000 + msVal
                rawEntries.append((ts, text))
            }
        }

        let sorted = rawEntries.sorted { $0.0 < $1.0 }
        return sorted.enumerated().map { idx, entry in
            let nextStart = (idx + 1 < sorted.count) ? sorted[idx + 1].0 : (entry.0 + 5000)
            let end = min(max(nextStart - 80, entry.0 + 1000), entry.0 + 12_000)
            return LyricLine(startMs: entry.0, endMs: end, text: entry.1, words: [])
        }
    }

    static func findActiveLineIndex(lyrics: [LyricLine], positionMs: Int64) -> Int {
        guard !lyrics.isEmpty else { return -1 }
        var lo = 0
        var hi = lyrics.count - 1
        var ans = -1
        while lo <= hi {
            let mid = (lo + hi) >> 1
            if lyrics[mid].startMs <= positionMs {
                ans = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return ans
    }

    static func lineProgress(line: LyricLine, positionMs: Int64) -> CGFloat {
        if positionMs <= line.startMs { return 0 }
        if positionMs >= line.endMs { return 1 }

        if !line.words.isEmpty {
            let totalChars = max(1, line.text.count)
            var covered: Double = 0
            for w in line.words {
                let wEnd = w.startMs + max(1, w.durationMs)
                if positionMs >= wEnd {
                    covered += Double(w.text.count)
                } else if positionMs > w.startMs {
                    let frac = min(1.0, max(0.0, Double(positionMs - w.startMs) / Double(wEnd - w.startMs)))
                    covered += Double(w.text.count) * frac
                    break
                } else {
                    break
                }
            }
            return CGFloat(min(1.0, max(0.0, covered / Double(totalChars))))
        }

        let span = max(1, line.endMs - line.startMs)
        return CGFloat(min(1.0, max(0.0, Double(positionMs - line.startMs) / Double(span))))
    }
}
