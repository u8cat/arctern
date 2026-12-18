package pl.u8cat.arctern.util

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * GET requests for the online services that ask web APIs (adsbdb, Flightera, Planespotters), named by
 * [Online.USER_AGENT]. Blocking: call off the main thread.
 */
internal object WebApi {
    /** What a server answered: its status and body (an error's body too). */
    class Answer(val status: Int, val body: String)

    /** The answer, or null when the server can't be reached. A busy server (429) is asked once more a little later. */
    fun get(url: String, headers: Map<String, String> = emptyMap()): Answer? {
        val first = runCatching { once(url, headers) }.getOrNull() ?: return null
        if (first.first.status != 429) return first.first
        Thread.sleep((first.second ?: 2L).coerceIn(1L, 5L) * 1000L)
        return runCatching { once(url, headers) }.getOrNull()?.first
    }

    /** A file's bytes (an image), or null when it can't be fetched or is larger than [maxBytes]. */
    fun bytes(url: String, maxBytes: Int): ByteArray? = runCatching {
        val c = connect(url, emptyMap())
        try {
            if (c.responseCode != 200 || c.contentLengthLong > maxBytes) return null
            c.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    if (out.size() > maxBytes) return null
                }
                out.toByteArray()
            }
        } finally {
            c.disconnect()
        }
    }.getOrNull()

    /** The answer and the seconds a busy server asks to wait (Retry-After). */
    private fun once(url: String, headers: Map<String, String>): Pair<Answer, Long?> {
        val c = connect(url, headers + ("Accept" to "application/json"))
        try {
            val status = c.responseCode
            val stream = if (status >= 400) c.errorStream else c.inputStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            return Answer(status, body) to c.getHeaderField("Retry-After")?.trim()?.toLongOrNull()
        } finally {
            c.disconnect()
        }
    }

    private fun connect(url: String, headers: Map<String, String>): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", Online.USER_AGENT)
            for ((name, value) in headers) setRequestProperty(name, value)
        }
}
