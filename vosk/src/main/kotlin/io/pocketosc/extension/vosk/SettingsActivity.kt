package io.pocketosc.extension.vosk

import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import io.pocketosc.extension.runtime.SetupActivity
import kotlinx.coroutines.launch

class SettingsActivity : SetupActivity() {
    private val engine by lazy { OfflineEngine.get(this) }
    private val rows = mutableMapOf<Pack, Row>()

    private data class Row(val status: TextView, val primary: Button, val delete: Button)

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        label(getText(R.string.intro))
        val status = label("")
        for (pack in Pack.entries) {
            label(getText(if (pack == Pack.CHINESE) R.string.chinese else R.string.english), 20f)
            rows[pack] = Row(label(""), action(R.string.download) {
                val state = engine.state.value
                when {
                    state.downloading == pack -> engine.cancelDownload()
                    pack in state.installed -> engine.choose(pack)
                    else -> engine.download(pack)
                }
            }, action(R.string.remove) { engine.delete(pack) })
        }
        label(getText(R.string.license), 14f)
        scope.launch {
            engine.state.collect { state ->
                status.text = when {
                    state.failed -> getText(R.string.failed)
                    state.busy && state.downloading == null -> getText(R.string.working)
                    else -> ""
                }
                status.visibility = if (status.text.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE
                for ((pack, row) in rows) {
                    val active = pack == state.selected
                    val available = pack in state.installed
                    val loading = pack == state.downloading
                    row.status.text = when {
                        loading && state.progress == 100 -> getText(R.string.verifying)
                        loading -> getString(R.string.progress, state.progress)
                        active -> getText(R.string.selected)
                        available -> getText(R.string.ready)
                        else -> getString(R.string.size, (pack.size + 524_288L) / 1_048_576L)
                    }
                    row.primary.setText(when {
                        loading -> R.string.cancel
                        available -> R.string.choose
                        else -> R.string.download
                    })
                    row.primary.isEnabled = loading || (!active && !state.busy)
                    row.primary.visibility = if (active) android.view.View.GONE else android.view.View.VISIBLE
                    row.delete.visibility = if (available) android.view.View.VISIBLE else android.view.View.GONE
                    row.delete.isEnabled = !state.busy
                }
            }
        }
    }
}
