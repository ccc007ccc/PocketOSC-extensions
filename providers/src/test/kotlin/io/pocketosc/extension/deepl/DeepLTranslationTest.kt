package io.pocketosc.extension.deepl

import io.pocketosc.extension.cloud.*
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DeepLTranslationTest {
    @Test fun choosesOnlyTheSelectedEndpointAndOmitsAnUnknownSource() = runBlocking {
        var account = Account("dummy")
        val sent = mutableListOf<ByteArray>()
        val bodies = mutableListOf<JSONObject>()
        val engine = DeepLTranslation({ account }, ProviderHttp { url, payload, type, authorization ->
            assertEquals(if (account.pro) "https://api.deepl.com/v2/translate"
                else "https://api-free.deepl.com/v2/translate", url)
            assertEquals("DeepL-Auth-Key dummy", authorization)
            assertEquals(JSON_TYPE, type)
            sent += payload
            bodies += JSONObject(payload.decodeToString())
            JSONObject("""{"translations":[{"text":"  result  ","detected_source_language":"EN"}]}""")
        })
        assertEquals("result", engine.translate("A & B", "und", "zh"))
        assertEquals("ZH-HANS", bodies.first().getString("target_lang"))
        assertFalse(bodies.first().has("source_lang"))
        assertEquals("A & B", bodies.first().getJSONArray("text").getString(0))
        account = Account("dummy", pro = true)
        for ((language, code) in mapOf("en" to "EN-US", "ja" to "JA", "ko" to "KO", "zh-TW" to "ZH-HANT")) {
            engine.translate("text", "en-US", language)
            assertEquals(code, bodies.last().getString("target_lang"))
            assertEquals("EN", bodies.last().getString("source_lang"))
        }
        assertTrue(sent.all { bytes -> bytes.all { it == 0.toByte() } })
    }

    @Test fun invalidInputAndMissingAccountsSendNothingAndErrorsNeverFallBack() = runBlocking {
        var account: Account? = null
        var calls = 0
        val engine = DeepLTranslation({ account }, ProviderHttp { _, _, _, _ ->
            calls++
            JSONObject("""{"translations":[{"text":"   "}]}""")
        })
        assertTrue(runCatching { engine.translate("text", null, "zh") }.isFailure)
        account = Account("fixture")
        assertTrue(runCatching { engine.translate("text", null, "n/a") }.isFailure)
        assertTrue(runCatching { engine.translate("", null, "ja") }.isFailure)
        assertEquals(0, calls)
        assertTrue(runCatching { engine.translate("text", null, "zh") }.isFailure)
        assertEquals(1, calls)
    }

    @Test fun missingTargetsCannotBeEnabledByPassingARegion() = runBlocking {
        var accessed = false
        val engine = DeepLTranslation({ accessed = true; null }, targets = mapOf("ja" to "JA"))
        for (language in listOf("en", "en-US", "zh-HK", "ko-KR")) {
            assertTrue(runCatching { engine.translate("text", null, language) }.isFailure)
        }
        assertFalse(accessed)
    }

    @Test fun cancellationWipesPendingPayload() = runBlocking {
        val account = Account("dummy")
        lateinit var bytes: ByteArray
        val engine = DeepLTranslation({ account }, ProviderHttp { _, payload, _, _ ->
            bytes = payload
            awaitCancellation()
        })
        val job = launch(start = CoroutineStart.UNDISPATCHED) { engine.translate("text", null, "ja") }
        job.cancelAndJoin()
        assertTrue(bytes.all { it == 0.toByte() })
    }
}
