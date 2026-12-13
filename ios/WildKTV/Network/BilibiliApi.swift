import Foundation
import CryptoKit

final class BilibiliApi {
    static let userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
    static let referer = "https://www.bilibili.com/"

    private static let mixinKeyEncTab: [Int] = [
        46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35,
        27, 43, 5, 49, 33, 9, 42, 19, 29, 28, 14, 39, 12, 38, 41, 13,
        37, 48, 7, 16, 24, 55, 40, 61, 26, 17, 0, 1, 60, 51, 30, 4,
        22, 25, 54, 21, 56, 59, 6, 63, 57, 62, 11, 36, 20, 34, 44, 52
    ]

    static func makeDefaultSession() -> URLSession {
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 20
        cfg.timeoutIntervalForResource = 180
        cfg.httpShouldSetCookies = false
        cfg.httpCookieAcceptPolicy = .never
        cfg.urlCache = URLCache(memoryCapacity: 16 * 1024 * 1024, diskCapacity: 48 * 1024 * 1024)
        return URLSession(configuration: cfg)
    }

    struct StreamInfo {
        let mp4Url: String
        let backupUrls: [String]
        let sizeBytes: Int64
        let durationSec: Int

        var allCandidateUrls: [String] {
            var seen = Set<String>()
            return ([mp4Url] + backupUrls).filter { !$0.isEmpty && seen.insert($0).inserted }
        }
    }

    struct DashStreamInfo {
        let videoUrl: String
        let videoBackupUrls: [String]
        let audioUrl: String
        let audioBackupUrls: [String]
        let videoEstBytes: Int64
        let audioEstBytes: Int64
        let qualityId: Int
        let qualityLabel: String
        let durationSec: Int

        var allVideoUrls: [String] {
            var seen = Set<String>()
            return ([videoUrl] + videoBackupUrls).filter { !$0.isEmpty && seen.insert($0).inserted }
        }

        var allAudioUrls: [String] {
            var seen = Set<String>()
            return ([audioUrl] + audioBackupUrls).filter { !$0.isEmpty && seen.insert($0).inserted }
        }
    }

    let session: URLSession
    private let defaults = UserDefaults.standard
    private let lock = NSLock()
    private var cachedBuvidCookie: String?
    private var cachedMixinKey: String?
    private var mixinKeyFetchedAt: Date?

    private enum AuthKeys {
        static let sessdata = "wildktv_bili_sessdata"
        static let biliJct = "wildktv_bili_jct"
        static let dedeUserId = "wildktv_bili_uid"
        static let uname = "wildktv_bili_uname"
        static let isVip = "wildktv_bili_vip"
    }

    init(session: URLSession = BilibiliApi.makeDefaultSession()) {
        self.session = session
    }

    func loadSavedAccount() -> BiliAccountInfo {
        let sess = defaults.string(forKey: AuthKeys.sessdata) ?? ""
        guard !sess.isEmpty else { return BiliAccountInfo() }
        let uname = defaults.string(forKey: AuthKeys.uname) ?? ""
        let vip = defaults.bool(forKey: AuthKeys.isVip)
        return BiliAccountInfo(isLoggedIn: true, uname: uname.isEmpty ? "B站用户" : uname, isVip: vip)
    }

    func isLoggedIn() -> Bool {
        !(defaults.string(forKey: AuthKeys.sessdata) ?? "").isEmpty
    }

    func logout() {
        defaults.removeObject(forKey: AuthKeys.sessdata)
        defaults.removeObject(forKey: AuthKeys.biliJct)
        defaults.removeObject(forKey: AuthKeys.dedeUserId)
        defaults.removeObject(forKey: AuthKeys.uname)
        defaults.removeObject(forKey: AuthKeys.isVip)
        lock.withLock {
            cachedMixinKey = nil
            mixinKeyFetchedAt = nil
        }
    }

    private func buildAuthCookiePrefix() -> String {
        let sess = defaults.string(forKey: AuthKeys.sessdata) ?? ""
        guard !sess.isEmpty else { return "" }
        let jct = defaults.string(forKey: AuthKeys.biliJct) ?? ""
        let uid = defaults.string(forKey: AuthKeys.dedeUserId) ?? ""
        var parts = ["SESSDATA=\(sess)"]
        if !jct.isEmpty { parts.append("bili_jct=\(jct)") }
        if !uid.isEmpty { parts.append("DedeUserID=\(uid)") }
        return parts.joined(separator: "; ")
    }

