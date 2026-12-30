package io.pocketosc.extension.cloud

import java.io.File
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Never a data class: a diagnostic string must not accidentally print account material. */
class Account(val key: String, val secret: String = "", val pro: Boolean = false,
              val id: String = UUID.randomUUID().toString()) {
    init {
        require(key.length in 1..1024 && secret.length <= 1024)
        require(key.all { it in '!'..'~' } && secret.all { it in '!'..'~' })
        require(id == UUID.fromString(id).toString())
    }

    internal fun encode(): ByteArray {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use {
            it.writeUTF(id)
            it.writeUTF(key)
            it.writeUTF(secret)
            it.writeBoolean(pro)
        }
        return buffer.toByteArray()
    }

    internal companion object {
        fun decode(bytes: ByteArray): Account = DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            val id = input.readUTF()
            Account(input.readUTF(), input.readUTF(), input.readBoolean(), id).also { require(input.read() == -1) }
        }
    }
}

fun interface AccountSource {
    suspend fun current(): Account?
}

/** Each extension owns a separate private directory, key alias and authenticated domain. */
class Accounts(private val directory: File, id: String) : AccountSource {
    init { require(id.length in 1..96 && id.matches(Regex("[a-z0-9]+(?:[._-][a-z0-9]+)*"))) }
    private val file = AtomicFile(directory.resolve("account.v1"))
    private val alias = "pocketosc.extension.account.v1.$id"
    private val domain = alias.encodeToByteArray()

    override suspend fun current(): Account? = locked {
        val bytes = try { file.readFully() } catch (missing: java.io.FileNotFoundException) { return@locked null }
        require(bytes.size in 29..4096)
        val key = checkNotNull(store().getKey(alias, null) as? SecretKey)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, 12))
        cipher.updateAAD(domain)
        val plain = cipher.doFinal(bytes, 12, bytes.size - 12)
        try { Account.decode(plain) } finally { plain.fill(0) }
    }

    suspend fun save(account: Account) = locked {
        check(directory.isDirectory)
        val key = store().getKey(alias, null) as? SecretKey ?: KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, PROVIDER,
        ).run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build())
            generateKey()
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(domain)
        val iv = cipher.iv
        require(iv.size == 12)
        val plain = account.encode()
        val encrypted = try { cipher.doFinal(plain) } finally { plain.fill(0) }
        val out = file.startWrite()
        try {
            out.write(iv)
            out.write(encrypted)
            file.finishWrite(out)
        } catch (failure: Exception) {
            file.failWrite(out)
            throw failure
        }
        check(file.readFully().contentEquals(iv + encrypted))
    }

    suspend fun clear() = locked {
        file.delete()
        check(!file.baseFile.exists())
        store().deleteEntry(alias)
    }

    private suspend fun <T> locked(block: () -> T) = withContext(Dispatchers.IO) { lock.withLock { block() } }
    private fun store() = KeyStore.getInstance(PROVIDER).apply { load(null) }

    private companion object {
        val lock = Mutex()
        const val PROVIDER = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
