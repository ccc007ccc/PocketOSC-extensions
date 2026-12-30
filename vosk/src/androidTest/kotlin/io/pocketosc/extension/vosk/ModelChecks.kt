package io.pocketosc.extension.vosk

import io.pocketosc.extension.offline.ModelFiles
import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import io.pocketosc.extension.runtime.AudioInput
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Offline device fixture. The caller supplies the two pinned upstream ZIPs in the debug cache. */
class ModelChecks : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val report = Bundle()
        val result = try {
            check(targetContext.packageName == "io.pocketosc.extension.vosk.check")
            val files = ModelFiles(targetContext.noBackupFilesDir.resolve("models"), Pack.entries)
            for (pack in Pack.entries) {
                val archive = File(targetContext.cacheDir, pack.folder + ".zip")
                if (!files.installed(pack)) archive.inputStream().use { input ->
                    files.install(pack, input, archive.length(), {}, {})
                }
                check(files.installed(pack))
                files.select(pack)
                check(files.selected() == pack)
            }
            runBlocking {
                withTimeout(45_000L) {
                    val engine = OfflineEngine.get(targetContext)
                    check(engine.state.first { !it.busy }.selected == Pack.ENGLISH)
                    for (pack in Pack.entries) {
                        val silence = AudioInput { consume -> repeat(12) { consume(ByteArray(640)) } }
                        check(engine.recognize(silence, pack.language) {}.isEmpty())
                    }
                    engine.delete(Pack.CHINESE)
                    check(engine.state.first { !it.busy }.installed == setOf(Pack.ENGLISH))
                    check(!files.installed(Pack.CHINESE))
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
}
