import Foundation

/// Fetches synced karaoke lyrics (YRC word-by-word / LRC) from NetEase public API
/// with aggressive Bilibili KTV title cleaning and LRCLIB fallback.
final class LyricsApi {
    private let session: URLSession

    init(session: URLSession = BilibiliApi.makeDefaultSession()) {
        self.session = session
    }

    static func cleanForLyrics(_ raw: String) -> String {
        var s = raw
        if let punct = try? NSRegularExpression(pattern: "[【】\\[\\]()（）《》「」『』<>|｜/\\\\—–\\-_·•:：,，!！?？~～]") {
            s = punct.stringByReplacingMatches(in: s, range: NSRange(s.startIndex..., in: s), withTemplate: " ")
        }
        if let noise = try? NSRegularExpression(
            pattern: "(ktv版?|纯?伴奏版?|消音版?|高清mv|官方mv|mv|原唱|原版|完整版|无水印|动态歌词|滚动歌词|带歌词|纯享版|立体声|无损|卡拉ok|4k|1080p|60fps|男女对唱|合唱版|降调版|升调版|歌词版|字幕版|字幕|高音质|hd)",
            options: .caseInsensitive
        ) {
            s = noise.stringByReplacingMatches(in: s, range: NSRange(s.startIndex..., in: s), withTemplate: " ")
        }
        if let spaces = try? NSRegularExpression(pattern: "\\s+") {
            s = spaces.stringByReplacingMatches(in: s, range: NSRange(s.startIndex..., in: s), withTemplate: " ")
        }
        return s.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    func fetchLyrics(title: String, artist: String) async -> String? {
        let cleanedTitle = Self.cleanForLyrics(title)
        let cleanedArtist = Self.cleanForLyrics(artist)
        if cleanedTitle.isEmpty && cleanedArtist.isEmpty { return nil }

        var queries: [String] = []
        func addQuery(_ q: String) {
            let t = q.trimmingCharacters(in: .whitespacesAndNewlines)
            if !t.isEmpty && !queries.contains(t) { queries.append(t) }
        }

        addQuery(cleanedTitle)
        if !cleanedTitle.isEmpty && !cleanedArtist.isEmpty && !cleanedTitle.localizedCaseInsensitiveContains(cleanedArtist) {
            addQuery("\(cleanedTitle) \(cleanedArtist)")
        }
        let tokens = cleanedTitle.split(separator: " ").map(String.init).filter { $0.count >= 2 }
        if tokens.count >= 2 {
            addQuery("\(tokens[0]) \(tokens[1])")
            addQuery(tokens.last!)
            addQuery(tokens.first!)
        }

        for q in queries {
            if let lrc = await fetchFromNetEase(query: q), !lrc.isEmpty {
                return lrc
            }
        }
        return await fetchFromLrcLib(title: cleanedTitle.isEmpty ? title : cleanedTitle, artist: cleanedArtist)
    }

    private func fetchFromNetEase(query: String) async -> String? {
        guard let encoded = query.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed),
              let searchURL = URL(string: "https://music.163.com/api/search/get/web?s=\(encoded)&type=1&limit=5") else {
            return nil
        }

        var searchReq = URLRequest(url: searchURL)
        searchReq.setValue(BilibiliApi.userAgent, forHTTPHeaderField: "User-Agent")
        searchReq.setValue("https://music.163.com/", forHTTPHeaderField: "Referer")

        var candidateIds: [Int64] = []
        do {
            let (data, _) = try await session.data(for: searchReq)
            if let root = try JSONSerialization.jsonObject(with: data) as? [String: Any],
               let result = root["result"] as? [String: Any],
               let songs = result["songs"] as? [[String: Any]] {
                for song in songs.prefix(3) {
                    if let idNum = song["id"] as? NSNumber, idNum.int64Value > 0 {
                        candidateIds.append(idNum.int64Value)
                    }
                }
            }
        } catch {
            return nil
        }

        for songId in candidateIds {
            guard let lyricURL = URL(string: "https://music.163.com/api/song/lyric?id=\(songId)&lv=1&kv=1&yv=1") else { continue }
            var req = URLRequest(url: lyricURL)
            req.setValue(BilibiliApi.userAgent, forHTTPHeaderField: "User-Agent")
            req.setValue("https://music.163.com/", forHTTPHeaderField: "Referer")

            do {
                let (data, _) = try await session.data(for: req)
                if let root = try JSONSerialization.jsonObject(with: data) as? [String: Any] {
                    if let yrcObj = root["yrc"] as? [String: Any],
                       let yrc = yrcObj["lyric"] as? String,
                       yrc.contains("["), yrc.count > 60 {
                        return yrc
                    }
                    if let lrcObj = root["lrc"] as? [String: Any],
                       let lrc = lrcObj["lyric"] as? String,
                       lrc.contains("["), lrc.count > 60 {
                        return lrc
                    }
                }
            } catch {
                continue
            }
        }
        return nil
    }

    private func fetchFromLrcLib(title: String, artist: String) async -> String? {
        let q = "\(title) \(artist)".trimmingCharacters(in: .whitespacesAndNewlines)
        guard let encoded = q.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed),
              let url = URL(string: "https://lrclib.net/api/search?q=\(encoded)") else {
            return nil
        }
        var req = URLRequest(url: url)
        req.setValue("WildKTV/2.1", forHTTPHeaderField: "User-Agent")
        do {
            let (data, _) = try await session.data(for: req)
            if let arr = try JSONSerialization.jsonObject(with: data) as? [[String: Any]] {
                for item in arr {
                    if let synced = item["syncedLyrics"] as? String,
                       synced.contains("["), !synced.isEmpty {
                        return synced
                    }
                }
            }
        } catch {
            return nil
        }
        return nil
    }
}
