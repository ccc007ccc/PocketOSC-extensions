package io.pocketosc.extension.runtime

import java.io.InputStream
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** URLs are fixed by each provider. No redirects, credentials in URLs, body logging or automatic retries. */
suspend fun <T> https(
    url: String,
    post: ByteArray? = null,
    contentType: String = "application/json; charset=utf-8",
    authorization: String? = null,
    read: (InputStream, Long, () -> Unit) -> T,
): T = withContext(Dispatchers.IO) {
    val target = URL(url)
    require(target.protocol == "https" && target.userInfo == null && target.query == null && target.ref == null)
    val connection = target.openConnection() as HttpsURLConnection
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { connection.disconnect() }
        continuation.resumeWith(runCatching {
            try {
                continuation.context.ensureActive()
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.connectTimeout = 9_000
                connection.readTimeout = 15_000
                connection.setRequestProperty("Accept-Encoding", "identity")
                if (authorization != null) connection.setRequestProperty("Authorization", authorization)
                if (post != null) {
                    connection.doOutput = true
                    connection.requestMethod = "POST"
                    connection.setRequestProperty("Content-Type", contentType)
                    connection.setFixedLengthStreamingMode(post.size)
                    connection.outputStream.use { it.write(post) }
                }
                if (connection.responseCode != 200) throw IOException("Request failed")
                connection.inputStream.use { input ->
                    read(input, connection.contentLengthLong) { continuation.context.ensureActive() }
                }
            } finally {
                connection.disconnect()
            }
        })
    }
}
