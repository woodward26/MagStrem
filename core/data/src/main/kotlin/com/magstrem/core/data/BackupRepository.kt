package com.magstrem.core.data

import android.content.Context
import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.data.media.createXtreamSources
import com.magstrem.core.data.work.RefreshScheduler
import com.magstrem.core.database.ChannelDao
import com.magstrem.core.database.ChannelPrefEntity
import com.magstrem.core.database.EpgDao
import com.magstrem.core.database.EpgSourceEntity
import com.magstrem.core.database.MediaSourceDao
import com.magstrem.core.database.PlaylistDao
import com.magstrem.core.database.ProfileDao
import com.magstrem.core.database.ProfileEntity
import com.magstrem.core.database.SavedTitleDao
import com.magstrem.core.database.SavedTitleEntity
import com.magstrem.core.datastore.SecretStore
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.PlaylistSourceType
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

/** What a backup holds. Credentials are in it (that is the point), so the file is always passphrase-encrypted. */
@Serializable
data class BackupContent(
    val version: Int = 1,
    val createdAt: Long,
    val appVersion: String,
    val settings: Map<String, String> = emptyMap(),
    val playlists: List<BackupPlaylist> = emptyList(),
    /** Guide sources added for every playlist (a playlist's own guide travels with it). */
    val guides: List<BackupGuide> = emptyList(),
    val profiles: List<String> = emptyList(),
    /** Favourite and hidden channels, by profile name and playlist name. */
    val marks: List<BackupMark> = emptyList(),
    /** My list, by profile name and source (type and name). */
    val myList: List<BackupSaved> = emptyList(),
    val keys: BackupKeys = BackupKeys(),
)

@Serializable data class BackupPlaylist(
    val name: String, val type: String, val url: String? = null, val epgUrl: String? = null, val userAgent: String? = null,
    val server: String? = null, val username: String? = null, val password: String? = null,
)
@Serializable data class BackupGuide(val name: String, val url: String, val enabled: Boolean = true)
@Serializable data class BackupMark(val profile: String, val playlist: String, val remoteId: String, val favorite: Boolean, val hidden: Boolean, val order: Long = 0)
/**
 * A title on a profile's My list. No artwork addresses: a media server's image address can carry its access token,
 * and the artwork comes back from the source once the title is on the new TV's shelves.
 */
@Serializable data class BackupSaved(
    val profile: String, val sourceType: String, val source: String, val itemId: String, val type: String,
    val title: String, val year: Int? = null, val savedAt: Long = 0,
)
@Serializable data class BackupKeys(val tmdbKey: String? = null, val tmdbToken: String? = null, val omdb: String? = null, val weTrakrAppKey: String? = null)

/** A backup file on this TV. */
data class BackupFile(val name: String, val sizeBytes: Long, val modifiedAt: Long)

/** What a restore did. */
data class RestoreSummary(
    val playlists: Int, val guides: Int, val profiles: Int, val marks: Int, val skippedExisting: Int,
    /** Titles put back on My list. */
    val saved: Int = 0,
    /** My list titles whose source (a media server, share or add-on) is not on this TV yet. */
    val savedWaiting: Int = 0,
)

/**
 * Encrypted backup and restore of the things a viewer sets up by hand: settings, playlists (with their addresses and
 * logins), guide sources, profiles, favourite and hidden channels, My list, and their own API keys. Not included:
 * watch history, recordings, caches, and WeTrakr sign-in tokens (sign in again on the new TV). My list titles from a
 * media server, share or add-on come back once that source is added on the new TV and the backup is restored again.
 *
 * File: `MSBK1` + 16-byte salt + 12-byte IV + AES-256-GCM(gzip(JSON)), the key derived from the viewer's passphrase
 * with PBKDF2-HMAC-SHA256 (210,000 rounds). Without the passphrase the file is unreadable, on this TV or any other.
 * Files go to the app's own folder on the TV's storage (no permission needed; other TVs read them from a USB stick
 * or a file manager), so export and import are one press each.
 */
