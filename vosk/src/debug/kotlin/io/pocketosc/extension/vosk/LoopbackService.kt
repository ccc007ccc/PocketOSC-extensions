package io.pocketosc.extension.vosk

import io.pocketosc.extension.offline.ModelLoopback

class LoopbackService : ModelLoopback() {
    override val extensionId = BuildConfig.EXTENSION_ID
    override val models by lazy { OfflineEngine.get(this) }
}
