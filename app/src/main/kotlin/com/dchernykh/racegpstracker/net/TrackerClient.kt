package com.dchernykh.racegpstracker.net

import android.net.Network
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPOutputStream

/** What came back: the status and the body; [status] 0 when no answer came (a failed request). */
data class Reply(
    val status: Int,
    val body: String,
) {
    val ok get() = status == HttpURLConnection.HTTP_OK

    fun json(): JSONObject? = runCatching { JSONObject(body) }.getOrNull()

    companion object {
        val NONE = Reply(0, "")
    }
}

/** How long a request may take: an ordinary link's, or a constrained satellite one's (R4). */
enum class Link(
    val connectMs: Int,
    val readMs: Int,
) {
    ORDINARY(10_000, 30_000),
    CONSTRAINED(30_000, 120_000),
}

/**
 * The site's operations for the phone (cycling-site `contracts/tracker-api.md`): every body gzipped,
 * the app's language with every request, the ride's key as its bearer.
 */
class TrackerClient(
    private val site: String,
    private val language: () -> String,
) {
    fun keys(
        code: String,
        installation: String,
        verifier: String?,
    ): Reply {
        val body = JSONObject().put("code", code).put("installation", installation)
        if (verifier != null) body.put("verifier", verifier)
        return send("POST", "keys", key = null, body = body)
    }

    /** The sign-in to the account: its code for the account's token, with the verifier. */
    fun account(
        code: String,
        installation: String,
        verifier: String,
    ): Reply {
        val body = JSONObject().put("code", code).put("installation", installation).put("verifier", verifier)
        return send("POST", "accounts", key = null, body = body)
    }

    /** The member's entries the app may send for, and the one it takes by itself. */
    fun entries(token: String): Reply = send("GET", "entries", token, body = null)

    /** The phone's key for one of the member's entries, as a code's exchange answers. */
    fun entryKey(
        token: String,
        entry: Long,
    ): Reply = send("POST", "entries/$entry/key", token, body = null)

    fun signOut(token: String): Reply = send("DELETE", "accounts/current", token, body = null)

    fun exchange(
        key: String,
        body: JSONObject,
        link: Link = Link.ORDINARY,
        network: Network? = null,
    ): Reply = send("POST", "exchange", key, body, link, network)

    fun state(
        key: String,
        link: Link = Link.ORDINARY,
        network: Network? = null,
    ): Reply = send("GET", "state", key, body = null, link = link, network = network)

    fun giveBack(key: String): Reply = send("DELETE", "keys/current", key, body = null)

    private fun send(
        method: String,
        path: String,
        key: String?,
        body: JSONObject?,
        link: Link = Link.ORDINARY,
        network: Network? = null,
    ): Reply {
        val url = URL("${site.trimEnd('/')}/api/v1/tracker/$path")
        return try {
            val connection = (network?.openConnection(url) ?: url.openConnection()) as HttpURLConnection
            try {
                ask(connection, method, key, body, link)
            } finally {
                connection.disconnect()
            }
        } catch (failed: IOException) {
            Reply(0, failed.javaClass.simpleName)
        }
    }

    private fun ask(
        connection: HttpURLConnection,
        method: String,
        key: String?,
        body: JSONObject?,
        link: Link,
    ): Reply {
        connection.requestMethod = method
        connection.connectTimeout = link.connectMs
        connection.readTimeout = link.readMs
        connection.instanceFollowRedirects = false
        connection.setRequestProperty("Accept", "application/json")
        connection.setRequestProperty("Accept-Language", language())
        if (key != null) connection.setRequestProperty("Authorization", "Bearer $key")
        if (body != null) {
            val packed = gzip(body.toString().toByteArray())
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Content-Encoding", "gzip")
            connection.setFixedLengthStreamingMode(packed.size)
            connection.outputStream.use { it.write(packed) }
        }
        val status = connection.responseCode
        val stream = if (status in OK_RANGE) connection.inputStream else connection.errorStream
        return Reply(status, stream?.use { it.readBytes().decodeToString() }.orEmpty())
    }

    private companion object {
        val OK_RANGE = 200..299

        fun gzip(bytes: ByteArray): ByteArray =
            ByteArrayOutputStream()
                .also { out -> GZIPOutputStream(out).use { it.write(bytes) } }
                .toByteArray()
    }
}
