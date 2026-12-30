package io.pocketosc.extension.vosk

import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.security.MessageDigest
import java.util.zip.ZipInputStream

internal enum class Pack(val language: String, val folder: String, val size: Long, val sha256: String) {
    CHINESE("zh-CN", "vosk-model-small-cn-0.22", 43_898_754,
        "3af8b0e7e0f835ae9d414ce5df580237a3cfb08d586c9fbbb0f7ff29ad5b14ba"),
    ENGLISH("en-US", "vosk-model-small-en-us-0.15", 41_205_931,
        "30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498");

    val url get() = "https://alphacephei.com/vosk/models/$folder.zip"
}

/** Never expose a partial or unverified model, even after cancellation or a process restart. */
internal class ModelFiles(private val root: File) {
    private val staging = root.resolve(".incoming")
    private val choice = root.resolve(".selected")
    fun directory(pack: Pack) = root.resolve(pack.folder)
    fun installed(pack: Pack) = complete(directory(pack))

    private fun complete(folder: File) = listOf(
        "am/final.mdl", "conf/model.conf", "conf/mfcc.conf", "graph/HCLr.fst", "graph/Gr.fst",
        "graph/phones/word_boundary.int", "ivector/final.ie",
    ).all { folder.resolve(it).length() > 0 }

    fun selected(): Pack? {
        val primary = if (choice.isFile) choice.readText() else null
        return Pack.entries.find { it.folder == primary && installed(it) } ?: Pack.entries.find(::installed)
    }

    fun select(pack: Pack) {
        require(installed(pack))
        val next = root.resolve(".selection.tmp")
        next.writeText(pack.folder)
        Files.move(next.toPath(), choice.toPath(), ATOMIC_MOVE)
    }

    fun remove(pack: Pack) {
        check(directory(pack).deleteRecursively())
        if (choice.isFile && choice.readText() == pack.folder) check(choice.delete())
    }

    fun clearStaging() = staging.deleteRecursively()

    fun install(pack: Pack, input: InputStream, length: Long, checkActive: () -> Unit, progress: (Int) -> Unit) {
        require(length == -1L || length == pack.size)
        check(clearStaging() && staging.mkdirs())
        try {
            val archive = staging.resolve("model.zip")
            val chunk = ByteArray(64 * 1024)
            val digest = MessageDigest.getInstance("SHA-256")
            var received = 0L
            archive.outputStream().buffered().use { output ->
                while (true) {
                    checkActive()
                    val count = input.read(chunk)
                    if (count == -1) break
                    require(count > 0 && count <= pack.size - received)
                    received += count
                    digest.update(chunk, 0, count)
                    output.write(chunk, 0, count)
                    progress((received * 100 / pack.size).toInt())
                }
            }
            require(received == pack.size && digest.digest().toHexString() == pack.sha256)
            val extracted = staging.resolve("extracted")
            check(extracted.mkdir())
            extract(pack.folder, archive, extracted, checkActive)
            check(complete(extracted))
            checkActive()
            val destination = directory(pack)
            check(!installed(pack) && destination.deleteRecursively())
            Files.move(extracted.toPath(), destination.toPath(), ATOMIC_MOVE)
        } finally {
            clearStaging()
        }
    }

    internal fun extract(prefix: String, archive: File, destination: File, checkActive: () -> Unit) {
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
