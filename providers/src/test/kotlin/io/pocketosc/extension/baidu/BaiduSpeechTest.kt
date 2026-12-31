package io.pocketosc.extension.baidu

import io.pocketosc.extension.cloud.*
import io.pocketosc.extension.runtime.AudioInput
import java.util.Base64
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BaiduSpeechTest {
    private val audio = AudioInput { consume ->
        consume(byteArrayOf(1, 2))
        consume(byteArrayOf(3, 4))
    }
    private val auth = """{"scope":"foo audio_voice_assistant_get","access_token":"token","expires_in":3600}"""
    private val ok = """{"err_no":0,"result":["你好","other"]}"""

    @Test fun oneMandarinRequestAfterFinishAndShortLivedTokensAreScopedToTheAccount() = runBlocking {
        val calls = mutableListOf<String>()
        var time = 0L
        var account = Account("user+key", "secret&")
        val sent = mutableListOf<ByteArray>()
        val client = ProviderHttp { url, data, type, authorization ->
            calls += url
            sent += data
            assertNull(authorization)
            if (type == FORM_TYPE) {
                assertEquals("https://aip.baidubce.com/oauth/2.0/token", url)
                assertEquals("grant_type=client_credentials&client_id=user%2Bkey&client_secret=secret%26",
                    data.decodeToString())
                JSONObject(auth)
            } else {
                assertEquals(JSON_TYPE, type)
                assertEquals("https://vop.baidu.com/server_api", url)
                val json = JSONObject(data.decodeToString())
                assertEquals("pcm", json.getString("format"))
                assertEquals("token", json.getString("token"))
                assertEquals(1537, json.getInt("dev_pid"))
                assertEquals(16_000, json.getInt("rate"))
                assertEquals(1, json.getInt("channel"))
                assertEquals(account.id, json.getString("cuid"))
                assertEquals(4, json.getInt("len"))
                assertArrayEquals(byteArrayOf(1, 2, 3, 4), Base64.getDecoder().decode(json.getString("speech")))
                JSONObject(ok)
            }
        }
        val engine = BaiduSpeech({ account }, client) { time }
        assertEquals("zh-CN", engine.resolveLanguage(null))
        repeat(2) {
            assertEquals("你好", engine.recognize(audio, null) { fail("no synthetic partials") })
        }
        assertEquals(3, calls.size)
        time += 3_600_000L
        engine.recognize(audio, "zh") {}
        account = Account("user+key", "secret&")
        engine.recognize(audio, "zh-CN") {}
        assertEquals(7, calls.size)
        assertTrue(sent.all { bytes -> bytes.all { it == 0.toByte() } })
    }

    @Test fun noAudioLeavesTheDeviceWithoutPermissionOrAfterCancellation() = runBlocking {
        var authCalls = 0
        val account = Account("user", "secret")
        val denied = ProviderHttp { _, _, type, _ ->
            assertEquals(FORM_TYPE, type)
            authCalls++
            JSONObject("""{"access_token":"token","scope":"other"}""")
        }
        val guest = BaiduSpeech({ null }, denied)
        assertTrue(runCatching { guest.recognize(audio, "zh") {} }.isFailure)
        val engine = BaiduSpeech({ account }, denied)
        assertTrue(runCatching { engine.recognize(audio, "ja") {} }.isFailure)
        val oversized = AudioInput { consume -> repeat(801) { consume(ByteArray(640)) } }
        assertTrue(runCatching { engine.recognize(oversized, null) {} }.isFailure)
        val waiting = AudioInput { consume -> consume(byteArrayOf(1, 2)); awaitCancellation() }
        val work = launch(start = CoroutineStart.UNDISPATCHED) { engine.recognize(waiting, null) {} }
        work.cancelAndJoin()
        assertEquals(0, authCalls)
        assertTrue(runCatching { engine.recognize(audio, "zh") {} }.isFailure)
        assertEquals(1, authCalls)
    }

    @Test fun discardOnlyTheRejectedClipAndRecognizeTheNextOneWithoutRetrying() = runBlocking {
        val account = Account("key", "secret")
        val replies = listOf(
            """{"err_no":3301,"result":["unreliable"]}""",
            """{"err_no":3314}""",
            """{"err_no":0,"result":["  "]}""",
            ok,
        )
        var requests = 0
        var tokens = 0
        val engine = BaiduSpeech({ account }, ProviderHttp { _, _, type, _ ->
            if (type == FORM_TYPE) { tokens++; JSONObject(auth) }
            else JSONObject(replies[requests++])
        })
        for (expected in listOf("", "", "", "你好")) {
            assertEquals(expected, engine.recognize(audio, "zh") { fail("No partials") })
        }
        assertEquals(4, requests)
        assertEquals(1, tokens)
    }

    @Test fun badParametersQuotaAndMalformedResponsesRemainErrors() = runBlocking {
        val account = Account("key", "secret")
        val problems = listOf(3300, 3303, 3304, 3305, 3308, 3309, 3312, 3316).map {
            """{"err_no":$it,"result":["unreliable"]}"""
        } + listOf("""{"err_no":0}""", """{"err_no":0,"result":[]}""", """{"err_no":"3301"}""")
        for (problem in problems) {
            var requests = 0
            val engine = BaiduSpeech({ account }, ProviderHttp { _, _, type, _ ->
                if (type == FORM_TYPE) JSONObject(auth) else { requests++; JSONObject(problem) }
            })
            assertTrue(runCatching { engine.recognize(audio, null) {} }.isFailure)
            assertEquals(1, requests)
        }
    }

    @Test fun interruptedRequestsAndProviderErrorsCannotBecomeFinalTextOrTriggerRetries() = runBlocking {
        val account = Account("key", "secret")
        var calls = 0
        val engine = BaiduSpeech({ account }, ProviderHttp { _, _, type, _ ->
            calls++
            if (type == FORM_TYPE) JSONObject(auth)
            else JSONObject("""{"err_no":3302,"result":["unreliable"]}""")
        })
        repeat(2) {
            assertTrue(runCatching { engine.recognize(audio, null) {} }.isFailure)
            assertEquals((it + 1) * 2, calls)
        }
        val cancelled = BaiduSpeech({ account }, ProviderHttp { _, _, _, _ -> throw CancellationException() })
        assertTrue(runCatching { cancelled.recognize(audio, null) {} }.exceptionOrNull() is CancellationException)
    }
}
