package com.magstrem.core.data.integrations

import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.data.ByokCredentialStore
import com.magstrem.core.data.artwork.SpatialPosters
import com.magstrem.core.data.media.MediaSourceRepository
import com.magstrem.core.data.media.MetadataRepository
import com.magstrem.data.addons.AddonException
import com.magstrem.data.addons.AddonManifest
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The secrets one entry screen collects. Adding a kind means adding an entry here and a branch in
 * [IntegrationSecrets]; the screen itself needs no change.
 */
enum class SecretKind(val label: String, val hint: String, val providerHelpUrl: String, val isUrl: Boolean) {
    TMDB_API_KEY(
        "TMDB API key", "Ratings, artwork, cast and trending titles. A v3 API key or a v4 read-access token both work.",
        "https://www.themoviedb.org/settings/api", isUrl = false,
    ),
    SPATIALPOSTERS_KEY(
        "SpatialPosters server", "The address of your own SpatialPosters server, which draws badges on posters.",
        "https://github.com/spatialposters", isUrl = true,
    ),
    STREMIO_MANIFEST_URL(
        "Stremio add-on", "The add-on's manifest address. Configure the add-on on its own web page first, then use the address it gives you.",
        "https://stremio-addons.net", isUrl = true,
    ),
}

/** What checking a secret found. Only [Valid] values are saved. */
sealed interface ValidationResult {
    /** [value]: what is saved (trimmed; a URL gets its scheme); [summary]: what the screen says. */
    data class Valid(val value: String, val summary: String) : ValidationResult
    /** The value itself is wrong: the field is cleared and [reason] shown. */
    data class Invalid(val reason: String) : ValidationResult
    /** The service could not be asked: the value is kept and Retry offered. */
    data class Unreachable(val message: String) : ValidationResult
}

/** Cleaning before checking: trimming, and a scheme for addresses. Nothing else about the value is changed. */
object SecretSanitizer {
    const val MAX_URL = 2048

    /** The cleaned value, or the reason it cannot be one. */
    fun clean(kind: SecretKind, raw: String): Result<String> {
        val v = raw.trim().trim('\n', '\r', '\t', ' ')
        if (v.isEmpty()) return Result.failure(IllegalArgumentException("Nothing was entered"))
        return when (kind) {
            SecretKind.TMDB_API_KEY -> when {
                v.any { it.isWhitespace() } -> Result.failure(IllegalArgumentException("A key has no spaces or line breaks in it"))
                v.length < 16 -> Result.failure(IllegalArgumentException("That is too short to be a TMDB key"))
                // v4 read-access tokens are long JWTs; anything beyond this is not a TMDB credential.
                v.length > 1024 -> Result.failure(IllegalArgumentException("That is too long to be a TMDB key"))
                else -> Result.success(v)
            }
            SecretKind.SPATIALPOSTERS_KEY, SecretKind.STREMIO_MANIFEST_URL -> {
                val withScheme = when {
                    kind == SecretKind.STREMIO_MANIFEST_URL && v.startsWith("stremio://", ignoreCase = true) -> "https://" + v.substring("stremio://".length)
                    "://" in v -> v
                    else -> "https://$v"
                }
                val url = withScheme.toHttpUrlOrNull()
                when {
                    withScheme.length > MAX_URL -> Result.failure(IllegalArgumentException("That address is longer than $MAX_URL characters"))
                    url == null -> Result.failure(IllegalArgumentException("That is not a web address"))
                    url.username.isNotEmpty() || url.password.isNotEmpty() -> Result.failure(IllegalArgumentException("Addresses with a user name and password in them (user:pass@) are not accepted"))
                    else -> Result.success(withScheme)
                }
            }
        }
    }

    /** Keyboard for the manual field: a URL keyboard for addresses, plain text otherwise; never autocorrect. */
    fun isUrlKeyboard(kind: SecretKind): Boolean = kind.isUrl
}

/** What an add-on contributes: catalog rows, stream sources, both, or nothing usable. */
enum class AddonShape { CATALOGS, STREAMS, BOTH, NOTHING }

object AddonShapes {
    /** Only movie and series catalogs become rows; other types (channel, tv, anime…) are skipped. */
    fun rowCatalogs(m: AddonManifest) = m.catalogs.filter { (it.type == "movie" || it.type == "series") && !it.searchRequired }

    fun of(m: AddonManifest): AddonShape {
        val catalogs = m.resources.any { it.name == "catalog" } && rowCatalogs(m).isNotEmpty()
        val streams = m.resources.any { it.name == "stream" }
        return when {
            catalogs && streams -> AddonShape.BOTH
            catalogs -> AddonShape.CATALOGS
            streams -> AddonShape.STREAMS
            else -> AddonShape.NOTHING
        }
    }

    private fun rows(n: Int) = if (n == 1) "1 catalog row" else "$n catalog rows"

