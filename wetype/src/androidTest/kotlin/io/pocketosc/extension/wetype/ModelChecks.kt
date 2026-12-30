package io.pocketosc.extension.wetype

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import io.pocketosc.extension.offline.LocalModels
import io.pocketosc.extension.runtime.AudioInput
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

/** Isolated APK only. Supply a synthetic Mandarin fixture and, for offline import, the pinned archive. */
class ModelChecks : Instrumentation() {
    private var phase = "import"

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        phase = arguments?.getString("phase") ?: phase
        start()
    }

    override fun onStart() {
        val report = Bundle()
        val result = try {
            check(targetContext.packageName == "io.pocketosc.extension.wetype.check")
            runBlocking {
                val engine = OfflineEngine.get(targetContext)
                require(phase in setOf("import", "download", "recognize", "delete"))
                if (engine.ready().selected != null && phase != "recognize") {
                    engine.delete(Mandarin)
                    check(engine.ready().installed.isEmpty())
                    check(!targetContext.noBackupFilesDir.resolve("models/" + Mandarin.folder).exists())
                }
                if (phase != "delete") {
                    if (phase == "import") {
                        val archive = targetContext.cacheDir.resolve("ime_asr_decoder_model.apk")
                        engine.install(Mandarin) { archive.inputStream() }
                    } else if (phase == "download") engine.install(Mandarin)
                    val state = engine.ready()
                    check(!state.failed && state.selected == Mandarin) { "Model unavailable after $phase" }
                    withTimeout(45_000) { recognize(engine, report) }
                }
            }
            report.putString("result", "PASS")
            Activity.RESULT_OK
        } catch (failure: Throwable) {
            report.putString("failure", failure.stackTraceToString().take(1800))
            Activity.RESULT_CANCELED
        }
        finish(result, report)
    }

    private suspend fun LocalModels.ready() = withTimeout(180_000) { state.first { !it.busy } }

    private suspend fun recognize(engine: LocalModels, report: Bundle) = coroutineScope {
        val sample = targetContext.cacheDir.resolve("mandarin.pcm")
        require(sample.length() in 32_000L..320_000L && sample.length() % 2 == 0L)
        val pcm = sample.readBytes()
        try {
            val started = CompletableDeferred<Unit>()
            val cancelled = launch {
                engine.recognize(AudioInput { consume ->
                    consume(pcm.copyOf(640))
                    started.complete(Unit)
                    awaitCancellation()
                }, "zh-CN") {}
            }
            started.await()
            cancelled.cancelAndJoin()
            check(cancelled.isCancelled)
            var previews = 0
            val text = engine.recognize(AudioInput { consume ->
                for (offset in pcm.indices step 640) {
                    consume(pcm.copyOfRange(offset, minOf(pcm.size, offset + 640)))
                    delay(20)
                }
            }, "auto") { if (it.isNotBlank()) previews++ }
            report.putString("synthetic", text)
            report.putInt("previews", previews)
            check("你好" in text && "语音识别" in text && previews > 0)
        } finally {
            pcm.fill(0)
        }
    }
}
