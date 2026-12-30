package io.pocketosc.extension.deepl

import io.pocketosc.extension.cloud.*
import io.pocketosc.extension.runtime.TextEngine
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject

internal class DeepLTranslation(
    private val accounts: AccountSource,
    private val http: ProviderHttp = SecureHttp,
    private val targets: Map<String, String> = mapOf("zh" to "ZH-HANS", "en" to "EN-US", "ja" to "JA", "ko" to "KO"),
) : TextEngine {
    override suspend fun translate(text: String, sourceLanguage: String?, targetLanguage: String): String {
        require(text.isNotBlank() && text.length <= 16_384)
        require(targetLanguage.substringBefore('-').lowercase() in targets)
        val target = targets[targetLanguage.lowercase()] ?: when (targetLanguage.uppercase()) {
            "ZH", "ZH-CN", "ZH-HANS" -> "ZH-HANS"
            "ZH-TW", "ZH-HK", "ZH-HANT" -> "ZH-HANT"
            "EN", "EN-US" -> "EN-US"
            "EN-GB" -> "EN-GB"
            "JA", "JA-JP" -> "JA"
            "KO", "KO-KR" -> "KO"
            else -> error("Unsupported target")
        }
        val source = sourceLanguage?.uppercase()?.substringBefore('-')?.takeIf { it in sourceCodes }
        val body = JSONObject().put("text", JSONArray().put(text)).put("target_lang", target)
        if (source != null) body.put("source_lang", source)
        currentCoroutineContext().ensureActive()
        val account = checkNotNull(accounts.current())
        val url = if (account.pro) "https://api.deepl.com/v2/translate" else "https://api-free.deepl.com/v2/translate"
        currentCoroutineContext().ensureActive()
        val response = http.postJson(url, body, "DeepL-Auth-Key " + account.key)
        val results = response.getJSONArray("translations")
        check(results.length() == 1)
        return (results.getJSONObject(0).opt("text") as? String)?.trim()
            ?.takeIf { it.isNotBlank() && it.length <= 16_384 } ?: error("Missing translation")
    }

    private companion object {
        val sourceCodes = setOf("ZH", "EN", "JA", "KO")
    }
}
