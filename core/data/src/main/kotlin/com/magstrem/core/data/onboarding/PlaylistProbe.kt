package com.magstrem.core.data.onboarding

import com.magstrem.core.common.Redaction
import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.data.xtream.XtreamClient
import com.magstrem.data.xtream.XtreamCredentials
import com.magstrem.data.xtream.XtreamException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.zip.GZIPInputStream
import javax.inject.Inject
import javax.net.ssl.SSLException
import com.magstrem.core.model.metaLine

/** The kinds of playlist the wizard can tell apart. Portals are recognised only to explain why they are not supported. */
enum class PlaylistKind { XTREAM, M3U, PORTAL }

/** An Xtream login found inside a pasted link. [toString] never prints the password. */
data class XtreamLogin(val server: String, val username: String, val password: String) {
    override fun toString() = "XtreamLogin(server=${Redaction.url(server)}, username=***)"
}

/** What "I'm not sure" found. [login] is filled when an Xtream login was inside the pasted link. */
sealed interface Detection {
    data class Found(val kind: PlaylistKind, val reason: String, val login: XtreamLogin? = null) : Detection
    data class Unknown(val reason: String) : Detection
}

/** A connection test. Every failure carries the real cause, written for the viewer. */
sealed interface ProbeResult {
    /** [channels]: counted when the test could count them, else null (counted during the import). */
    data class Ok(val summary: String, val channels: Int? = null) : ProbeResult
    data class Failed(val message: String) : ProbeResult
}

/**
 * Detection from what the viewer pasted, without any network. Pure, so every rule is unit-tested.
 */
object PlaylistDetector {
    private val portalPaths = listOf("/portal.php", "/server/load.php", "/stalker_portal", "/c/")

    fun fromUrl(raw: String): Detection {
        val text = raw.trim()
        if (text.isEmpty()) return Detection.Unknown("Paste the address your provider gave you.")
        val url = (if ("://" in text) text else "http://$text").toHttpUrlOrNull()
            ?: return Detection.Unknown("That is not a web address. It should look like http://provider.example:8080/…")
        if (url.scheme != "http" && url.scheme != "https") return Detection.Unknown("Only http:// and https:// addresses work.")
        val path = url.encodedPath.lowercase()
        val user = url.queryParameter("username")
        val pass = url.queryParameter("password")
        // An Xtream server's own M3U link (get.php?username=…&password=…) or its API: use the login, not the file.
        if ((path.endsWith("/get.php") || path.endsWith("/player_api.php") || path.endsWith("/xmltv.php")) && !user.isNullOrBlank() && !pass.isNullOrBlank()) {
            val server = url.newBuilder().encodedPath("/").query(null).fragment(null).build().toString().trimEnd('/')
            return Detection.Found(PlaylistKind.XTREAM, "This link holds an Xtream Codes login.", XtreamLogin(server, user, pass))
        }
        if (path.endsWith("/player_api.php")) return Detection.Found(PlaylistKind.XTREAM, "This is an Xtream Codes server address.")
        if (portalPaths.any { path.endsWith(it) || path.contains("$it/") || (it == "/c/" && path.endsWith("/c")) }) {
            return Detection.Found(PlaylistKind.PORTAL, "This is a MAC-address (Stalker) portal.")
        }
        if (path.endsWith(".m3u") || path.endsWith(".m3u8")) return Detection.Found(PlaylistKind.M3U, "The address ends in .m3u.")
        return Detection.Unknown("The address alone does not say what it is.")
    }

    /** From the first bytes the address returned. */
    fun fromHead(head: String): PlaylistKind? {
        val t = head.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        return when {
            t.startsWith("#EXTM3U") -> PlaylistKind.M3U
            t.startsWith("{") && "\"user_info\"" in t -> PlaylistKind.XTREAM
            "stalker" in t.lowercase() || "\"js\"" in t -> PlaylistKind.PORTAL
            else -> null
        }
    }

    fun isXmltv(head: String): Boolean {
        val t = head.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        return t.startsWith("<?xml") || t.startsWith("<tv") || t.startsWith("<!DOCTYPE tv")
    }

    /** Six to twelve hex pairs of a MAC address, with ':' or '-'. Only used to explain portals, which are not supported. */
    fun isMac(raw: String): Boolean = Regex("^([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}$").matches(raw.trim())

    /** The viewer-facing reason behind a failed request: the HTTP status or the network cause, never "invalid input". */
    fun describe(e: Throwable): String = when (e) {
        is HttpStatus -> when (e.code) {
            401, 403 -> "HTTP ${e.code}: check username/password (or the account is not active)"
            404 -> "HTTP 404: nothing at this address on the server; check the path"
            in 500..599 -> "HTTP ${e.code}: the provider's server has a problem; try again later"
            else -> "HTTP ${e.code} from the server"
        }
        is XtreamException.AuthFailed -> "Login rejected: check username/password, or the account has expired"
        is XtreamException.Http -> describe(HttpStatus(e.code))
        is XtreamException.Malformed -> "The server answered, but not like an Xtream Codes server (${e.message?.substringAfter(": ")})"
        is XtreamException.InvalidServer -> "That server address is not valid"
        is SocketTimeoutException -> "Timeout: server unreachable (no answer within 15 s)"
        is UnknownHostException -> "Server name not found: check the address (DNS)"
        is ConnectException -> "Connection refused: the server is down or the port is wrong"
        is SSLException -> "Secure connection failed: try http:// instead of https://, or the server's certificate is wrong"
        else -> Redaction.text(e.message ?: e.javaClass.simpleName)
    }