    fun summary(m: AddonManifest): String = when (of(m)) {
        AddonShape.BOTH -> "${m.name}: ${rows(rowCatalogs(m).size)} and stream sources"
        AddonShape.CATALOGS -> "${m.name}: ${rows(rowCatalogs(m).size)}"
        AddonShape.STREAMS -> "${m.name}: stream sources for the title pages"
        AddonShape.NOTHING -> "${m.name}: nothing this app can show (no movie or series catalogs, no streams)"
    }
}

/**
 * Checks and saves secrets for every [SecretKind], always in that order: nothing is stored unless the service
 * accepted it. Storage is the app's existing stores (TMDB in the encrypted key vault, the add-on address in the
 * encrypted secret store via [MediaSourceRepository], the SpatialPosters address in settings); there is no second
 * vault. Values are never logged.
 */
@Singleton
class IntegrationSecrets @Inject constructor(
    private val metadata: MetadataRepository,
    private val vault: ByokCredentialStore,
    private val posters: SpatialPosters,
    private val sources: MediaSourceRepository,
    private val settings: com.magstrem.core.datastore.SettingsRepository,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    /** Validates [raw] for [kind]; saves it only when it is [ValidationResult.Valid]. */
    suspend fun validateAndSave(kind: SecretKind, raw: String): ValidationResult = withContext(io) {
        val value = SecretSanitizer.clean(kind, raw).getOrElse { return@withContext ValidationResult.Invalid(it.message ?: "Not accepted") }
        when (kind) {
            SecretKind.TMDB_API_KEY -> {
                // A v4 token goes in the token slot, a v3 key in the key slot; testTmdb saves only what TMDB accepted.
                val token = com.magstrem.data.metadata.TmdbCredential.looksLikeReadToken(value)
                val r = metadata.testTmdb(apiKey = value.takeUnless { token }, readToken = value.takeIf { token })
                when {
                    r.ok -> ValidationResult.Valid(value, r.message)
                    r.invalid -> ValidationResult.Invalid("TMDB rejected the key")
                    else -> ValidationResult.Unreachable(r.message)
                }
            }
            SecretKind.SPATIALPOSTERS_KEY -> {
                val prefs = settings.settings.first().spatialPosters.copy(baseUrl = value, enabled = true)
                val r = posters.test(prefs)
                if (r.ok) { posters.save(prefs); ValidationResult.Valid(value, r.message) }
                else if (r.message.startsWith("That is not") || r.message.contains("not like a SpatialPosters")) ValidationResult.Invalid(r.message)
                else ValidationResult.Unreachable(r.message)
            }
            SecretKind.STREMIO_MANIFEST_URL -> addAddon(value)
        }
    }

    private suspend fun addAddon(value: String): ValidationResult {
        val manifest = try {
            sources.addonManifest(value)
        } catch (e: AddonException) {
            val msg = e.message.orEmpty()
            return when {
                msg.contains("configured", ignoreCase = true) || msg.contains("declares no", ignoreCase = true) -> ValidationResult.Invalid(UNCONFIGURED)
                msg.startsWith("Could not reach") -> ValidationResult.Unreachable(msg)
                else -> ValidationResult.Invalid(msg.ifBlank { "Not a Stremio add-on manifest" })
            }
        }
        if (manifest.resources.isEmpty() || manifest.types.isEmpty()) return ValidationResult.Invalid(UNCONFIGURED)
        if (AddonShapes.of(manifest) == AddonShape.NOTHING) return ValidationResult.Invalid(AddonShapes.summary(manifest))
        return try {
            sources.addAddon(value)
            ValidationResult.Valid(value, AddonShapes.summary(manifest))
        } catch (e: AddonException) {
            ValidationResult.Invalid(e.message ?: "Could not add the add-on")
        }
    }

    /** Whether a value is saved for [kind] (add-ons: whether any is installed). */
    suspend fun isSaved(kind: SecretKind): Boolean = when (kind) {
        SecretKind.TMDB_API_KEY -> { vault.awaitLoaded(); vault.tmdbCredential() != null }
        SecretKind.SPATIALPOSTERS_KEY -> settings.settings.first().spatialPosters.baseUrl.isNotBlank()
        SecretKind.STREMIO_MANIFEST_URL -> sources.all().any { it.type == com.magstrem.core.model.MediaSourceType.ADDON }
    }

    /** Removes the saved value (add-ons are removed one by one from their own list). */
    suspend fun remove(kind: SecretKind) = withContext(io) {
        when (kind) {
            SecretKind.TMDB_API_KEY -> vault.clearTmdb()
            SecretKind.SPATIALPOSTERS_KEY -> posters.save(com.magstrem.core.model.SpatialPostersPrefs())
            SecretKind.STREMIO_MANIFEST_URL -> Unit
        }
    }

    companion object {
        const val UNCONFIGURED = "This looks like an unconfigured add-on address — open the add-on's web page first, configure it, then use the address it gives you"
    }
}
