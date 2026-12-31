package io.pocketosc.extension.baidu

import io.pocketosc.extension.cloud.*
import io.pocketosc.extension.runtime.AudioInput
import io.pocketosc.extension.runtime.SpeechEngine
import java.net.URLEncoder
import java.util.Base64
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/** Baidu short speech REST API returns a final only. No network activity before the host ends the segment. */
internal class BaiduSpeech(
    private val accounts: AccountSource,
    private val http: ProviderHttp = SecureHttp,
    private val devPid: Int = 1537,
    private val now: () -> Long = { System.nanoTime() / 1_000_000L },
) : SpeechEngine {
    private class Token(val owner: String, val value: String, val expires: Long)
    private val lock = Mutex()
    @Volatile private var cached: Token? = null

    fun invalidate() { cached = null }

    override fun resolveLanguage(requested: String?): String {
        require(requested.isNullOrBlank() || requested == "auto" || requested == "und" ||
            requested.substringBefore('-').equals("zh", true))
        return "zh-CN"
    }

    override suspend fun recognize(audio: AudioInput, language: String?, partial: (String) -> Unit): String {
        resolveLanguage(language)
        val pcm = ByteArray(16 * 32_000)
        try {
            var size = 0
            audio.read { frame ->
                require(frame.size in 2..640 && frame.size % 2 == 0 && frame.size <= pcm.size - size)
                frame.copyInto(pcm, size)
                size += frame.size
            }
            require(size > 0)
            currentCoroutineContext().ensureActive()
            val account = checkNotNull(accounts.current())
            require(account.secret.isNotEmpty())
            val token = token(account)
            currentCoroutineContext().ensureActive()
            check(accounts.current()?.id == account.id)
            val segment = pcm.copyOf(size)
            val encoded = try { Base64.getEncoder().encodeToString(segment) } finally { segment.fill(0) }
            val body = JSONObject()
                .put("format", "pcm").put("rate", 16_000).put("channel", 1).put("dev_pid", devPid)
                .put("cuid", account.id).put("token", token.value).put("len", size).put("speech", encoded)
            val response = http.postJson("https://vop.baidu.com/server_api", body)
            val code = response.opt("err_no") as? Int ?: error("Missing result code")
            // Short speech REST only. A poor-quality or too-short clip yields an empty final.
            // https://cloud.baidu.com/doc/SPEECH/s/Zlbxew2qk
            if (code == 3301 || code == 3314) return ""
            if (code == 3302 && cached === token) invalidate()
            check(code == 0)
            return (response.getJSONArray("result").opt(0) as? String)?.trim()
                ?.takeIf { it.length <= 16_384 } ?: error("Missing transcript")
        } finally {
            pcm.fill(0)
        }
    }

    private suspend fun token(account: Account): Token = lock.withLock {
        cached?.takeIf { it.owner == account.id && it.expires > now() }?.let { return it }
        invalidate()
        fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
        val form = ("grant_type=client_credentials&client_id=" + encode(account.key) +
            "&client_secret=" + encode(account.secret)).encodeToByteArray()
        val auth = try {
            http.post("https://aip.baidubce.com/oauth/2.0/token", form, FORM_TYPE, null)
        } finally {
            form.fill(0)
        }
        val access = auth.opt("access_token") as? String ?: error("Authorization failed")
        val scope = auth.opt("scope") as? String ?: error("Missing service scope")
        require("audio_voice_assistant_get" in scope.split(' '))
        require(access.length in 1..4096 && access.all { it in '!'..'~' })
        val seconds = (auth.opt("expires_in") as? Number)?.toLong()?.coerceIn(0, 86_400) ?: 0
        Token(account.id, access, now() + (seconds - 60).coerceAtLeast(0) * 1000).also { cached = it }
    }
}
