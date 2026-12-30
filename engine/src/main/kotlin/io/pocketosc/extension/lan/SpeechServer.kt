package io.pocketosc.extension.lan

import io.pocketosc.extension.runtime.AudioPipe
import io.pocketosc.extension.runtime.SpeechEngine
import io.pocketosc.extensions.ExtensionServiceProtocol.*
import io.pocketosc.extensions.LanExtensionWire as Wire
import java.io.*
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlinx.coroutines.*

/** One TCP connection per request. Closing the listener also interrupts blocked reads and writes. */
class SpeechServer(
    private val id: String,
    private val engine: SpeechEngine,
    private val address: Inet4Address,
    private val prefix: Int,
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val clients = mutableSetOf<Socket>()
    private val listener = ServerSocket()
    val port get() = listener.localPort

    fun start(onFailure: () -> Unit) {
        require(prefix in 1..32 && (address.isLoopbackAddress || address.isSiteLocalAddress))
        listener.bind(InetSocketAddress(address, 0), MAX_CLIENTS)
        scope.launch {
            try {
                while (isActive) {
                    val socket = listener.accept()
                    val accepted = synchronized(clients) {
                        isActive && clients.size < MAX_CLIENTS && sameLan(socket.inetAddress as? Inet4Address) &&
                            clients.add(socket)
                    }
                    if (!accepted) {
                        socket.close()
                        continue
                    }
                    launch { handle(socket) }.invokeOnCompletion {
                        synchronized(clients) { clients.remove(socket) }
                        runCatching { socket.close() }
                    }
                }
            } catch (_: IOException) {
                if (isActive) onFailure()
            }
        }
    }

    private fun sameLan(peer: Inet4Address?): Boolean {
        if (peer == null || peer.isLoopbackAddress != address.isLoopbackAddress) return false
        if (!peer.isLoopbackAddress && !peer.isSiteLocalAddress) return false
        val a = address.address
        val b = peer.address
        return a.indices.all { index ->
            val bits = (prefix - index * 8).coerceIn(0, 8)
            val mask = (0xff shl (8 - bits)) and 0xff
            (a[index].toInt() xor b[index].toInt()) and mask == 0
        }
    }

    override fun close() {
        scope.cancel()
        runCatching { listener.close() }
        val sockets = synchronized(clients) { clients.toList() }
        for (client in sockets) runCatching { client.close() }
    }

    private suspend fun handle(socket: Socket) = coroutineScope {
        // An absolute deadline covers a slow sender and a peer that stops reading responses.
        val timer = launch {
            delay(30_000)
            runCatching { socket.close() }
        }
        val audio = AudioPipe()
        var work: Job? = null
        try {
            socket.tcpNoDelay = true
            socket.soTimeout = 6_000
            val input = DataInputStream(socket.getInputStream().buffered())
            val output = DataOutputStream(socket.getOutputStream())
            val handshake = Wire.readHandshake(input)
            require(handshake.apiVersion() == API_VERSION && handshake.extensionId() == id)
            val first = Wire.read(input)
            require(first.type() == OPEN_RECOGNITION)
            val options = DataInputStream(first.payload().inputStream())
            val language = Wire.readNullableString(options, 64)
            val count = options.readInt()
            require(count in 0..64)
            repeat(count) { Wire.readString(options, 1024) }
            require(options.available() == 0)
            work = launch {
                try {
                    val result = engine.recognize(audio, language) { draft ->
                        ensureActive()
                        output.transcript(EVENT_PARTIAL, draft)
                    }
                    ensureActive()
                    output.transcript(EVENT_FINAL, result)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    output.unavailable()
                } catch (_: LinkageError) {
                    output.unavailable()
                } finally {
                    runCatching { socket.close() }
                }
            }
            while (isActive) {
                val frame = Wire.read(input)
                when (frame.type()) {
                    PUSH_AUDIO -> audio.append(frame.payload())
                    FINISH_RECOGNITION -> {
                        require(frame.payload().isEmpty())
                        socket.soTimeout = 30_000
                        audio.finish()
                        // Keep watching for a disconnect or cancellation during inference.
                    }
                    CANCEL_RECOGNITION -> break
                    else -> throw IOException("Unexpected extension request")
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // A disconnected or malformed stream ends only this request.
        } finally {
            work?.cancel()
            audio.cancel()
            timer.cancel()
            runCatching { socket.close() }
        }
    }

    private fun DataOutputStream.transcript(event: Int, text: String) {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use {
            Wire.writeString(it, text, 16_384)
            it.writeBoolean(false)
        }
        Wire.write(this, event, bytes.toByteArray())
    }

    private fun DataOutputStream.unavailable() {
        runCatching {
            val bytes = ByteArrayOutputStream()
            DataOutputStream(bytes).use {
                Wire.writeString(it, "unavailable", 128)
                Wire.writeString(it, "Recognition unavailable", 2048)
            }
            Wire.write(this, EVENT_ERROR, bytes.toByteArray())
        }
    }

    private companion object {
        const val MAX_CLIENTS = 4
    }
}
