package io.pocketosc.extension.baidu

import android.content.Context
import io.pocketosc.extension.cloud.AccountSettings
import io.pocketosc.extension.cloud.Accounts
import io.pocketosc.extension.runtime.EngineService
import io.pocketosc.extension.runtime.SpeechEngine

class ProviderService : EngineService() {
    override val extensionId = BuildConfig.EXTENSION_ID
    override val speech: SpeechEngine by lazy { engine(this) }

    internal companion object {
        private var instance: BaiduSpeech? = null
        @Synchronized fun engine(context: Context) = instance ?: BaiduSpeech(Accounts(context)).also { instance = it }
    }
}

class SettingsActivity : AccountSettings() {
    override val introduction = R.string.introduction
    override val keyHint = R.string.key
    override val secretHint = R.string.secret
    override fun accountChanged() = ProviderService.engine(this).invalidate()
}
