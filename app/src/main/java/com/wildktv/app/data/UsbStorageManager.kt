package com.wildktv.app.data

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * Pure-Kotlin portable KTV library helper for reading/writing <stem>.meta.json,
 * scanning the WildKTV/ folder, deduplicating songs, and safely migrating local songs to USB.
 * Separated from Android StorageManager APIs so it can be thoroughly unit-tested on JVM.
 */
object PortableLibraryHelper {
    const val USB_LIBRARY_FOLDER = "WildKTV"
    private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "mov", "m4v", "ts", "flv", "avi")
    private val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "flac", "wav", "ogg", "aac", "opus")
    private val PLAYABLE_MEDIA_EXTENSIONS = VIDEO_EXTENSIONS + AUDIO_EXTENSIONS
    private val EXCLUDED_USB_DIRS = setOf(
        "system volume information",
        "\$recycle.bin",
        "recycler",
        "lost.dir",
        "found.000",
        "android",
        "node_modules",
        "__pycache__",
        "venv",
        "build",
        "dist"
    )
    private const val MAX_USB_MEDIA_COUNT = 2500
    private val SAFE_KEY_REGEX = Regex("[^a-zA-Z0-9_-]")
    private val DEDUP_STRIP_REGEX = Regex("[\\s\\p{Punct}【】（）《》「」·—_-]+")
    private val BVID_REGEX = Regex("BV[0-9A-Za-z]{10}")

    fun isAudioFile(pathOrName: String?): Boolean {
        if (pathOrName.isNullOrBlank()) return false
        val dot = pathOrName.lastIndexOf('.')
        if (dot < 0 || dot >= pathOrName.length - 1) return false
        return pathOrName.substring(dot + 1).lowercase() in AUDIO_EXTENSIONS
    }

    fun stableMediaId(relativePath: String): String {
        val norm = relativePath.replace('\\', '/').trimStart('/').lowercase()
        val digest = MessageDigest.getInstance("SHA-256").digest(norm.toByteArray(Charsets.UTF_8))
        val hex = StringBuilder(12)
        for (i in 0 until 6) {
            val b = digest[i].toInt() and 0xFF
            hex.append(Character.forDigit(b ushr 4, 16))
            hex.append(Character.forDigit(b and 0x0F, 16))
        }
        return "usb_m_$hex"
    }

    fun safeKeyForId(id: String): String {
        return id.replace(SAFE_KEY_REGEX, "_")
    }

    fun normalizeDedupKey(title: String, artist: String): String {
        val normTitle = title.lowercase().replace(DEDUP_STRIP_REGEX, "")
        val normArtist = artist.lowercase().replace(DEDUP_STRIP_REGEX, "")
        return if (normArtist.isBlank() || normArtist == "本地曲库" || normArtist == "u盘曲库") {
            normTitle
        } else {
            "$normTitle|$normArtist"
        }
    }

    fun metaFileForVideo(videoFile: File): File {
        val parent = videoFile.parentFile ?: File(".")
        return File(parent, "${videoFile.nameWithoutExtension}.meta.json")
    }

    fun writeMetaJson(dir: File, safeKey: String, song: SongEntity): File {
        if (!dir.exists()) dir.mkdirs()
        val metaFile = File(dir, "$safeKey.meta.json")
        val json = JSONObject().apply {
            put("id", song.id)
            put("title", song.title)
            put("artist", song.artist)
            put("durationSec", song.durationSec)
            put("coverUrl", song.coverUrl)
            put("sourceBvid", song.sourceBvid ?: "")
            put("isKtvTrack", song.isKtvTrack)
            put("lyricsOffsetMs", song.lyricsOffsetMs)
            put("addedAt", song.addedAt)
        }
        val tmp = File(dir, "$safeKey.meta.json.part")
        tmp.writeText(json.toString(2), Charsets.UTF_8)
        if (metaFile.exists()) metaFile.delete()
        if (!tmp.renameTo(metaFile)) {
            tmp.copyTo(metaFile, overwrite = true)
            tmp.delete()
        }
        return metaFile
    }

    fun updateMetaOffset(videoPath: String, song: SongEntity, newOffsetMs: Long) {
        val videoFile = File(videoPath)
        val parent = videoFile.parentFile ?: return
        if (!parent.exists()) return
        runCatching {
            writeMetaJson(parent, videoFile.nameWithoutExtension, song.copy(lyricsOffsetMs = newOffsetMs))
        }
    }

    /**
     * Scans ONLY the given library directory (e.g. WildKTV/, up to maxDepth = 3) for playable media files,
     * reconstructing complete SongEntity metadata from sibling .meta.json, _backing.wav, .lrc, and .jpg.
     */
    fun scanLibraryDir(libraryDir: File, maxDepth: Int = 3): List<SongEntity> {
        if (!libraryDir.exists() || !libraryDir.isDirectory) return emptyList()
        val results = mutableListOf<SongEntity>()
        val seenIds = HashSet<String>()
        val seenPaths = HashSet<String>()
        walkMediaDir(
            baseRoot = libraryDir,
            startDir = libraryDir,
            maxDepth = maxDepth,
            minFileBytes = 1024L,
            skipDirNames = EXCLUDED_USB_DIRS,
            results = results,
            seenIds = seenIds,
            seenPaths = seenPaths
        )
        return results.sortedByDescending { it.addedAt }
    }

    /**
     * Scans an entire external USB volume:
     * 1. Scans WildKTV/ first so app-downloaded songs retain full .meta.json, backing tracks, lyrics & covers.
     * 2. Walks the rest of the USB drive (excluding system/junk directories like $RECYCLE.BIN, Android, etc.)
     *    to surface all playable MP4/MP3/MKV/FLAC/M4A/WAV/... media files into the Offline Library.
     */
    fun scanUsbVolume(usbRoot: File, maxDepth: Int = 5): List<SongEntity> {
        if (!usbRoot.exists() || !usbRoot.isDirectory) return emptyList()
        val results = mutableListOf<SongEntity>()
        val seenIds = HashSet<String>()
        val seenPaths = HashSet<String>()

        // Phase 1: App-managed WildKTV/ directory takes priority
        val wildDir = File(usbRoot, USB_LIBRARY_FOLDER)
        if (wildDir.exists() && wildDir.isDirectory) {
            walkMediaDir(
                baseRoot = usbRoot,
                startDir = wildDir,
                maxDepth = 3,
                minFileBytes = 1024L,
                skipDirNames = EXCLUDED_USB_DIRS,
                results = results,
                seenIds = seenIds,
                seenPaths = seenPaths
            )
        }

        // Phase 2: All other user folders on the USB drive (skipping WildKTV/ and OS/dev junk folders)
        val phase2Skip = EXCLUDED_USB_DIRS + USB_LIBRARY_FOLDER.lowercase()
        walkMediaDir(
            baseRoot = usbRoot,
            startDir = usbRoot,
            maxDepth = maxDepth,
            minFileBytes = 16L * 1024L,
            skipDirNames = phase2Skip,
            results = results,
            seenIds = seenIds,
            seenPaths = seenPaths
        )

        return results.sortedByDescending { it.addedAt }
    }

    private fun walkMediaDir(
        baseRoot: File,
        startDir: File,
        maxDepth: Int,
        minFileBytes: Long,
        skipDirNames: Set<String>,
        results: MutableList<SongEntity>,
        seenIds: HashSet<String>,
        seenPaths: HashSet<String>
    ) {
        val basePrefix = baseRoot.absolutePath.trimEnd(File.separatorChar) + File.separatorChar

        fun walk(dir: File, depth: Int) {
            if (depth > maxDepth || results.size >= MAX_USB_MEDIA_COUNT) return
            val children = dir.listFiles() ?: return
            // Index all files in this directory once so sidecar lookups (.meta.json/_backing.wav/.lrc/.jpg)
            // are O(1) in-memory instead of issuing 8+ extra USB stat() syscalls per song!
            val siblingMap = HashMap<String, File>(children.size * 2)
            for (f in children) {
                if (!f.name.startsWith(".") && f.isFile) {
                    siblingMap[f.name] = f
                }
            }
            for (file in children) {
                if (results.size >= MAX_USB_MEDIA_COUNT) return
                val name = file.name
                if (name.startsWith(".")) continue
                if (file.isDirectory) {
                    if (name.lowercase() in skipDirNames) continue
                    walk(file, depth + 1)
                } else if (file.isFile) {
                    val lowerName = name.lowercase()
                    if (lowerName.endsWith(".part") ||
                        lowerName.endsWith("_backing.wav") ||
                        lowerName.endsWith(".backing.wav")
                    ) continue
                    val ext = file.extension.lowercase()
                    if (ext !in PLAYABLE_MEDIA_EXTENSIONS) continue
                    val size = file.length()
                    if (size < minFileBytes) continue
                    val absPath = file.absolutePath
                    if (!seenPaths.add(absPath)) continue

                    val relPath = if (absPath.startsWith(basePrefix)) {
                        absPath.substring(basePrefix.length)
                    } else {
                        name
                    }
                    val entity = parseMediaFileToSong(file, relPath, baseRoot, siblingMap)
                    if (entity != null && seenIds.add(entity.id)) {
                        results.add(entity)
                    }
                }
            }
        }

        walk(startDir, 0)
    }

    private fun parseMediaFileToSong(
        mediaFile: File,
        relativePath: String,
        baseRoot: File,
        siblingMap: Map<String, File>
    ): SongEntity? {
        val stem = mediaFile.nameWithoutExtension
        val isAudioOnly = mediaFile.extension.lowercase() in AUDIO_EXTENSIONS

        val metaFile = siblingMap["$stem.meta.json"]
        val metaJson = if (metaFile != null && metaFile.length() in 2..65536) {
            runCatching { JSONObject(metaFile.readText(Charsets.UTF_8)) }.getOrNull()
        } else null

        val backingFile = (siblingMap["${stem}_backing.wav"] ?: siblingMap["$stem.backing.wav"])
            ?.takeIf { it.length() > 44L }

        val lyricsFile = siblingMap["$stem.lrc"]?.takeIf { it.length() > 10L }
        val coverFile = (siblingMap["$stem.jpg"] ?: siblingMap["$stem.jpeg"] ?: siblingMap["$stem.png"])
            ?.takeIf { it.length() > 100L }

        val id: String
        val title: String
        val artist: String
        val durationSec: Int
        val coverUrl: String
        val sourceBvid: String?
        val isKtvTrack: Boolean
        val lyricsOffsetMs: Long
        val addedAt: Long

        if (metaJson != null) {
            id = metaJson.optString("id").ifBlank { stableMediaId(relativePath) }
            title = metaJson.optString("title").ifBlank { stem }
            artist = metaJson.optString("artist").ifBlank { "U盘曲库" }
            durationSec = metaJson.optInt("durationSec", 0)
            coverUrl = metaJson.optString("coverUrl", "")
            sourceBvid = metaJson.optString("sourceBvid", "").takeIf { it.isNotBlank() }
            isKtvTrack = metaJson.optBoolean("isKtvTrack", true)
            lyricsOffsetMs = metaJson.optLong("lyricsOffsetMs", 0L)
            addedAt = metaJson.optLong("addedAt", mediaFile.lastModified())
        } else {
            // Standard user audio/video file anywhere on USB (e.g. "周杰伦 - 晴天.mp3" or "/经典老歌/海阔天空.mp4")
            val parts = stem.split(" - ", "-", "—", "_").map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.size >= 2) {
                artist = parts[0]
                title = parts.drop(1).joinToString(" - ")
            } else {
                val parent = mediaFile.parentFile
                val folderLabel = if (parent != null &&
                    parent.absolutePath != baseRoot.absolutePath &&
                    !parent.name.equals(USB_LIBRARY_FOLDER, ignoreCase = true)
                ) {
                    "U盘 · ${parent.name}"
                } else {
                    if (isAudioOnly) "U盘音频" else "U盘视频"
                }
                artist = folderLabel
                title = stem
            }
            id = stableMediaId(relativePath)
            durationSec = 0
            coverUrl = ""
            sourceBvid = BVID_REGEX.find(stem)?.value
            isKtvTrack = !isAudioOnly
            lyricsOffsetMs = 0L
            addedAt = mediaFile.lastModified()
        }

        val totalSize = mediaFile.length() + (backingFile?.length() ?: 0L)
        return SongEntity(
            id = id,
            title = title,
            artist = artist,
            pinyinInitials = PinyinHelper.toInitials("$title $artist"),
            durationSec = durationSec,
            coverUrl = coverUrl,
            localVideoPath = mediaFile.absolutePath,
            localBackingPath = backingFile?.absolutePath,
            localCoverPath = coverFile?.absolutePath,
            localLyricsPath = lyricsFile?.absolutePath,
            sourceType = "usb",
            sourceBvid = sourceBvid,
            fileSizeBytes = totalSize,
            isDownloaded = true,
            isKtvTrack = isKtvTrack,
            lyricsOffsetMs = lyricsOffsetMs,
            addedAt = addedAt
        )
    }

    /**
     * Merges local songs and USB songs for display in Offline Library without duplicates.
     * USB songs take precedence when the same song exists in both places.
     */
    fun mergeWithoutDuplicates(localSongs: List<SongEntity>, usbSongs: List<SongEntity>): List<SongEntity> {
        if (usbSongs.isEmpty()) return localSongs.sortedByDescending { it.addedAt }
        if (localSongs.isEmpty()) return usbSongs.sortedByDescending { it.addedAt }

        val seenIds = HashSet<String>()
        val seenBvids = HashSet<String>()
        val seenKeys = HashSet<String>()
        val merged = mutableListOf<SongEntity>()

        for (s in usbSongs) {
            seenIds.add(s.id)
            s.sourceBvid?.takeIf { it.isNotBlank() }?.let { seenBvids.add(it) }
            seenKeys.add(normalizeDedupKey(s.title, s.artist))
            merged.add(s)
        }
        for (s in localSongs) {
            val bvidDup = !s.sourceBvid.isNullOrBlank() && s.sourceBvid in seenBvids
            val keyDup = normalizeDedupKey(s.title, s.artist) in seenKeys
            if (s.id !in seenIds && !bvidDup && !keyDup) {
                seenIds.add(s.id)
                merged.add(s)
            }
        }
        return merged.sortedByDescending { it.addedAt }
    }

    /**
     * Finds if a candidate local song already exists in the scanned USB list.
     * Returns the matching USB SongEntity if duplicate, or null if unique.
     */
    fun findDuplicateInUsb(candidate: SongEntity, usbSongs: List<SongEntity>): SongEntity? {
        val candSafeKey = safeKeyForId(candidate.id)
        val candNorm = normalizeDedupKey(candidate.title, candidate.artist)
        for (u in usbSongs) {
            if (u.id == candidate.id) return u
            val usbStem = u.localVideoPath?.let { File(it).nameWithoutExtension }
            if (usbStem != null && usbStem == candSafeKey) return u
            if (!candidate.sourceBvid.isNullOrBlank() && candidate.sourceBvid == u.sourceBvid) return u
            if (candNorm.isNotBlank() && normalizeDedupKey(u.title, u.artist) == candNorm) return u
        }
        return null
    }

    /**
     * Migrates local songs to targetUsbDir (USB/WildKTV/) with strict deduplication and atomic copy verification.
     * Only deletes a local song AFTER verified copy (or confirmed duplicate already present on USB).
     */
    fun migrateLocalSongsToDir(
        localSongs: List<SongEntity>,
        targetUsbDir: File,
        freeBytesProvider: () -> Long = { targetUsbDir.usableSpace },
        onProgress: (MigrationState) -> Unit = {},
        onDeleteLocalSong: (SongEntity) -> Unit
    ): MigrationResult {
        if (!targetUsbDir.exists() && !targetUsbDir.mkdirs()) {
            return MigrationResult(0, 0, localSongs.size, 0L, "无法在 U 盘创建 WildKTV 目录，请检查 U 盘写入权限或是否只读")
        }

        val existingUsb = scanLibraryDir(targetUsbDir).toMutableList()
        var migratedCount = 0
        var skippedDupCount = 0
        var failedCount = 0
        var freedBytes = 0L

        val total = localSongs.size
        for ((index, song) in localSongs.withIndex()) {
            onProgress(
                MigrationState(
                    currentIndex = index + 1,
                    totalCount = total,
                    currentTitle = song.title,
                    statusText = "正在处理 (${index + 1}/$total)：${song.title}"
                )
            )

            val srcVideo = song.localVideoPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
            if (srcVideo == null) {
                onDeleteLocalSong(song)
                continue
            }

            val srcBacking = song.localBackingPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 44L }
            val srcLyrics = song.localLyricsPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 10L }
            val srcCover = song.localCoverPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 100L }
            val localTotalBytes = srcVideo.length() + (srcBacking?.length() ?: 0L) +
                (srcLyrics?.length() ?: 0L) + (srcCover?.length() ?: 0L)

            val dupOnUsb = findDuplicateInUsb(song, existingUsb)
            if (dupOnUsb != null) {
                // Smart merge: if local has backing/lyrics/cover missing on USB, copy those sidecars before cleaning up!
                val usbVideoFile = dupOnUsb.localVideoPath?.let { File(it) }
                val usbParent = usbVideoFile?.parentFile ?: targetUsbDir
                val usbStem = usbVideoFile?.nameWithoutExtension ?: safeKeyForId(song.id)

                if (srcBacking != null && dupOnUsb.localBackingPath.isNullOrBlank()) {
                    runCatching { copyFileAtomically(srcBacking, File(usbParent, "${usbStem}_backing.wav")) }
                }
                if (srcLyrics != null && dupOnUsb.localLyricsPath.isNullOrBlank()) {
                    runCatching { copyFileAtomically(srcLyrics, File(usbParent, "$usbStem.lrc")) }
                }
                if (srcCover != null && dupOnUsb.localCoverPath.isNullOrBlank()) {
                    runCatching { copyFileAtomically(srcCover, File(usbParent, "$usbStem.jpg")) }
                }

                // Clean up duplicate local copy to free phone storage
                deleteSongFiles(song)
                onDeleteLocalSong(song)
                skippedDupCount++
                freedBytes += localTotalBytes
                continue
            }

            // Check remaining USB space (keep 32 MB safety margin)
            val freeSpace = freeBytesProvider()
            if (freeSpace > 0L && freeSpace < localTotalBytes + 32L * 1024L * 1024L) {
                return MigrationResult(
                    migratedCount = migratedCount,
                    skippedDuplicateCount = skippedDupCount,
                    failedCount = total - index,
                    freedBytes = freedBytes,
                    errorMessage = "U 盘剩余空间不足，已安全停止迁移（未损坏任何文件）"
                )
            }

            val safeKey = safeKeyForId(song.id)
            val ext = srcVideo.extension.ifBlank { "mp4" }
            val destVideo = File(targetUsbDir, "$safeKey.$ext")
            val destBacking = srcBacking?.let { File(targetUsbDir, "${safeKey}_backing.wav") }
            val destLyrics = srcLyrics?.let { File(targetUsbDir, "$safeKey.lrc") }
            val destCover = srcCover?.let { File(targetUsbDir, "$safeKey.jpg") }

            val copyOk = runCatching {
                onProgress(
                    MigrationState(
                        currentIndex = index + 1,
                        totalCount = total,
                        currentTitle = song.title,
                        statusText = "正在复制到 U 盘 (${index + 1}/$total)：${song.title}"
                    )
                )
                copyFileAtomically(srcVideo, destVideo)
                if (!destVideo.exists() || destVideo.length() != srcVideo.length()) {
                    throw IllegalStateException("目标视频大小校验失败")
                }
                if (srcBacking != null && destBacking != null) {
                    copyFileAtomically(srcBacking, destBacking)
                }
                if (srcLyrics != null && destLyrics != null) {
                    copyFileAtomically(srcLyrics, destLyrics)
                }
                if (srcCover != null && destCover != null) {
                    copyFileAtomically(srcCover, destCover)
                }
                writeMetaJson(targetUsbDir, safeKey, song)
                true
            }.getOrElse {
                false
            }

            if (copyOk) {
                deleteSongFiles(song)
                onDeleteLocalSong(song)
                migratedCount++
                freedBytes += localTotalBytes
                existingUsb.add(
                    song.copy(
                        localVideoPath = destVideo.absolutePath,
                        localBackingPath = destBacking?.absolutePath,
                        localLyricsPath = destLyrics?.absolutePath,
                        localCoverPath = destCover?.absolutePath,
                        sourceType = "usb"
                    )
                )
            } else {
                failedCount++
            }
        }

        return MigrationResult(
            migratedCount = migratedCount,
            skippedDuplicateCount = skippedDupCount,
            failedCount = failedCount,
            freedBytes = freedBytes
        )
    }

    fun deleteSongFiles(song: SongEntity) {
        song.localVideoPath?.let { videoPath ->
            val vf = File(videoPath)
            runCatching { metaFileForVideo(vf).delete() }
            runCatching { vf.delete() }
        }
        song.localBackingPath?.let { runCatching { File(it).delete() } }
        song.localCoverPath?.let { runCatching { File(it).delete() } }
        song.localLyricsPath?.let { runCatching { File(it).delete() } }
    }

    fun copyFileAtomically(src: File, dest: File) {
        dest.parentFile?.let { if (!it.exists()) it.mkdirs() }
        val part = File(dest.parentFile, "${dest.name}.part")
        FileInputStream(src).use { input ->
            FileOutputStream(part).use { output ->
                val buf = ByteArray(128 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n == -1) break
                    output.write(buf, 0, n)
                }
                output.flush()
            }
        }
        if (dest.exists()) dest.delete()
        if (!part.renameTo(dest)) {
            part.copyTo(dest, overwrite = true)
            part.delete()
        }
    }
}

