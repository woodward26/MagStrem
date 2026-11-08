package com.magstrem.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.magstrem.core.model.AppSettings
import com.magstrem.core.model.BufferProfile
import com.magstrem.core.model.HomeLayoutDefaults
import com.magstrem.core.model.HomeRowSetting
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

@Singleton
class SettingsRepository internal constructor(private val store: DataStore<Preferences>) {

    @Inject constructor(@ApplicationContext context: Context) : this(context.settingsStore)

    private object Keys {
        val numericTimeout = longPreferencesKey("numeric_timeout_ms")
        val bufferProfile = stringPreferencesKey("buffer_profile")
        val epgDays = intPreferencesKey("epg_days")
        val epgShift = intPreferencesKey("epg_shift_minutes")
        val showStreamInfo = booleanPreferencesKey("show_stream_info")
        val lastChannel = longPreferencesKey("last_channel_id")
        val autoPlayLast = booleanPreferencesKey("autoplay_last")
        val groupVariants = booleanPreferencesKey("group_variants")
        val autoFailover = booleanPreferencesKey("auto_failover")
        val activeProfile = longPreferencesKey("active_profile_id")
        val sportsFeeds = stringPreferencesKey("sports_feeds")
        val sportsOverlay = booleanPreferencesKey("sports_overlay")
        val espnEnabled = booleanPreferencesKey("sports_espn_enabled")
        val timeshiftMinutes = intPreferencesKey("timeshift_minutes")
        val recordingStorage = stringPreferencesKey("recording_storage_id")
        val recordingPre = intPreferencesKey("recording_pre_padding_min")
        val recordingPost = intPreferencesKey("recording_post_padding_min")
        fun homeRows(profileId: Long) = stringPreferencesKey("home_rows_$profileId")
    }

    val settings: Flow<AppSettings> = store.data.map { p ->
        val d = AppSettings()
        AppSettings(
            numericEntryTimeoutMs = p[Keys.numericTimeout] ?: d.numericEntryTimeoutMs,
            bufferProfile = p[Keys.bufferProfile]?.let { name -> BufferProfile.entries.firstOrNull { it.name == name } } ?: d.bufferProfile,
            epgDaysAhead = p[Keys.epgDays] ?: d.epgDaysAhead,
            epgTimeShiftMinutes = p[Keys.epgShift] ?: d.epgTimeShiftMinutes,
            showStreamInfo = p[Keys.showStreamInfo] ?: d.showStreamInfo,
            lastChannelId = p[Keys.lastChannel],
            autoPlayLastChannel = p[Keys.autoPlayLast] ?: d.autoPlayLastChannel,
            groupVariants = p[Keys.groupVariants] ?: d.groupVariants,
            autoFailover = p[Keys.autoFailover] ?: d.autoFailover,
            timeshiftMinutes = p[Keys.timeshiftMinutes] ?: d.timeshiftMinutes,
            recordingPrePaddingMinutes = p[Keys.recordingPre] ?: d.recordingPrePaddingMinutes,
            recordingPostPaddingMinutes = p[Keys.recordingPost] ?: d.recordingPostPaddingMinutes,
        )
    }

    /** Selected profile id; null until the user picks one (the data layer falls back to the first profile). */
    val activeProfileId: Flow<Long?> = store.data.map { it[Keys.activeProfile] }

    fun homeLayout(profileId: Long): Flow<List<HomeRowSetting>> =
        store.data.map { HomeLayoutDefaults.decode(it[Keys.homeRows(profileId)]) }

    suspend fun setHomeLayout(profileId: Long, rows: List<HomeRowSetting>) =
        store.edit { it[Keys.homeRows(profileId)] = HomeLayoutDefaults.encode(rows) }

    /** Preferred sports feed countries ("uk,us"), used to rank channels for a fixture. */
    val sportsFeeds: Flow<List<String>> = store.data.map { p -> p[Keys.sportsFeeds]?.split(',')?.map { it.trim().lowercase() }?.filter { it.isNotEmpty() }.orEmpty() }
    val sportsOverlay: Flow<Boolean> = store.data.map { it[Keys.sportsOverlay] ?: true }

    suspend fun setSportsFeeds(feeds: List<String>) = store.edit { it[Keys.sportsFeeds] = feeds.joinToString(",") { f -> f.trim().lowercase() } }
    suspend fun setSportsOverlay(enabled: Boolean) = store.edit { it[Keys.sportsOverlay] = enabled }

    /** ESPN's unofficial feed: on by default (product decision), switchable per user/market. */
    val espnEnabled: Flow<Boolean> = store.data.map { it[Keys.espnEnabled] ?: true }
    suspend fun setEspnEnabled(enabled: Boolean) = store.edit { it[Keys.espnEnabled] = enabled }

    suspend fun setTimeshiftMinutes(minutes: Int) = store.edit { it[Keys.timeshiftMinutes] = minutes.coerceIn(0, 120) }

    val recordingStorageId: Flow<String?> = store.data.map { it[Keys.recordingStorage] }
    suspend fun setRecordingStorage(id: String) = store.edit { it[Keys.recordingStorage] = id }
    suspend fun setRecordingPadding(preMinutes: Int, postMinutes: Int) = store.edit {
        it[Keys.recordingPre] = preMinutes.coerceIn(0, 30)
        it[Keys.recordingPost] = postMinutes.coerceIn(0, 120)
    }

    suspend fun setActiveProfile(id: Long) = store.edit { it[Keys.activeProfile] = id }
    suspend fun setGroupVariants(enabled: Boolean) = store.edit { it[Keys.groupVariants] = enabled }
    suspend fun setAutoFailover(enabled: Boolean) = store.edit { it[Keys.autoFailover] = enabled }

    suspend fun current(): AppSettings = settings.first()

    suspend fun setNumericTimeout(ms: Long) = store.edit { it[Keys.numericTimeout] = ms.coerceIn(500, 5_000) }
    suspend fun setBufferProfile(profile: BufferProfile) = store.edit { it[Keys.bufferProfile] = profile.name }
    suspend fun setEpgDays(days: Int) = store.edit { it[Keys.epgDays] = days.coerceIn(1, 14) }
    suspend fun setEpgShift(minutes: Int) = store.edit { it[Keys.epgShift] = minutes.coerceIn(-720, 720) }
    suspend fun setShowStreamInfo(show: Boolean) = store.edit { it[Keys.showStreamInfo] = show }
    suspend fun setLastChannel(id: Long) = store.edit { it[Keys.lastChannel] = id }
    suspend fun setAutoPlayLast(enabled: Boolean) = store.edit { it[Keys.autoPlayLast] = enabled }
}
