package io.pocketosc.extension.vosk

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import io.pocketosc.extension.runtime.SetupActivity
import io.pocketosc.extension.lan.R as Lan
import io.pocketosc.extension.lan.ShareService
import io.pocketosc.extension.lan.ShareState
import kotlinx.coroutines.flow.combine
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
        label(getText(Lan.string.lan_share), 20f)
        label(getText(Lan.string.lan_warning))
        val shared = label("")
        val toggle = action(Lan.string.lan_start) {
            when (ShareService.status.value) {
                ShareState.ACTIVE, ShareState.STARTING -> ShareService.stop(this, Sharing::class.java)
                else -> requestSharing()
            }
        }
        backgroundSettings()
        label(getText(R.string.license), 14f)
        scope.launch {
            engine.state.combine(ShareService.status, ::Pair).collect { (state, sharing) ->
                val serving = sharing == ShareState.ACTIVE || sharing == ShareState.STARTING
                shared.setText(when (sharing) {
                    ShareState.ACTIVE -> Lan.string.lan_ready
                    ShareState.STARTING -> Lan.string.lan_starting
                    ShareState.FAILED -> Lan.string.lan_failed
                    ShareState.STOPPED -> Lan.string.lan_idle
                })
                toggle.setText(if (serving) Lan.string.lan_stop else Lan.string.lan_start)
                toggle.isEnabled = serving || (!state.busy && state.selected != null)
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
                    row.primary.isEnabled = loading || (!active && !state.busy && !serving)
                    row.primary.visibility = if (active) android.view.View.GONE else android.view.View.VISIBLE
                    row.delete.visibility = if (available) android.view.View.VISIBLE else android.view.View.GONE
                    row.delete.isEnabled = !state.busy && !serving
                }
            }
        }
    }

    private fun requestSharing() {
        val permissions = buildList {
            if (Build.VERSION.SDK_INT >= 37) add(Manifest.permission.ACCESS_LOCAL_NETWORK)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (permissions.isEmpty()) ShareService.start(this, Sharing::class.java)
        else requestPermissions(permissions.toTypedArray(), SHARE)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode != SHARE || results.isEmpty()) return
        if (Build.VERSION.SDK_INT >= 37 &&
            checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED) {
            android.widget.Toast.makeText(this, Lan.string.lan_failed, android.widget.Toast.LENGTH_LONG).show()
        } else if (engine.state.value.selected != null) ShareService.start(this, Sharing::class.java)
    }

    private companion object { const val SHARE = 1 }
}
