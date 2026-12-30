package io.pocketosc.extension.wetype

import io.pocketosc.extension.offline.ModelPack
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/** ModelFiles authenticates the complete outer archive before this extractor can run. */
internal object Mandarin : ModelPack {
    override val language = "zh-CN"
    override val folder = "wetype-20260710"
    override val size = 102_920_639L
    override val sha256 = "b3729fbe928b25740cc9cd781537175b1db4a445bd78bf464267c0c4633e0863"
    override val url = "https://download.z.weixin.qq.com/publish_words/v1/ime_asr_decoder_model/" +
        "20260710220526250_ime_asr_decoder_model.apk"

    private val payload = VoicePayload(listOf(
        Part("dict.decoder.utf8.txt", "dict.decoder.utf8.txt", 129_706L,
            "08a16004cfcf5b9f1668e055f3100de9b8a44f88541819def2bbd56bfd42f484"),
        Part("embed_140m_kld43wh_test_78000_1_merge_4.kv.conv1d.dyQu.onnx.xnet", "model.xnet", 135_646_496L,
            "0674250a848ce3eb91024b3c0a6eda61b91ea45b2c40e4900130995e89cb9033"),
    ))

    override fun complete(folder: File) = payload.complete(folder)
    fun verify(folder: File) = payload.verify(folder)

    override fun extract(archive: File, destination: File, checkActive: () -> Unit) {
        ZipFile(archive).use { outer ->
            val nested = outer.entries().asSequence().single { it.name == "ime_asr_decoder_model.zip" }
            require(nested.size == 102_913_462L)
            outer.getInputStream(nested).use { payload.extract(it, destination, checkActive) }
        }
    }
}

internal class Part(val entry: String, val filename: String, val size: Long, val sha256: String) {
    fun check(input: InputStream, output: OutputStream? = null, checkActive: () -> Unit = {}) {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var remaining = size
        while (true) {
            checkActive()
            val n = input.read(buffer)
            if (n == -1) break
            require(n > 0 && n <= remaining)
            digest.update(buffer, 0, n)
            output?.write(buffer, 0, n)
            remaining -= n
        }
        require(remaining == 0L && digest.digest().toHexString() == sha256)
    }
}

/** Only fixed output names can reach disk. Never install code or unpack extra files from the APK. */
internal class VoicePayload(private val parts: List<Part>) {
    fun complete(folder: File) = parts.all {
        val file = folder.resolve(it.filename)
        file.isFile && file.length() == it.size
    }

    fun verify(folder: File) {
        // The graph references only the verified external weights, relative to its own directory.
        require(folder.list()?.toSet()?.minus("graph.onnx") == parts.map { it.filename }.toSet())
        for (part in parts) folder.resolve(part.filename).inputStream().use { part.check(it) }
    }

    fun extract(source: InputStream, destination: File, checkActive: () -> Unit) {
        val found = mutableSetOf<String>()
        ZipInputStream(source.buffered()).use { zip ->
            while (true) {
                checkActive()
                val entry = zip.nextEntry ?: break
                val part = parts.singleOrNull { it.entry == entry.name } ?: continue
                require(!entry.isDirectory && found.add(part.entry))
                val output = destination.resolve(part.filename)
                require(output.createNewFile())
                output.outputStream().use { part.check(zip, it, checkActive) }
            }
        }
        require(found.size == parts.size)
    }
}
