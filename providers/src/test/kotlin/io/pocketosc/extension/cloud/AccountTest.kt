package io.pocketosc.extension.cloud

import java.io.InputStream
import org.junit.Assert.*
import org.junit.Test

class AccountTest {
    @Test fun serializationPreservesConfigurationAndDiagnosticsCannotLogKeys() {
        val account = Account("fixture-key", "fixture-secret", true)
        val restored = Account.decode(account.encode())
        assertEquals(account.key, restored.key)
        assertEquals(account.secret, restored.secret)
        assertEquals(account.id, restored.id)
        assertTrue(restored.pro)
        assertFalse(restored.toString().contains("fixture"))
        assertThrows(IllegalArgumentException::class.java) { Account("a\nb") }
        assertThrows(IllegalArgumentException::class.java) { Account("key", "a b") }
        assertThrows(IllegalArgumentException::class.java) { Account.decode(account.encode() + byteArrayOf(1)) }
    }

    @Test fun invalidJsonAndStalledStreamsCannotBecomeSuccessfulResponses() {
        val stalled = object : InputStream() {
            override fun read() = error("Unexpected read")
            override fun read(bytes: ByteArray, off: Int, len: Int) = 0
        }
        var attempts = 0
        assertThrows(IllegalArgumentException::class.java) {
            readResponse(stalled, -1) { check(++attempts == 1) }
        }
        for (data in listOf("{}\u0000{}".toByteArray(), "{\"v\":\"a\u0000b\"}".toByteArray(),
            "{\"v\":\"a\tb\"}".toByteArray(), byteArrayOf(123, -1, 125))) {
            assertTrue(runCatching { readResponse(data.inputStream(), -1) {} }.isFailure)
        }
        val valid = "\n{\t\"value\":\"a\\tb\"\r}"
        assertEquals("a\tb", readResponse(valid.byteInputStream(), -1) {}.getString("value"))
    }

    @Test fun networkResponsesAreBoundedAndComplete() {
        fun response(json: String, length: Long = -1) = readResponse(json.byteInputStream(), length) {}
        assertEquals("braces } {", response("""{"text":"braces } {"}""").getString("text"))
        for (input in listOf("{}", "{", "[]", "[[1]]", "{}{}", "/*other*/{}",
            "{\"x\":" + "[".repeat(80) + "]".repeat(80) + "}", " ".repeat(262145))) {
            val expectedLength = if (input == "{}") 300L else -1L
            assertTrue(runCatching { response(input, expectedLength) }.isFailure)
        }
        assertThrows(IllegalStateException::class.java) {
            readResponse("{}".byteInputStream(), -1) { error("cancelled") }
        }
    }
}
