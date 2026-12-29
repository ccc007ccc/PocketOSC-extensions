package io.pocketosc.extension.runtime

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import io.pocketosc.extensions.ExtensionServiceProtocol.*
import kotlinx.coroutines.*

/** Messenger callbacks own only the request table. Model and network calls run on IO workers. */
abstract class EngineService : Service() {
    protected abstract val extensionId: String
    protected open val speech: SpeechEngine? = null
    protected open val translation: TextEngine? = null

    private val main = Handler(Looper.getMainLooper())
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val active = mutableMapOf<Key, Call>()
    private val messenger = Messenger(Handler(Looper.getMainLooper()) { message ->
        try {
            receive(message)
        } catch (_: RuntimeException) {
            // Ignore invalid parcels. A client cannot terminate the service process.
        }
        true
    })

    private data class Key(val uid: Int, val id: Long)

    private inner class Call(val key: Key, val target: Messenger, val audio: AudioPipe?) {
        var task: Job? = null
        val death = IBinder.DeathRecipient { main.post { close() } }

        fun close() {
            if (active[key] !== this) return
            active.remove(key)
            audio?.cancel()
            task?.cancel()
            runCatching { target.binder.unlinkToDeath(death, 0) }
        }

        fun send(type: Int, text: String = "", language: String? = null) {
            require(text.length <= MAX_TEXT)
            val data = Bundle().apply {
                putLong(EXTRA_REQUEST_ID, key.id)
                putInt(EXTRA_API_VERSION, API_VERSION)
                putString(EXTRA_EXTENSION_ID, extensionId)
                if (type == EVENT_ERROR) {
                    putString("code", "unavailable")
                    putString("message", "Check the extension configuration")
                } else {
                    putString("text", text)
                    if (language != null) putString(if (type == EVENT_TRANSLATION_RESULT) "targetLanguage" else "language", language)
                }
            }
            target.send(Message.obtain(null, type).apply { this.data = data })
        }

        fun reject() {
            runCatching { send(EVENT_ERROR) }
            close()
        }
    }

    private fun receive(message: Message) {
        val target = message.replyTo ?: return
        val data = message.data
        val key = Key(message.sendingUid, data.getLong(EXTRA_REQUEST_ID, -1))
        if (key.id <= 0 || data.getInt(EXTRA_API_VERSION, -1) != API_VERSION ||
            data.getString(EXTRA_EXTENSION_ID) != extensionId) return
        val current = active[key]
        if (current != null) {
            if (current.target.binder != target.binder) return
            try {
                when (message.what) {
                    PUSH_AUDIO -> {
                        require(data.getInt("sampleRateHz") == 16000 && data.getInt("channels") == 1)
                        checkNotNull(current.audio).append(requireNotNull(data.getByteArray("pcm16le")))
                    }
                    FINISH_RECOGNITION -> checkNotNull(current.audio).finish()
                    CANCEL_REQUEST -> current.close()
                    else -> current.reject()
                }
            } catch (_: RuntimeException) {
                current.reject()
            }
            return
        }
        if (message.what != OPEN_RECOGNITION && message.what != TRANSLATE) return
        if (!packageManager.acceptHost(key.uid)) return
        val audio = if (message.what == OPEN_RECOGNITION) AudioPipe() else null
        val call = Call(key, target, audio)
        if (active.size >= 4) return call.reject()
        try {
            target.binder.linkToDeath(call.death, 0)
        } catch (_: RemoteException) {
            return
        }
        active[key] = call
        call.task = worker.launch {
            try {
                withTimeout(30_000L) {
                    withContext(Dispatchers.IO) {
                        if (audio != null) {
                            val recognizer = checkNotNull(speech)
                            val requested = data.getString("language")?.also { require(it.length <= 64) }
                            val language = recognizer.resolveLanguage(requested)
                            val result = recognizer.recognize(audio, language) { draft ->
                                ensureActive()
                                call.send(EVENT_PARTIAL, draft, language)
                            }
                            ensureActive()
                            call.send(EVENT_FINAL, result, language)
                        } else {
                            val text = requireNotNull(data.getString("text"))
                            val source = data.getString("sourceLanguage")
                            val destination = requireNotNull(data.getString("targetLanguage"))
                            require(text.length in 1..MAX_TEXT && destination.length in 1..64 && (source?.length ?: 0) <= 64)
                            val result = checkNotNull(translation).translate(text, source, destination)
                            ensureActive()
                            require(result.isNotBlank())
                            call.send(EVENT_TRANSLATION_RESULT, result, destination)
                        }
                    }
                }
            } catch (_: TimeoutCancellationException) {
                call.reject()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                call.reject()
            } catch (_: LinkageError) {
                call.reject()
            } finally {
                call.close()
            }
        }
    }

    override fun onBind(intent: Intent): IBinder? = if (intent.action == ACTION_BIND) messenger.binder else null

    override fun onUnbind(intent: Intent): Boolean {
        active.values.toList().forEach { it.close() }
        return false
    }

    override fun onDestroy() {
        active.values.toList().forEach { it.close() }
        worker.cancel()
        super.onDestroy()
    }

    private companion object {
        const val MAX_TEXT = 16_384
    }
}
