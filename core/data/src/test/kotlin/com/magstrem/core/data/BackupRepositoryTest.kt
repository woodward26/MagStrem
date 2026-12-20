package com.magstrem.core.data

import android.content.Context
import android.util.Xml
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.data.work.RefreshScheduler
import com.magstrem.core.database.ChannelPrefEntity
import com.magstrem.core.database.MagStremDatabase
import com.magstrem.core.database.MediaSourceEntity
import com.magstrem.core.database.SavedTitleEntity
import com.magstrem.core.datastore.SecretStore
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.data.playlists.PlaylistParser
import com.magstrem.data.xtream.XtreamClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackupRepositoryTest {
    private class Secrets : SecretStore {
        val map = java.util.concurrent.ConcurrentHashMap<String, String>()
        override suspend fun put(key: String, value: String) { map[key] = value }
        override suspend fun get(key: String): String? = map[key]
        override suspend fun remove(key: String) { map.remove(key) }
    }

    /** One TV: its own database, secrets and key vault (settings live in the shared test DataStore). */
    private inner class Tv {
        val db: MagStremDatabase = Room.inMemoryDatabaseBuilder(context, MagStremDatabase::class.java).addCallback(MagStremDatabase.SEED_DEFAULT_PROFILE).allowMainThreadQueries().build()
        val secrets = Secrets()
        val vault = ByokCredentialStore(secrets, CoroutineScope(SupervisorJob() + Dispatchers.IO), Dispatchers.IO)
        val playlists = PlaylistRepository(db.playlistDao(), db.channelDao(), db.epgDao(), secrets, HttpFetcher(OkHttpClient()), PlaylistParser { Xml.newPullParser() }, XtreamClient(OkHttpClient()), Dispatchers.IO)
        val backups = BackupRepository(context, settings, db.playlistDao(), db.channelDao(), db.epgDao(), db.profileDao(), db.mediaSourceDao(), db.savedTitleDao(), secrets, vault, playlists, RefreshScheduler(context), Dispatchers.IO)
    }

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var settings: SettingsRepository
    private val tvs = mutableListOf<Tv>()

    @Before fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        settings = SettingsRepository(context)
    }

    @After fun tearDown() { tvs.forEach { it.db.close() } }

    private fun tv() = Tv().also { tvs += it }

    @Test fun `the file format - only the right passphrase opens it`() {
        val sealed = BackupCrypto.seal("hello".toByteArray(), "correct horse".toCharArray())
        assertThat(String(sealed.copyOfRange(0, 5))).isEqualTo("MSBK1")
        assertThat(String(sealed)).doesNotContain("hello")
        assertThat(String(BackupCrypto.open(sealed, "correct horse".toCharArray()))).isEqualTo("hello")
        assertThrows(BackupPassphraseException::class.java) { BackupCrypto.open(sealed, "wrong horse!".toCharArray()) }
        assertThrows(IllegalArgumentException::class.java) { BackupCrypto.open("not a backup at all, really not".toByteArray(), "correct horse".toCharArray()) }
        assertThrows(IllegalArgumentException::class.java) { BackupCrypto.seal(byteArrayOf(1), "short".toCharArray()) }
    }

    @Test fun `device transfer - playlists and logins move under a one-time code, API keys never do`() = runBlocking<Unit> {
        val old = tv()
        old.playlists.addM3u("Home", "http://iptv.example/get.php?u=me&p=secret", "http://iptv.example/epg.xml", null)
        old.playlists.restoreXtream("Provider", "http://panel.example:8080", "user1", "pass1")
        old.vault.awaitLoaded()
        old.vault.setTmdb("tmdbkey123", null)
        old.vault.setOmdb("omdbkey456")

        // What would travel: no key from the vault, ever.
        val payload = String(old.backups.transferPayload())
        listOf("tmdbkey123", "omdbkey456").forEach { assertThat(payload).doesNotContain(it) }
        assertThat(payload).contains("pass1") // the logins do travel, encrypted below

        val sender = DeviceTransfer(old.backups, OkHttpClient(), Dispatchers.IO)
        val offer = sender.startSending()
        assertThat(offer.code).matches("[A-HJ-NP-Z2-9]{8}")
        // On the wire: nothing readable without the code.
        val wire = OkHttpClient().newCall(okhttp3.Request.Builder().url("http://127.0.0.1:${offer.port}/magstrem-transfer").build()).execute().use { it.body.bytes() }
        listOf("pass1", "secret", "Provider").forEach { assertThat(String(wire, Charsets.ISO_8859_1)).doesNotContain(it) }

        val fresh = tv()
        fresh.vault.awaitLoaded()
        val receiver = DeviceTransfer(fresh.backups, OkHttpClient(), Dispatchers.IO)
        assertThrows(IllegalArgumentException::class.java) { runBlocking { receiver.receive("127.0.0.1:${offer.port}", "AAAAAAAA") } }
        // Typed with a space and in lower case: still the code.
        val summary = receiver.receive("127.0.0.1:${offer.port}", offer.code.lowercase().chunked(4).joinToString(" "))
        assertThat(summary.playlists).isEqualTo(2)
        val restored = fresh.db.playlistDao().getAll().associateBy { it.name }
        assertThat(fresh.secrets.xtreamCredentials(restored.getValue("Provider").id)!!.password).isEqualTo("pass1")
        assertThat(fresh.vault.tmdbCredential()).isNull()
        assertThat(fresh.vault.omdbKey()).isNull()

        // Three downloads at most (one by the wire check, two attempts): then the offer is gone.
        assertThrows(IllegalStateException::class.java) { runBlocking { receiver.receive("127.0.0.1:${offer.port}", offer.code) } }
        sender.stopSending()
    }

    @Test fun `device transfer - codes and addresses as typed on a remote`() {
        assertThat(DeviceTransfer.normalizeCode("ab cd-ef 23")).isEqualTo("ABCDEF23")
        assertThat(DeviceTransfer.normalizeAddress("192.168.1.20")).isEqualTo("192.168.1.20:8766")
        assertThat(DeviceTransfer.normalizeAddress(" http://10.0.0.5:9000/ ")).isEqualTo("10.0.0.5:9000")
        assertThat(DeviceTransfer.normalizeAddress("example.com")).isNull()
        assertThat(DeviceTransfer.normalizeAddress("300.1.1.1")).isNull()
        assertThat((1..50).map { DeviceTransfer.newCode() }.toSet().size).isEqualTo(50)
    }

    @Test fun `a backup made on one TV restores playlists, logins, favourites, settings and keys on another`() = runBlocking<Unit> {
        val old = tv()
        val m3u = old.playlists.addM3u("Home", "http://iptv.example/get.php?u=me&p=secret", "http://iptv.example/epg.xml", "Ua/1")
        val xt = old.playlists.restoreXtream("Provider", "http://panel.example:8080", "user1", "pass1")
        old.db.channelDao().upsertPrefs(listOf(ChannelPrefEntity(1, m3u, "bbc1", isFavorite = true, favoriteOrder = 3), ChannelPrefEntity(1, xt, "42", isHidden = true)))
        old.vault.awaitLoaded()
        old.vault.setTmdb("tmdbkey123", null)
        old.vault.setWeTrakrAppKey("wt-app-key")
        old.vault.setWeTrakrTokens("access", "refresh", 1L)
        settings.setOsdTimeoutSeconds(7)

        val file = old.backups.export("long passphrase".toCharArray())
        assertThat(file.name).endsWith(".msbk")
        val raw = String(java.io.File(old.backups.folder, file.name).readBytes(), Charsets.ISO_8859_1)
        listOf("secret", "pass1", "tmdbkey123", "Provider").forEach { assertThat(raw).doesNotContain(it) }

        settings.setOsdTimeoutSeconds(3)
        val fresh = tv()
        fresh.vault.awaitLoaded()
        assertThrows(BackupPassphraseException::class.java) { runBlocking { fresh.backups.restore(file.name, "wrong passphrase".toCharArray()) } }
        val summary = fresh.backups.restore(file.name, "long passphrase".toCharArray())
        assertThat(summary.playlists).isEqualTo(2)
        assertThat(summary.marks).isEqualTo(2)

        val restored = fresh.db.playlistDao().getAll().associateBy { it.name }
        assertThat(fresh.secrets.map[SecretKeys.m3uUrl(restored.getValue("Home").id)]).isEqualTo("http://iptv.example/get.php?u=me&p=secret")
        assertThat(fresh.secrets.xtreamCredentials(restored.getValue("Provider").id)!!.password).isEqualTo("pass1")
        assertThat(restored.getValue("Home").userAgent).isEqualTo("Ua/1")
        assertThat(fresh.db.epgDao().allSources().mapNotNull { it.url }).contains("http://iptv.example/epg.xml")
        val marks = fresh.db.channelDao().markedPrefs()
        assertThat(marks.single { it.remoteId == "bbc1" }.let { it.isFavorite to it.favoriteOrder }).isEqualTo(true to 3L)
        assertThat(marks.single { it.remoteId == "42" }.isHidden).isTrue()
        assertThat(fresh.vault.tmdbCredential()!!.apiKey).isEqualTo("tmdbkey123")
        assertThat(fresh.vault.state.value.weTrakrAppKeyMask).isEqualTo("••••-key")
        assertThat(fresh.vault.state.value.weTrakrSignedIn).isFalse() // sign-in tokens never travel
        assertThat(settings.current().osdTimeoutSeconds).isEqualTo(7)

        // Restoring again adds nothing twice.
        val again = fresh.backups.restore(file.name, "long passphrase".toCharArray())
        assertThat(again.playlists).isEqualTo(0)
        assertThat(fresh.db.playlistDao().getAll()).hasSize(2)
    }

    @Test fun `My list travels in a backup, matched to sources by name, with no artwork addresses`() = runBlocking<Unit> {
        val old = tv()
        old.playlists.restoreXtream("Provider", "http://panel.example:8080", "user1", "pass1")
        old.db.mediaSourceDao().insert(MediaSourceEntity(type = "XTREAM", name = "Provider on demand", baseUrl = null, userId = null, playlistId = old.db.playlistDao().getAll().single().id, createdAt = 1))
        val den = old.db.mediaSourceDao().insert(MediaSourceEntity(type = "JELLYFIN", name = "Den", baseUrl = "http://den.local:8096", userId = "u", playlistId = null, createdAt = 2))
        val vod = old.db.mediaSourceDao().getAll().single { it.type == "XTREAM" }.id
        old.db.savedTitleDao().upsert(SavedTitleEntity(1, vod, "movie:42", "MOVIE", "Sintel", 2010, "http://panel.example:8080/img/42.jpg", null, 100))
        old.db.savedTitleDao().upsert(SavedTitleEntity(1, den, "abc", "SERIES", "Planet", 2006, "http://den.local:8096/Items/abc/Images/Primary?api_key=servertoken", null, 200))
        old.vault.awaitLoaded()

        val payload = String(old.backups.transferPayload())
        assertThat(payload).contains("Sintel")
        assertThat(payload).doesNotContain("servertoken")
        val file = old.backups.export("long passphrase".toCharArray())

        val fresh = tv()
        fresh.vault.awaitLoaded()
        val first = fresh.backups.restore(file.name, "long passphrase".toCharArray())
        // The playlist's films come back at once; the media server's title waits for that server.
        assertThat(first.saved to first.savedWaiting).isEqualTo(1 to 1)
        val back = fresh.db.savedTitleDao().all().single()
        assertThat(back.title to back.itemId).isEqualTo("Sintel" to "movie:42")
        assertThat(back.savedAt).isEqualTo(100)
        assertThat(back.posterUrl).isNull()

        // Once the server is added here, restoring again brings the rest and adds nothing twice.
        fresh.db.mediaSourceDao().insert(MediaSourceEntity(type = "JELLYFIN", name = "Den", baseUrl = "http://den.local:8096", userId = "u", playlistId = null, createdAt = 3))
        val second = fresh.backups.restore(file.name, "long passphrase".toCharArray())
        assertThat(second.saved to second.savedWaiting).isEqualTo(1 to 0)
        assertThat(fresh.db.savedTitleDao().all().map { it.title }).containsExactly("Sintel", "Planet")
    }
}
