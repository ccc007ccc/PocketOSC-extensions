package io.pocketosc.extension.vosk

import android.content.Context
import io.pocketosc.extension.runtime.AudioInput
import io.pocketosc.extension.runtime.EngineService
import io.pocketosc.extension.runtime.SpeechEngine
import io.pocketosc.extension.runtime.https
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer

class ProviderService : EngineService() {
    override val extensionId = BuildConfig.EXTENSION_ID
    override val speech: SpeechEngine by lazy { OfflineEngine.get(applicationContext) }
}

internal data class ModelState(
    val installed: Set<Pack> = emptySet(),
    val selected: Pack? = null,
    val busy: Boolean = true,
    val downloading: Pack? = null,
    val progress: Int = 0,
    val failed: Boolean = false,
)

/** One engine per extension process. IPC and LAN share the model and its idle timer. */
internal class OfflineEngine private constructor(private val files: ModelFiles) : SpeechEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private var loaded: Pair<Pack, Model>? = null
    private var expiry: Job? = null
    private var operation: Job? = null
    private val status = MutableStateFlow(ModelState())
    val state = status.asStateFlow()

    init {
        update { files.clearStaging() }
    }

    @Synchronized
    private fun update(pack: Pack? = null, block: suspend () -> Unit) {
        if (operation?.isCompleted == false) return
        status.value = status.value.copy(busy = true, failed = false, downloading = pack, progress = 0)
        operation = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var failed = false
            try {
                yield()
                block()
            } catch (_: TimeoutCancellationException) {
                failed = true
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                failed = true
            } finally {
                status.value = runCatching {
                    ModelState(Pack.entries.filter(files::installed).toSet(), files.selected(), busy = false, failed = failed)
                }.getOrElse { ModelState(busy = false, failed = true) }
            }
        }
    }

    @Synchronized
    fun cancelDownload() {
        if (status.value.downloading != null) operation?.cancel()
    }

    fun download(pack: Pack) = update(pack) {
        check(!files.installed(pack))
        lock.withLock { files.selected()?.let(files::select) }
        withTimeout(15 * 60_000L) {
            https(pack.url) { input, length, checkActive ->
                files.install(pack, input, length, checkActive) { percent ->
                    status.value = status.value.copy(progress = percent)
                }
            }
        }
    }

    fun choose(pack: Pack) = update {
        lock.withLock {
            files.select(pack)
            if (loaded?.first != pack) unload()
        }
    }

    fun delete(pack: Pack) = update {
        lock.withLock {
            if (loaded?.first == pack) unload()
            files.remove(pack)
        }
    }

    override fun resolveLanguage(requested: String?): String =
        if (requested.isNullOrBlank() || requested == "und" || requested == "auto") checkNotNull(files.selected()).language
        else Pack.entries.single { it.language.substringBefore('-').equals(requested.substringBefore('-'), true) }.language

    override suspend fun recognize(audio: AudioInput, language: String?, partial: (String) -> Unit): String =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val resolved = resolveLanguage(language)
                val pack = Pack.entries.single { it.language == resolved }
                require(files.installed(pack))
                expiry?.cancel()
                try {
                    if (loaded?.first != pack) {
                        unload()
                        LibVosk.setLogLevel(LogLevel.WARNINGS)
                        loaded = pack to Model(files.directory(pack).absolutePath)
                    }
                    ensureActive()
                    val transcript = Transcript(pack == Pack.CHINESE)
                    Recognizer(checkNotNull(loaded).second, 16_000f).use { recognizer ->
                        var bytes = 0
                        audio.read { frame ->
                            ensureActive()
                            val endpoint = recognizer.acceptWaveForm(frame, frame.size)
                            bytes += frame.size
                            if (endpoint || bytes >= 3200) {
                                val json = if (endpoint) recognizer.result else recognizer.partialResult
                                transcript.accept(json, endpoint)?.let(partial)
                                bytes = 0
                            }
                        }
                        ensureActive()
                        transcript.finish(recognizer.finalResult)
                    }
                } finally {
                    expiry = scope.launch {
                        delay(90_000)
                        lock.withLock { unload() }
                    }
                }
            }
        }

    private fun unload() {
        loaded?.second?.close()
        loaded = null
    }

    companion object {
        private var instance: OfflineEngine? = null

        @Synchronized fun get(context: Context) = instance ?: OfflineEngine(
            ModelFiles(context.applicationContext.noBackupFilesDir.resolve("models")),
        ).also { instance = it }
    }
}
