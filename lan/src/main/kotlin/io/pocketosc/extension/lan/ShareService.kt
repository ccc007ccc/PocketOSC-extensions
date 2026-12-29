package io.pocketosc.extension.lan

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.*
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import io.pocketosc.extension.runtime.SpeechEngine
import io.pocketosc.extensions.ExtensionServiceProtocol.API_VERSION
import java.net.Inet4Address
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ShareState { STOPPED, STARTING, ACTIVE, FAILED }

/** Runs only after an explicit user action. Never follows the device onto a new network. */
abstract class ShareService : SharingForegroundService() {
    protected abstract val engine: SpeechEngine
    protected abstract val extensionId: String
    protected abstract val version: String
    protected abstract val language: String?
    protected abstract val providerName: String

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val main = Handler(Looper.getMainLooper())
    private val connectivity by lazy { checkNotNull(getSystemService(ConnectivityManager::class.java)) }
    private val nsd by lazy { checkNotNull(getSystemService(NsdManager::class.java)) }
    private var link: Pair<Network, LinkAddress>? = null
    private var started = false
    private var closing = false
    private var server: SpeechServer? = null
    private var registered = false

    private val networks = object : ConnectivityManager.NetworkCallback() {
        override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) {
            if (closing) return
            val current = link
            if (current != null) {
                if (network == current.first && current.second !in properties.linkAddresses) finish(false)
                return
            }
            val local = properties.linkAddresses.firstOrNull {
                it.address is Inet4Address && it.address.isSiteLocalAddress && it.prefixLength in 1..32
            } ?: return
            link = network to local
            scope.launch {
                try {
                    val selected = checkNotNull(language)
                    val socket = SpeechServer(extensionId, engine, local.address as Inet4Address, local.prefixLength)
                    server = socket
                    val device = withContext(Dispatchers.IO) {
                        socket.start { main.post { finish(true) } }
                        instanceId()
                    }
                    if (!closing) advertise(network, socket.port, device, selected)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    finish(true)
                }
            }
        }

        override fun onLost(network: Network) {
            if (network == link?.first) finish(false)
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            if (network == link?.first && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) finish(false)
        }
    }

    private val registration = object : NsdManager.RegistrationListener {
        override fun onServiceRegistered(info: NsdServiceInfo) {
            main.post {
                if (closing) runCatching { nsd.unregisterService(this) }
                else state.value = ShareState.ACTIVE
            }
        }

        override fun onRegistrationFailed(info: NsdServiceInfo, code: Int) {
            main.post { finish(true) }
        }

        override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
        override fun onUnregistrationFailed(info: NsdServiceInfo, code: Int) = Unit
    }

    private fun instanceId(): String {
        val preferences = getSharedPreferences("lan", MODE_PRIVATE)
        return preferences.getString("instance", null) ?: UUID.randomUUID().toString().also {
            check(preferences.edit().putString("instance", it).commit())
        }
    }

    private fun advertise(link: Network, servicePort: Int, instance: String, selected: String) {
        val info = NsdServiceInfo().apply {
            serviceType = "_pocketosc-ext._tcp."
            serviceName = "PocketOSC-EXT-" + instance.take(12)
            port = servicePort
            if (Build.VERSION.SDK_INT >= 33) network = link
            setAttribute("id", extensionId)
            setAttribute("name", "$providerName · $selected · " + instance.take(4))
            setAttribute("version", version)
            setAttribute("api", API_VERSION.toString())
            setAttribute("caps", "speech_recognition")
            setAttribute("runtime", "offline,lan")
            setAttribute("langs", selected)
            setAttribute("device", instance)
        }
        nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, registration)
        registered = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when {
            intent?.action != START -> finish(false)
            !started && !closing -> try {
                started = true
                state.value = ShareState.STARTING
                promote()
                val request = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
                    .build()
                connectivity.registerNetworkCallback(request, networks, main)
                scope.launch {
                    delay(15_000)
                    if (state.value == ShareState.STARTING) finish(true)
                }
            } catch (_: Exception) {
                finish(true)
            }
        }
        return START_NOT_STICKY
    }

    private fun finish(failure: Boolean) {
        if (closing) return
        closing = true
        state.value = if (failure) ShareState.FAILED else ShareState.STOPPED
        scope.cancel()
        if (started) runCatching { connectivity.unregisterNetworkCallback(networks) }
        if (registered) runCatching { nsd.unregisterService(registration) }
        server?.close()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        finish(false)
        super.onDestroy()
    }

    companion object {
        private const val START = "share"
        private val state = MutableStateFlow(ShareState.STOPPED)
        val status = state.asStateFlow()

        fun start(context: Context, service: Class<out ShareService>) {
            state.value = ShareState.STARTING
            try {
                checkNotNull(context.startForegroundService(Intent(context, service).setAction(START)))
            } catch (_: Exception) {
                state.value = ShareState.FAILED
            }
        }

        fun stop(context: Context, service: Class<out ShareService>) {
            if (!context.stopService(Intent(context, service))) state.value = ShareState.STOPPED
        }
    }
}

abstract class SharingForegroundService : Service() {
    protected fun promote() {
        val manager = checkNotNull(getSystemService(NotificationManager::class.java))
        manager.createNotificationChannel(NotificationChannel(CHANNEL, getText(R.string.lan_share),
            NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 1, Intent(this, javaClass).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE)
        val home = PendingIntent.getActivity(this, 2, checkNotNull(packageManager.getLaunchIntentForPackage(packageName)),
            PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(applicationInfo.icon)
            .setContentIntent(home)
            .setOngoing(true)
            .setContentTitle(getText(R.string.lan_share))
            .setContentText(getText(R.string.lan_notice))
            .addAction(Notification.Action.Builder(null, getText(R.string.lan_stop), stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        else startForeground(1, notification)
    }

    override fun onBind(intent: Intent) = null

    protected companion object {
        const val CHANNEL = "model-sharing"
        const val STOP = "stop"
    }
}
