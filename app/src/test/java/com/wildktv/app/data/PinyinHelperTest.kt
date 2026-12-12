package com.wildktv.app.data

import org.junit.Assert.assertEquals
import org.junit.Test

class PinyinHelperTest {
    @Test
    fun extractsChineseAndAsciiInitials() {
        assertEquals("ZJLQT", PinyinHelper.toInitials("周杰伦 晴天"))
        assertEquals("CYXSN", PinyinHelper.toInitials("陈奕迅 十年"))
        assertEquals("HKTK2026", PinyinHelper.toInitials("海阔天空 2026"))
    }
}
