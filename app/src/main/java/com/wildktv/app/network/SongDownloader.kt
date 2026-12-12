package com.wildktv.app.network

import android.content.Context
import android.util.Log
import com.wildktv.app.data.DownloadTaskState
import com.wildktv.app.data.KtvDao
import com.wildktv.app.data.OnlineTrack
import com.wildktv.app.data.PinyinHelper
import com.wildktv.app.data.PortableLibraryHelper
import com.wildktv.app.data.SongEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap

class SongDownloader(
    private val context: Context,
    private val dao: KtvDao,
    private val bilibiliApi: BilibiliApi,
    private val lyricsApi: LyricsApi
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val usbJobIds = ConcurrentHashMap.newKeySet<String>()

    private val _activeTasks = MutableStateFlow<Map<String, DownloadTaskState>>(emptyMap())
    val activeTasks: StateFlow<Map<String, DownloadTaskState>> = _activeTasks.asStateFlow()

    val songsDir: File by lazy {
        File(context.getExternalFilesDir(null) ?: context.filesDir, "ktv_songs").apply {
            if (!exists()) mkdirs()
        }
    }

    fun startDownload(
        track: OnlineTrack,
        targetDirOverride: File? = null,
        isUsbTarget: Boolean = false,
        onCompleted: ((SongEntity) -> Unit)? = null
    ) {
        if (jobs.containsKey(track.id)) return

        val destTag = if (isUsbTarget) "存U盘" else "存本机"
        if (isUsbTarget) usbJobIds.add(track.id)

        val job = scope.launch {
            updateTask(
                track.id,
                DownloadTaskState(track.id, track.cleanTitle, 0.02f, statusText = "$destTag · 解析视频流...")
            )
            try {
                val destDir = (targetDirOverride ?: songsDir).apply {
                    if (!exists()) mkdirs()
                }
                // 1. Resolve Bilibili MP4 stream (with WBI + pagelist + backup CDN mirrors)
                val stream = bilibiliApi.resolveMp4Stream(track.bvid)
                    ?: throw IllegalStateException("该视频暂不支持直链解析（若开了VPN可尝试关掉再试或换一个版本）")

                // 2. Download cover thumbnail & synced lyrics
                updateTask(
                    track.id,
                    DownloadTaskState(track.id, track.cleanTitle, 0.06f, statusText = "$destTag · 拉取封面与歌词...")
                )
                val safeKey = PortableLibraryHelper.safeKeyForId(track.id)
                val coverFile = File(destDir, "$safeKey.jpg")
                if (track.coverUrl.isNotBlank()) {
                    runCatching { downloadSmallFile(track.coverUrl, coverFile) }
                }

                val lyricsFile = File(destDir, "$safeKey.lrc")
                val lyricsRaw = runCatching {
                    lyricsApi.fetchLyrics(track.cleanTitle, track.artist)
                        ?: lyricsApi.fetchLyrics(track.title, track.artist)
                }.getOrNull()
                if (!lyricsRaw.isNullOrBlank()) {
                    lyricsFile.writeText(lyricsRaw)
                }

                // 3. Stream MP4 video trying primary URL + all backup CDN URLs
                val partFile = File(destDir, "$safeKey.mp4.part")
                val finalFile = File(destDir, "$safeKey.mp4")

                var downloadedOk = false
                var lastErr: Exception? = null
                for (candidateUrl in stream.allCandidateUrls()) {
                    try {
                        downloadVideoStream(candidateUrl, stream.sizeBytes, partFile, track, destTag)
                        downloadedOk = true
                        break
                    } catch (e: Exception) {
                        Log.w("WildKTV_DL", "CDN failed ($candidateUrl): ${e.message}")
                        lastErr = e
                    }
                }
                if (!downloadedOk) {
                    throw lastErr ?: IllegalStateException("视频流下载失败")
                }

                if (finalFile.exists()) finalFile.delete()
                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }

                val initials = PinyinHelper.toInitials("${track.cleanTitle} ${track.artist}")
                val entity = SongEntity(
                    id = track.id,
                    title = track.cleanTitle,
                    artist = track.artist,
                    pinyinInitials = initials,
                    durationSec = track.durationSec.takeIf { it > 0 } ?: stream.durationSec,
                    coverUrl = track.coverUrl,
                    localVideoPath = finalFile.absolutePath,
                    localCoverPath = coverFile.takeIf { it.exists() }?.absolutePath,
                    localLyricsPath = lyricsFile.takeIf { it.exists() }?.absolutePath,
                    sourceType = if (isUsbTarget) "usb" else "bilibili",
                    sourceBvid = track.bvid,
                    fileSizeBytes = finalFile.length(),
                    isDownloaded = true,
                    isKtvTrack = track.isKtvLikely
                )
                // Write portable sidecar .meta.json so USB/copied libraries self-describe across devices
                runCatching { PortableLibraryHelper.writeMetaJson(destDir, safeKey, entity) }
                if (!isUsbTarget) {
                    dao.upsertSong(entity)
                }
                removeTask(track.id)
                onCompleted?.invoke(entity)
            } catch (e: Exception) {
                Log.e("WildKTV_DL", "Download failed for ${track.bvid}: ${e.message}", e)
                updateTask(
                    track.id,
                    DownloadTaskState(
                        songId = track.id,
                        title = track.cleanTitle,
                        progress = 0f,
                        statusText = e.message ?: "下载失败",
                        isFailed = true
                    )
                )
                // Auto-clear failure banner after 6s so it doesn't stay stuck forever
                scope.launch {
                    delay(6000)
                    if (_activeTasks.value[track.id]?.isFailed == true) {
                        removeTask(track.id)
                    }
                }
            } finally {
                jobs.remove(track.id)
                usbJobIds.remove(track.id)
            }
        }
        jobs[track.id] = job
    }

    private fun downloadVideoStream(
        url: String,
        hintSizeBytes: Long,
        partFile: File,
        track: OnlineTrack,
        destTag: String
    ) {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", BilibiliApi.USER_AGENT)
            .header("Referer", BilibiliApi.REFERER)
            .build()

        bilibiliApi.okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("视频流拒绝访问 HTTP ${resp.code}")
            }
            val body = resp.body ?: throw IllegalStateException("视频响应为空")
            val totalBytes = body.contentLength().takeIf { it > 0 } ?: hintSizeBytes.coerceAtLeast(1L)
            val totalMb = totalBytes / (1024f * 1024f)

            body.byteStream().use { input ->
                FileOutputStream(partFile).use { output ->
                    val buf = ByteArray(32 * 1024)
                    var copied = 0L
                    var lastReport = 0L
                    while (true) {
                        val read = input.read(buf)
                        if (read == -1) break
                        output.write(buf, 0, read)
                        copied += read

                        val now = System.currentTimeMillis()
                        if (now - lastReport > 220L) {
                            lastReport = now
                            val prog = (0.08f + 0.90f * (copied.toFloat() / totalBytes.toFloat()))
                                .coerceIn(0.08f, 0.98f)
                            val dlMb = copied / (1024f * 1024f)
                            updateTask(
                                track.id,
                                DownloadTaskState(
                                    songId = track.id,
                                    title = track.cleanTitle,
                                    progress = prog,
                                    downloadedMb = dlMb,
                                    totalMb = totalMb,
                                    statusText = String.format("%s %.1f/%.1f MB", destTag, dlMb, totalMb)
                                )
                            )
                        }
                    }
                    output.flush()
                }
            }
        }
    }

    fun cancelDownload(songId: String) {
        jobs.remove(songId)?.cancel()
        usbJobIds.remove(songId)
        removeTask(songId)
    }

    fun cancelUsbDownloads(): Int {
        val ids = usbJobIds.toList()
        ids.forEach { id ->
            jobs.remove(id)?.cancel()
            usbJobIds.remove(id)
            removeTask(id)
        }
        return ids.size
    }

    fun deleteLocalFiles(song: SongEntity) {
        PortableLibraryHelper.deleteSongFiles(song)
    }

    fun totalCacheSizeBytes(): Long {
        return songsDir.listFiles()?.sumOf { it.length() } ?: 0L
    }

    private fun downloadSmallFile(url: String, dest: File) {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", BilibiliApi.USER_AGENT)
            .header("Referer", BilibiliApi.REFERER)
            .build()
        bilibiliApi.okHttpClient.newCall(req).execute().use { resp ->
            if (resp.isSuccessful) {
                resp.body?.byteStream()?.use { input ->
                    FileOutputStream(dest).use { output -> input.copyTo(output) }
                }
            }
        }
    }

    private fun updateTask(id: String, state: DownloadTaskState) {
        _activeTasks.update { it + (id to state) }
    }

    private fun removeTask(id: String) {
        _activeTasks.update { it - id }
    }
}
