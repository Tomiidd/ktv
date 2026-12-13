import Foundation
import Network
import UIKit
import CoreImage
import CoreImage.CIFilterBuiltins
import Darwin

protocol KtvRemoteBridge: AnyObject {
    func getNowPlayingDict() async -> [String: Any]
    func getQueueList() async -> [QueueItem]
    func getLocalSongs() async -> [SongItem]
    func searchOnline(keyword: String, page: Int, allMode: Bool) async -> [OnlineTrack]
    func enqueueLocal(songId: String, orderedBy: String) async
    func enqueueOnline(track: OnlineTrack, orderedBy: String, autoDownload: Bool) async
    func onRemotePinQueueItem(queueId: Int64) async
    func onRemoteRemoveQueueItem(queueId: Int64) async
    func remoteControl(action: String) async
    func postDanmaku(text: String, sender: String) async
}

/// Native iOS/iPadOS HTTP/1.1 server (:18899) powered by Network.framework (NWListener).
/// Serves `wildktv_remote.html` and implements the exact same REST API contract as Android KtvHttpServer.
final class KtvHttpServer {
    private weak var bridge: KtvRemoteBridge?
    private let queue = DispatchQueue(label: "com.wildktv.httpserver", qos: .userInitiated)
    private var listener: NWListener?
    private let candidatePorts: [UInt16] = [18899, 18900, 18901, 18902, 18903]

    private(set) var port: Int = 18899
    private(set) var isRunning: Bool = false

    private static let remoteHtmlData: Data = {
        if let url = Bundle.main.url(forResource: "wildktv_remote", withExtension: "html"),
           let data = try? Data(contentsOf: url) {
            return data
        }
        return Data("<html><body><h1>星野KTV 点歌台</h1></body></html>".utf8)
    }()

    private static let qrLock = NSLock()
    private static var qrCache: [String: UIImage] = [:]
    private static let ciContext = CIContext()

    init(bridge: KtvRemoteBridge) {
        self.bridge = bridge
    }

    func start(completion: ((Bool, Int) -> Void)? = nil) {
        if isRunning {
            completion?(true, port)
            return
        }
        tryBind(index: 0, completion: completion)
    }

    private func tryBind(index: Int, completion: ((Bool, Int) -> Void)?) {
        guard index < candidatePorts.count else {
            isRunning = false
            DispatchQueue.main.async { completion?(false, self.port) }
            return
        }
        let targetPort = candidatePorts[index]
        guard let nwPort = NWEndpoint.Port(rawValue: targetPort) else {
            tryBind(index: index + 1, completion: completion)
            return
        }
        do {
            let params = NWParameters.tcp
            params.allowLocalEndpointReuse = true
            let l = try NWListener(using: params, on: nwPort)
            var handled = false
            l.stateUpdateHandler = { [weak self] state in
                guard let self = self else { return }
                switch state {
                case .ready:
                    if !handled {
                        handled = true
                        self.listener = l
                        self.port = Int(l.port?.rawValue ?? targetPort)
                        self.isRunning = true
                        DispatchQueue.main.async { completion?(true, self.port) }
                    }
                case .failed:
                    if !handled {
                        handled = true
                        l.cancel()
                        self.tryBind(index: index + 1, completion: completion)
                    }
                default:
                    break
                }
            }
            l.newConnectionHandler = { [weak self] conn in
                self?.handleConnection(conn)
            }
            l.start(queue: queue)
        } catch {
            tryBind(index: index + 1, completion: completion)
        }
    }

    func stop() {
        isRunning = false
        listener?.cancel()
        listener = nil
    }

    // MARK: - Connection & HTTP/1.1 Handling

    private func handleConnection(_ conn: NWConnection) {
        conn.start(queue: queue)
        receiveRequest(on: conn, buffer: Data())
    }

    private func receiveRequest(on conn: NWConnection, buffer: Data) {
        conn.receive(minimumIncompleteLength: 1, maximumLength: 65_536) { [weak self] data, _, isComplete, error in
            guard let self = self else { return }
            var acc = buffer
            if let data = data { acc.append(data) }

            let sep = Data("\r\n\r\n".utf8)
            if let headerRange = acc.range(of: sep) {
                let headerData = acc[..<headerRange.lowerBound]
                let bodyStart = headerRange.upperBound
                let headerStr = String(data: headerData, encoding: .utf8) ?? ""
                let contentLength = self.parseContentLength(headerStr)
                let bodyHave = acc.distance(from: bodyStart, to: acc.endIndex)
                if bodyHave >= contentLength || isComplete || error != nil {
                    let bodyEnd = acc.index(bodyStart, offsetBy: min(bodyHave, contentLength))
                    let bodyData = acc[bodyStart..<bodyEnd]
                    Task {
                        await self.dispatchHttp(headerStr: headerStr, bodyData: Data(bodyData), conn: conn)
                    }
                    return
                }
            }

            if isComplete || error != nil || acc.count > 1_048_576 {
                conn.cancel()
            } else {
                self.receiveRequest(on: conn, buffer: acc)
            }
        }
    }

