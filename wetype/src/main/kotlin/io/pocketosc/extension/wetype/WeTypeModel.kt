package io.pocketosc.extension.wetype

import android.content.Context
import io.pocketosc.extension.offline.*
import io.pocketosc.extension.runtime.AudioInput
import io.pocketosc.extension.runtime.EngineService
import io.pocketosc.extension.runtime.SpeechEngine
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

class ProviderService : EngineService() {
    override val extensionId = BuildConfig.EXTENSION_ID
    override val speech: SpeechEngine by lazy { OfflineEngine.get(this) }
}

class SettingsActivity : ModelSettings() {
    override val engine by lazy { OfflineEngine.get(this) }
    override val sharingService = Sharing::class.java
    override val introduction = R.string.intro
    override val attribution = R.string.license
}

class Sharing : ModelSharing() {
    override val models by lazy { OfflineEngine.get(this) }
    override val extensionId = BuildConfig.EXTENSION_ID
    override val version = BuildConfig.VERSION_NAME
    override val providerName = "WeType"
}

internal object OfflineEngine {
    private var instance: LocalModels? = null

    @Synchronized fun get(context: Context) = instance ?: LocalModels(
        ModelFiles(context.applicationContext.noBackupFilesDir.resolve("models"), listOf(Mandarin)),
    ) { _, directory -> WeTypeModel(directory) }.also { instance = it }
}

internal object Native {
    init { System.loadLibrary("pocketosc_wetype") }
    external fun load(directory: String)
    external fun begin()
    external fun append(pcm: ByteArray): String?
    external fun finish(): String
    external fun cancel()
    external fun unload()
}

private class WeTypeModel(directory: File) : LoadedModel {
    init {
        // Only pinned weights may reach the memory-mapped numerical decoder.
        Mandarin.verify(directory)
        Native.load(directory.absolutePath)
    }

    override suspend fun recognize(audio: AudioInput, partial: (String) -> Unit): String {
        Native.begin()
        try {
            audio.read { frame ->
                currentCoroutineContext().ensureActive()
                val preview = Native.append(frame)
                currentCoroutineContext().ensureActive()
                if (!preview.isNullOrBlank()) partial(preview)
            }
            currentCoroutineContext().ensureActive()
            return Native.finish().also { currentCoroutineContext().ensureActive() }
        } finally {
            Native.cancel()
        }
    }

    override fun close() = Native.unload()
}
