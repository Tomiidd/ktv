package com.wildktv.app.network

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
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
import java.nio.ByteBuffer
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

    private val dashTempDir: File by lazy {
        File(context.cacheDir, "wildktv_dl_tmp").apply {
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
                val safeKey = PortableLibraryHelper.safeKeyForId(track.id)

                // 1. Resolve high-definition DASH stream first (1080P when logged in / 720P as guest),
                // falling back cleanly to progressive MP4 if unavailable.
                val dashStream = runCatching { bilibiliApi.resolveBestDashStream(track.bvid) }.getOrNull()
                val progressiveStream = if (dashStream == null) {
                    bilibiliApi.resolveMp4Stream(track.bvid)
                } else null

                if (dashStream == null && progressiveStream == null) {
                    throw IllegalStateException("该视频暂不支持直链解析（若开了VPN可尝试关掉再试或换一个版本）")
                }

                // 2. Download cover thumbnail & synced lyrics
                val qualityBadge = dashStream?.qualityLabel?.let { "$destTag·$it" } ?: destTag
                updateTask(
                    track.id,
                    DownloadTaskState(track.id, track.cleanTitle, 0.06f, statusText = "$qualityBadge 拉取封面与歌词...")
                )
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

                // 3. Download & build final MP4 (prefer DASH + fast lossless MediaMuxer remux)
                val partFile = File(destDir, "$safeKey.mp4.part")
                val finalFile = File(destDir, "$safeKey.mp4")
                var resolvedDurSec = dashStream?.durationSec ?: progressiveStream?.durationSec ?: 0
                var dashSuccess = false

                if (dashStream != null) {
                    val tmpVideo = File(dashTempDir, "${safeKey}_v.m4s")
                    val tmpAudio = File(dashTempDir, "${safeKey}_a.m4s")
                    try {
                        var vOk = false
                        for (u in dashStream.allVideoUrls()) {
                            try {
                                downloadStreamWithProgress(
                                    url = u,
                                    hintSizeBytes = dashStream.videoEstBytes,
                                    outFile = tmpVideo,
                                    track = track,
                                    destTag = qualityBadge,
                                    progStart = 0.08f,
                                    progEnd = 0.84f
                                )
                                vOk = true
                                break
                            } catch (e: Exception) {
                                Log.w("WildKTV_DL", "DASH video CDN failed: ${e.message}")
                            }
                        }
                        if (!vOk) throw IllegalStateException("DASH 视频流下载失败")

                        var aOk = false
                        for (u in dashStream.allAudioUrls()) {
                            try {
                                downloadStreamWithProgress(
                                    url = u,
                                    hintSizeBytes = dashStream.audioEstBytes,
                                    outFile = tmpAudio,
                                    track = track,
                                    destTag = "$qualityBadge 音轨",
                                    progStart = 0.84f,
                                    progEnd = 0.94f
                                )
                                aOk = true
                                break
                            } catch (e: Exception) {
                                Log.w("WildKTV_DL", "DASH audio CDN failed: ${e.message}")
                            }
                        }
                        if (!aOk) throw IllegalStateException("DASH 音频流下载失败")

                        updateTask(
                            track.id,
                            DownloadTaskState(track.id, track.cleanTitle, 0.95f, statusText = "$qualityBadge 无损封装 MP4...")
                        )
                        muxDashToMp4(tmpVideo, tmpAudio, partFile)
                        if (partFile.exists() && partFile.length() > 64_000L) {
                            dashSuccess = true
                        }
                    } catch (e: Exception) {
                        Log.w("WildKTV_DL", "DASH download/mux failed for ${track.bvid}, falling back to progressive MP4: ${e.message}")
                        runCatching { partFile.delete() }
                    } finally {
                        runCatching { tmpVideo.delete() }
                        runCatching { tmpAudio.delete() }
                    }
                }

                if (!dashSuccess) {
                    val fallbackStream = progressiveStream ?: bilibiliApi.resolveMp4Stream(track.bvid)
                        ?: throw IllegalStateException("视频流下载失败，请换一个版本试试")
                    resolvedDurSec = fallbackStream.durationSec
                    var downloadedOk = false
                    var lastErr: Exception? = null
                    for (candidateUrl in fallbackStream.allCandidateUrls()) {
                        try {
                            downloadStreamWithProgress(
                                url = candidateUrl,
                                hintSizeBytes = fallbackStream.sizeBytes,
                                outFile = partFile,
                                track = track,
                                destTag = destTag,
                                progStart = 0.08f,
                                progEnd = 0.98f
                            )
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
                    durationSec = track.durationSec.takeIf { it > 0 } ?: resolvedDurSec,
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

    private fun downloadStreamWithProgress(
        url: String,
        hintSizeBytes: Long,
        outFile: File,
        track: OnlineTrack,
        destTag: String,
        progStart: Float,
        progEnd: Float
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
                FileOutputStream(outFile).use { output ->
                    val buf = ByteArray(64 * 1024)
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
                            val frac = (copied.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                            val prog = (progStart + (progEnd - progStart) * frac).coerceIn(progStart, progEnd)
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

    /**
     * Zero-reencode lossless remux of Bilibili DASH video (.m4s) + audio (.m4s) into a single standard MP4.
     * Runs in ~0.3-0.8s using Android system MediaMuxer with zero quality loss.
     */
    private fun muxDashToMp4(videoFile: File, audioFile: File, outMp4: File) {
        val vExtractor = MediaExtractor()
        val aExtractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            vExtractor.setDataSource(videoFile.absolutePath)
            var vTrackIdx = -1
            var vFormat: MediaFormat? = null
            for (i in 0 until vExtractor.trackCount) {
                val f = vExtractor.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/")) {
                    vTrackIdx = i
                    vFormat = f
                    break
                }
            }

            aExtractor.setDataSource(audioFile.absolutePath)
            var aTrackIdx = -1
            var aFormat: MediaFormat? = null
            for (i in 0 until aExtractor.trackCount) {
                val f = aExtractor.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")) {
                    aTrackIdx = i
                    aFormat = f
                    break
                }
            }

            if (vTrackIdx < 0 || vFormat == null || aTrackIdx < 0 || aFormat == null) {
                throw IllegalStateException("DASH 音视频轨道缺失")
            }

            vExtractor.selectTrack(vTrackIdx)
            aExtractor.selectTrack(aTrackIdx)

            muxer = MediaMuxer(outMp4.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val muxVideoTrack = muxer.addTrack(vFormat)
            val muxAudioTrack = muxer.addTrack(aFormat)
            muxer.start()

            val maxInput = maxOf(
                if (vFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) vFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0,
                if (aFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) aFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0,
                1024 * 1024
            ).coerceAtMost(4 * 1024 * 1024)
            val buffer = ByteBuffer.allocateDirect(maxInput)
            val info = MediaCodec.BufferInfo()

            fun copyAllSamples(extractor: MediaExtractor, targetTrack: Int, preserveOutOfOrderPts: Boolean) {
                var lastPts = -1L
                while (true) {
                    buffer.clear()
                    val size = extractor.readSampleData(buffer, 0)
                    if (size < 0) break
                    val rawPts = extractor.sampleTime.coerceAtLeast(0L)
                    // Video streams (H.264/HEVC High/Main profile) use B-frames, so MediaExtractor
                    // yields samples in decode order with non-monotonic PTS. Clamping PTS to
                    // monotonically increasing values collapses B-frames into 1us bursts and turns
                    // smooth 25/30/60fps videos into a 3-6fps slideshow. Android API 24+ MediaMuxer
                    // natively supports out-of-order video PTS and writes proper stts + ctts boxes.
                    val pts = if (preserveOutOfOrderPts) {
                        rawPts
                    } else {
                        if (rawPts <= lastPts) lastPts + 1L else rawPts
                    }
                    lastPts = pts
                    info.offset = 0
                    info.size = size
                    info.presentationTimeUs = pts
                    info.flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                        MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else {
                        0
                    }
                    muxer.writeSampleData(targetTrack, buffer, info)
                    extractor.advance()
                }
            }

            copyAllSamples(vExtractor, muxVideoTrack, preserveOutOfOrderPts = true)
            copyAllSamples(aExtractor, muxAudioTrack, preserveOutOfOrderPts = false)
            muxer.stop()
        } finally {
            runCatching { muxer?.release() }
            runCatching { vExtractor.release() }
            runCatching { aExtractor.release() }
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
