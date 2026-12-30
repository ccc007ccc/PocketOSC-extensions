package io.pocketosc.extension.cloud

import io.pocketosc.extension.runtime.https
import java.io.InputStream
import org.json.JSONObject
import org.json.JSONTokener

const val JSON_TYPE = "application/json; charset=utf-8"
const val FORM_TYPE = "application/x-www-form-urlencoded"

fun interface ProviderHttp {
    suspend fun post(url: String, payload: ByteArray, type: String, authorization: String?): JSONObject
}

object SecureHttp : ProviderHttp {
    override suspend fun post(url: String, payload: ByteArray, type: String, authorization: String?) =
        https(url, payload, type, authorization, ::readResponse)
}

suspend fun ProviderHttp.postJson(url: String, body: JSONObject, authorization: String? = null): JSONObject {
    val payload = body.toString().encodeToByteArray()
    try {
        return post(url, payload, JSON_TYPE, authorization)
    } finally {
        payload.fill(0)
    }
}

private const val MAX_RESPONSE = 256 * 1024

/** Restrict memory and nesting before passing network data to Android's recursive JSON parser. */
internal fun readResponse(input: InputStream, length: Long, checkActive: () -> Unit): JSONObject {
    require(length in -1..MAX_RESPONSE.toLong())
    val bytes = ByteArray(MAX_RESPONSE + 1)
    try {
        var count = 0
        while (count <= MAX_RESPONSE) {
            checkActive()
            val read = input.read(bytes, count, minOf(8192, bytes.size - count))
            if (read == -1) break
            require(read > 0)
            count += read
        }
        require(count in 1..MAX_RESPONSE && (length == -1L || count.toLong() == length))
        val text = bytes.decodeToString(0, count, throwOnInvalidSequence = true)
        require(text.trimStart().startsWith('{'))
        var depth = 0
        var quoted = false
        var escape = false
        for (char in text) {
            require(char >= ' ' || !quoted && char in "\r\n\t")
            when {
                escape -> escape = false
                quoted && char == '\\' -> escape = true
                char == '"' -> quoted = !quoted
                quoted -> Unit
                char == '[' || char == '{' -> require(++depth <= 24)
                char == ']' || char == '}' -> require(--depth >= 0)
                char == '\'' || char == '/' || char == '#' -> error("Invalid JSON")
            }
        }
        require(!quoted && depth == 0)
        val tokens = JSONTokener(text)
        val result = tokens.nextValue() as? JSONObject ?: error("Expected JSON object")
        require(tokens.nextClean().code == 0)
        return result
    } finally {
        bytes.fill(0)
    }
}
