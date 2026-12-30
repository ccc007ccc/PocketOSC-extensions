package io.pocketosc.extension.vosk

import io.pocketosc.extension.offline.ModelSharing

class Sharing : ModelSharing() {
    override val models by lazy { OfflineEngine.get(this) }
    override val extensionId = BuildConfig.EXTENSION_ID
    override val version = BuildConfig.VERSION_NAME
    override val providerName = "Vosk"
}
