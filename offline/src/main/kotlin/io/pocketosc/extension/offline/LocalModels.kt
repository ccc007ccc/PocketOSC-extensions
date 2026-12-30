package io.pocketosc.extension.offline

import io.pocketosc.extension.runtime.AudioInput
import io.pocketosc.extension.runtime.SpeechEngine
import io.pocketosc.extension.runtime.https
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

interface LoadedModel : AutoCloseable {
    suspend fun recognize(audio: AudioInput, partial: (String) -> Unit): String
}

data class ModelState(
    val installed: Set<ModelPack> = emptySet(),
    val selected: ModelPack? = null,
    val busy: Boolean = true,
    val downloading: ModelPack? = null,
    val importing: Boolean = false,
    val progress: Int = 0,
    val failed: Boolean = false,
)

/** One instance per extension process, shared by local bindings and the LAN service. */
class LocalModels(
    private val files: ModelFiles,
    private val idleMs: Long = 90_000L,
    private val open: (ModelPack, File) -> LoadedModel,
) : SpeechEngine {
    val packs get() = files.packs
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private var loaded: Pair<ModelPack, LoadedModel>? = null
    private var expiry: Job? = null
    private var operation: Job? = null
    private val status = MutableStateFlow(ModelState())
    val state = status.asStateFlow()

    init {
        update { files.clearStaging() }
    }

    @Synchronized
    private fun update(pack: ModelPack? = null, importing: Boolean = false, block: suspend () -> Unit) {
        if (operation != null && status.value.busy) return
        status.value = status.value.copy(busy = true, failed = false, downloading = pack, importing = importing, progress = 0)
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
                    ModelState(packs.filter(files::installed).toSet(), files.selected(), busy = false, failed = failed)
                }.getOrElse { ModelState(busy = false, failed = true) }
            }
        }
    }

    @Synchronized
    fun cancelDownload() {
        if (status.value.downloading != null) operation?.cancel()
    }

    /** Opening the document and all archive IO happen on a worker. Never trust a file name or MIME type. */
    fun install(pack: ModelPack, document: (() -> InputStream)? = null) = update(pack, document != null) {
        check(pack in packs && !files.installed(pack))
        lock.withLock { files.selected()?.let(files::select) }
        fun read(input: InputStream, length: Long, checkActive: () -> Unit) =
            files.install(pack, input, length, checkActive) { percent ->
                if (status.value.progress != percent) status.value = status.value.copy(progress = percent)
            }
        withTimeout(15 * 60_000L) {
            if (document == null) https(pack.url, read = ::read)
            else document().use { input ->
                // Closing a slow document provider must not block the UI thread on cancellation.
                suspendCancellableCoroutine { continuation ->
                    continuation.invokeOnCancellation { scope.launch { runCatching { input.close() } } }
                    continuation.resumeWith(runCatching {
                        read(input, -1) { continuation.context.ensureActive() }
                    })
                }
            }
        }
    }

    fun choose(pack: ModelPack) = update {
        lock.withLock {
            files.select(pack)
            if (loaded?.first != pack) unload()
        }
    }

    fun delete(pack: ModelPack) = update {
        lock.withLock {
            if (loaded?.first == pack) unload()
            files.remove(pack)
        }
    }

    override fun resolveLanguage(requested: String?): String =
        if (requested.isNullOrBlank() || requested == "und" || requested == "auto") checkNotNull(files.selected()).language
        else packs.single { it.language.substringBefore('-').equals(requested.substringBefore('-'), true) }.language

    override suspend fun recognize(audio: AudioInput, language: String?, partial: (String) -> Unit): String =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val resolved = resolveLanguage(language)
                val pack = packs.single { it.language == resolved }
                require(files.installed(pack))
                expiry?.cancel()
                try {
                    if (loaded?.first != pack) {
                        unload()
                        loaded = pack to open(pack, files.directory(pack))
                    }
                    ensureActive()
                    checkNotNull(loaded).second.recognize(audio, partial)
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

    private fun unload() {
        val old = loaded?.second
        loaded = null
        old?.close()
    }
}
