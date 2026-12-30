package io.pocketosc.extension.offline

import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.security.MessageDigest

/** Only application-defined packages are accepted. Input archives cannot set a path or a digest. */
interface ModelPack {
    val language: String
    val folder: String
    val size: Long
    val sha256: String
    val url: String
    fun complete(folder: File): Boolean
    fun extract(archive: File, destination: File, checkActive: () -> Unit)
}

/** Never expose a partial or unverified model, even after cancellation or a process restart. */
class ModelFiles(private val root: File, val packs: List<ModelPack>) {
    init {
        require(packs.isNotEmpty() && packs.map { it.folder }.distinct().size == packs.size)
        require(packs.all { it.folder.matches(Regex("[a-zA-Z0-9][a-zA-Z0-9._-]*")) && it.size > 0 })
    }
    private val staging = root.resolve(".incoming")
    private val choice = root.resolve(".selected")
    fun directory(pack: ModelPack): File {
        require(pack in packs)
        return root.resolve(pack.folder)
    }
    fun installed(pack: ModelPack) = pack.complete(directory(pack))

    fun selected(): ModelPack? {
        val primary = if (choice.isFile) choice.readText() else null
        return packs.find { it.folder == primary && installed(it) } ?: packs.find(::installed)
    }

    fun select(pack: ModelPack) {
        require(installed(pack))
        val next = root.resolve(".selection.tmp")
        next.writeText(pack.folder)
        Files.move(next.toPath(), choice.toPath(), ATOMIC_MOVE)
    }

    fun remove(pack: ModelPack) {
        check(directory(pack).deleteRecursively())
        if (choice.isFile && choice.readText() == pack.folder) check(choice.delete())
    }

    fun clearStaging() = staging.deleteRecursively()

    fun install(pack: ModelPack, input: InputStream, length: Long, checkActive: () -> Unit, progress: (Int) -> Unit) {
        require(pack in packs && (length == -1L || length == pack.size))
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
            pack.extract(archive, extracted, checkActive)
            check(pack.complete(extracted))
            checkActive()
            val destination = directory(pack)
            check(!installed(pack) && destination.deleteRecursively())
            Files.move(extracted.toPath(), destination.toPath(), ATOMIC_MOVE)
        } finally {
            clearStaging()
        }
    }
}