    private func parseContentLength(_ headerStr: String) -> Int {
        for line in headerStr.components(separatedBy: "\r\n") {
            if line.lowercased().hasPrefix("content-length:") {
                let val = line.dropFirst("content-length:".count).trimmingCharacters(in: .whitespaces)
                return Int(val) ?? 0
            }
        }
        return 0
    }

    private func dispatchHttp(headerStr: String, bodyData: Data, conn: NWConnection) async {
        guard let firstLine = headerStr.components(separatedBy: "\r\n").first else {
            conn.cancel()
            return
        }
        let parts = firstLine.split(separator: " ")
        guard parts.count >= 2 else {
            conn.cancel()
            return
        }
        let method = parts[0].uppercased()
        let rawTarget = String(parts[1])
        let targetParts = rawTarget.split(separator: "?", maxSplits: 1, omittingEmptySubsequences: false)
        let path = String(targetParts[0])
        let queryParams = targetParts.count > 1 ? parseQuery(String(targetParts[1])) : [:]

        guard let bridge = self.bridge else {
            sendResponse(conn: conn, status: 500, contentType: "application/json; charset=utf-8", body: Data("{\"error\":\"no bridge\"}".utf8))
            return
        }

        switch (method, path) {
        case ("GET", "/"), ("GET", "/index.html"):
            sendResponse(conn: conn, status: 200, contentType: "text/html; charset=utf-8", body: Self.remoteHtmlData)

        case ("GET", "/api/state"):
            var dict = await bridge.getNowPlayingDict()
            let queue = await bridge.getQueueList()
            dict["queue"] = queue.map { q -> [String: Any] in
                [
                    "queueId": q.queueId,
                    "songId": q.songId,
                    "title": q.title,
                    "artist": q.artist,
                    "orderedBy": q.orderedBy
                ]
            }
            sendJson(conn: conn, object: dict)

        case ("GET", "/api/local"):
            let songs = await bridge.getLocalSongs()
            let arr: [[String: Any]] = songs.map { s in
                [
                    "id": s.id,
                    "title": s.title,
                    "artist": s.artist,
                    "pinyin": s.pinyinInitials,
                    "durationSec": s.durationSec
                ]
            }
            sendJson(conn: conn, object: arr)

        case ("GET", "/api/search"):
            let q = queryParams["q"] ?? ""
            let page = min(10, max(1, Int(queryParams["page"] ?? "1") ?? 1))
            let allMode = (queryParams["cat"] ?? "").caseInsensitiveCompare("ALL") == .orderedSame
            let list = await bridge.searchOnline(keyword: q, page: page, allMode: allMode)
            let arr: [[String: Any]] = list.map { t in
                [
                    "id": t.id,
                    "bvid": t.bvid,
                    "title": t.title,
                    "cleanTitle": t.cleanTitle,
                    "artist": t.artist,
                    "durationSec": t.durationSec,
                    "coverUrl": t.coverUrl,
                    "isKtvLikely": t.isKtvLikely
                ]
            }
            sendJson(conn: conn, object: arr)

        case ("POST", "/api/queue/local"):
            let obj = parseJsonDict(bodyData)
            let songId = (obj["songId"] as? String) ?? ""
            let senderRaw = (obj["sender"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            if !songId.isEmpty {
                await bridge.enqueueLocal(songId: songId, orderedBy: senderRaw.isEmpty ? "扫码点歌" : senderRaw)
            }
            sendJson(conn: conn, object: ["ok": true])

        case ("POST", "/api/queue/online"):
            let obj = parseJsonDict(bodyData)
            let bvid = (obj["bvid"] as? String) ?? ""
            if !bvid.isEmpty {
                let track = OnlineTrack(
                    id: (obj["id"] as? String) ?? "bili_\(bvid)",
                    bvid: bvid,
                    title: (obj["title"] as? String) ?? "",
                    cleanTitle: (obj["cleanTitle"] as? String) ?? "",
                    artist: (obj["artist"] as? String) ?? "",
                    durationSec: (obj["durationSec"] as? NSNumber)?.intValue ?? 0,
                    coverUrl: (obj["coverUrl"] as? String) ?? "",
                    playCountText: "",
                    isKtvLikely: (obj["isKtvLikely"] as? Bool) ?? true
                )
                let senderRaw = (obj["sender"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                let download = (obj["download"] as? Bool) ?? true
                await bridge.enqueueOnline(track: track, orderedBy: senderRaw.isEmpty ? "扫码点歌" : senderRaw, autoDownload: download)
            }
            sendJson(conn: conn, object: ["ok": true])

        case ("POST", "/api/queue/pin"):
            let obj = parseJsonDict(bodyData)
            let qid = (obj["queueId"] as? NSNumber)?.int64Value ?? -1
            await bridge.onRemotePinQueueItem(queueId: qid)
            sendJson(conn: conn, object: ["ok": true])

        case ("POST", "/api/queue/remove"):
            let obj = parseJsonDict(bodyData)
            let qid = (obj["queueId"] as? NSNumber)?.int64Value ?? -1
            await bridge.onRemoteRemoveQueueItem(queueId: qid)
            sendJson(conn: conn, object: ["ok": true])

        case ("POST", "/api/control"):
            let obj = parseJsonDict(bodyData)
            let action = (obj["action"] as? String) ?? ""
            await bridge.remoteControl(action: action)
            sendJson(conn: conn, object: ["ok": true])

        case ("POST", "/api/danmaku"):
            let obj = parseJsonDict(bodyData)
            let text = ((obj["text"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let senderRaw = (obj["sender"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            if !text.isEmpty {
                await bridge.postDanmaku(text: text, sender: senderRaw.isEmpty ? "好友" : senderRaw)
            }
            sendJson(conn: conn, object: ["ok": true])

        default:
            sendResponse(conn: conn, status: 404, contentType: "text/plain; charset=utf-8", body: Data("Not Found".utf8))
        }
    }

    private func parseJsonDict(_ data: Data) -> [String: Any] {
        guard !data.isEmpty, let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return [:]
        }
        return obj
    }

    private func parseQuery(_ query: String) -> [String: String] {
        var map: [String: String] = [:]
        for pair in query.split(separator: "&") {
            let kv = pair.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false)
            if kv.count == 2 {
                let k = String(kv[0]).replacingOccurrences(of: "+", with: " ").removingPercentEncoding ?? String(kv[0])
                let v = String(kv[1]).replacingOccurrences(of: "+", with: " ").removingPercentEncoding ?? String(kv[1])
                map[k] = v
            }
        }
        return map
    }

    private func sendJson(conn: NWConnection, object: Any) {
        let data = (try? JSONSerialization.data(withJSONObject: object)) ?? Data("{}".utf8)
        sendResponse(conn: conn, status: 200, contentType: "application/json; charset=utf-8", body: data)
    }

    private func sendResponse(conn: NWConnection, status: Int, contentType: String, body: Data) {
        let statusText = status == 200 ? "OK" : (status == 404 ? "Not Found" : "Error")
        let header = "HTTP/1.1 \(status) \(statusText)\r\n"
            + "Content-Type: \(contentType)\r\n"
            + "Content-Length: \(body.count)\r\n"
            + "Access-Control-Allow-Origin: *\r\n"
            + "Connection: close\r\n\r\n"
        var payload = Data(header.utf8)
        payload.append(body)
        conn.send(content: payload, completion: .contentProcessed { _ in
            conn.cancel()
        })
    }

    // MARK: - Host IP Detection & QR Code Generation

    static func detectHostIps() -> [String] {
        var ips: [String] = []
        var ifaddr: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&ifaddr) == 0, let firstAddr = ifaddr else { return [] }
        defer { freeifaddrs(ifaddr) }

        var ptr: UnsafeMutablePointer<ifaddrs>? = firstAddr
        while let current = ptr {
            let flags = Int32(current.pointee.ifa_flags)
            let isUp = (flags & IFF_UP) != 0
            let isLoopback = (flags & IFF_LOOPBACK) != 0
            if isUp && !isLoopback, let addr = current.pointee.ifa_addr, addr.pointee.sa_family == UInt8(AF_INET) {
                var hostname = [CChar](repeating: 0, count: Int(NI_MAXHOST))
                if getnameinfo(addr, socklen_t(addr.pointee.sa_len), &hostname, socklen_t(hostname.count), nil, 0, NI_NUMERICHOST) == 0 {
                    let ip = String(cString: hostname)
                    let name = String(cString: current.pointee.ifa_name)
                    if !ip.hasPrefix("169.254.") && !ip.hasPrefix("127.") {
                        if name == "en0" || name.hasPrefix("bridge") || ip.hasPrefix("192.168.") || ip.hasPrefix("172.") || ip.hasPrefix("10.") {
                            if !ips.contains(ip) { ips.insert(ip, at: 0) }
                        } else if !ips.contains(ip) {
                            ips.append(ip)
                        }
                    }
                }
            }
            ptr = current.pointee.ifa_next
        }
        return ips
    }

    static func generateQrImage(content: String, scale: CGFloat = 10) -> UIImage? {
        let key = "\(Int(scale)):\(content)"
        qrLock.lock()
        if let cached = qrCache[key] {
            qrLock.unlock()
            return cached
        }
        qrLock.unlock()

        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(content.utf8)
        filter.correctionLevel = "M"
        guard let output = filter.outputImage else { return nil }
        let transformed = output.transformed(by: CGAffineTransform(scaleX: scale, y: scale))
        guard let cgImage = ciContext.createCGImage(transformed, from: transformed.extent) else { return nil }
        let img = UIImage(cgImage: cgImage)

        qrLock.lock()
        if qrCache.count >= 8 { qrCache.removeAll() }
        qrCache[key] = img
        qrLock.unlock()
        return img
    }
}
