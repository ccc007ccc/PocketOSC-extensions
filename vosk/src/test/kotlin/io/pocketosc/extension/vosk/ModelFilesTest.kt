package io.pocketosc.extension.vosk

import io.pocketosc.extension.offline.ModelFiles
import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModelFilesTest {
    @get:Rule val temp = TemporaryFolder()
    private val pack = Pack.ENGLISH
    private val files get() = ModelFiles(temp.root, Pack.entries)

    @Test fun rejectedArchiveNeverBecomesVisible() {
        for (bytes in listOf(ByteArray(3), ByteArray(70000))) {
            assertThrows(IllegalArgumentException::class.java) {
                files.install(pack, bytes.inputStream(), -1L, {}, {})
            }
            assertFalse(files.installed(pack))
            assertFalse(temp.root.resolve(".incoming").exists())
        }
        assertThrows(IllegalStateException::class.java) {
            files.install(pack, InputStream.nullInputStream(), pack.size, { error("Cancelled") }, {})
        }
        assertNull(files.selected())
        assertTrue(temp.root.listFiles()!!.isEmpty())
    }

    @Test fun modelDownloadMustMakeProgressOrRemoveItsStagingDirectory() {
        val stalled = object : InputStream() {
            override fun read() = error("Unexpected read")
            override fun read(bytes: ByteArray, off: Int, len: Int) = 0
        }
        var attempts = 0
        assertThrows(IllegalArgumentException::class.java) {
            files.install(pack, stalled, -1L, { check(++attempts == 1) }, { fail("No bytes received") })
        }
        assertNull(files.selected())
        assertTrue(temp.root.listFiles()!!.isEmpty())
    }

    @Test fun onlyAcceptPathsUnderExpectedRoot() {
        fun archive(path: String) = temp.newFile().also { file ->
            ZipOutputStream(file.outputStream()).use {
                it.putNextEntry(ZipEntry(path))
                it.write(byteArrayOf(1))
                it.closeEntry()
            }
        }
        val out = temp.newFolder()
        for (name in listOf("bad/am/final.mdl", "${pack.folder}/../escape", "${pack.folder}/a/../../escape", "${pack.folder}//absolute", "${pack.folder}/a\\b")) {
            assertThrows(IllegalArgumentException::class.java) { pack.extract(archive(name), out) {} }
        }
        pack.extract(archive("${pack.folder}/am/final.mdl"), out) {}
        assertEquals(1L, File(out, "am/final.mdl").length())
        assertFalse(temp.root.resolve("escape").exists())
    }

    @Test fun separateEndpointsStayInTheFinalAndRepeatedPreviewsAreSuppressed() {
        val transcript = Transcript(false)
        assertEquals("early words", transcript.accept("""{"partial":"early words"}""", false))
        assertNull(transcript.accept("""{"partial":"early words"}""", false))
        assertEquals("earlier words", transcript.accept("""{"text":"earlier words"}""", true))
        assertEquals("earlier words now", transcript.accept("""{"partial":"now"}""", false))
        assertEquals("earlier words next", transcript.finish("""{"text":"next"}"""))
        val chinese = Transcript(true)
        assertEquals("请稍等", chinese.accept("""{"text":"请 稍 等"}""", true))
        assertEquals("请稍等 ABC", chinese.finish("""{"text":"ABC"}"""))
    }
}
