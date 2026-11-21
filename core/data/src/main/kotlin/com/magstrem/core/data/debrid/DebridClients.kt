package com.magstrem.core.data.debrid

import com.magstrem.core.data.debrid.Debrid.bool
import com.magstrem.core.data.debrid.Debrid.int
import com.magstrem.core.data.debrid.Debrid.long
import com.magstrem.core.data.debrid.Debrid.str
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** How long a resolve waits for a torrent the service is still fetching before saying so. */
internal const val POLLS = 5
internal const val POLL_MS = 1_500L

private fun OkHttpClient.call(req: Request): Pair<Int, String> = newCall(req).execute().use { it.code to it.body.string() }

/**
 * Real-Debrid (`https://api.real-debrid.com/rest/1.0/`, `Authorization: Bearer <token>`). Its instant-availability
 * endpoint is disabled, so it cannot say in advance what is cached: [cached] is null. Resolving adds the magnet,
 * selects the one file, and unrestricts its link once Real-Debrid has it.
 */
class RealDebridClient(private val http: OkHttpClient, private val token: String, private val base: HttpUrl = "https://api.real-debrid.com/rest/1.0/".toHttpUrl()) : DebridClient {
    override val provider = DebridProvider.REAL_DEBRID
    override fun cached(hashes: List<String>): Map<String, Boolean>? = null

    private fun req(path: String) = Request.Builder().url(base.newBuilder().addPathSegments(path).build()).header("Authorization", "Bearer $token")

    private fun check(code: Int, body: String) {
        if (code in 200..299) return
        val err = Debrid.obj(body)?.get("error").str()
        throw DebridException(when (code) {
            401 -> "Real-Debrid did not accept the API token"
            403 -> "Real-Debrid refused this account (${err ?: "permission denied"})"
            503 -> "Real-Debrid is unavailable right now"
            else -> "Real-Debrid answered HTTP $code" + (err?.let { " ($it)" } ?: "")
        })
    }

    override suspend fun resolve(hash: String, fileIdx: Int?, fileName: String?): String {
        val (c1, b1) = http.call(req("torrents/addMagnet").post(FormBody.Builder().add("magnet", Debrid.magnet(hash)).build()).build())
        check(c1, b1)
        val id = Debrid.obj(b1)?.get("id").str() ?: throw DebridException("Real-Debrid did not add the torrent")
        var selected = false
        repeat(POLLS + 1) { attempt ->
            val (c, b) = http.call(req("torrents/info/$id").get().build())
            check(c, b)
            val info = Debrid.obj(b) ?: throw DebridException("Real-Debrid gave an unreadable answer")
            when (val status = info["status"].str()) {
                "waiting_files_selection" -> if (!selected) {
                    val files = (info["files"] as? JsonArray).orEmpty().mapNotNull { f ->
                        val o = f as? JsonObject ?: return@mapNotNull null
                        DebridFile(o["id"].int()?.toString() ?: return@mapNotNull null, o["path"].str().orEmpty(), o["bytes"].long() ?: 0)
                    }
                    val file = Debrid.pick(files, fileIdx, fileName) ?: throw DebridException("The torrent has no video file")
                    val (cs, bs) = http.call(req("torrents/selectFiles/$id").post(FormBody.Builder().add("files", file.id).build()).build())
                    check(cs, bs)
                    selected = true
                }
                "downloaded" -> {
                    val link = (info["links"] as? JsonArray)?.firstOrNull().str() ?: throw DebridException("Real-Debrid has no link for this file")
                    val (cu, bu) = http.call(req("unrestrict/link").post(FormBody.Builder().add("link", link).build()).build())
                    check(cu, bu)
                    return Debrid.obj(bu)?.get("download").str()?.takeIf { it.startsWith("https://") }
                        ?: throw DebridException("Real-Debrid gave no playable link")
                }
                "magnet_error", "error", "virus", "dead" -> throw DebridException("Real-Debrid could not get this torrent ($status)")
                else -> if (attempt == POLLS) throw DebridException(
                    "Real-Debrid is fetching this (${info["progress"].int() ?: 0}%): it is not ready to play yet. It stays in your Real-Debrid list; try again later.",
                )
            }
            delay(POLL_MS)
        }
        throw DebridException("Real-Debrid did not finish preparing this")
    }
}

/**
 * TorBox (`https://api.torbox.app/v1/api/`, Bearer token). [cached] uses `torrents/checkcached`; resolving creates the
 * torrent (instant when cached), finds the file in `torrents/mylist?id=`, then asks `torrents/requestdl` for a link.
 */
class TorBoxClient(private val http: OkHttpClient, private val token: String, private val base: HttpUrl = "https://api.torbox.app/v1/api/".toHttpUrl()) : DebridClient {
    override val provider = DebridProvider.TORBOX

