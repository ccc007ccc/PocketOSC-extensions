package io.pocketosc.extension.offline

import io.pocketosc.extension.runtime.AudioInput
import io.pocketosc.extension.runtime.SpeechEngine
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

interface LoadedModel : AutoCloseable {
    suspend fun recognize(audio: AudioInput, partial: (String) -> Unit): String
}

/** The host owns writes. One worker serializes recognition, replacement and idle release. */
class LocalModels(
    private val files: ModelFiles,
    private val idleMs: Long = 90_000L,
    private val open: (ModelPack, File) -> LoadedModel,
) : SpeechEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private var loaded: Pair<ModelPack, LoadedModel>? = null
    private var expiry: Job? = null

    override fun resolveLanguage(requested: String?): String {
        val language = checkNotNull(files.selected()).language
        require(requested.isNullOrBlank() || requested == "auto" || requested == "und" ||
            language.substringBefore('-').equals(requested.substringBefore('-'), true))
        return language
    }

    /** Load the selected language without opening audio, running a dummy utterance or retaining it past idle. */
    suspend fun prepare() = withModel(null) { Unit }

    override suspend fun recognize(audio: AudioInput, language: String?, partial: (String) -> Unit): String =
        withModel(language) { it.recognize(audio, partial) }

    private suspend fun <T> withModel(language: String?, use: suspend (LoadedModel) -> T): T =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val resolved = resolveLanguage(language)
                val pack = files.packs.single { it.language == resolved }
                expiry?.cancel()
                try {
                    if (loaded?.first != pack) {
                        unload()
                        loaded = pack to open(pack, files.directory(pack))
                    }
                    ensureActive()
                    use(checkNotNull(loaded).second)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    unload()
                    throw error
                } finally {
                    if (loaded != null) expiry = scope.launch {
                        delay(idleMs)
                        lock.withLock { unload() }
                    }
                }
            }
        }

    suspend fun release() = withContext(Dispatchers.IO) {
        lock.withLock {
            expiry?.cancel()
            unload()
        }
    }

    private fun unload() {
        val old = loaded?.second
        loaded = null
        old?.close()
    }
}
