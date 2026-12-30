package io.pocketosc.extension.vosk

import android.content.Context
import io.pocketosc.extension.offline.LoadedModel
import io.pocketosc.extension.offline.LocalModels
import io.pocketosc.extension.offline.ModelFiles
import io.pocketosc.extension.runtime.AudioInput
import io.pocketosc.extension.runtime.EngineService
import io.pocketosc.extension.runtime.SpeechEngine
import java.io.File
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer

class ProviderService : EngineService() {
    override val extensionId = BuildConfig.EXTENSION_ID
    override val speech: SpeechEngine by lazy { OfflineEngine.get(this) }
}

internal object OfflineEngine {
    private var instance: LocalModels? = null

    @Synchronized fun get(context: Context) = instance ?: LocalModels(
        ModelFiles(context.applicationContext.noBackupFilesDir.resolve("models"), Pack.entries),
    ) { pack, directory -> VoskModel(directory, pack == Pack.CHINESE) }.also { instance = it }
}

private class VoskModel(directory: File, private val chinese: Boolean) : LoadedModel {
    init { LibVosk.setLogLevel(LogLevel.WARNINGS) }
    private val model = Model(directory.absolutePath)

    override suspend fun recognize(audio: AudioInput, partial: (String) -> Unit): String {
        val transcript = Transcript(chinese)
        return Recognizer(model, 16_000f).use { recognizer ->
            var bytes = 0
            audio.read { frame ->
                currentCoroutineContext().ensureActive()
                val endpoint = recognizer.acceptWaveForm(frame, frame.size)
                bytes += frame.size
                if (endpoint || bytes >= 3200) {
                    val json = if (endpoint) recognizer.result else recognizer.partialResult
                    transcript.accept(json, endpoint)?.let(partial)
                    bytes = 0
                }
            }
            currentCoroutineContext().ensureActive()
            transcript.finish(recognizer.finalResult)
        }
    }

    override fun close() = model.close()
}
