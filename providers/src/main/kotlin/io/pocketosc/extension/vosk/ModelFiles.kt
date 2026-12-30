package io.pocketosc.extension.vosk

import io.pocketosc.extension.offline.ModelPack
import java.io.File
import java.util.zip.ZipInputStream

internal enum class Pack(override val language: String, override val folder: String, override val size: Long, override val sha256: String) : ModelPack {
    CHINESE("zh-CN", "vosk-model-small-cn-0.22", 43_898_754,
        "3af8b0e7e0f835ae9d414ce5df580237a3cfb08d586c9fbbb0f7ff29ad5b14ba"),
    ENGLISH("en-US", "vosk-model-small-en-us-0.15", 41_205_931,
        "30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498");

    override val url get() = "https://alphacephei.com/vosk/models/$folder.zip"

    override fun complete(folder: File) = listOf(
        "am/final.mdl", "conf/model.conf", "conf/mfcc.conf", "graph/HCLr.fst", "graph/Gr.fst",
        "graph/phones/word_boundary.int", "ivector/final.ie",
    ).all { folder.resolve(it).length() > 0 }

    override fun extract(archive: File, destination: File, checkActive: () -> Unit) {
        val prefix = folder
        val chunk = ByteArray(64 * 1024)
        var count = 0
        var size = 0L
        ZipInputStream(archive.inputStream().buffered()).use { zip ->
            while (true) {
                checkActive()
                val entry = zip.nextEntry ?: break
                require(++count <= 128 && entry.name.startsWith("$prefix/"))
                val path = entry.name.removePrefix("$prefix/")
                if (path.isEmpty() && entry.isDirectory) continue
                require(path.length <= 256 && path.trimEnd('/').split('/').all {
                    it.isNotEmpty() && it != "." && it != ".." && '\\' !in it
                })
                if (entry.isDirectory) continue
                val output = destination.resolve(path)
                require(!output.exists())
                output.parentFile!!.mkdirs()
                output.outputStream().buffered().use { stream ->
                    while (true) {
                        checkActive()
                        val n = zip.read(chunk)
                        if (n == -1) break
                        require(n > 0 && n <= 100 * 1024 * 1024 - size)
                        size += n
                        stream.write(chunk, 0, n)
                    }
                }
            }
        }
    }
}