data class OplusOtgState(
    val isSupported: Boolean = false,
    val isEnabled: Boolean = true,
    val canAutoManage: Boolean = false
)

/**
 * Manages external USB OTG / TV USB volume detection, persistent storage target preference,
 * automatic scanning of USB/WildKTV/, and safe deduplicating migration.
 */
class UsbStorageManager(private val context: Context) {

    companion object {
        private const val TAG = "WildKTV_USB"
        private const val PREFS_NAME = "wildktv_storage_prefs"
        private const val KEY_STORAGE_TARGET = "storage_target"
        private const val OPLUS_OTG_FEATURE = "oplus.typecotg.connection.menu.support"
        private const val KEY_OPLUS_OTG_SUPPORT = "persist.sys.oplus.otg_support"
        private const val SYSFS_OPLUS_OTG_SWITCH = "/sys/class/oplus_chg/usb/otg_switch"
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val scanMutex = Mutex()
    private var lastScannedPermGranted: Boolean? = null
    private var lastScannedFingerprint: List<Triple<String, Long, Long>>? = null

    val supportsOplusOtgSwitch: Boolean by lazy {
        runCatching {
            context.packageManager.hasSystemFeature(OPLUS_OTG_FEATURE) ||
                Settings.Global.getString(context.contentResolver, KEY_OPLUS_OTG_SUPPORT) != null
        }.getOrDefault(false)
    }

    private val _storageTarget = MutableStateFlow(loadSavedTarget())
    val storageTarget: StateFlow<StorageTarget> = _storageTarget.asStateFlow()

    private val _hasStoragePermission = MutableStateFlow(checkStoragePermission())
    val hasStoragePermission: StateFlow<Boolean> = _hasStoragePermission.asStateFlow()

    private val _connectedVolumes = MutableStateFlow<List<UsbVolumeInfo>>(emptyList())
    val connectedVolumes: StateFlow<List<UsbVolumeInfo>> = _connectedVolumes.asStateFlow()

    private val _activeUsbVolume = MutableStateFlow<UsbVolumeInfo?>(null)
    val activeUsbVolume: StateFlow<UsbVolumeInfo?> = _activeUsbVolume.asStateFlow()

    private val _usbSongs = MutableStateFlow<List<SongEntity>>(emptyList())
    val usbSongs: StateFlow<List<SongEntity>> = _usbSongs.asStateFlow()

    private val _migrationState = MutableStateFlow<MigrationState?>(null)
    val migrationState: StateFlow<MigrationState?> = _migrationState.asStateFlow()

    private val _oplusOtgState = MutableStateFlow(OplusOtgState())
    val oplusOtgState: StateFlow<OplusOtgState> = _oplusOtgState.asStateFlow()

    fun canWriteSecureSettings(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_SECURE_SETTINGS
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun readSysfsOtgSwitch(): Boolean? {
        return runCatching {
            val f = File(SYSFS_OPLUS_OTG_SWITCH)
            if (f.exists() && f.canRead()) {
                f.readText().trim() == "1"
            } else null
        }.getOrNull()
    }

    fun refreshOplusOtgState(): OplusOtgState {
        if (!supportsOplusOtgSwitch) {
            val state = OplusOtgState(isSupported = false, isEnabled = true, canAutoManage = false)
            _oplusOtgState.value = state
            return state
        }
        val canAuto = canWriteSecureSettings()
        val enabled = if (_activeUsbVolume.value != null) {
            true
        } else {
            val globalOn = runCatching {
                Settings.Global.getInt(context.contentResolver, KEY_OPLUS_OTG_SUPPORT, 0) == 1
            }.getOrDefault(false)
            val hwOn = readSysfsOtgSwitch()
            if (hwOn != null) hwOn else globalOn
        }
        val state = OplusOtgState(isSupported = true, isEnabled = enabled, canAutoManage = canAuto)
        _oplusOtgState.value = state
        return state
    }

    /**
     * Attempts to auto-enable OTG or refresh ColorOS/realme UI's 10-minute OTG auto-off timer
     * when WRITE_SECURE_SETTINGS has been granted via ADB. Runs strictly on Dispatchers.IO.
     */
    suspend fun tryEnableOplusOtg(refreshTimerIfAlreadyOn: Boolean = false): OplusOtgState =
        withContext(Dispatchers.IO) {
            if (!supportsOplusOtgSwitch) {
                return@withContext refreshOplusOtgState()
            }
            if (canWriteSecureSettings()) {
                runCatching {
                    val cr = context.contentResolver
                    val cur = Settings.Global.getInt(cr, KEY_OPLUS_OTG_SUPPORT, 0)
                    if (cur != 1) {
                        Settings.Global.putInt(cr, KEY_OPLUS_OTG_SUPPORT, 1)
                    } else if (refreshTimerIfAlreadyOn && _activeUsbVolume.value == null) {
                        // Writing 0 -> 1 triggers SystemUI OtgHelper's ContentObserver to reset
                        // the 10-minute ACTION_CLOSE_OTG countdown back to a fresh 10 minutes.
                        Settings.Global.putInt(cr, KEY_OPLUS_OTG_SUPPORT, 0)
                        Settings.Global.putInt(cr, KEY_OPLUS_OTG_SUPPORT, 1)
                    }
                    Unit
                }.onFailure {
                    Log.w(TAG, "Oplus OTG Settings.Global write skipped: ${it.message}")
                }
            }
            refreshOplusOtgState()
        }

    /**
     * Returns the safest publicly launchable Settings Intent to let the user toggle OTG.
     * Avoids OEM signature-protected actions that throw SecurityException.
     */
    fun buildOtgSettingsIntent(): Intent {
        val pm = context.packageManager
        val searchIntent = Intent("android.settings.APP_SEARCH_SETTINGS")
        val searchInfo = runCatching { pm.resolveActivity(searchIntent, 0)?.activityInfo }.getOrNull()
        if (searchInfo != null && searchInfo.exported && searchInfo.permission == null) {
            return searchIntent
        }
        return Intent(Settings.ACTION_SETTINGS)
    }

    private fun loadSavedTarget(): StorageTarget {
        val raw = prefs.getString(KEY_STORAGE_TARGET, StorageTarget.INTERNAL.name)
        return runCatching { StorageTarget.valueOf(raw ?: StorageTarget.INTERNAL.name) }
            .getOrDefault(StorageTarget.INTERNAL)
    }

    fun setStorageTarget(target: StorageTarget) {
        prefs.edit().putString(KEY_STORAGE_TARGET, target.name).apply()
        _storageTarget.value = target
    }

    fun checkStoragePermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun buildPermissionSettingsIntent(): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val appIntent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:${context.packageName}")
            }
            if (appIntent.resolveActivity(context.packageManager) != null) {
                appIntent
            } else {
                Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
            }
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
            }
        }
    }

    /**
     * Detects all mounted removable USB drives and scans their WildKTV/ directory.
     * When [forceRescan] is false and the mounted volumes + WildKTV/ mtime are unchanged,
     * skips redundant USB filesystem walks (<1ms fast-path for onResume).
     * Returns pair of (previousUsbVolumeId, currentUsbVolume).
     */
    suspend fun refreshAndScan(forceRescan: Boolean = true): Pair<String?, UsbVolumeInfo?> =
        withContext(Dispatchers.IO) {
            scanMutex.withLock {
                val permGranted = checkStoragePermission()
                _hasStoragePermission.value = permGranted

                val prevVolId = _activeUsbVolume.value?.id
                val volumes = detectMountedUsbVolumes()
                _connectedVolumes.value = volumes
                val primaryUsb = volumes.firstOrNull()
                _activeUsbVolume.value = primaryUsb

                if (primaryUsb != null && permGranted) {
                    val fingerprint = volumes.map { vol ->
                        val rootDir = File(vol.rootPath)
                        val libDir = File(vol.libraryPath)
                        Triple(
                            vol.id,
                            if (rootDir.exists()) rootDir.lastModified() else 0L,
                            if (libDir.exists()) libDir.lastModified() else 0L
                        )
                    }
                    val canSkipWalk = !forceRescan &&
                        lastScannedPermGranted == true &&
                        lastScannedFingerprint == fingerprint

                    if (!canSkipWalk) {
                        val allScanned = mutableListOf<SongEntity>()
                        val seenIds = HashSet<String>()
                        for (vol in volumes) {
                            val rootDir = File(vol.rootPath)
                            if (rootDir.exists() && rootDir.isDirectory) {
                                val found = PortableLibraryHelper.scanUsbVolume(rootDir)
                                for (song in found) {
                                    if (seenIds.add(song.id)) allScanned.add(song)
                                }
                            }
                        }
                        _usbSongs.value = allScanned.sortedByDescending { it.addedAt }
                        lastScannedPermGranted = true
                        lastScannedFingerprint = fingerprint
                        Log.i(TAG, "Scanned USB volume(s): ${allScanned.size} playable songs across ${volumes.size} USB volume(s)")
                    }
                } else {
                    if (_usbSongs.value.isNotEmpty()) {
                        _usbSongs.value = emptyList()
                    }
                    lastScannedPermGranted = permGranted
                    lastScannedFingerprint = null
                }

                if (supportsOplusOtgSwitch) {
                    refreshOplusOtgState()
                }

                prevVolId to primaryUsb
            }
        }

    /**
     * Resolves active USB library directory (creating WildKTV/ if needed) when writing/downloading to USB.
     */
    fun getWritableUsbLibraryDir(): File? {
        if (!checkStoragePermission()) return null
        val vol = _activeUsbVolume.value ?: detectMountedUsbVolumes().firstOrNull() ?: return null
        val dir = File(vol.libraryPath)
        if (!dir.exists()) {
            runCatching { dir.mkdirs() }
        }
        return if (dir.exists() && dir.canWrite()) dir else null
    }

    suspend fun migrateLocalToUsb(
        localSongs: List<SongEntity>,
        onDeleteLocalSong: suspend (SongEntity) -> Unit
    ): MigrationResult = withContext(Dispatchers.IO) {
        if (!checkStoragePermission()) {
            return@withContext MigrationResult(0, 0, localSongs.size, 0L, "请先授予「所有文件访问权限」再迁移到 U 盘")
        }
        val usbVol = _activeUsbVolume.value ?: detectMountedUsbVolumes().firstOrNull()
            ?: return@withContext MigrationResult(0, 0, localSongs.size, 0L, "未检测到外接 U 盘，请先插上 U 盘")

        val targetDir = File(usbVol.libraryPath)
        val deletedIds = mutableListOf<SongEntity>()
        try {
            val result = PortableLibraryHelper.migrateLocalSongsToDir(
                localSongs = localSongs,
                targetUsbDir = targetDir,
                freeBytesProvider = {
                    runCatching { StatFs(usbVol.rootPath).availableBytes }.getOrDefault(targetDir.usableSpace)
                },
                onProgress = { st -> _migrationState.value = st },
                onDeleteLocalSong = { song -> deletedIds.add(song) }
            )
            for (deleted in deletedIds) {
                onDeleteLocalSong(deleted)
            }
            refreshAndScan()
            result
        } finally {
            _migrationState.value = null
        }
    }

    private fun detectMountedUsbVolumes(): List<UsbVolumeInfo> {
        val result = mutableListOf<UsbVolumeInfo>()
        val seenRoots = HashSet<String>()

        // 1. Primary path: Android StorageManager.storageVolumes (works across Android 8 - 17 & Android TV)
        runCatching {
            val sm = context.getSystemService(Context.STORAGE_SERVICE) as StorageManager
            for (vol in sm.storageVolumes) {
                if (!vol.isRemovable || vol.isPrimary) continue
                if (vol.state != Environment.MEDIA_MOUNTED) continue

                val rootDir = resolveVolumeDirectory(vol) ?: continue
                val canonical = runCatching { rootDir.canonicalPath }.getOrDefault(rootDir.absolutePath)
                if (canonical.contains("/emulated", ignoreCase = true)) continue
                if (!seenRoots.add(canonical)) continue

                val label = runCatching { vol.getDescription(context) }.getOrNull()
                    ?.takeIf { it.isNotBlank() } ?: "外接 U 盘"
                val libDir = File(rootDir, PortableLibraryHelper.USB_LIBRARY_FOLDER)
                val (freeB, totalB) = readStatBytes(rootDir)
                val writable = rootDir.canWrite() || (libDir.exists() && libDir.canWrite())

                result.add(
                    UsbVolumeInfo(
                        id = vol.uuid ?: canonical,
                        label = label,
                        rootPath = rootDir.absolutePath,
                        libraryPath = libDir.absolutePath,
                        freeBytes = freeB,
                        totalBytes = totalB,
                        isWritable = writable
                    )
                )
            }
        }.onFailure {
            Log.w(TAG, "StorageManager enumeration warning: ${it.message}")
        }

        // 2. Fallback: context.getExternalFilesDirs(null) non-primary volumes (helps on some TV boxes)
        if (result.isEmpty()) {
            runCatching {
                val dirs = context.getExternalFilesDirs(null)
                for (i in 1 until dirs.size) {
                    val appDir = dirs[i] ?: continue
                    val rootDir = extractStorageRoot(appDir) ?: continue
                    val canonical = runCatching { rootDir.canonicalPath }.getOrDefault(rootDir.absolutePath)
                    if (canonical.contains("/emulated", ignoreCase = true)) continue
                    if (!seenRoots.add(canonical)) continue

                    val libDir = File(rootDir, PortableLibraryHelper.USB_LIBRARY_FOLDER)
                    val (freeB, totalB) = readStatBytes(rootDir)
                    result.add(
                        UsbVolumeInfo(
                            id = rootDir.name,
                            label = "外接 U 盘 (${rootDir.name})",
                            rootPath = rootDir.absolutePath,
                            libraryPath = libDir.absolutePath,
                            freeBytes = freeB,
                            totalBytes = totalB,
                            isWritable = rootDir.canWrite() || (libDir.exists() && libDir.canWrite())
                        )
                    )
                }
            }
        }

        return result
    }

    private fun resolveVolumeDirectory(vol: StorageVolume): File? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            vol.directory?.let { if (it.exists()) return it }
        }
        // Reflection fallback for API 26-29
        runCatching {
            val m = StorageVolume::class.java.getMethod("getPathFile")
            val f = m.invoke(vol) as? File
            if (f != null && f.exists()) return f
        }
        vol.uuid?.let { uuid ->
            val candidate = File("/storage/$uuid")
            if (candidate.exists()) return candidate
        }
        return null
    }

    private fun extractStorageRoot(appExternalDir: File): File? {
        val path = appExternalDir.absolutePath
        val idx = path.indexOf("/Android/data/")
        return if (idx > 0) File(path.substring(0, idx)).takeIf { it.exists() } else null
    }

    private fun readStatBytes(dir: File): Pair<Long, Long> {
        return runCatching {
            val stat = StatFs(dir.absolutePath)
            stat.availableBytes to stat.totalBytes
        }.getOrElse {
            dir.usableSpace to dir.totalSpace
        }
    }
}
