package com.wildktv.app.data

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class VocalMode(val label: String, val shortLabel: String) {
    ORIGINAL("原唱", "原唱"),
    ACCOMPANIMENT("伴奏", "伴奏");

    fun next(): VocalMode = if (this == ORIGINAL) ACCOMPANIMENT else ORIGINAL
}

enum class ScoringMode(val label: String, val desc: String) {
    AMBIENT_MIC("户外收音评分", "免接线，用手机麦克风拾音结合节奏与音高打分"),
    LINE_IN("内录精准评分", "接音响3.5mm直播/内录口，高精度音准曲线打分"),
    OFF("关闭评分", "仅显示歌词与MV，不启用麦克风评分")
}

enum class SearchCategory(val label: String, val suffix: String) {
    KTV("KTV视频版", " KTV MV"),
    BACKING("纯伴奏版", " KTV 伴奏"),
    MV("高清MV", " MV 歌词"),
    ALL("综合搜歌", "")
}

enum class StorageTarget(val label: String, val desc: String) {
    INTERNAL("存本机", "下载的新歌保存在设备内部存储空间"),
    USB("存 U 盘 (WildKTV/)", "下载的新歌与纯伴奏直接存到外接 U 盘，拔下即可带走换设备唱")
}

@Entity(tableName = "songs")
data class SongEntity(
    @PrimaryKey val id: String,              // e.g. "bili_BV1xxxx" or "local_xxxx"
    val title: String,
    val artist: String,
    val pinyinInitials: String,              // e.g. "QTWJL" for instant KTV search
    val durationSec: Int,
    val coverUrl: String = "",
    val localVideoPath: String? = null,
    val localBackingPath: String? = null,    // AI-separated 100% pure instrumental WAV
    val localCoverPath: String? = null,
    val localLyricsPath: String? = null,
    val sourceType: String = "bilibili",     // "bilibili" | "local"
    val sourceBvid: String? = null,
    val fileSizeBytes: Long = 0L,
    val isDownloaded: Boolean = false,
    val isKtvTrack: Boolean = true,          // Whether title indicates KTV/backing version
    val lyricsOffsetMs: Long = 0L,
    val playCount: Int = 0,
    val addedAt: Long = System.currentTimeMillis()
) {
    val isUsbStorage: Boolean
        get() = sourceType == "usb"
}

@Entity(tableName = "queue_items")
data class QueueItemEntity(
    @PrimaryKey(autoGenerate = true) val queueId: Long = 0L,
    val songId: String,
    val title: String,
    val artist: String,
    val coverUrl: String = "",
    val durationSec: Int = 0,
    val sourceBvid: String? = null,
    val orderedBy: String = "主机点歌",
    val position: Long = System.currentTimeMillis()
)

@Entity(tableName = "score_records")
data class ScoreRecordEntity(
    @PrimaryKey(autoGenerate = true) val recordId: Long = 0L,
    val songId: String,
    val songTitle: String,
    val artist: String,
    val score: Int,
    val rank: String,                        // SSS / SS / S / A / B / C
    val pitchScore: Int,
    val rhythmScore: Int,
    val stabilityScore: Int,
    val scoringMode: String,
    val timestamp: Long = System.currentTimeMillis()
)

data class OnlineTrack(
    val id: String,
    val bvid: String,
    val title: String,
    val cleanTitle: String,
    val artist: String,
    val durationSec: Int,
    val coverUrl: String,
    val playCountText: String = "",
    val isKtvLikely: Boolean = false
)

data class DownloadTaskState(
    val songId: String,
    val title: String,
    val progress: Float,                     // 0f..1f
    val downloadedMb: Float = 0f,
    val totalMb: Float = 0f,
    val statusText: String = "准备下载...",
    val isFailed: Boolean = false
)

data class AiSeparationState(
    val songId: String,
    val title: String,
    val progress: Float,                     // 0f..1f
    val statusText: String = "准备 AI 分离...",
    val isFailed: Boolean = false
)

data class DanmakuMessage(
    val id: Long = System.nanoTime(),
    val text: String,
    val sender: String = "好友",
    val colorHex: Long = 0xFF00E5FF,
    val createdAt: Long = System.currentTimeMillis()
)

data class ScoreSummary(
    val songId: String,
    val songTitle: String,
    val artist: String,
    val totalScore: Int,
    val rank: String,
    val pitchScore: Int,
    val rhythmScore: Int,
    val stabilityScore: Int,
    val maxCombo: Int,
    val comment: String
)

data class UsbVolumeInfo(
    val id: String,
    val label: String,
    val rootPath: String,
    val libraryPath: String,
    val freeBytes: Long,
    val totalBytes: Long,
    val isWritable: Boolean
)

data class MigrationState(
    val currentIndex: Int,
    val totalCount: Int,
    val currentTitle: String,
    val statusText: String
)

data class MigrationResult(
    val migratedCount: Int,
    val skippedDuplicateCount: Int,
    val failedCount: Int,
    val freedBytes: Long,
    val errorMessage: String? = null
)