@Singleton
class BackupRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsRepository,
    private val playlistDao: PlaylistDao,
    private val channelDao: ChannelDao,
    private val epgDao: EpgDao,
    private val profileDao: ProfileDao,
    private val mediaSourceDao: MediaSourceDao,
    private val savedTitleDao: SavedTitleDao,
    private val secrets: SecretStore,
    private val vault: ByokCredentialStore,
    private val playlists: PlaylistRepository,
    private val scheduler: RefreshScheduler,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    /** Where backups are written and looked for. */
    val folder: File get() = File(context.getExternalFilesDir(null) ?: context.filesDir, "backups")

    fun list(): List<BackupFile> = folder.listFiles { f -> f.isFile && f.name.endsWith(EXTENSION) }.orEmpty()
        .sortedByDescending { it.lastModified() }.map { BackupFile(it.name, it.length(), it.lastModified()) }

    /** Writes a new encrypted backup and returns its file. */
    suspend fun export(passphrase: CharArray): BackupFile = withContext(io) {
        val content = collect()
        val bytes = BackupCrypto.seal(json.encodeToString(BackupContent.serializer(), content).toByteArray(), passphrase)
        folder.mkdirs()
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())
        val file = File(folder, "magstrem-$stamp$EXTENSION")
        file.writeBytes(bytes)
        BackupFile(file.name, file.length(), file.lastModified())
    }

    /**
     * Restores [name] with [passphrase]. Adds what this TV does not have yet (playlists and guides already here, by
     * name and address, are kept as they are), takes the backup's settings and keys, then refreshes the playlists.
     */
    suspend fun restore(name: String, passphrase: CharArray): RestoreSummary = withContext(io) {
        val file = File(folder, name).takeIf { it.isFile && it.parentFile == folder } ?: throw IllegalArgumentException("Backup not found")
        val content = json.decodeFromString(BackupContent.serializer(), String(BackupCrypto.open(file.readBytes(), passphrase)))
        apply(content)
    }

    /**
     * The device-transfer payload: what a backup holds (playlists with their logins, guide addresses, profiles,
     * favourites and hidden channels, settings) but never the API keys from the vault, as plain JSON for
     * [DeviceTransfer] to encrypt under its one-time code.
     */
    suspend fun transferPayload(): ByteArray = withContext(io) {
        json.encodeToString(BackupContent.serializer(), collect().copy(keys = BackupKeys())).toByteArray()
    }

    /** Applies a payload from [transferPayload] the way a restore does (adds what is missing, keeps what is here). */
    suspend fun applyTransfer(plain: ByteArray): RestoreSummary = withContext(io) {
        apply(json.decodeFromString(BackupContent.serializer(), String(plain)).copy(keys = BackupKeys()))
    }

    private suspend fun collect(): BackupContent {
        val profiles = profileDao.getAll()
        val profileName = profiles.associate { it.id to it.name }
        val all = playlistDao.getAll()
        val playlistName = all.associate { it.id to it.name }
        val sources = epgDao.allSources()
        val out = all.mapNotNull { p ->
            val ownGuide = sources.firstOrNull { it.playlistId == p.id && it.url != null }?.url
            when (p.type) {
                PlaylistSourceType.M3U_URL.name -> secrets.get(SecretKeys.m3uUrl(p.id))?.let { BackupPlaylist(p.name, p.type, url = it, epgUrl = ownGuide, userAgent = p.userAgent) }
                PlaylistSourceType.XTREAM.name -> secrets.xtreamCredentials(p.id)?.let { c -> BackupPlaylist(p.name, p.type, server = c.serverUrl, username = c.username, password = c.password) }
                else -> null // a playlist loaded from a file on this TV has nothing to restore elsewhere
            }
        }
        val mediaSources = mediaSourceDao.getAll().associateBy { it.id }
        val saved = savedTitleDao.all().mapNotNull { t ->
            val src = mediaSources[t.sourceId] ?: return@mapNotNull null
            BackupSaved(profileName[t.profileId] ?: return@mapNotNull null, src.type, src.name, t.itemId, t.type, t.title, t.year, t.savedAt)
        }
        vault.awaitLoaded()
        val tmdb = vault.tmdbCredential()
        return BackupContent(
            createdAt = System.currentTimeMillis(),
            appVersion = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "",
            settings = settings.exportPreferences(),
            playlists = out,
            guides = sources.filter { it.playlistId == null && it.url != null }.map { BackupGuide(it.name, it.url!!, it.enabled) },
            profiles = profiles.map { it.name },
            marks = channelDao.markedPrefs().mapNotNull { m ->
                BackupMark(profileName[m.profileId] ?: return@mapNotNull null, playlistName[m.playlistId] ?: return@mapNotNull null, m.remoteId, m.isFavorite, m.isHidden, m.favoriteOrder)
            },
            myList = saved,
            keys = BackupKeys(tmdb?.apiKey, tmdb?.readToken, vault.omdbKey(), vault.weTrakrCredentials()?.appKey),
        )
    }

    private suspend fun apply(b: BackupContent): RestoreSummary {
        var skipped = 0
        settings.importPreferences(b.settings)
        // Profiles by name: missing ones are created.
        val profiles = profileDao.getAll().associateBy { it.name }.toMutableMap()
        var newProfiles = 0
        b.profiles.forEachIndexed { i, name ->
            if (name !in profiles) {
                val id = profileDao.insert(ProfileEntity(name = name, colorIndex = i % 6, createdAt = System.currentTimeMillis()))
                profileDao.get(id)?.let { profiles[name] = it }
                newProfiles++
            }
        }
        // Playlists by name: one already here is kept as it is.
        val existing = playlistDao.getAll().associateBy { it.name }
        val playlistIds = existing.mapValues { it.value.id }.toMutableMap()
        var added = 0
        for (p in b.playlists) {
            if (p.name in existing) { skipped++; continue }
            val id = when (p.type) {
                PlaylistSourceType.M3U_URL.name -> p.url?.let { playlists.addM3u(p.name, it, p.epgUrl, p.userAgent) }
                PlaylistSourceType.XTREAM.name -> if (p.server != null && p.username != null && p.password != null) playlists.restoreXtream(p.name, p.server, p.username, p.password) else null
                else -> null
            } ?: continue
            playlistIds[p.name] = id
            added++
        }
        val knownGuides = epgDao.allSources().mapNotNull { it.url }.toSet()
        var guides = 0
        b.guides.forEach { g ->
            if (g.url in knownGuides) { skipped++; return@forEach }
            val id = epgDao.insertSource(EpgSourceEntity(name = g.name, url = g.url, playlistId = null, enabled = g.enabled))
            if (id > 0) guides++
        }
        val marks = b.marks.mapNotNull { m ->
            val profileId = profiles[m.profile]?.id ?: return@mapNotNull null
            val playlistId = playlistIds[m.playlist] ?: return@mapNotNull null
            ChannelPrefEntity(profileId, playlistId, m.remoteId, isFavorite = m.favorite, isHidden = m.hidden, favoriteOrder = m.order)
        }
        // A mark already set on this TV for the same channel keeps its watch time; the flags come from the backup.
        val merged = marks.map { m -> channelDao.pref(m.profileId, m.playlistId, m.remoteId)?.copy(isFavorite = m.isFavorite, isHidden = m.isHidden, favoriteOrder = m.favoriteOrder) ?: m }
        if (merged.isNotEmpty()) channelDao.upsertPrefs(merged)
        // My list: matched to this TV's sources by type and name (an Xtream playlist's films and series are its
        // "on demand" source, made here so they match at once). A title already on the list keeps its place.
        createXtreamSources(mediaSourceDao, playlistDao)
        val sourceIds = mediaSourceDao.getAll().associate { (it.type to it.name) to it.id }
        var saved = 0
        var savedWaiting = 0
        b.myList.forEach { t ->
            val profileId = profiles[t.profile]?.id ?: return@forEach
            val sourceId = sourceIds[t.sourceType to t.source] ?: run { savedWaiting++; return@forEach }
            if (savedTitleDao.isSaved(profileId, sourceId, t.itemId)) return@forEach
            savedTitleDao.upsert(SavedTitleEntity(profileId, sourceId, t.itemId, t.type, t.title, t.year, posterUrl = null, backdropUrl = null, savedAt = t.savedAt))
            saved++
        }
        with(b.keys) {
            if (tmdbKey != null || tmdbToken != null) vault.setTmdb(tmdbKey.orEmpty(), tmdbToken.orEmpty())
            omdb?.let { vault.setOmdb(it) }
            weTrakrAppKey?.let { vault.setWeTrakrAppKey(it) }
        }
        if (added > 0 || guides > 0) scheduler.refreshNow()
        return RestoreSummary(added, guides, newProfiles, merged.size, skipped, saved, savedWaiting)
    }

    companion object {
        const val EXTENSION = ".msbk"
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }
}