    private fun url(path: String, q: Map<String, String> = emptyMap()) = base.newBuilder().addPathSegments(path).apply { q.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
    private fun req(u: HttpUrl) = Request.Builder().url(u).header("Authorization", "Bearer $token")

    private fun check(code: Int, body: String): JsonObject {
        val o = Debrid.obj(body)
        if (code in 200..299 && o?.get("success").bool() != false) return o ?: throw DebridException("TorBox gave an unreadable answer")
        // TorBox's `detail` is written for users.
        val detail = o?.get("detail").str()
        throw DebridException(when {
            code == 401 || code == 403 || o?.get("error").str() in setOf("BAD_TOKEN", "NO_AUTH", "AUTH_ERROR") -> "TorBox did not accept the API key"
            detail != null -> "TorBox: $detail"
            else -> "TorBox answered HTTP $code"
        })
    }

    override fun cached(hashes: List<String>): Map<String, Boolean>? {
        if (hashes.isEmpty()) return emptyMap()
        val out = HashMap<String, Boolean>()
        hashes.chunked(90).forEach { part ->
            val (c, b) = http.call(req(url("torrents/checkcached", mapOf("hash" to part.joinToString(","), "format" to "object", "list_files" to "false"))).get().build())
            val data = check(c, b)["data"] as? JsonObject
            val have = data?.keys.orEmpty().map { it.lowercase() }.toSet()
            part.forEach { out[it] = it in have }
        }
        return out
    }

    override suspend fun resolve(hash: String, fileIdx: Int?, fileName: String?): String {
        val (c1, b1) = http.call(req(url("torrents/createtorrent")).post(FormBody.Builder().add("magnet", Debrid.magnet(hash)).build()).build())
        val id = (check(c1, b1)["data"] as? JsonObject)?.get("torrent_id").long() ?: throw DebridException("TorBox did not add the torrent")
        repeat(POLLS + 1) { attempt ->
            val (c, b) = http.call(req(url("torrents/mylist", mapOf("id" to id.toString(), "bypass_cache" to "true"))).get().build())
            val t = check(c, b)["data"] as? JsonObject ?: throw DebridException("TorBox gave an unreadable answer")
            val ready = t["download_present"].bool() == true || t["download_finished"].bool() == true
            val files = (t["files"] as? JsonArray).orEmpty().mapNotNull { f ->
                val o = f as? JsonObject ?: return@mapNotNull null
                DebridFile(o["id"].long()?.toString() ?: return@mapNotNull null, o["name"].str().orEmpty(), o["size"].long() ?: 0)
            }
            if (ready && files.isNotEmpty()) {
                val file = Debrid.pick(files, fileIdx, fileName) ?: throw DebridException("The torrent has no video file")
                val (cd, bd) = http.call(req(url("torrents/requestdl", mapOf("token" to token, "torrent_id" to id.toString(), "file_id" to file.id))).get().build())
                return check(cd, bd)["data"].str()?.takeIf { it.startsWith("https://") } ?: throw DebridException("TorBox gave no playable link")
            }
            if (attempt == POLLS) throw DebridException("TorBox is fetching this: it is not ready to play yet. It stays in your TorBox list; try again later.")
            delay(POLL_MS)
        }
        throw DebridException("TorBox did not finish preparing this")
    }
}

/**
 * Premiumize (`https://www.premiumize.me/api/`, Bearer key). [cached] uses `cache/check`; a cached torrent resolves at
 * once with `transfer/directdl`; one that is not cached is added with `transfer/create` and reported as fetching.
 */
class PremiumizeClient(private val http: OkHttpClient, private val key: String, private val base: HttpUrl = "https://www.premiumize.me/api/".toHttpUrl()) : DebridClient {
    override val provider = DebridProvider.PREMIUMIZE

    private fun req(path: String) = Request.Builder().url(base.newBuilder().addPathSegments(path).build()).header("Authorization", "Bearer $key")

    private fun check(code: Int, body: String): JsonObject {
        val o = Debrid.obj(body)
        if (code in 200..299 && o != null && o["status"].str() == "success") return o
        val msg = o?.get("message").str()
        throw DebridException(when {
            code == 401 || code == 403 || msg?.contains("auth", ignoreCase = true) == true -> "Premiumize did not accept the API key"
            msg != null -> "Premiumize: $msg"
            else -> "Premiumize answered HTTP $code"
        })
    }

    override fun cached(hashes: List<String>): Map<String, Boolean>? {
        if (hashes.isEmpty()) return emptyMap()
        val out = HashMap<String, Boolean>()
        hashes.chunked(90).forEach { part ->
            val form = FormBody.Builder().apply { part.forEach { add("items[]", Debrid.magnet(it)) } }.build()
            val (c, b) = http.call(req("cache/check").post(form).build())
            val flags = (check(c, b)["response"] as? JsonArray).orEmpty().map { it.bool() == true }
            part.forEachIndexed { i, h -> out[h] = flags.getOrElse(i) { false } }
        }
        return out
    }

    override suspend fun resolve(hash: String, fileIdx: Int?, fileName: String?): String {
        val magnet = Debrid.magnet(hash)
        val (c, b) = http.call(req("transfer/directdl").post(FormBody.Builder().add("src", magnet).build()).build())
        val o = Debrid.obj(b)
        val files = (o?.get("content") as? JsonArray).orEmpty().mapNotNull { f ->
            val e = f as? JsonObject ?: return@mapNotNull null
            DebridFile(e["path"].str().orEmpty(), e["path"].str().orEmpty(), e["size"].long() ?: 0, e["link"].str())
        }
        if (c in 200..299 && o?.get("status").str() == "success" && files.isNotEmpty()) {
            val file = Debrid.pick(files, fileIdx, fileName) ?: throw DebridException("The torrent has no video file")
            return file.link?.takeIf { it.startsWith("https://") } ?: throw DebridException("Premiumize gave no playable link")
        }
        if (c == 401 || c == 403) check(c, b)
        // Not in Premiumize's cache: add it to the account so it is fetched.
        val (ct, bt) = http.call(req("transfer/create").post(FormBody.Builder().add("src", magnet).build()).build())
        check(ct, bt)
        throw DebridException("Premiumize does not have this yet: it was added to your transfers and is being fetched. Try again later.")
    }
}
