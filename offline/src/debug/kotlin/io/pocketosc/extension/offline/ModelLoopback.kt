package io.pocketosc.extension.offline

import android.content.Intent
import io.pocketosc.extension.lan.SharingForegroundService
import io.pocketosc.extension.lan.SpeechServer
import java.net.Inet4Address
import java.net.InetAddress
import kotlinx.coroutines.*

/** Android component check only. Never advertises or listens on a LAN interface. */
abstract class ModelLoopback : SharingForegroundService() {
    protected abstract val extensionId: String
    protected abstract val models: LocalModels
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val server by lazy {
        SpeechServer(extensionId, models,
            InetAddress.getByName("127.0.0.1") as Inet4Address, 8)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != "loopback") {
            stopSelf()
            return START_NOT_STICKY
        }
        promote()
        work.launch {
            val file = cacheDir.resolve("loopback")
            try {
                server.start { stopSelf() }
                file.writeText(server.port.toString())
                delay(45_000)
            } finally {
                file.delete()
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        work.cancel()
        server.close()
        super.onDestroy()
    }
}
