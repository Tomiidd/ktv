package com.wildktv.app.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import com.wildktv.app.data.AiSeparationState
import com.wildktv.app.data.KtvDao
import com.wildktv.app.data.SongEntity
import com.wildktv.app.network.BilibiliApi
import com.wildktv.app.network.LyricsApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Pure-Kotlin, zero-AI-model, universal Android Dual-Track Pure Backing Matcher (~3-5s per song).
 *
 * Pipeline:
 * 1. Stream-decode cached MV audio to temp 44.1kHz stereo 16-bit PCM (<1MB RAM)
 * 2. Search Bilibili for matching studio pure backing track (using title + artist)
 * 3. Download lightweight ~3MB DASH audio-only stream (.m4a)
 * 4. Align to +-1ms precision via FFT onset/bass cross-correlation (AudioAligner) with PSR validation
 * 5. Write exact MV-length aligned stereo WAV for 0ms dual-track switching in Media3 MergingMediaSource
 */
class BackingTrackMatcher(
    private val context: Context,
    private val dao: KtvDao,
    private val bilibiliApi: BilibiliApi
) {
    companion object {
        private const val TAG = "WildKTV_Match"
        private const val TARGET_SR = 44100
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private data class RequestItem(
        val song: SongEntity,
        val onDone: ((String, String) -> Unit)?
    )

    private val pendingQueue = ConcurrentLinkedQueue<RequestItem>()
    private val queuedIds = HashSet<String>()
    private var workerJob: Job? = null

    private val _state = MutableStateFlow<AiSeparationState?>(null)
    val state: StateFlow<AiSeparationState?> = _state.asStateFlow()

    val songsDir: File by lazy {
        File(context.getExternalFilesDir(null) ?: context.filesDir, "ktv_songs").apply {
            if (!exists()) mkdirs()
        }
    }

    private val tempWorkDir: File by lazy {
        File(context.cacheDir, "wildktv_match_tmp").apply {
            if (!exists()) mkdirs()
        }
    }

    @Synchronized
    fun enqueueMatch(
        song: SongEntity,
        onDone: ((songId: String, backingPath: String) -> Unit)? = null
    ) {
        if (song.localVideoPath.isNullOrBlank()) return
        if (!song.localBackingPath.isNullOrBlank() && File(song.localBackingPath).exists()) return
        if (queuedIds.contains(song.id)) return

        queuedIds.add(song.id)
        pendingQueue.add(RequestItem(song, onDone))
        if (workerJob == null || workerJob?.isActive != true) {
            workerJob = scope.launch { processQueue() }
        }
    }

    private suspend fun processQueue() {
        try {
            while (scope.isActive) {
                val req = pendingQueue.poll() ?: break
                val song = req.song
                val videoPath = song.localVideoPath ?: continue
                val videoFile = File(videoPath)
                val targetDir = videoFile.parentFile?.takeIf { it.exists() && it.canWrite() } ?: songsDir
                val stem = videoFile.nameWithoutExtension.ifBlank {
                    song.id.replace(Regex("[^a-zA-Z0-9_-]"), "_")
                }
                val safeTmpKey = song.id.replace(Regex("[^a-zA-Z0-9_-]"), "_")
                val mvPcm = File(tempWorkDir, "${safeTmpKey}_mv44k.pcm")
                val tmpAudio = File(tempWorkDir, "${safeTmpKey}_bk_dl.m4a")
                val bkPcm = File(tempWorkDir, "${safeTmpKey}_bk44k.pcm")
                val partWav = File(targetDir, "${stem}_backing.wav.part")
                val finalWav = File(targetDir, "${stem}_backing.wav")
                val t0 = System.currentTimeMillis()

                try {
                    _state.value = AiSeparationState(
                        songId = song.id,
                        title = song.title,
                        progress = 0.08f,
                        statusText = "解析原唱 MV 音轨..."
                    )
                    val mvFrames = decodeAudioToDiskPcm44100(videoPath, mvPcm)
                    if (mvFrames < TARGET_SR * 15) {
                        throw IllegalStateException("原唱视频音轨过短或无法解码")
                    }
                    val mvDurSec = mvFrames / TARGET_SR

                    val cleanTitle = LyricsApi.cleanForLyrics(song.title)
                    val cleanArtist = LyricsApi.cleanForLyrics(song.artist)
                    val queryCandidates = linkedSetOf<String>()
                    val combined = listOf(cleanTitle, cleanArtist)
                        .filter { it.isNotBlank() }
                        .distinct()
                        .joinToString(" ")
                    if (combined.isNotBlank()) queryCandidates.add(combined)
                    if (cleanTitle.isNotBlank()) queryCandidates.add(cleanTitle)
                    val primaryQuery = queryCandidates.firstOrNull() ?: song.title

                    _state.value = AiSeparationState(
                        songId = song.id,
                        title = song.title,
                        progress = 0.20f,
                        statusText = "极速搜纯伴奏：$primaryQuery ..."
                    )

                    val foundList = mutableListOf<com.wildktv.app.data.OnlineTrack>()
                    for (q in queryCandidates) {
                        val res = runCatching {
                            bilibiliApi.searchBackingTracks(
                                cleanQuery = q,
                                excludeBvid = song.sourceBvid,
                                targetDurationSec = mvDurSec
                            )
                        }.getOrDefault(emptyList())
                        foundList.addAll(res)
                        if (foundList.size >= 3) break
                    }
                    val candidates = foundList.distinctBy { it.bvid }
                    if (candidates.isEmpty()) {
                        throw IllegalStateException("未搜到「$primaryQuery」的纯伴奏，播放时可切实时消原音")
                    }

                    var matched = false
                    var matchedOffsetMs = 0
                    for ((idx, cand) in candidates.take(3).withIndex()) {
                        val baseP = 0.30f + idx * 0.22f
                        _state.value = AiSeparationState(
                            songId = song.id,
                            title = song.title,
                            progress = baseP,
                            statusText = "拉取纯伴奏音频 (${idx + 1}/${minOf(3, candidates.size)})..."
                        )
                        val stream = runCatching { bilibiliApi.resolveAudioOnlyStream(cand.bvid) }.getOrNull()
                            ?: continue

                        var dlOk = false
                        for (u in stream.allCandidateUrls()) {
                            if (downloadSimpleFile(u, tmpAudio)) {
                                dlOk = true
                                break
                            }
                        }
                        if (!dlOk || !tmpAudio.exists() || tmpAudio.length() < 100_000L) continue

                        _state.value = AiSeparationState(
                            songId = song.id,
                            title = song.title,
                            progress = baseP + 0.12f,
                            statusText = "波形毫秒级自动对齐中..."
                        )
                        val bkFrames = runCatching { decodeAudioToDiskPcm44100(tmpAudio.absolutePath, bkPcm) }
                            .getOrDefault(0)
                        if (bkFrames < TARGET_SR * 15) continue

                        val align = AudioAligner.alignPcmFilesAndWriteWav(
                            mvPcmFile = mvPcm,
                            mvTotalFrames = mvFrames,
                            backingPcmFile = bkPcm,
                            backingTotalFrames = bkFrames,
                            outWavFile = partWav
                        )
                        Log.i(
                            TAG,
                            "cand=${cand.bvid} (${cand.cleanTitle}) -> matched=${align.matched} offsetMs=${align.offsetMs} psr=${String.format("%.2f", align.psr)}"
                        )
                        if (align.matched) {
                            matched = true
                            matchedOffsetMs = align.offsetMs
                            break
                        }
                    }

                    if (!matched) {
                        throw IllegalStateException("未匹配到同编曲纯伴奏（可能是现场/翻唱版），播放时可用消原音")
                    }

                    if (finalWav.exists()) finalWav.delete()
                    if (!partWav.renameTo(finalWav)) {
                        partWav.copyTo(finalWav, overwrite = true)
                        partWav.delete()
                    }

                    if (!song.isUsbStorage) {
                        dao.updateLocalBackingPath(song.id, finalWav.absolutePath)
                    }
                    val elapsedSec = (System.currentTimeMillis() - t0) / 1000.0
                    Log.i(TAG, "Dual-track backing ready in ${String.format("%.1f", elapsedSec)}s (offset=${matchedOffsetMs}ms) -> ${finalWav.absolutePath}")
                    req.onDone?.invoke(song.id, finalWav.absolutePath)
                } catch (t: Throwable) {
                    Log.w(TAG, "Match failed for ${song.title}: ${t.message}")
                    _state.value = AiSeparationState(
                        songId = song.id,
                        title = song.title,
                        progress = 0f,
                        statusText = t.message ?: "纯伴奏匹配失败",
                        isFailed = true
                    )
                    delay(4500)
                } finally {
                    runCatching { mvPcm.delete() }
                    runCatching { tmpAudio.delete() }
                    runCatching { bkPcm.delete() }
                    runCatching { partWav.delete() }
                    synchronized(this@BackingTrackMatcher) {
                        queuedIds.remove(song.id)
                    }
                }
            }
        } finally {
            _state.value = null
        }
    }

    private fun downloadSimpleFile(url: String, dest: File): Boolean = runCatching {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", BilibiliApi.USER_AGENT)
            .header("Referer", BilibiliApi.REFERER)
            .build()
        bilibiliApi.okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching false
            val body = resp.body ?: return@runCatching false
            body.byteStream().use { input ->
                FileOutputStream(dest).use { output ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val r = input.read(buf)
                        if (r == -1) break
                        output.write(buf, 0, r)
                    }
                    output.flush()
                }
            }
            true
        }
    }.getOrDefault(false)

    private fun decodeAudioToDiskPcm44100(mediaPath: String, outPcmFile: File): Int {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(mediaPath)
            var audioTrackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    format = f
                    break
                }
            }
            if (audioTrackIndex < 0 || format == null) return 0

            extractor.selectTrack(audioTrackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return 0
            var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channelCount = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)

            val codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            var totalOutFrames = 0
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false

            var resamplePos = 0.0
            var prevL = 0f
            var prevR = 0f
            var hasPrev = false
            val outBlock = ByteBuffer.allocate(16384 * 4).order(ByteOrder.LITTLE_ENDIAN)
            val directCopyBuf = ByteArray(64 * 1024)
            var curL = FloatArray(4096)
            var curR = FloatArray(4096)

            BufferedOutputStream(FileOutputStream(outPcmFile), 64 * 1024).use { pcmOut ->
                try {
                    while (!outputDone) {
                        if (!inputDone) {
                            val inIdx = codec.dequeueInputBuffer(10_000)
                            if (inIdx >= 0) {
                                val inBuf = codec.getInputBuffer(inIdx)!!
                                val sampleSize = extractor.readSampleData(inBuf, 0)
                                if (sampleSize < 0) {
                                    codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    inputDone = true
                                } else {
                                    codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                                    extractor.advance()
                                }
                            }
                        }

                        val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                        when {
                            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                val outFmt = codec.outputFormat
                                if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                    sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                                }
                                if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                    channelCount = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                                }
                            }
                            outIdx >= 0 -> {
                                if (info.size > 0) {
                                    val outBuf = codec.getOutputBuffer(outIdx)!!
                                    outBuf.position(info.offset)
                                    outBuf.limit(info.offset + info.size)
                                    val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                                    val ch = channelCount.coerceAtLeast(1)
                                    val frames = shortBuf.remaining() / ch

                                    if (frames > 0) {
                                        if (sampleRate == TARGET_SR && ch == 2) {
                                            // Fast path: bulk copy stereo 44.1kHz PCM directly without per-sample loop
                                            var bytesLeft = frames * 4
                                            while (bytesLeft > 0) {
                                                val chunk = minOf(directCopyBuf.size, bytesLeft)
                                                outBuf.get(directCopyBuf, 0, chunk)
                                                pcmOut.write(directCopyBuf, 0, chunk)
                                                bytesLeft -= chunk
                                            }
                                            totalOutFrames += frames
                                        } else if (sampleRate == TARGET_SR) {
                                            var idx = 0
                                            while (idx < frames) {
                                                val batch = minOf(16384, frames - idx)
                                                outBlock.clear()
                                                if (ch == 1) {
                                                    for (k in 0 until batch) {
                                                        val v = shortBuf.get()
                                                        outBlock.putShort(v)
                                                        outBlock.putShort(v)
                                                    }
                                                } else {
                                                    for (k in 0 until batch) {
                                                        outBlock.putShort(shortBuf.get())
                                                        outBlock.putShort(shortBuf.get())
                                                        for (ex in 2 until ch) shortBuf.get()
                                                    }
                                                }
                                                pcmOut.write(outBlock.array(), 0, batch * 4)
                                                idx += batch
                                                totalOutFrames += batch
                                            }
                                        } else {
                                            if (curL.size < frames) {
                                                curL = FloatArray(frames)
                                                curR = FloatArray(frames)
                                            }
                                            if (ch == 1) {
                                                for (k in 0 until frames) {
                                                    val v = shortBuf.get().toFloat()
                                                    curL[k] = v
                                                    curR[k] = v
                                                }
                                            } else {
                                                for (k in 0 until frames) {
                                                    curL[k] = shortBuf.get().toFloat()
                                                    curR[k] = shortBuf.get().toFloat()
                                                    for (ex in 2 until ch) shortBuf.get()
                                                }
                                            }

                                            val step = sampleRate.toDouble() / TARGET_SR.toDouble()
                                            outBlock.clear()
                                            var buffered = 0

                                            while (resamplePos < frames) {
                                                val lVal: Float
                                                val rVal: Float
                                                if (resamplePos < 0.0) {
                                                    val frac = (resamplePos + 1.0).toFloat().coerceIn(0f, 1f)
                                                    lVal = if (hasPrev) prevL * (1f - frac) + curL[0] * frac else curL[0]
                                                    rVal = if (hasPrev) prevR * (1f - frac) + curR[0] * frac else curR[0]
                                                } else {
                                                    val i0 = resamplePos.toInt().coerceIn(0, frames - 1)
                                                    val i1 = (i0 + 1).coerceIn(0, frames - 1)
                                                    val frac = (resamplePos - i0).toFloat()
                                                    lVal = curL[i0] * (1f - frac) + curL[i1] * frac
                                                    rVal = curR[i0] * (1f - frac) + curR[i1] * frac
                                                }

                                                outBlock.putShort(lVal.toInt().coerceIn(-32768, 32767).toShort())
                                                outBlock.putShort(rVal.toInt().coerceIn(-32768, 32767).toShort())
                                                buffered++
                                                totalOutFrames++

                                                if (buffered == 16384) {
                                                    pcmOut.write(outBlock.array(), 0, buffered * 4)
                                                    outBlock.clear()
                                                    buffered = 0
                                                }
                                                resamplePos += step
                                            }

                                            if (buffered > 0) {
                                                pcmOut.write(outBlock.array(), 0, buffered * 4)
                                            }
                                            prevL = curL[frames - 1]
                                            prevR = curR[frames - 1]
                                            hasPrev = true
                                            resamplePos -= frames.toDouble()
                                        }
                                    }
                                }
                                codec.releaseOutputBuffer(outIdx, false)
                                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                    outputDone = true
                                }
                            }
                        }
                    }
                } finally {
                    runCatching { codec.stop() }
                    runCatching { codec.release() }
                }
                pcmOut.flush()
            }
            return totalOutFrames
        } finally {
            extractor.release()
        }
    }
}
