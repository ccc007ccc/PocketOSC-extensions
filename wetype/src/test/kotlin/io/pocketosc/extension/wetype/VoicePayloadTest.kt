package io.pocketosc.extension.wetype

import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VoicePayloadTest {
    @get:Rule val temp = TemporaryFolder()

    private val bytes = "model".encodeToByteArray()
    private val payload = VoicePayload(listOf(Part("voice", "model.xnet", bytes.size.toLong(),
        MessageDigest.getInstance("SHA-256").digest(bytes).toHexString())))

    private fun archive(vararg entries: Pair<String, ByteArray>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            for ((path, data) in entries) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }

    @Test fun onlyPinnedFilesAreExtractedAndRecheckedBeforeLoad() {
        val dir = temp.newFolder()
        val zip = archive("../other" to bytes, "voice" to bytes, "code.so" to bytes)
        payload.extract(zip.inputStream(), dir) {}
        assertEquals(listOf("model.xnet"), dir.list()?.toList())
        assertFalse(temp.root.resolve("other").exists())
        assertTrue(payload.complete(dir))
        payload.verify(dir)
        dir.resolve("second.xnet").writeBytes(bytes)
        assertThrows(IllegalArgumentException::class.java) { payload.verify(dir) }
        dir.resolve("second.xnet").delete()
        dir.resolve("model.xnet").writeText("wrong")
        assertThrows(IllegalArgumentException::class.java) { payload.verify(dir) }
    }

    @Test fun missingTruncatedOversizedAndWrongContentsFail() {
        for (zip in listOf(archive("absent" to bytes), archive("voice" to bytes.copyOf(3)),
            archive("voice" to bytes.copyOf(7)), archive("voice" to ByteArray(bytes.size)))) {
            assertThrows(IllegalArgumentException::class.java) {
                payload.extract(zip.inputStream(), temp.newFolder()) {}
            }
        }
    }

    @Test fun duplicateEntryCannotOverwriteModel() {
        // ZipOutputStream disallows repeated names, so change the second header in the fixture.
        val zip = archive("voice" to bytes, "voicX" to bytes)
        val marker = "voicX".encodeToByteArray()
        val offset = (0..zip.size - marker.size).first { zip.copyOfRange(it, it + marker.size).contentEquals(marker) }
        zip[offset + marker.lastIndex] = 'e'.code.toByte()
        assertThrows(IllegalArgumentException::class.java) {
            payload.extract(zip.inputStream(), temp.newFolder()) {}
        }
    }

    @Test fun extractionRemainsCancellable() {
        var calls = 0
        assertThrows(CancellationException::class.java) {
            payload.extract(archive("voice" to bytes).inputStream(), temp.newFolder()) {
                if (++calls == 2) throw CancellationException()
            }
        }
    }
}
