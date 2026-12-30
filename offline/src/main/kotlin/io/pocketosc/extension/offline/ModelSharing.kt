package io.pocketosc.extension.offline

import io.pocketosc.extension.lan.ShareService
import io.pocketosc.extension.runtime.AudioInput
import io.pocketosc.extension.runtime.SpeechEngine

abstract class ModelSharing : ShareService() {
    abstract val models: LocalModels
    final override val language get() = models.state.value.selected?.language

    // A remote request cannot change the language or load another model.
    final override val engine = object : SpeechEngine {
        override suspend fun recognize(audio: AudioInput, language: String?, partial: (String) -> Unit): String {
            val selected = checkNotNull(this@ModelSharing.language)
            require(language.isNullOrEmpty() || language == "und" || language == "auto" ||
                selected.substringBefore('-').equals(language.substringBefore('-'), true))
            return models.recognize(audio, selected, partial)
        }
    }
}
