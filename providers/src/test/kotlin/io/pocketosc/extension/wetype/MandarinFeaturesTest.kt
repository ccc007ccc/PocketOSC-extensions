package io.pocketosc.extension.wetype

import org.junit.Assert.*
import org.junit.Test

class MandarinFeaturesTest {
    @Test fun splitFramesAndSilencePreserveNormalization() {
        val data = ByteArray(32000)
        MandarinFeatures().use { frames ->
            for (offset in data.indices step 514) frames.append(data.copyOfRange(offset, minOf(data.size, offset + 514)))
            assertEquals(98, frames.frames)
            assertTrue(frames.input(true).all { kotlin.math.abs(it) < 0.0001f })
            assertEquals(98 * 40, frames.input(false).size)
            assertThrows(IllegalArgumentException::class.java) { frames.append(ByteArray(639)) }
        }
    }

    @Test fun ctcRemovesRepeatedTokensAndRestoresWordBoundaries() {
        val words = listOf("<BLANK>", "你", "好", "。", "，", "|hi", "|there", "<UNK>", "<SPACE>")
        val ids = longArrayOf(3, 1, 1, 0, 1, 2, 4, 3, 5, 5, 6, 7, 8, 2)
        assertEquals("你你好。hi there 好", decodeTokens(words, ids))
        assertThrows(IllegalArgumentException::class.java) { decodeTokens(words, longArrayOf(9)) }
    }
}
