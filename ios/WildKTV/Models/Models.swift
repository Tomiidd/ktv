import Foundation

enum VocalMode: String, Codable, CaseIterable {
    case original
    case accompaniment

    var label: String {
        switch self {
        case .original: return "原唱"
        case .accompaniment: return "伴奏"
        }
    }

    var shortLabel: String { label }

    func next() -> VocalMode {
        self == .original ? .accompaniment : .original
    }
}

enum ScoringMode: String, Codable, CaseIterable, Identifiable {
    case ambientMic
    case lineIn
    case off

    var id: String { rawValue }

    var label: String {
        switch self {
        case .ambientMic: return "户外收音评分"
        case .lineIn: return "内录精准评分"
        case .off: return "关闭评分"
        }
    }

    var desc: String {
        switch self {
        case .ambientMic: return "免接线，用 iPad 麦克风拾音结合节奏与音高打分"
        case .lineIn: return "接音响 3.5mm 直播/内录口，高精度音准曲线打分"
        case .off: return "仅显示歌词与 MV，不启用麦克风评分"
        }
    }
}

enum SearchCategory: String, CaseIterable, Identifiable {
    case ktv
    case backing
    case mv
    case all

    var id: String { rawValue }

    var label: String {
        switch self {
        case .ktv: return "KTV视频版"
        case .backing: return "纯伴奏版"
        case .mv: return "高清MV"
        case .all: return "综合搜歌"
        }
    }

    var suffix: String {
        switch self {
        case .ktv: return " KTV MV"
        case .backing: return " KTV 伴奏"
        case .mv: return " MV 歌词"
        case .all: return ""
        }
    }
}

enum LibrarySortOrder: String, Codable {
    case byTime
    case byName

    var label: String {
        switch self {
        case .byTime: return "按时间排序"
        case .byName: return "按名称排序"
        }
    }
}

enum StorageTarget: String, Codable, CaseIterable, Identifiable {
    case internalStorage = "INTERNAL"
    case usb = "USB"

    var id: String { rawValue }

    var label: String {
        switch self {
        case .internalStorage: return "存本机"
        case .usb: return "存 U 盘"
        }
    }
}

struct UsbMountInfo: Equatable {
    let name: String
    let rootPath: String
    let libraryPath: String
    let freeBytes: Int64
    let totalBytes: Int64
}

struct SongItem: Identifiable, Codable, Equatable, Hashable {
    let id: String
    var title: String
    var artist: String
    var pinyinInitials: String
    var durationSec: Int
    var coverUrl: String
    var localVideoPath: String?
    var localBackingPath: String?
    var localCoverPath: String?
    var localLyricsPath: String?
    var sourceType: String // "bilibili" | "local" | "imported"
    var sourceBvid: String?
    var fileSizeBytes: Int64
    var isDownloaded: Bool
    var isKtvTrack: Bool
    var lyricsOffsetMs: Int64
    var playCount: Int
    var addedAt: Int64

    var isUsbStorage: Bool {
        sourceType == "usb"
    }

    var hasBackingTrack: Bool {
        guard let path = localBackingPath, !path.isEmpty else { return false }
        return FileManager.default.fileExists(atPath: path)
    }

    var hasVideoFile: Bool {
        guard let path = localVideoPath, !path.isEmpty else { return false }
        return FileManager.default.fileExists(atPath: path)
    }
}

struct QueueItem: Identifiable, Codable, Equatable, Hashable {
    var id: Int64 { queueId }
    let queueId: Int64
    let songId: String
    var title: String
    var artist: String
    var coverUrl: String
    var durationSec: Int
    var sourceBvid: String?
    var orderedBy: String
    var position: Int64
}

struct ScoreRecord: Identifiable, Codable, Equatable {
    var id: Int64 { recordId }
    let recordId: Int64
    let songId: String
    let songTitle: String
    let artist: String
    let score: Int
    let rank: String
    let pitchScore: Int
    let rhythmScore: Int
    let stabilityScore: Int
    let scoringMode: String
    let timestamp: Int64
}

struct OnlineTrack: Identifiable, Equatable, Hashable {
    let id: String
    let bvid: String
    let title: String
    let cleanTitle: String
    let artist: String
    let durationSec: Int
    let coverUrl: String
    let playCountText: String
    let isKtvLikely: Bool
}

struct DownloadTaskState: Identifiable, Equatable {
    var id: String { songId }
    let songId: String
    let title: String
    var progress: Float
    var downloadedMb: Float
    var totalMb: Float
    var statusText: String
    var isFailed: Bool = false
}

struct BackingMatchState: Identifiable, Equatable {
    var id: String { songId }
    let songId: String
    let title: String
    var progress: Float
    var statusText: String
    var isFailed: Bool = false
}

struct DanmakuMessage: Identifiable, Equatable {
    let id: UUID = UUID()
    let text: String
    let sender: String
    let colorHex: UInt32
    let createdAt: Date = Date()
}

struct ScoreSummary: Identifiable, Equatable {
    let id: UUID = UUID()
    let songId: String
    let songTitle: String
    let artist: String
    let totalScore: Int
    let rank: String
    let pitchScore: Int
    let rhythmScore: Int
    let stabilityScore: Int
    let maxCombo: Int
    let comment: String
}

struct NowPlayingState: Equatable {
    var songId: String = ""
    var title: String = ""
    var artist: String = ""
    var coverUrl: String = ""
    var isPlaying: Bool = false
    var isBuffering: Bool = false
    var durationMs: Int64 = 0
    var vocalMode: VocalMode = .original
    var showLyrics: Bool = false
    var lyricsOffsetMs: Int64 = 0
    var hasPureBacking: Bool = false
    var isLocalOffline: Bool = true
    var activeSong: SongItem? = nil
    var lyrics: [LyricLine] = []
}

struct BiliAccountInfo: Equatable {
    var isLoggedIn: Bool = false
    var uname: String = ""
    var isVip: Bool = false
}

struct BiliQrSession: Equatable {
    let qrUrl: String
    let qrKey: String
}

struct BiliQrPollResult: Equatable {
    let code: Int
    let message: String
    let account: BiliAccountInfo?
}

func formatDuration(_ sec: Int) -> String {
    let clamped = max(0, sec)
    let m = clamped / 60
    let s = clamped % 60
    return String(format: "%d:%02d", m, s)
}

func formatTimeMs(_ ms: Int64) -> String {
    formatDuration(Int(max(0, ms) / 1000))
}

func formatFileSize(_ bytes: Int64) -> String {
    let mb = Double(max(0, bytes)) / (1024.0 * 1024.0)
    if mb >= 1024.0 {
        return String(format: "%.2f GB", mb / 1024.0)
    }
    return String(format: "%.1f MB", mb)
}
