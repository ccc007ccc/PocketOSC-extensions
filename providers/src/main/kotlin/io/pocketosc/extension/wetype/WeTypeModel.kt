package io.pocketosc.extension.wetype

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import io.pocketosc.extension.offline.LoadedModel
import io.pocketosc.extension.runtime.AudioInput
import java.io.File
import java.nio.FloatBuffer
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class WeTypeModel(directory: File) : LoadedModel {
    private val env: OrtEnvironment
    private val session: OrtSession
    private val vocabulary: List<String>

    init {
        Mandarin.verify(directory)
        val graph = directory.resolve("graph.onnx")
        require(graph.isFile && graph.length() in 1..512_000L)
        require(MessageDigest.getInstance("SHA-256").digest(graph.readBytes()).toHexString() == GRAPH_DIGEST)
        vocabulary = directory.resolve("dict.decoder.utf8.txt").readLines().map { it.substringAfter(' ').substringBefore(' ') }
        require(vocabulary.size == 10502 && vocabulary.first() == "<BLANK>")
        env = OrtEnvironment.getEnvironment()
        env.setTelemetry(false)
        session = OrtSession.SessionOptions().use { config ->
            // Extended fusion changes the output of this per-row int8 model on Arm.
            config.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
            config.setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(1, 6))
            config.setMemoryPatternOptimization(false)
            config.setCPUArenaAllocator(false)
            config.addConfigEntry("session.intra_op.allow_spinning", "0")
            env.createSession(graph.absolutePath, config)
        }
    }

    override suspend fun recognize(audio: AudioInput, partial: (String) -> Unit): String {
        MandarinFeatures().use { features ->
            var previous = ""
            var next = 70
            var earliest = 0L
            audio.read { frame ->
                currentCoroutineContext().ensureActive()
                features.append(frame)
                val start = System.nanoTime()
                if (features.frames >= next && start >= earliest) {
                    val text = predict(features, true).trimEnd { it in PUNCTUATION }
                    currentCoroutineContext().ensureActive()
                    val end = System.nanoTime()
                    if (text.isNotBlank() && text != previous) {
                        partial(text)
                        previous = text
                    }
                    next = features.frames + 35
                    earliest = end + (end - start).coerceIn(100_000_000L, 750_000_000L)
                }
            }
            currentCoroutineContext().ensureActive()
            return if (features.frames < 10) "" else predict(features, false)
        }
    }

    private fun predict(features: MandarinFeatures, preview: Boolean): String {
        val values = features.input(preview)
        try {
            val shape = longArrayOf(1, 1, values.size / 40L, 40)
            OnnxTensor.createTensor(env, FloatBuffer.wrap(values), shape).use { input ->
                session.run(mapOf("mel" to input)).use { result ->
                    val ids = result[0].value as LongArray
                    return decodeTokens(vocabulary, ids)
                }
            }
        } finally { values.fill(0f) }
    }

    override fun close() = session.close()
}

const val GRAPH_DIGEST = "5dc5bbfcc0abc484dd0d435b0b758490723422ce39b9238de0e145e7bdf87e04"
private const val PUNCTUATION = "，。？！、,.?!"

internal fun decodeTokens(vocabulary: List<String>, ids: LongArray): String = buildString {
    var previous = -1L
    for (id in ids) {
        require(id >= 0 && id < vocabulary.size)
        if (previous == id) continue
        previous = id
        if (id == 0L) continue
        val token = vocabulary[id.toInt()]
        when {
            token == "<UNK>" -> continue
            token == "<SPACE>" -> append(' ')
            token.startsWith('|') && token.length > 1 -> {
                if (lastOrNull()?.let { it.code < 128 && it.isLetterOrDigit() } == true) append(' ')
                append(token, 1, token.length)
            }
            token.length == 1 && token.single() in PUNCTUATION -> {
                if (isNotEmpty()) {
                    if (last() in PUNCTUATION) deleteCharAt(lastIndex)
                    append(token)
                }
            }
            else -> append(token)
        }
    }
}.trim()
