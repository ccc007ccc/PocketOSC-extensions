package io.pocketosc.extension.deepl

import io.pocketosc.extension.cloud.AccountSettings
import io.pocketosc.extension.cloud.Accounts
import io.pocketosc.extension.runtime.EngineService
import io.pocketosc.extension.runtime.TextEngine

class ProviderService : EngineService() {
    override val extensionId = BuildConfig.EXTENSION_ID
    override val translation: TextEngine by lazy { DeepLTranslation(Accounts(this)) }
}

class SettingsActivity : AccountSettings() {
    override val introduction = R.string.introduction
    override val keyHint = R.string.key
    override val proOption = R.string.pro
}
