package io.pocketosc.extension.offline

import io.pocketosc.extension.runtime.AudioInput
import java.io.ByteArrayInputStream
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

    private suspend fun LocalModels.ready() = withTimeout(5_000) { state.first { !it.busy } }

    @Test fun failedAndCancelledImportsDoNotDisturbTheSelectedModel() = runBlocking {
        val engine = LocalModels(files) { _, _ -> error("Imports must not open the model") }
        assertNull(engine.ready().selected)
        engine.install(zh) { zh.bytes.inputStream() }
        assertSame(zh, engine.ready().selected)
        engine.install(en) { zh.bytes.inputStream() }
        assertTrue(engine.ready().failed)
        assertSame(zh, files.selected())
        val waiting = CompletableDeferred<Unit>()
        val resume = java.util.concurrent.CountDownLatch(1)
        engine.install(en) {
            object : ByteArrayInputStream(en.bytes) {
                override fun close() { resume.countDown() }
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    waiting.complete(Unit)
                    check(resume.await(3, java.util.concurrent.TimeUnit.SECONDS))
                    return super.read(buffer, offset, length)
                }
            }
        }
        withTimeout(3_000) { waiting.await() }
        engine.cancelDownload()
        assertFalse(engine.ready().failed)
        assertEquals(0L, resume.count)
        assertFalse(files.installed(en))
        assertFalse(temp.root.resolve(".incoming").exists())
        engine.install(en) { en.bytes.inputStream() }
        assertEquals(setOf(zh, en), engine.ready().installed)
        assertSame(zh, files.selected())
        engine.choose(en)
        assertSame(en, engine.ready().selected)
        assertSame(en, files.selected())
        engine.delete(en)
        assertSame(zh, engine.ready().selected)
    }

    @Test fun serializesRequestsAndDefersModelDeletionUntilTheStreamHasEnded() = runBlocking {
        val opened = AtomicInteger()
        val closed = AtomicInteger()
        val engine = LocalModels(files) { pack, _ ->
            check(opened.incrementAndGet() == closed.get() + 1)
            object : LoadedModel {
                override suspend fun recognize(audio: AudioInput, partial: (String) -> Unit): String {
                    audio.read {}
                    return pack.language
                }
                override fun close() { closed.incrementAndGet() }
            }
        }
        engine.ready()
        engine.install(zh) { zh.bytes.inputStream() }
        engine.ready()
        val started = CompletableDeferred<Unit>()
        val waiting = async {
            engine.recognize(AudioInput {
                started.complete(Unit)
                awaitCancellation()
            }, null) {}
        }
        withTimeout(3_000) { started.await() }
        assertEquals("zh-CN", engine.resolveLanguage("auto"))
        engine.delete(zh)
        assertTrue(engine.state.value.busy)
        assertTrue(files.installed(zh))
        waiting.cancelAndJoin()
        assertTrue(engine.ready().installed.isEmpty())
        assertEquals(1, opened.get())
        assertEquals(1, closed.get())
        assertTrue(runCatching { engine.recognize(silence, "zh") {} }.isFailure)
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
        engine.ready()
        engine.install(zh) { zh.bytes.inputStream() }
        engine.ready()
        repeat(2) { assertEquals("text", engine.recognize(silence, null) {}) }
        assertEquals(1, opened.get())
        withTimeout(4_000) { released.await() }
        assertTrue(files.installed(zh))
    }
}