/** The backup file format (pure; see [BackupRepository]). */
object BackupCrypto {
    private val MAGIC = "MSBK1".toByteArray()
    private const val ROUNDS = 210_000
    const val MIN_PASSPHRASE = 8

    fun seal(plain: ByteArray, passphrase: CharArray): ByteArray {
        require(passphrase.size >= MIN_PASSPHRASE) { "Use a passphrase of at least $MIN_PASSPHRASE characters" }
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(passphrase, salt))
        cipher.updateAAD(MAGIC)
        val zipped = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(plain) } }.toByteArray()
        return MAGIC + salt + cipher.iv + cipher.doFinal(zipped)
    }

    /** Throws [BackupPassphraseException] for a wrong passphrase (or a damaged file), IllegalArgumentException for a file that is not a backup. */
    fun open(blob: ByteArray, passphrase: CharArray): ByteArray {
        require(blob.size > MAGIC.size + 28 && blob.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) { "This is not a MagStrem backup" }
        val salt = blob.copyOfRange(MAGIC.size, MAGIC.size + 16)
        val ivStart = MAGIC.size + 16
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(passphrase, salt), GCMParameterSpec(128, blob, ivStart, 12))
        cipher.updateAAD(MAGIC)
        val zipped = try { cipher.doFinal(blob, ivStart + 12, blob.size - ivStart - 12) } catch (e: AEADBadTagException) { throw BackupPassphraseException() }
        return GZIPInputStream(ByteArrayInputStream(zipped)).use { it.readBytes() }
    }

    private fun key(passphrase: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(passphrase, salt, ROUNDS, 256)
        try {
            return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }
}

class BackupPassphraseException : IllegalArgumentException("Wrong passphrase, or the file is damaged")