    func buildApiRequest(urlString: String, cookie: String) -> URLRequest? {
        guard let url = URL(string: urlString) else { return nil }
        var req = URLRequest(url: url)
        req.setValue(Self.userAgent, forHTTPHeaderField: "User-Agent")
        req.setValue(Self.referer, forHTTPHeaderField: "Referer")
        req.setValue("https://www.bilibili.com", forHTTPHeaderField: "Origin")
        req.setValue("application/json, text/plain, */*", forHTTPHeaderField: "Accept")
        req.setValue("zh-CN,zh;q=0.9", forHTTPHeaderField: "Accept-Language")
        if !cookie.isEmpty {
            req.setValue(cookie, forHTTPHeaderField: "Cookie")
        }
        return req
    }

    func ensureCookie(forceRefresh: Bool = false) async -> String {
        let authPrefix = buildAuthCookiePrefix()
        if !forceRefresh {
            let existing = lock.withLock { cachedBuvidCookie }
            if let buvid = existing {
                return authPrefix.isEmpty ? buvid : "\(authPrefix); \(buvid)"
            }
        }

        var resolved = "buvid3=WILDKTV-\(Int64(Date().timeIntervalSince1970 * 1000))-001infoc"
        if let url = URL(string: "https://api.bilibili.com/x/frontend/finger/spi") {
            var req = URLRequest(url: url)
            req.setValue(Self.userAgent, forHTTPHeaderField: "User-Agent")
            req.setValue(Self.referer, forHTTPHeaderField: "Referer")
            if let (data, _) = try? await session.data(for: req),
               let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
               let d = root["data"] as? [String: Any] {
                let b3 = (d["b_3"] as? String) ?? ""
                let b4 = (d["b_4"] as? String) ?? ""
                if !b3.isEmpty {
                    resolved = b4.isEmpty ? "buvid3=\(b3)" : "buvid3=\(b3); buvid4=\(b4)"
                }
            }
        }
        lock.withLock {
            cachedBuvidCookie = resolved
        }
        return authPrefix.isEmpty ? resolved : "\(authPrefix); \(resolved)"
    }

    // MARK: - Bilibili QR Login

    func generateLoginQr() async -> BiliQrSession? {
        let cookie = await ensureCookie()
        guard let req = buildApiRequest(urlString: "https://passport.bilibili.com/x/passport-login/web/qrcode/generate", cookie: cookie) else {
            return nil
        }
        guard let (data, resp) = try? await session.data(for: req),
              let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              (root["code"] as? Int) == 0,
              let d = root["data"] as? [String: Any],
              let url = d["url"] as? String, !url.isEmpty,
              let key = d["qrcode_key"] as? String, !key.isEmpty else {
            return nil
        }
        return BiliQrSession(qrUrl: url, qrKey: key)
    }

