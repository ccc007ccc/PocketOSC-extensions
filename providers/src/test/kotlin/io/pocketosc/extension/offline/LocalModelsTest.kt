package io.pocketosc.extension.offline

import io.pocketosc.extension.runtime.AudioInput
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalModelsTest {
    @get:Rule val temp = TemporaryFolder()

    private class Fixture(override val language: String) : ModelPack {
        val bytes = language.encodeToByteArray()
        override val folder = "model-$language"
        override val size = bytes.size.toLong()
        override val sha256 = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
        override val url = "https://example.invalid/$folder"

        override fun complete(folder: File) = folder.resolve("model").length() == size
        override fun extract(archive: File, destination: File, checkActive: () -> Unit) {
            archive.copyTo(destination.resolve("model"))
            checkActive()
        }
    }

    private val zh = Fixture("zh-CN")
    private val en = Fixture("en-US")
    private val files get() = ModelFiles(temp.root, listOf(zh, en))
    private val silence = AudioInput { it(ByteArray(640)) }

    private fun install(pack: Fixture) = files.install(pack, pack.bytes.inputStream(), -1L, {}, {})

    @Test fun importAndCancelDoNotDisturbSelectedModel() {
        install(zh)
        files.select(zh)
        assertThrows(CancellationException::class.java) {
            files.install(en, en.bytes.inputStream(), -1L, { throw CancellationException() }, {})
        }
        assertFalse(files.installed(en))
        assertFalse(temp.root.resolve(".incoming").exists())
        install(en)
        assertSame(zh, files.selected())
        files.select(en)
        assertSame(en, files.selected())
        files.remove(en)
        assertSame(zh, files.selected())
    }

    @Test fun releaseWaitsForTheActiveStreamAndCannotChangeTheLanguage() = runBlocking {
        install(zh)
        install(en)
        val closed = AtomicInteger()
        val engine = LocalModels(files) { pack, _ ->
            object : LoadedModel {
                override suspend fun recognize(audio: AudioInput, partial: (String) -> Unit): String {
                    audio.read {}
                    return pack.language
                }
                override fun close() { closed.incrementAndGet() }
            }
        }
        assertThrows(IllegalArgumentException::class.java) { engine.resolveLanguage("en") }
        val started = CompletableDeferred<Unit>()
        val waiting = async {
            engine.recognize(AudioInput { started.complete(Unit); awaitCancellation() }, null) {}
        }
        withTimeout(3_000) { started.await() }
        val release = async(start = CoroutineStart.UNDISPATCHED) { engine.release() }
        assertEquals("zh-CN", engine.resolveLanguage("auto"))
        assertFalse(release.isCompleted)
        waiting.cancelAndJoin()
        release.await()
        assertEquals(1, closed.get())
    }

    @Test fun concurrentPreparationLoadsOnceWithoutTranscribingAndSharesTheFirstRequest() = runBlocking {
        val opens = AtomicInteger()
        val calls = AtomicInteger()
        val closes = AtomicInteger()
        val engine = LocalModels(files) { pack, _ ->
            opens.incrementAndGet()
            object : LoadedModel {
                override suspend fun recognize(audio: AudioInput, partial: (String) -> Unit): String {
                    calls.incrementAndGet()
                    return pack.language
                }
                override fun close() { closes.incrementAndGet() }
            }
        }
        assertTrue(runCatching { engine.prepare() }.isFailure)
        install(zh)
        List(3) { async { engine.prepare() } }.awaitAll()
        assertEquals(1, opens.get())
        assertEquals(0, calls.get())
        assertEquals("zh-CN", engine.recognize(silence, "zh") {})
        assertEquals(1, calls.get())
        assertEquals(1, opens.get())
        install(en)
        files.select(en)
        engine.prepare()
        assertEquals(1, closes.get())
        assertEquals("en-US", engine.recognize(silence, null) {})
        assertEquals(2, opens.get())
        engine.release()
        assertEquals(2, closes.get())
    }

    @Test fun reusesOneEngineAndReleasesItOnIdle() = runBlocking {
        val opened = AtomicInteger()
        val released = CompletableDeferred<Unit>()
        val engine = LocalModels(files, idleMs = 200) { _, _ ->
            opened.incrementAndGet()
            object : LoadedModel {
                override suspend fun recognize(audio: AudioInput, partial: (String) -> Unit) = "text"
                override fun close() { released.complete(Unit) }
            }
        }
        install(zh)
        repeat(2) { assertEquals("text", engine.recognize(silence, null) {}) }
        assertEquals(1, opened.get())
        withTimeout(4_000) { released.await() }
        assertTrue(files.installed(zh))
    }
}