    class HttpStatus(val code: Int) : IOException("HTTP $code")
}

/**
 * The wizard's connection tests. Reads at most [HEAD_BYTES] of a playlist or guide, so a test never downloads a
 * whole list; logins are checked with the Xtream API itself. Nothing is saved here.
 */
class PlaylistProbe @Inject constructor(
    private val http: OkHttpClient,
    private val xtreamClient: XtreamClient,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    suspend fun xtream(server: String, username: String, password: String): ProbeResult = withContext(io) {
        runCatching { xtreamClient.authenticate(XtreamCredentials(server.trim(), username.trim(), password)) }.fold(
            { info ->
                val parts = listOfNotNull(
                    "Signed in",
                    info.status?.let { "account $it" },
                    info.maxConnections?.let { "$it connection${if (it == 1) "" else "s"} allowed" },
                    info.expiresAtEpochSeconds?.takeIf { it > 0 }?.let { "expires " + java.text.DateFormat.getDateInstance().format(java.util.Date(it * 1000)) },
                )
                ProbeResult.Ok(parts.metaLine())
            },
            { ProbeResult.Failed(PlaylistDetector.describe(it)) },
        )
    }

    suspend fun m3u(url: String, userAgent: String? = null): ProbeResult = withContext(io) {
        runCatching { head(url, userAgent) }.fold(
            { head ->
                if (PlaylistDetector.fromHead(head) != PlaylistKind.M3U) ProbeResult.Failed("Not an M3U file: no #EXTM3U header at the start")
                else {
                    val sample = Regex("#EXTINF").findAll(head).count()
                    ProbeResult.Ok("M3U playlist found" + if (sample > 0) " ($sample entries in the first 8 KB)" else "")
                }
            },
            { ProbeResult.Failed(PlaylistDetector.describe(it)) },
        )
    }

    suspend fun epg(url: String): ProbeResult = withContext(io) {
        runCatching { head(url, null) }.fold(
            { head -> if (PlaylistDetector.isXmltv(head)) ProbeResult.Ok("XMLTV guide found") else ProbeResult.Failed("Not an XMLTV guide: the file does not start with <?xml or <tv") },
            { ProbeResult.Failed(PlaylistDetector.describe(it)) },
        )
    }

    /** A HEAD to [url]: the HTTP status (any answer means the server is reachable), or the network failure. */
    suspend fun reachable(url: String): Int = withContext(io) {
        // Connection: close, so a server that wrongly sends a body with HEAD cannot spoil the next request.
        http.newCall(Request.Builder().url(url).head().header("Connection", "close").build()).execute().use { it.code }
    }

    /** "I'm not sure": the address's shape first, then its first bytes. */
    suspend fun detect(raw: String): Detection {
        val byUrl = PlaylistDetector.fromUrl(raw)
        if (byUrl is Detection.Found) return byUrl
        val url = raw.trim().let { if ("://" in it) it else "http://$it" }
        if (url.toHttpUrlOrNull() == null) return byUrl
        return withContext(io) {
            runCatching { head(url, null) }.fold(
                { head ->
                    when (PlaylistDetector.fromHead(head)) {
                        PlaylistKind.M3U -> Detection.Found(PlaylistKind.M3U, "The address returned an M3U playlist.")
                        PlaylistKind.XTREAM -> Detection.Found(PlaylistKind.XTREAM, "The address answered like an Xtream Codes server.")
                        PlaylistKind.PORTAL -> Detection.Found(PlaylistKind.PORTAL, "The address answered like a MAC-address portal.")
                        null -> Detection.Unknown("The address answered, but with neither a playlist nor an Xtream login page. Pick the type yourself.")
                    }
                },
                { Detection.Unknown("Could not read the address: ${PlaylistDetector.describe(it)}") },
            )
        }
    }

    /** The first [HEAD_BYTES] of [url] as text (gzip undone), or the HTTP status as an exception. */
    private fun head(url: String, userAgent: String?): String {
        val request = Request.Builder().url(url).header("Range", "bytes=0-${HEAD_BYTES - 1}").header("User-Agent", com.magstrem.core.common.HttpIdentity.forRequest(userAgent)).build()
        http.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw PlaylistDetector.HttpStatus(r.code)
            val raw = r.body.source().let { src ->
                src.request(HEAD_BYTES.toLong()); val n = minOf(src.buffer.size, HEAD_BYTES.toLong()); src.buffer.readByteArray(n)
            }
            val bytes = if (raw.size > 2 && raw[0] == 0x1f.toByte() && raw[1] == 0x8b.toByte()) {
                runCatching { GZIPInputStream(raw.inputStream()).use { g -> readUpTo(g, HEAD_BYTES) } }.getOrDefault(raw)
            } else raw
            return String(bytes, Charsets.UTF_8)
        }
    }

    companion object {
        const val HEAD_BYTES = 8 * 1024

        /** Up to [max] bytes from [input] (InputStream.readNBytes needs API 33). */
        private fun readUpTo(input: java.io.InputStream, max: Int): ByteArray {
            val buf = ByteArray(max)
            var n = 0
            while (n < max) { val r = input.read(buf, n, max - n); if (r < 0) break; n += r }
            return buf.copyOf(n)
        }
    }
}
