package io.pocketosc.extension.vosk

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import io.pocketosc.extension.offline.LoadedModel
import io.pocketosc.extension.runtime.AudioInput
import java.io.File
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Only the ABI used by the recognizer is exposed. Paths come from the verified runtime lease. */
internal interface VoskApi : Library {
    fun vosk_set_log_level(level: Int)
    fun vosk_model_new(directory: String): Pointer?
    fun vosk_model_free(model: Pointer)
    fun vosk_recognizer_new(model: Pointer, rate: Float): Pointer?
    fun vosk_recognizer_free(recognizer: Pointer)
    fun vosk_recognizer_accept_waveform(recognizer: Pointer, frame: ByteArray, count: Int): Int
    fun vosk_recognizer_partial_result(recognizer: Pointer): String
    fun vosk_recognizer_result(recognizer: Pointer): String
    fun vosk_recognizer_final_result(recognizer: Pointer): String
}

internal class VoskModel(runtime: File, directory: File, private val chinese: Boolean) : LoadedModel {
    private val api = bind(runtime)
    private val model = checkNotNull(api.vosk_model_new(directory.absolutePath))

    override suspend fun recognize(audio: AudioInput, partial: (String) -> Unit): String {
        val transcript = Transcript(chinese)
        val recognizer = checkNotNull(api.vosk_recognizer_new(model, 16_000f))
        try {
            var bytes = 0
            audio.read { frame ->
                currentCoroutineContext().ensureActive()
                val result = api.vosk_recognizer_accept_waveform(recognizer, frame, frame.size)
                check(result >= 0)
                bytes += frame.size
                if (result != 0 || bytes >= 3200) {
                    val json = if (result != 0) api.vosk_recognizer_result(recognizer)
                        else api.vosk_recognizer_partial_result(recognizer)
                    transcript.accept(json, result != 0)?.let(partial)
                    bytes = 0
                }
            }
            currentCoroutineContext().ensureActive()
            return transcript.finish(api.vosk_recognizer_final_result(recognizer))
        } finally { api.vosk_recognizer_free(recognizer) }
    }

    override fun close() = api.vosk_model_free(model)

    private companion object {
        @Synchronized fun bind(directory: File): VoskApi {
            System.setProperty("jna.boot.library.path", directory.absolutePath)
            System.setProperty("jna.noclasspath", "true")
            return Native.load(directory.resolve("libvosk.so").absolutePath, VoskApi::class.java).also {
                it.vosk_set_log_level(-1)
            }
        }
    }
}
