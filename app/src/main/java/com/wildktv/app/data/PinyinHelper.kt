package com.wildktv.app.data

import java.nio.charset.Charset

/**
 * Pure-Kotlin GB2312 Chinese Pinyin initial extractor.
 * Turns "周杰伦 晴天" -> "ZJLQT" so users can search KTV-style with initials offline.
 */
object PinyinHelper {
    private val gbCharset: Charset? = runCatching { Charset.forName("GB2312") }.getOrNull()

    private val secPosValue = intArrayOf(
        1601, 1637, 1833, 2078, 2274, 2302, 2433, 2594, 2787,
        3106, 3212, 3472, 3635, 3722, 3730, 3858, 4027, 4086,
        4390, 4558, 4684, 4925, 5249, 5590
    )

    private val firstLetters = charArrayOf(
        'A', 'B', 'C', 'D', 'E', 'F', 'G', 'H', 'J',
        'K', 'L', 'M', 'N', 'O', 'P', 'Q', 'R', 'S',
        'T', 'W', 'X', 'Y', 'Z'
    )

    fun toInitials(input: String): String {
        val sb = StringBuilder()
        for (ch in input) {
            when {
                ch in 'A'..'Z' || ch in '0'..'9' -> sb.append(ch)
                ch in 'a'..'z' -> sb.append(ch.uppercaseChar())
                ch.code > 127 -> {
                    val letter = chineseCharInitial(ch)
                    if (letter != null) sb.append(letter)
                }
            }
        }
        return sb.toString()
    }

    private val level2Overrides = mapOf(
        '奕' to 'Y', '喆' to 'Z', '玮' to 'W', '靓' to 'L', '宥' to 'Y',
        '紫' to 'Z', '萱' to 'X', '韬' to 'T', '昊' to 'H', '烨' to 'Y',
        '祺' to 'Q', '瑾' to 'J', '瑶' to 'Y', '馨' to 'X', '鑫' to 'X',
        '曦' to 'X', '茜' to 'Q', '嫣' to 'Y', '岚' to 'L', '霆' to 'T',
        '淼' to 'M', '潇' to 'X', '宸' to 'C', '钰' to 'Y', '璇' to 'X',
        '霖' to 'L', '霏' to 'F', '旻' to 'M', '绮' to 'Q', '筱' to 'X',
        '玥' to 'Y', '婧' to 'J', '婷' to 'T', '璐' to 'L', '琪' to 'Q'
    )

    private fun chineseCharInitial(ch: Char): Char? {
        level2Overrides[ch]?.let { return it }
        val cs = gbCharset ?: return null
        val bytes = ch.toString().toByteArray(cs)
        if (bytes.size < 2) return null
        val b0 = (bytes[0].toInt() and 0xFF) - 160
        val b1 = (bytes[1].toInt() and 0xFF) - 160
        if (b0 < 16 || b0 > 55) return null
        val code = b0 * 100 + b1
        for (i in firstLetters.indices) {
            if (code >= secPosValue[i] && code < secPosValue[i + 1]) {
                return firstLetters[i]
            }
        }
        return null
    }
}
