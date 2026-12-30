package io.pocketosc.extension.runtime

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AudioPipeTest {
    @Test fun deliversInOrderAndWipesBorrowedFrames() = runBlocking {
        val pipe = AudioPipe()
        val input = List(150) { index -> ByteArray(640) { index.toByte() } }
        input.forEach(pipe::append)
        pipe.finish()
        var seen = 0
        pipe.read { assertEquals((seen++).toByte(), it.first()) }
        assertEquals(150, seen)
        assertTrue(input.all { bytes -> bytes.all { it.toInt() == 0 } })
    }

    @Test fun rejectsOddOrExcessFramesAndWipesOnCancellation() {
        val pipe = AudioPipe()
        val malformed = ByteArray(639) { 5 }
        assertThrows(IllegalArgumentException::class.java) { pipe.append(malformed) }
        assertTrue(malformed.all { it.toInt() == 0 })
        val sent = ByteArray(640) { 1 }
        pipe.append(sent)
        repeat(799) { pipe.append(ByteArray(640)) }
        assertThrows(IllegalArgumentException::class.java) { pipe.append(ByteArray(640)) }
        pipe.cancel()
        assertTrue(sent.all { it.toInt() == 0 })
    }
}