    func pollLoginQr(qrKey: String) async -> BiliQrPollResult {
        let cookie = await ensureCookie()
        let encodedKey = qrKey.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? qrKey
        guard let req = buildApiRequest(
            urlString: "https://passport.bilibili.com/x/passport-login/web/qrcode/poll?qrcode_key=\(encodedKey)",
            cookie: cookie
        ) else {
            return BiliQrPollResult(code: -1, message: "无效二维码参数", account: nil)
        }

        do {
            let (data, resp) = try await session.data(for: req)
            guard let http = resp as? HTTPURLResponse else {
                return BiliQrPollResult(code: -1, message: "响应异常", account: nil)
            }
            guard (200..<300).contains(http.statusCode) else {
                return BiliQrPollResult(code: -1, message: "网络请求失败 HTTP \(http.statusCode)", account: nil)
            }
            guard let root = try JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let d = root["data"] as? [String: Any] else {
                return BiliQrPollResult(code: -1, message: "返回数据异常", account: nil)
            }
            let code = (d["code"] as? Int) ?? -1
            switch code {
            case 86101:
                return BiliQrPollResult(code: code, message: "请用手机「哔哩哔哩」App 扫码", account: nil)
            case 86090:
                return BiliQrPollResult(code: code, message: "已扫码，请在手机上点击「确认登录」", account: nil)
            case 86038:
                return BiliQrPollResult(code: code, message: "二维码已过期，请点「刷新二维码」", account: nil)
            case 0:
                var extracted: [String: String] = [:]
                if let url = http.url,
                   let headers = http.allHeaderFields as? [String: String] {
                    let cookies = HTTPCookie.cookies(withResponseHeaderFields: headers, for: url)
                    for c in cookies {
                        extracted[c.name] = c.value
                    }
                }
                if let cbUrlStr = d["url"] as? String,
                   let comps = URLComponents(string: cbUrlStr),
                   let items = comps.queryItems {
                    for item in items {
                        if extracted[item.name] == nil, let val = item.value {
                            extracted[item.name] = val
                        }
                    }
                }
                let sess = extracted["SESSDATA"] ?? ""
                guard !sess.isEmpty else {
                    return BiliQrPollResult(code: -1, message: "未获取到登录凭据，请重试", account: nil)
                }
                defaults.set(sess, forKey: AuthKeys.sessdata)
                defaults.set(extracted["bili_jct"] ?? "", forKey: AuthKeys.biliJct)
                defaults.set(extracted["DedeUserID"] ?? "", forKey: AuthKeys.dedeUserId)
                lock.withLock {
                    cachedMixinKey = nil
                    mixinKeyFetchedAt = nil
                }
                let account = await refreshAccountProfile()
                return BiliQrPollResult(code: 0, message: "登录成功！已解锁 1080P 超清画质", account: account)
            default:
                let msg = (d["message"] as? String) ?? "等待扫码..."
                return BiliQrPollResult(code: code, message: msg, account: nil)
            }
        } catch {
            return BiliQrPollResult(code: -1, message: "连接 B 站失败，请检查网络", account: nil)
        }
    }

