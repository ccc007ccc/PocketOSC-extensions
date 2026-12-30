package io.pocketosc.extension.runtime

import kotlinx.coroutines.channels.Channel

/** Borrowed mono, 16 kHz PCM16LE samples. The caller wipes each frame on return. */
interface SpeechEngine {
    fun resolveLanguage(requested: String?): String? = requested

    suspend fun recognize(
        audio: AudioInput,
        language: String?,
        partial: (String) -> Unit,
    ): String
}

fun interface AudioInput {
    suspend fun read(accept: suspend (ByteArray) -> Unit)
}

fun interface TextEngine {
    suspend fun translate(text: String, sourceLanguage: String?, targetLanguage: String): String
}

class AudioPipe : AudioInput {
    private val frames = Channel<ByteArray>(MAX_FRAMES, onUndeliveredElement = { it.fill(0) })
    private var count = 0
    private var finished = false

    fun append(frame: ByteArray) {
        if (finished || frame.size !in 2..640 || frame.size % 2 != 0 || ++count > MAX_FRAMES ||
            !frames.trySend(frame).isSuccess) {
            frame.fill(0)
            throw IllegalArgumentException("Invalid PCM frame")
        }
    }

    fun finish() {
        require(!finished && count > 0)
        finished = true
        frames.close()
    }

    fun cancel() = frames.cancel()

    override suspend fun read(accept: suspend (ByteArray) -> Unit) {
        for (frame in frames) try {
            accept(frame)
        } finally {
            frame.fill(0)
        }
    }

    private companion object {
        const val MAX_FRAMES = 800
    }
}
