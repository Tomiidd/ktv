package com.wildktv.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class AudioAlignerTest {
    @Test
    fun recoversExactPositiveAndNegativeLagUnderVocalNoise() {
        val rng = Random(42)
        val n = 6000 // 60 seconds at 100 Hz
        // Simulate drum/beat onset pattern shared by both tracks
        val backing = FloatArray(n) { i ->
            val beat = if (i % 48 == 0 || i % 48 == 18 || i % 73 == 5) 1.0f else 0.05f
            beat + rng.nextFloat() * 0.1f
        }

        // Case 1: MV has a +3450ms (345 steps) intro before music + loud random vocal noise
        val shiftSteps = 345
        val mvDelayed = FloatArray(n) { i ->
            val bk = if (i >= shiftSteps) backing[i - shiftSteps] else 0.02f
            val vocalNoise = rng.nextFloat() * 0.55f
            bk + vocalNoise
        }
        val res1 = AudioAligner.findCoarseLag(mvDelayed, backing)
        assertTrue("Expected match=true, psr=${res1.psr}", res1.matched)
        assertEquals(3450, res1.offsetMs)

        // Case 2: Backing starts 1800ms earlier than MV (offset = -1800ms)
        val negShift = 180
        val mvEarlier = FloatArray(n) { i ->
            val bk = if (i + negShift < n) backing[i + negShift] else 0.02f
            bk + rng.nextFloat() * 0.45f
        }
        val res2 = AudioAligner.findCoarseLag(mvEarlier, backing)
        assertTrue("Expected match=true, psr=${res2.psr}", res2.matched)
        assertEquals(-1800, res2.offsetMs)
    }

    @Test
    fun rejectsUnrelatedSongWithLowPsr() {
        val rng1 = Random(101)
        val rng2 = Random(202)
        val a = FloatArray(6000) { rng1.nextFloat() }
        val b = FloatArray(6000) { rng2.nextFloat() }
        val res = AudioAligner.findCoarseLag(a, b)
        assertFalse("Unrelated audio must not match (psr=${res.psr})", res.matched)
    }
}
