package com.wildktv.app.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import com.wildktv.app.data.ScoreSummary
import com.wildktv.app.data.ScoringMode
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
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class LiveScoringState(
    val isActive: Boolean = false,
    val mode: ScoringMode = ScoringMode.OFF,
    val currentScore: Int = 0,
    val detectedHz: Float = 0f,
    val detectedNote: String = "--",
    val vocalLevel: Float = 0f,              // 0f..1f live mic level bar
    val pitchAccuracy: Float = 0f,           // 0f..1f pitch bar position
    val targetPitchPos: Float = 0.5f,        // 0f..1f reference bar position
    val combo: Int = 0,
    val lastRating: String = "",             // "PERFECT!" / "GREAT!" / "GOOD" / ""
    val lastRatingSeq: Long = 0L,
    val hasMicPermission: Boolean = true
)

/**
 * Real-time V2 KTV Scoring Engine.
 * Supports:
 * - AMBIENT_MIC: outdoor phone mic with adaptive noise floor + YIN pitch stability & lyric rhythm
 * - LINE_IN: high-precision YIN pitch tracking via speaker's 3.5mm LIVE/REC OUT
 * - Synthesized end-of-song celebration fanfare chime
 */
class ScoringEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var captureJob: Job? = null

    @Volatile
    private var activeRecorder: AudioRecord? = null

    private val _state = MutableStateFlow(LiveScoringState())
    val state: StateFlow<LiveScoringState> = _state.asStateFlow()

    @Volatile
    private var isCurrentlyInLyricPhrase: Boolean = false

    @Volatile
    private var currentLyricIndex: Int = -1

    // Session accumulators for end-of-song report
    private var activeLyricFrames = 0
    private var sungFrames = 0
    private var pitchAccSum = 0.0
    private var stabilityAccSum = 0.0
    private var prevMidi = -1.0
    private var phraseHitFrames = 0
    private var phraseTotalFrames = 0
    private var currentCombo = 0
    private var maxCombo = 0
    private var noiseFloorRms = 0.015f

    private val noteNames = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

    fun updateLyricContext(inActivePhrase: Boolean, lineIndex: Int) {
        if (lineIndex != currentLyricIndex && currentLyricIndex >= 0 && phraseTotalFrames >= 8) {
            evaluateCompletedPhrase()
        }
        isCurrentlyInLyricPhrase = inActivePhrase
        currentLyricIndex = lineIndex
    }

    @SuppressLint("MissingPermission")
    fun startSession(mode: ScoringMode, hasMicPermission: Boolean) {
        stopSession()
        resetStats()

        if (mode == ScoringMode.OFF) {
            _state.value = LiveScoringState(isActive = false, mode = mode, hasMicPermission = hasMicPermission)
            return
        }

        if (!hasMicPermission) {
            _state.value = LiveScoringState(isActive = false, mode = mode, hasMicPermission = false)
            return
        }

        _state.value = LiveScoringState(isActive = true, mode = mode, currentScore = 0, hasMicPermission = true)

        captureJob = scope.launch {
            val sampleRate = 16000
            val frameSize = 1024 // 64ms per frame -> ~15.6 fps live pitch/meter
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(frameSize * 4)

            val audioSource = if (mode == ScoringMode.LINE_IN) {
                MediaRecorder.AudioSource.UNPROCESSED
            } else {
                MediaRecorder.AudioSource.VOICE_RECOGNITION
            }

            val recorder = runCatching {
                AudioRecord(
                    audioSource,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf
                )
            }.getOrNull() ?: runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf
                )
            }.getOrNull()

            if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
                _state.value = _state.value.copy(isActive = false)
                return@launch
            }

            val pcm = ShortArray(frameSize)
            val floats = FloatArray(frameSize)
            val yinMaxTau = (sampleRate / 82).coerceAtMost(frameSize / 2 - 1)
            val yinDiff = FloatArray(yinMaxTau + 1)
            val yinCmnd = FloatArray(yinMaxTau + 1)

            try {
                activeRecorder = recorder
                recorder.startRecording()
                var frameCounter = 0
                var consecutiveReadErrors = 0

                while (isActive) {
                    val read = recorder.read(pcm, 0, frameSize)
                    if (read <= 0) {
                        consecutiveReadErrors++
                        if (consecutiveReadErrors >= 8) {
                            // Stop cleanly instead of hammering AudioFlinger when TV/device mic is unavailable
                            _state.value = _state.value.copy(isActive = false, vocalLevel = 0f, detectedHz = 0f, detectedNote = "--")
                            break
                        }
                        delay(40)
                        continue
                    }
                    consecutiveReadErrors = 0

                    var sumSq = 0.0
                    for (i in 0 until read) {
                        val v = pcm[i] / 32768f
                        floats[i] = v
                        sumSq += v * v
                    }
                    val rms = sqrt(sumSq / read).toFloat()

                    // Adapt ambient noise floor slowly during non-lyric/quiet frames
                    if (!isCurrentlyInLyricPhrase || rms < noiseFloorRms * 1.1f) {
                        noiseFloorRms = noiseFloorRms * 0.96f + rms.coerceIn(0.004f, 0.12f) * 0.04f
                    }

                    val threshold = if (mode == ScoringMode.LINE_IN) {
                        0.012f
                    } else {
                        (noiseFloorRms * 1.45f).coerceAtLeast(0.018f)
                    }

                    val isVoiced = rms > threshold
                    val yinThreshold = if (mode == ScoringMode.LINE_IN) 0.16f else 0.28f
                    val hz = if (isVoiced) detectPitchYin(floats, read, sampleRate, yinThreshold, yinDiff, yinCmnd) else 0f

                    var noteStr = "--"
                    var framePitchScore = 0.0
                    var frameStability = 0.0
                    var pitchBarPos = 0.5f

                    if (hz in 82f..980f) {
                        val midi = 69.0 + 12.0 * ln(hz / 440.0) / ln(2.0)
                        val nearestMidi = midi.roundToInt()
                        val centsOff = abs(midi - nearestMidi) * 100.0 // 0..50 cents from chromatic pitch
                        val noteIdx = ((nearestMidi % 12) + 12) % 12
                        val octave = (nearestMidi / 12) - 1
                        noteStr = "${noteNames[noteIdx]}$octave"

                        // Semitone quantization precision (in-tune singing stays closer to true pitch centers)
                        framePitchScore = (1.0 - (centsOff / 50.0).coerceIn(0.0, 1.0)) * 0.65 + 0.35

                        frameStability = if (prevMidi > 0) {
                            val jump = abs(midi - prevMidi)
                            when {
                                jump < 0.45 -> 1.0
                                jump < 1.5 -> 0.85
                                jump < 4.0 -> 0.65
                                else -> 0.45
                            }
                        } else {
                            0.8
                        }
                        prevMidi = midi
                        // Map vocal range MIDI 45 (A2) .. 76 (E5) to 0..1 bar
                        pitchBarPos = ((midi - 45.0) / 31.0).toFloat().coerceIn(0.08f, 0.92f)
                    } else if (isVoiced && mode == ScoringMode.AMBIENT_MIC) {
                        // In outdoor ambient mode, speaker loudness can partially mask YIN; award partial energy credit
                        framePitchScore = 0.72
                        frameStability = 0.72
                        pitchBarPos = 0.5f + sin(frameCounter * 0.25f) * 0.15f
                    }

                    if (isCurrentlyInLyricPhrase) {
                        activeLyricFrames++
                        phraseTotalFrames++
                        if (isVoiced) {
                            sungFrames++
                            phraseHitFrames++
                            pitchAccSum += framePitchScore
                            stabilityAccSum += frameStability
                        }
                    }

                    frameCounter++
                    val liveScore = computeLiveScore()
                    val normLevel = ((rms - noiseFloorRms * 0.5f) / 0.18f).coerceIn(0f, 1f)
                    val targetPos = (0.5f + 0.22f * sin(frameCounter * 0.08f)).coerceIn(0.18f, 0.82f)

                    val prev = _state.value
                    _state.value = prev.copy(
                        isActive = true,
                        currentScore = liveScore,
                        detectedHz = hz,
                        detectedNote = noteStr,
                        vocalLevel = normLevel,
                        pitchAccuracy = if (isVoiced) pitchBarPos else prev.pitchAccuracy * 0.85f,
                        targetPitchPos = targetPos,
                        combo = currentCombo
                    )
                }
            } finally {
                if (activeRecorder === recorder) activeRecorder = null
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
            }
        }
    }

    private fun evaluateCompletedPhrase() {
        val ratio = phraseHitFrames.toFloat() / phraseTotalFrames.coerceAtLeast(1).toFloat()
        val rating = when {
            ratio >= 0.55f -> {
                currentCombo++
                if (currentCombo > maxCombo) maxCombo = currentCombo
                "PERFECT!"
            }
            ratio >= 0.35f -> {
                currentCombo++
                if (currentCombo > maxCombo) maxCombo = currentCombo
                "GREAT!"
            }
            ratio >= 0.18f -> {
                "GOOD"
            }
            else -> {
                currentCombo = 0
                "MISS"
            }
        }
        phraseHitFrames = 0
        phraseTotalFrames = 0

        val prev = _state.value
        _state.value = prev.copy(
            combo = currentCombo,
            lastRating = rating,
            lastRatingSeq = prev.lastRatingSeq + 1L
        )
    }

    private fun computeLiveScore(): Int {
        if (activeLyricFrames < 10) return 0
        val participation = (sungFrames.toDouble() / activeLyricFrames.toDouble()).coerceIn(0.0, 1.0)
        // Expected vocal coverage in real KTV singing (accounting for breaths/gaps between words) is ~65%
        val rhythmScore = ((participation / 0.65).coerceIn(0.0, 1.0) * 100.0)
        val pitchScore = if (sungFrames > 0) (pitchAccSum / sungFrames) * 100.0 else 0.0
        val stabilityScore = if (sungFrames > 0) (stabilityAccSum / sungFrames) * 100.0 else 0.0
        val comboBonus = (maxCombo * 0.8).coerceAtMost(6.0)
        val raw = rhythmScore * 0.42 + pitchScore * 0.36 + stabilityScore * 0.22 + comboBonus
        return raw.roundToInt().coerceIn(0, 99)
    }

    fun finishAndSummarize(songId: String, songTitle: String, artist: String): ScoreSummary? {
        val currentMode = _state.value.mode
        val hadEnoughFrames = activeLyricFrames >= 20
        val participation = if (activeLyricFrames > 0) {
            (sungFrames.toDouble() / activeLyricFrames.toDouble()).coerceIn(0.0, 1.0)
        } else 0.0

        val rhythm = ((participation / 0.65).coerceIn(0.0, 1.0) * 100.0).roundToInt().coerceIn(0, 100)
        val pitch = if (sungFrames > 0) ((pitchAccSum / sungFrames) * 100.0).roundToInt().coerceIn(0, 100) else 0
        val stability = if (sungFrames > 0) ((stabilityAccSum / sungFrames) * 100.0).roundToInt().coerceIn(0, 100) else 0
        val total = computeLiveScore()

        stopSession()
        if (currentMode == ScoringMode.OFF || !hadEnoughFrames) return null

        val (rank, comment) = when {
            total >= 95 -> "SSS" to "天籁歌神！户外全场为你沸腾！"
            total >= 90 -> "SS" to "实力唱将！这首直接拿捏！"
            total >= 85 -> "S" to "发挥超稳！绝对麦霸水准！"
            total >= 75 -> "A" to "唱得不错！再来一首热热场！"
            total >= 60 -> "B" to "节奏在线，再放开声音更棒！"
            else -> "C" to "刚才是不是在聊天呀？再来挑战一次！"
        }

        if (total >= 75) {
            playCelebrationChime()
        }

        return ScoreSummary(
            songId = songId,
            songTitle = songTitle,
            artist = artist,
            totalScore = total,
            rank = rank,
            pitchScore = pitch,
            rhythmScore = rhythm,
            stabilityScore = stability,
            maxCombo = maxCombo,
            comment = comment
        )
    }

    fun stopSession() {
        runCatching { activeRecorder?.stop() }
        captureJob?.cancel()
        captureJob = null
        _state.value = _state.value.copy(isActive = false, vocalLevel = 0f, detectedHz = 0f, detectedNote = "--")
    }

    private fun resetStats() {
        activeLyricFrames = 0
        sungFrames = 0
        pitchAccSum = 0.0
        stabilityAccSum = 0.0
        prevMidi = -1.0
        phraseHitFrames = 0
        phraseTotalFrames = 0
        currentCombo = 0
        maxCombo = 0
        currentLyricIndex = -1
        isCurrentlyInLyricPhrase = false
    }

    /**
     * Lightweight YIN fundamental frequency estimator (82Hz - 980Hz vocal range).
     */
    private fun detectPitchYin(
        buffer: FloatArray,
        size: Int,
        sampleRate: Int,
        threshold: Float,
        diff: FloatArray,
        cmnd: FloatArray
    ): Float {
        val half = size / 2
        val minTau = (sampleRate / 980).coerceAtLeast(12)
        val maxTau = (sampleRate / 82).coerceAtMost(half - 1).coerceAtMost(diff.size - 1)
        if (maxTau <= minTau) return 0f

        for (tau in 0 until minTau) diff[tau] = 0f
        for (tau in minTau..maxTau) {
            var sum = 0f
            for (i in 0 until half) {
                val d = buffer[i] - buffer[i + tau]
                sum += d * d
            }
            diff[tau] = sum
        }

        // Cumulative mean normalized difference
        var runningSum = 0f
        var bestTau = -1
        for (tau in 1..maxTau) {
            runningSum += diff[tau]
            cmnd[tau] = if (runningSum == 0f) 1f else diff[tau] * tau / runningSum
            if (tau >= minTau && cmnd[tau] < threshold) {
                var t = tau
                while (t + 1 <= maxTau && cmnd[t + 1] < cmnd[t]) {
                    t++
                }
                bestTau = t
                break
            }
        }
        return if (bestTau > 0) sampleRate.toFloat() / bestTau.toFloat() else 0f
    }

    /**
     * Synthesizes a bright KTV victory chord fanfare via AudioTrack (zero asset files needed).
     */
    fun playCelebrationChime() {
        scope.launch {
            runCatching {
                val sr = 22050
                val notes = doubleArrayOf(523.25, 659.25, 783.99, 1046.50) // C5 E5 G5 C6
                val totalSamples = (sr * 0.95).toInt()
                val pcm = ShortArray(totalSamples)
                for (i in 0 until totalSamples) {
                    val t = i.toDouble() / sr
                    var mix = 0.0
                    for (nIdx in notes.indices) {
                        val start = nIdx * 0.10
                        if (t >= start) {
                            val dt = t - start
                            val env = exp(-dt * 4.5)
                            mix += sin(2.0 * PI * notes[nIdx] * dt) * env * 0.22
                        }
                    }
                    pcm[i] = (mix * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                }
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sr)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(pcm.size * 2)
                    .build()
                track.write(pcm, 0, pcm.size)
                track.play()
                delay(1050)
                track.stop()
                track.release()
            }
        }
    }
}
