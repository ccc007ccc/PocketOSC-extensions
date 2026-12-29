package io.pocketosc.extension.lan

import io.pocketosc.extension.runtime.AudioInput
import io.pocketosc.extension.runtime.SpeechEngine
import io.pocketosc.extensions.ExtensionServiceProtocol.*
import io.pocketosc.extensions.LanExtensionWire as Wire
import java.io.*
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.*
import org.junit.Test

class SpeechServerTest {
    private val address = InetAddress.getByName("127.0.0.1") as Inet4Address
    private val id = "io.pocketosc.extension.test"
    private val pair = byteArrayOf(1, 2)

    private fun session(server: SpeechServer, block: (DataOutputStream, DataInputStream) -> Unit) {
        Socket(address, server.port).use { socket ->
            socket.soTimeout = 3_000
            val output = DataOutputStream(socket.getOutputStream())
            val input = DataInputStream(socket.getInputStream())
            Wire.writeHandshake(output, id, API_VERSION)
            Wire.write(output, OPEN_RECOGNITION, ByteArray(5))
            block(output, input)
        }
    }

    @Test fun orderedFramesCanPreviewBeforeFinishAndServeAgainAfterErrors() {
        val engine = object : SpeechEngine {
            override suspend fun recognize(audio: AudioInput, language: String?, partial: (String) -> Unit): String {
                var count = 0
                audio.read {
                    assertArrayEquals(pair, it)
                    if (++count == 1) partial("pre")
                }
                return "final$count"
            }
        }
        SpeechServer(id, engine, address, 8).use { server ->
            server.start { error("unexpected listener failure") }
            session(server) { output, input ->
                Wire.write(output, PUSH_AUDIO, byteArrayOf(1))
                assertEquals(-1, input.read())
            }
            repeat(2) {
                session(server) { output, input ->
                    Wire.write(output, PUSH_AUDIO, pair)
                    assertEquals(EVENT_PARTIAL, Wire.read(input).type())
                    Wire.write(output, PUSH_AUDIO, pair)
                    Wire.write(output, FINISH_RECOGNITION, byteArrayOf())
                    val result = Wire.read(input)
                    assertEquals(EVENT_FINAL, result.type())
                    val payload = DataInputStream(result.payload().inputStream())
                    assertEquals("final2", Wire.readString(payload, 128))
                    assertFalse(payload.readBoolean())
                    assertEquals(-1, input.read())
                }
            }
        }
    }

    @Test fun cancelAndPeerDisconnectBothStopWorkEvenAfterFinish() {
        for (cancel in listOf(true, false)) {
            val started = CountDownLatch(1)
            val stopped = CountDownLatch(1)
            val engine = object : SpeechEngine {
                override suspend fun recognize(audio: AudioInput, language: String?, partial: (String) -> Unit): String {
                    audio.read {}
                    started.countDown()
                    try { awaitCancellation() } finally { stopped.countDown() }
                }
            }
            SpeechServer(id, engine, address, 8).use { server ->
                server.start { error("unexpected listener failure") }
                session(server) { output, input ->
                    Wire.write(output, PUSH_AUDIO, pair)
                    Wire.write(output, FINISH_RECOGNITION, byteArrayOf())
                    assertTrue(started.await(3, TimeUnit.SECONDS))
                    if (cancel) {
                        Wire.write(output, CANCEL_RECOGNITION, byteArrayOf())
                        assertEquals(-1, input.read())
                    }
                }
                assertTrue(stopped.await(3, TimeUnit.SECONDS))
            }
        }
    }

    @Test fun stopInterruptsAnIdlePeer() {
        val never = object : SpeechEngine {
            override suspend fun recognize(audio: AudioInput, language: String?, partial: (String) -> Unit) =
                error("No request expected")
        }
        SpeechServer(id, never, address, 8).use { server ->
            server.start { error("unexpected listener failure") }
            Socket(address, server.port).use { peer ->
                peer.soTimeout = 2000
                server.close()
                try { assertEquals(-1, peer.getInputStream().read()) } catch (_: java.net.SocketException) {}
            }
        }
    }
}
