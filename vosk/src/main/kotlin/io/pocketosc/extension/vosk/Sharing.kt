package io.pocketosc.extension.vosk

import io.pocketosc.extension.lan.ShareService
import io.pocketosc.extension.runtime.SpeechEngine

class Sharing : ShareService() {
    private val local by lazy { OfflineEngine.get(this) }
    override val extensionId = BuildConfig.EXTENSION_ID
    override val version = BuildConfig.VERSION_NAME
    override val providerName = "Vosk"
    override val language get() = local.state.value.selected?.language

    // A remote caller cannot change the language or load another model.
    override val engine = object : SpeechEngine {
        override suspend fun recognize(audio: io.pocketosc.extension.runtime.AudioInput, language: String?,
                                       partial: (String) -> Unit): String {
            val selected = checkNotNull(this@Sharing.language)
            require(language.isNullOrEmpty() || language == "und" || language == "auto" ||
                selected.substringBefore('-').equals(language.substringBefore('-'), true))
            return local.recognize(audio, selected, partial)
        }
    }
}
