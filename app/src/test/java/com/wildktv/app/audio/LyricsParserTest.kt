package com.wildktv.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsParserTest {
    @Test
    fun parsesStandardLrcAndComputesSweepProgress() {
        val raw = """
            [00:10.00]故事的小黄花
            [00:14.50]从出生那年就飘着
            [00:19.00]童年的荡秋千
        """.trimIndent()

        val lines = LyricsParser.parse(raw)
        assertEquals(3, lines.size)
        assertEquals("故事的小黄花", lines[0].text)
        assertEquals(10_000L, lines[0].startMs)

        val midProgress = LyricsParser.lineProgress(lines[0], 12_210L)
        assertTrue("Expected mid progress around 0.5, got $midProgress", midProgress in 0.45f..0.55f)
    }

    @Test
    fun parsesWordByWordYrc() {
        val yrc = """
            [10000,3000](10000,1000,0)晴(11000,1000,0)天(12000,1000,0)啊
            [14000,3000](14000,1000,0)阳(15000,1000,0)光(16000,1000,0)好
            [18000,3000](18000,1000,0)微(19000,1000,0)风(20000,1000,0)吹
        """.trimIndent()

        val lines = LyricsParser.parse(yrc)
        assertEquals(3, lines.size)
        assertEquals("晴天啊", lines[0].text)
        assertEquals(3, lines[0].words.size)
        val p = LyricsParser.lineProgress(lines[0], 11_500L)
        assertTrue("Expected ~0.5 progress, got $p", p in 0.45f..0.55f)
    }

    @Test
    fun cleansBilibiliKtvTitlesForLyricsSearch() {
        assertEquals("邓紫棋 泡沫", com.wildktv.app.network.LyricsApi.cleanForLyrics("【邓紫棋】泡沫KTV"))
        assertEquals("Beyond 海阔天空", com.wildktv.app.network.LyricsApi.cleanForLyrics("Beyond《海阔天空》KTV原版伴奏(带歌词)"))
    }

    @Test
    fun parsesMixedTruncatedYrcWithTrailingLrcAndCharProgress() {
        val mixed = """
            [10000,3000](10000,1000,0)那(11000,1000,0)夜(12000,1000,0)我 
            [14000,3000](14000,1000,0)喝(15000,1000,0)醉(16000,1000,0)了
            [18000,3000](18000,1000,0)拉(19000,1000,0)着(20000,1000,0)手
            [07:02.855]如果那天你不知道我喝了多少杯
            [07:08.253]你就不会明白你究竟有多美
        """.trimIndent()

        val lines = LyricsParser.parse(mixed)
        assertEquals(5, lines.size)
        assertEquals("那夜我", lines[0].text)
        assertEquals(422_855L, lines[3].startMs)
        val cp = LyricsParser.charProgress(lines[0], 11_500L)
        assertTrue("Expected ~1.5 chars, got $cp", cp in 1.45f..1.55f)
    }
}
