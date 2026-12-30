package io.pocketosc.extension.vosk

import io.pocketosc.extension.offline.ModelSettings

class SettingsActivity : ModelSettings() {
    override val engine by lazy { OfflineEngine.get(this) }
    override val sharingService = Sharing::class.java
    override val introduction = R.string.intro
    override val attribution = R.string.license
}