    func refreshAccountProfile() async -> BiliAccountInfo {
        guard isLoggedIn() else { return BiliAccountInfo() }
        let cookie = await ensureCookie()
        if let req = buildApiRequest(urlString: "https://api.bilibili.com/x/web-interface/nav", cookie: cookie),
           let (data, resp) = try? await session.data(for: req),
           let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode),
           let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
           let d = root["data"] as? [String: Any] {
            let loggedIn = (d["isLogin"] as? Bool) ?? false
            if loggedIn {
                let rawName = (d["uname"] as? String) ?? ""
                let uname = rawName.isEmpty ? "B站用户" : rawName
                let vip = ((d["vipStatus"] as? Int) ?? 0) == 1
                defaults.set(uname, forKey: AuthKeys.uname)
                defaults.set(vip, forKey: AuthKeys.isVip)
                return BiliAccountInfo(isLoggedIn: true, uname: uname, isVip: vip)
            } else {
                logout()
                return BiliAccountInfo()
            }
        }
        return loadSavedAccount()
    }

    // MARK: - WBI Signing

    private func ensureWbiMixinKey() async -> String? {
        let cached: String? = lock.withLock {
            if let key = cachedMixinKey, let ts = mixinKeyFetchedAt, Date().timeIntervalSince(ts) < 1800 {
                return key
            }
            return nil
        }
        if let key = cached {
            return key
        }

        let cookie = await ensureCookie()
        guard let req = buildApiRequest(urlString: "https://api.bilibili.com/x/web-interface/nav", cookie: cookie),
              let (data, _) = try? await session.data(for: req),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let d = root["data"] as? [String: Any],
              let wbiImg = d["wbi_img"] as? [String: Any],
              let imgUrl = wbiImg["img_url"] as? String,
              let subUrl = wbiImg["sub_url"] as? String else {
            return nil
        }

        let imgKey = URL(string: imgUrl)?.deletingPathExtension().lastPathComponent ?? ""
        let subKey = URL(string: subUrl)?.deletingPathExtension().lastPathComponent ?? ""
        let orig = Array(imgKey + subKey)
        guard orig.count >= 64 else { return nil }

        var mixin = ""
        mixin.reserveCapacity(32)
        for i in 0..<32 {
            mixin.append(orig[Self.mixinKeyEncTab[i]])
        }
        lock.withLock {
            cachedMixinKey = mixin
            mixinKeyFetchedAt = Date()
        }
        return mixin
    }

    private func buildWbiQuery(params: [String: String], mixinKey: String) -> String {
        var filtered: [String: String] = [:]
        let badChars = CharacterSet(charactersIn: "!'()*")
        for (k, v) in params {
            filtered[k] = String(v.unicodeScalars.filter { !badChars.contains($0) })
        }
        filtered["wts"] = String(Int64(Date().timeIntervalSince1970))

        var allowed = CharacterSet.alphanumerics
        allowed.insert(charactersIn: "-._~")

        let query = filtered.keys.sorted().map { k -> String in
            let ek = k.addingPercentEncoding(withAllowedCharacters: allowed) ?? k
            let ev = (filtered[k] ?? "").addingPercentEncoding(withAllowedCharacters: allowed) ?? ""
            return "\(ek)=\(ev)"
        }.joined(separator: "&")

        let digest = Insecure.MD5.hash(data: Data((query + mixinKey).utf8))
        let md5Hex = digest.map { String(format: "%02x", $0) }.joined()
        return "\(query)&w_rid=\(md5Hex)"
    }

    // MARK: - Online Search

    func searchTracks(keyword: String, category: SearchCategory = .ktv, page: Int = 1) async -> [OnlineTrack] {
        let trimmed = keyword.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return [] }

        let cookie = await ensureCookie()
        let query: String
        if category == .all || trimmed.localizedCaseInsensitiveContains("ktv") || trimmed.contains("伴奏") {
            query = trimmed
        } else {
            query = trimmed + category.suffix
        }
        guard let encoded = query.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed),
              let req = buildApiRequest(
                urlString: "https://api.bilibili.com/x/web-interface/search/type?search_type=video&keyword=\(encoded)&page=\(page)&page_size=36",
                cookie: cookie
              ) else {
            return []
        }

        do {
            let (data, _) = try await session.data(for: req)
            guard let root = try JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let d = root["data"] as? [String: Any],
                  let results = d["result"] as? [[String: Any]] else {
                return []
            }
            var list: [OnlineTrack] = []
            for item in results {
                guard let bvid = item["bvid"] as? String, !bvid.isEmpty else { continue }
                let rawTitle = decodeHtml((item["title"] as? String) ?? "")
                let author = decodeHtml((item["author"] as? String) ?? "")
                let durationSec = parseDuration((item["duration"] as? String) ?? "")
                if (durationSec >= 1 && durationSec <= 44) || durationSec > 960 { continue }

                var pic = (item["pic"] as? String) ?? ""
                if pic.hasPrefix("//") { pic = "https:\(pic)" }

                let playCount = (item["play"] as? NSNumber)?.int64Value ?? 0
                let playText: String
                if playCount >= 10_000 {
                    playText = String(format: "%.1f万播放", Double(playCount) / 10_000.0)
                } else if playCount > 0 {
                    playText = "\(playCount)播放"
                } else {
                    playText = ""
                }

                let (inferredTitle, inferredArtist) = extractSongMeta(rawTitle: rawTitle, fallbackAuthor: author)
                let isKtv = rawTitle.localizedCaseInsensitiveContains("ktv")
                    || rawTitle.contains("伴奏")
                    || rawTitle.contains("消音")
                    || rawTitle.localizedCaseInsensitiveContains("卡拉ok")

                list.append(OnlineTrack(
                    id: "bili_\(bvid)",
                    bvid: bvid,
                    title: rawTitle,
                    cleanTitle: inferredTitle,
                    artist: inferredArtist,
                    durationSec: durationSec,
                    coverUrl: pic,
                    playCountText: playText,
                    isKtvLikely: isKtv
                ))
            }
            return list
        } catch {
            return []
        }
    }

    func searchBackingTracks(cleanQuery: String, excludeBvid: String?, targetDurationSec: Int) async -> [OnlineTrack] {
        let q = cleanQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else { return [] }

        async let r1 = searchTracks(keyword: "\(q) 纯伴奏", category: .all, page: 1)
        async let r2 = searchTracks(keyword: "\(q) 伴奏", category: .all, page: 1)
        let combined = await (r1 + r2)

        var seen = Set<String>()
        let unique = combined.filter { seen.insert($0.bvid).inserted }

        let badKeywords = ["降调", "升调", "钢琴", "吉他", "翻唱", "教学", "串烧", "dj", "remix", "八音盒", "古筝", "二胡", "小提琴", "唢呐", "live", "现场"]
        let goodKeywords = ["纯伴奏", "官方伴奏", "原版伴奏", "无损伴奏", "消音伴奏", "伴奏", "ktv"]

        let filtered = unique.filter { track in
            if let ex = excludeBvid, !ex.isEmpty, track.bvid.caseInsensitiveCompare(ex) == .orderedSame { return false }
            let lower = track.title.lowercased()
            if badKeywords.contains(where: { lower.contains($0) }) { return false }
            if targetDurationSec > 30 && track.durationSec > 0 && abs(track.durationSec - targetDurationSec) > 35 {
                return false
            }
            return goodKeywords.contains(where: { lower.contains($0) })
        }

        let sorted = filtered.sorted { a, b in
            func score(_ t: OnlineTrack) -> Int {
                let lower = t.title.lowercased()
                let bonus: Int
                if lower.contains("纯伴奏") || lower.contains("官方伴奏") || lower.contains("原版伴奏") {
                    bonus = 0
                } else if lower.contains("伴奏") {
                    bonus = 15
                } else {
                    bonus = 35
                }
                let diff = (targetDurationSec > 0 && t.durationSec > 0) ? abs(t.durationSec - targetDurationSec) : 10
                return bonus + diff
            }
            return score(a) < score(b)
        }
        return Array(sorted.prefix(4))
    }

    // MARK: - Stream Resolution (DASH 1080P/720P, Progressive MP4, Audio-only)

    func resolveBestDashStream(bvid: String) async -> DashStreamInfo? {
        var cookie = await ensureCookie()
        var (cid, durationSec) = await resolveCidAndDuration(bvid: bvid, cookie: cookie)
        if cid == 0 {
            cookie = await ensureCookie(forceRefresh: true)
            (cid, durationSec) = await resolveCidAndDuration(bvid: bvid, cookie: cookie)
        }
        guard cid > 0 else { return nil }

        let targetQn = isLoggedIn() ? "80" : "64"
        let maxQualityId = isLoggedIn() ? 80 : 64
        var dashUrls: [String] = []
        if let mixin = await ensureWbiMixinKey() {
            let q = buildWbiQuery(params: [
                "bvid": bvid,
                "cid": String(cid),
                "qn": targetQn,
                "fnval": "16",
                "fourk": "0"
            ], mixinKey: mixin)
            dashUrls.append("https://api.bilibili.com/x/player/wbi/playurl?\(q)")
        }
        dashUrls.append("https://api.bilibili.com/x/player/playurl?bvid=\(bvid)&cid=\(cid)&qn=\(targetQn)&fnval=16&fourk=0")

        for url in dashUrls {
            if let info = await tryFetchBestDash(urlString: url, cookie: cookie, durationSec: durationSec, maxQualityId: maxQualityId) {
                return info
            }
        }
        return nil
    }

    func resolveMp4Stream(bvid: String) async -> StreamInfo? {
        var cookie = await ensureCookie()
        var (cid, durationSec) = await resolveCidAndDuration(bvid: bvid, cookie: cookie)
        if cid == 0 {
            cookie = await ensureCookie(forceRefresh: true)
            (cid, durationSec) = await resolveCidAndDuration(bvid: bvid, cookie: cookie)
        }
        guard cid > 0 else { return nil }

        var candidates: [String] = []
        if let mixin = await ensureWbiMixinKey() {
            let q1 = buildWbiQuery(params: [
                "bvid": bvid, "cid": String(cid), "qn": "64", "fnval": "1",
                "platform": "html5", "high_quality": "1"
            ], mixinKey: mixin)
            candidates.append("https://api.bilibili.com/x/player/wbi/playurl?\(q1)")

            let q2 = buildWbiQuery(params: [
                "bvid": bvid, "cid": String(cid), "qn": "32", "fnval": "1"
            ], mixinKey: mixin)
            candidates.append("https://api.bilibili.com/x/player/wbi/playurl?\(q2)")
        }
        candidates.append("https://api.bilibili.com/x/player/playurl?bvid=\(bvid)&cid=\(cid)&qn=64&fnval=1&platform=html5&high_quality=1")
        candidates.append("https://api.bilibili.com/x/player/playurl?bvid=\(bvid)&cid=\(cid)&qn=32&fnval=1&platform=html5")
        candidates.append("https://api.bilibili.com/x/player/playurl?bvid=\(bvid)&cid=\(cid)&qn=64&fnval=1")
        candidates.append("https://api.bilibili.com/x/player/playurl?bvid=\(bvid)&cid=\(cid)&qn=32&fnval=1")

        for url in candidates {
            if let info = await tryFetchDurl(urlString: url, cookie: cookie, durationSec: durationSec) {
                return info
            }
        }
        return nil
    }

    func resolveAudioOnlyStream(bvid: String) async -> StreamInfo? {
        var cookie = await ensureCookie()
        var (cid, durationSec) = await resolveCidAndDuration(bvid: bvid, cookie: cookie)
        if cid == 0 {
            cookie = await ensureCookie(forceRefresh: true)
            (cid, durationSec) = await resolveCidAndDuration(bvid: bvid, cookie: cookie)
        }
        guard cid > 0 else { return nil }

        var dashUrls: [String] = []
        if let mixin = await ensureWbiMixinKey() {
            let q = buildWbiQuery(params: ["bvid": bvid, "cid": String(cid), "qn": "64", "fnval": "16"], mixinKey: mixin)
            dashUrls.append("https://api.bilibili.com/x/player/wbi/playurl?\(q)")
        }
        dashUrls.append("https://api.bilibili.com/x/player/playurl?bvid=\(bvid)&cid=\(cid)&qn=64&fnval=16")

        for url in dashUrls {
            if let info = await tryFetchDashAudio(urlString: url, cookie: cookie, durationSec: durationSec) {
                return info
            }
        }
        return await resolveMp4Stream(bvid: bvid)
    }

    private func resolveCidAndDuration(bvid: String, cookie: String) async -> (Int64, Int) {
        // Tier 1: pagelist
        if let req = buildApiRequest(urlString: "https://api.bilibili.com/x/player/pagelist?bvid=\(bvid)", cookie: cookie),
           let (data, resp) = try? await session.data(for: req),
           let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode),
           let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
           let arr = root["data"] as? [[String: Any]],
           let first = arr.first,
           let cid = (first["cid"] as? NSNumber)?.int64Value, cid > 0 {
            let dur = (first["duration"] as? NSNumber)?.intValue ?? 0
            return (cid, dur)
        }
        // Tier 2: view
        if let req = buildApiRequest(urlString: "https://api.bilibili.com/x/web-interface/view?bvid=\(bvid)", cookie: cookie),
           let (data, resp) = try? await session.data(for: req),
           let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode),
           let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
           let d = root["data"] as? [String: Any],
           let cid = (d["cid"] as? NSNumber)?.int64Value, cid > 0 {
            let dur = (d["duration"] as? NSNumber)?.intValue ?? 0
            return (cid, dur)
        }
        // Tier 3: HTML fallback
        if let req = buildApiRequest(urlString: "https://www.bilibili.com/video/\(bvid)/", cookie: cookie),
           let (data, _) = try? await session.data(for: req),
           let html = String(data: data, encoding: .utf8),
           let regex = try? NSRegularExpression(pattern: "\"cid\"\\s*:\\s*(\\d{6,})"),
           let match = regex.firstMatch(in: html, range: NSRange(html.startIndex..., in: html)),
           let r = Range(match.range(at: 1), in: html),
           let cid = Int64(html[r]), cid > 0 {
            return (cid, 0)
        }
        return (0, 0)
    }

    private func tryFetchBestDash(urlString: String, cookie: String, durationSec: Int, maxQualityId: Int) async -> DashStreamInfo? {
        guard let req = buildApiRequest(urlString: urlString, cookie: cookie),
              let (data, resp) = try? await session.data(for: req),
              let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              (root["code"] as? Int) == 0,
              let d = root["data"] as? [String: Any],
              let dash = d["dash"] as? [String: Any],
              let videos = dash["video"] as? [[String: Any]], !videos.isEmpty,
              let audios = dash["audio"] as? [[String: Any]], !audios.isEmpty else {
            return nil
        }

        let dashDur = (dash["duration"] as? NSNumber)?.intValue ?? 0
        let actualDur = dashDur > 0 ? dashDur : durationSec

        var avcList: [[String: Any]] = []
        var hevcList: [[String: Any]] = []
        for v in videos {
            let qid = (v["id"] as? NSNumber)?.intValue ?? 0
            guard qid > 0 && qid <= maxQualityId else { continue }
            let codecid = (v["codecid"] as? NSNumber)?.intValue ?? 0
            let codecs = ((v["codecs"] as? String) ?? "").lowercased()
            if codecid == 7 || codecs.hasPrefix("avc1") {
                avcList.append(v)
            } else if codecid == 12 || codecs.hasPrefix("hev1") || codecs.hasPrefix("hvc1") {
                hevcList.append(v)
            }
        }
        let pool = !avcList.isEmpty ? avcList : hevcList
        guard let bestVideo = pool.max(by: { a, b in
            let qa = (a["id"] as? NSNumber)?.intValue ?? 0
            let qb = (b["id"] as? NSNumber)?.intValue ?? 0
            if qa != qb { return qa < qb }
            let ba = (a["bandwidth"] as? NSNumber)?.int64Value ?? 0
            let bb = (b["bandwidth"] as? NSNumber)?.int64Value ?? 0
            return ba < bb
        }) else { return nil }

        guard let bestAudio = audios.max(by: { a, b in
            let ba = (a["bandwidth"] as? NSNumber)?.int64Value ?? 0
            let bb = (b["bandwidth"] as? NSNumber)?.int64Value ?? 0
            return ba < bb
        }) else { return nil }

        let vUrl = (bestVideo["baseUrl"] as? String) ?? (bestVideo["base_url"] as? String) ?? ""
        let aUrl = (bestAudio["baseUrl"] as? String) ?? (bestAudio["base_url"] as? String) ?? ""
        guard !vUrl.isEmpty && !aUrl.isEmpty else { return nil }

        let vBackups = extractBackupUrls(bestVideo)
        let aBackups = extractBackupUrls(bestAudio)
        let qid = (bestVideo["id"] as? NSNumber)?.intValue ?? 64
        let qLabel = qid >= 80 ? "1080P" : (qid >= 64 ? "720P" : (qid >= 32 ? "480P" : "360P"))
        let vBw = (bestVideo["bandwidth"] as? NSNumber)?.int64Value ?? 0
        let aBw = (bestAudio["bandwidth"] as? NSNumber)?.int64Value ?? 0
        let vEst = (actualDur > 0 && vBw > 0) ? (vBw * Int64(actualDur)) / 8 : 25_000_000
        let aEst = (actualDur > 0 && aBw > 0) ? (aBw * Int64(actualDur)) / 8 : 3_500_000

        return DashStreamInfo(
            videoUrl: vUrl, videoBackupUrls: vBackups,
            audioUrl: aUrl, audioBackupUrls: aBackups,
            videoEstBytes: vEst, audioEstBytes: aEst,
            qualityId: qid, qualityLabel: qLabel, durationSec: actualDur
        )
    }

    private func tryFetchDashAudio(urlString: String, cookie: String, durationSec: Int) async -> StreamInfo? {
        guard let req = buildApiRequest(urlString: urlString, cookie: cookie),
              let (data, resp) = try? await session.data(for: req),
              let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              (root["code"] as? Int) == 0,
              let d = root["data"] as? [String: Any],
              let dash = d["dash"] as? [String: Any],
              let audios = dash["audio"] as? [[String: Any]],
              let best = audios.max(by: {
                  ((($0["bandwidth"] as? NSNumber)?.int64Value ?? 0) < (($1["bandwidth"] as? NSNumber)?.int64Value ?? 0))
              }) else {
            return nil
        }
        let baseUrl = (best["baseUrl"] as? String) ?? (best["base_url"] as? String) ?? ""
        guard !baseUrl.isEmpty else { return nil }
        let bw = (best["bandwidth"] as? NSNumber)?.int64Value ?? 0
        let est = (durationSec > 0 && bw > 0) ? (bw * Int64(durationSec)) / 8 : 3_500_000
        return StreamInfo(mp4Url: baseUrl, backupUrls: extractBackupUrls(best), sizeBytes: est, durationSec: durationSec)
    }

    private func tryFetchDurl(urlString: String, cookie: String, durationSec: Int) async -> StreamInfo? {
        guard let req = buildApiRequest(urlString: urlString, cookie: cookie),
              let (data, resp) = try? await session.data(for: req),
              let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              (root["code"] as? Int) == 0,
              let d = root["data"] as? [String: Any],
              let durl = d["durl"] as? [[String: Any]],
              let first = durl.first,
              let mp4 = first["url"] as? String, !mp4.isEmpty else {
            return nil
        }
        let size = (first["size"] as? NSNumber)?.int64Value ?? 0
        let backups = (first["backup_url"] as? [String])?.filter { !$0.isEmpty } ?? []
        return StreamInfo(mp4Url: mp4, backupUrls: backups, sizeBytes: size, durationSec: durationSec)
    }

    private func extractBackupUrls(_ dict: [String: Any]) -> [String] {
        let arr = (dict["backupUrl"] as? [String]) ?? (dict["backup_url"] as? [String]) ?? []
        return arr.filter { !$0.isEmpty }
    }

    // MARK: - String Parsing Helpers

    private func decodeHtml(_ raw: String) -> String {
        var s = raw
        if let re = try? NSRegularExpression(pattern: "<[^>]+>") {
            s = re.stringByReplacingMatches(in: s, range: NSRange(s.startIndex..., in: s), withTemplate: "")
        }
        return s
            .replacingOccurrences(of: "&amp;", with: "&")
            .replacingOccurrences(of: "&lt;", with: "<")
            .replacingOccurrences(of: "&gt;", with: ">")
            .replacingOccurrences(of: "&quot;", with: "\"")
            .replacingOccurrences(of: "&#39;", with: "'")
            .replacingOccurrences(of: "&nbsp;", with: " ")
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private func parseDuration(_ text: String) -> Int {
        let parts = text.split(separator: ":").compactMap { Int($0) }
        switch parts.count {
        case 2: return parts[0] * 60 + parts[1]
        case 3: return parts[0] * 3600 + parts[1] * 60 + parts[2]
        default: return 0
        }
    }

    private func extractSongMeta(rawTitle: String, fallbackAuthor: String) -> (String, String) {
        var cleaned = rawTitle
        if let r1 = try? NSRegularExpression(pattern: "[【\\[(（][^】\\])）]*?(KTV|ktv|伴奏|纯伴奏|原唱|歌词|高清|MV|mv|消音|完整版|无损|动态歌词|立体声|卡拉OK|4K|1080P)[^】\\])）]*?[】\\])）]") {
            cleaned = r1.stringByReplacingMatches(in: cleaned, range: NSRange(cleaned.startIndex..., in: cleaned), withTemplate: "")
        }
        if let r2 = try? NSRegularExpression(pattern: "(KTV版?|纯伴奏|伴奏版|伴奏|高清MV|官方MV|MV|原唱|动态歌词|滚动歌词|纯享版|完整版|无水印)", options: .caseInsensitive) {
            cleaned = r2.stringByReplacingMatches(in: cleaned, range: NSRange(cleaned.startIndex..., in: cleaned), withTemplate: "")
        }
        if let r3 = try? NSRegularExpression(pattern: "\\s+") {
            cleaned = r3.stringByReplacingMatches(in: cleaned, range: NSRange(cleaned.startIndex..., in: cleaned), withTemplate: " ")
        }
        let trimChars = CharacterSet(charactersIn: " -—_|/《》")
        cleaned = cleaned.trimmingCharacters(in: trimChars)

        if let gm = try? NSRegularExpression(pattern: "《([^》]+)》"),
           let match = gm.firstMatch(in: rawTitle, range: NSRange(rawTitle.startIndex..., in: rawTitle)),
           let r = Range(match.range(at: 1), in: rawTitle) {
            let songName = String(rawTitle[r]).trimmingCharacters(in: .whitespaces)
            let before = cleaned.components(separatedBy: "《").first?.trimmingCharacters(in: CharacterSet(charactersIn: " -—_|:")) ?? ""
            let artist = (1...16).contains(before.count) ? before : fallbackAuthor
            return (songName, artist)
        }

        let parts = cleaned.components(separatedBy: CharacterSet(charactersIn: "-—–_|/"))
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty }
        if parts.count >= 2 {
            let a = parts[0], b = parts[1]
            return a.count <= 14 ? (b, a) : (a, fallbackAuthor)
        } else if !cleaned.isEmpty {
            return (cleaned, fallbackAuthor)
        }
        return (rawTitle, fallbackAuthor)
    }
}
