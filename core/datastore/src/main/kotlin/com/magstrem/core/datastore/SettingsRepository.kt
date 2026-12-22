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
import com.magstrem.core.model.CaptionSettings
import com.magstrem.core.model.FrameRateMode
import com.magstrem.core.model.SubtitleStyle
import com.magstrem.core.model.HomeLayoutDefaults
import com.magstrem.core.model.HomeRowSetting
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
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
        /** Before "When the app opens": true meant the last channel. Read once, as the start-up choice's default. */
        val autoPlayLast = booleanPreferencesKey("autoplay_last")
        val startUp = stringPreferencesKey("start_up")
        val continueUnfinished = booleanPreferencesKey("continue_unfinished")
        val autoUpdate = booleanPreferencesKey("auto_update")
        val leftPlace = stringPreferencesKey("left_place")
        val groupVariants = booleanPreferencesKey("group_variants")
        val autoFailover = booleanPreferencesKey("auto_failover")
        val activeProfile = longPreferencesKey("active_profile_id")
        val sportsFeeds = stringPreferencesKey("sports_feeds")
        val sportsOverlay = booleanPreferencesKey("sports_overlay")
        val espnEnabled = booleanPreferencesKey("sports_espn_enabled")
        val leagueFeeds = booleanPreferencesKey("sports_league_feeds_enabled")
        val tickerEnabled = booleanPreferencesKey("ticker_enabled")
        val tickerFeeds = stringPreferencesKey("ticker_feeds")
        val tickerOpacity = stringPreferencesKey("ticker_opacity")
        val tickerPosition = stringPreferencesKey("ticker_position")
        val tickerOverChannels = booleanPreferencesKey("ticker_over_channels")
        val timeshiftMinutes = intPreferencesKey("timeshift_minutes")
        val recordingStorage = stringPreferencesKey("recording_storage_id")
        val recordingPre = intPreferencesKey("recording_pre_padding_min")
        val recordingPost = intPreferencesKey("recording_post_padding_min")
        val frameRateMode = stringPreferencesKey("frame_rate_mode")
        val frameRateModeVod = stringPreferencesKey("frame_rate_mode_vod")
        val frameRate5060 = booleanPreferencesKey("frame_rate_5060_only")
        val frameRateDelay = intPreferencesKey("frame_rate_switch_delay_ms")
        val channelListOk = stringPreferencesKey("channel_list_ok")
        val watchingOk = stringPreferencesKey("watching_ok")
        val watchingUpDown = stringPreferencesKey("watching_up_down")
        val dnsProvider = stringPreferencesKey("dns_provider")
        val userAgent = stringPreferencesKey("user_agent_choice")
        val groupsLeft = stringPreferencesKey("groups_left")
        val subSize = stringPreferencesKey("subtitle_size")
        val subBackground = stringPreferencesKey("subtitle_background")
        val subColor = stringPreferencesKey("subtitle_color")
        val subPadding = intPreferencesKey("subtitle_bottom_padding")
        val vodDiskCache = booleanPreferencesKey("vod_disk_cache")
        val privateViewing = booleanPreferencesKey("private_viewing")
        val phoneRemote = booleanPreferencesKey("phone_remote")
        val posterDepth = booleanPreferencesKey("poster_depth")
        val livePreviews = booleanPreferencesKey("live_previews")
        val guideLook = stringPreferencesKey("guide_look")
        val guideFixes = stringPreferencesKey("guide_fixes")
        val vodEngine = stringPreferencesKey("vod_engine")
        val remoteButtons = stringPreferencesKey("remote_buttons")
        val mpvPicture = stringPreferencesKey("mpv_picture")
        val mpvDeband = booleanPreferencesKey("mpv_deband")
        val mpvScaling = stringPreferencesKey("mpv_scaling")
        val mpvUpscaler = stringPreferencesKey("mpv_upscaler")
        val mpvSharpness = intPreferencesKey("mpv_sharpness")
        val pictureInPicture = booleanPreferencesKey("picture_in_picture")
        val pictureMode = stringPreferencesKey("picture_mode")
        val audioDelay = intPreferencesKey("audio_delay_ms")
        val audioLang = stringPreferencesKey("preferred_audio_language")
        val subtitleLang = stringPreferencesKey("preferred_subtitle_language")
        val hideScores = booleanPreferencesKey("hide_scores")
        val skipShort = intPreferencesKey("skip_short_seconds")
        val skipLong = intPreferencesKey("skip_long_seconds")
        val reminderSwitches = booleanPreferencesKey("reminder_switches_channel")
        val normalCaseNames = booleanPreferencesKey("channel_names_normal_case")
        val passthroughOff = stringPreferencesKey("passthrough_off")
        val stereoDownmix = booleanPreferencesKey("stereo_downmix")
        val setupUndo = stringPreferencesKey("device_setup_undo")
        val capProvider = stringPreferencesKey("captions_provider")
        val capUrl = stringPreferencesKey("captions_cloud_url")
        val capModel = stringPreferencesKey("captions_cloud_model")
        val capLang = stringPreferencesKey("captions_language")
        val capTranslate = booleanPreferencesKey("captions_translate")
        val capDelay = intPreferencesKey("captions_delay_s")
        val tunneling = booleanPreferencesKey("tunneled_playback")
        val softwareAudio = booleanPreferencesKey("software_audio_decoder")
        val skipSegments = booleanPreferencesKey("skip_segments")
        val adBreaks = stringPreferencesKey("ad_breaks")
        val osdTimeout = intPreferencesKey("osd_timeout_s")
        val capConsent = stringPreferencesKey("captions_consent_host")
        val frameCounter = booleanPreferencesKey("show_frame_counter")
        val autoStop = intPreferencesKey("auto_stop_minutes")
        val deadCheck = booleanPreferencesKey("dead_channel_check")
        val appearance = stringPreferencesKey("appearance")
        val hideDead = booleanPreferencesKey("hide_dead_channels")
        val lowLatency = androidx.datastore.preferences.core.stringSetPreferencesKey("low_latency_channels")
        val parentalChannels = androidx.datastore.preferences.core.stringSetPreferencesKey("parental_locked_channels")
        val parentalGroups = androidx.datastore.preferences.core.stringSetPreferencesKey("parental_locked_groups")
        /** "sourceId:MOVIE" / "sourceId:SERIES": a media source switched off for that tab. */
        val vodExcluded = androidx.datastore.preferences.core.stringSetPreferencesKey("vod_excluded_sources")
        val vodLanding = stringPreferencesKey("vod_landing_tab")
        val vodLast = stringPreferencesKey("vod_last_tab")
        val onboardingDone = booleanPreferencesKey("onboarding_done")
        /** Ids of rows the viewer hid (add-on catalog rows: "catalog:<source>:<catalog>"). */
        val hiddenRows = androidx.datastore.preferences.core.stringSetPreferencesKey("hidden_rows")
        val customRows = stringPreferencesKey("custom_rows")
        val addonOrder = stringPreferencesKey("addon_order")
        val onlyPlayable = booleanPreferencesKey("only_playable")
        val vodLinks = stringPreferencesKey("vod_links")
        val tmdbBannerDismissed = booleanPreferencesKey("tmdb_banner_dismissed")
        val trailerAutoUnmute = booleanPreferencesKey("trailer_auto_unmute")
        val homeScreenRow = booleanPreferencesKey("home_screen_row")
        val fanViewAutoOpen = booleanPreferencesKey("fan_view_auto_open")
        val simulateLiveSports = booleanPreferencesKey("dev_simulate_live_sports")
        val fanViewSplit = intPreferencesKey("fan_view_split")
        /** Per guide source: "id|fetchedAt|validators", what the server said last time (conditional downloads). */
        val epgValidators = androidx.datastore.preferences.core.stringSetPreferencesKey("epg_validators")
        val http1Hosts = androidx.datastore.preferences.core.stringSetPreferencesKey("http1_hosts")
        val spEnabled = booleanPreferencesKey("spatial_posters_enabled")
        val spUrl = stringPreferencesKey("spatial_posters_url")
        val spStyle = stringPreferencesKey("spatial_posters_badge_style")
        val spBadges = booleanPreferencesKey("spatial_posters_badges")
        val spRankings = booleanPreferencesKey("spatial_posters_rankings")
        val spShareKey = booleanPreferencesKey("spatial_posters_share_tmdb_key")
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
            startUp = p[Keys.startUp]?.let { name -> com.magstrem.core.model.StartUp.entries.firstOrNull { it.name == name } }
                ?: if (p[Keys.autoPlayLast] == true) com.magstrem.core.model.StartUp.LAST_CHANNEL else d.startUp,
            continueUnfinished = p[Keys.continueUnfinished] ?: d.continueUnfinished,
            autoUpdate = p[Keys.autoUpdate] ?: d.autoUpdate,
            groupVariants = p[Keys.groupVariants] ?: d.groupVariants,
            autoFailover = p[Keys.autoFailover] ?: d.autoFailover,
            timeshiftMinutes = p[Keys.timeshiftMinutes] ?: d.timeshiftMinutes,
            recordingPrePaddingMinutes = p[Keys.recordingPre] ?: d.recordingPrePaddingMinutes,
            recordingPostPaddingMinutes = p[Keys.recordingPost] ?: d.recordingPostPaddingMinutes,
            frameRateMode = enumOr(p[Keys.frameRateMode], d.frameRateMode),
            // Until chosen separately, on-demand follows the live setting (what there was before).
            frameRateModeVod = enumOr(p[Keys.frameRateModeVod] ?: p[Keys.frameRateMode], d.frameRateModeVod),
            frameRate5060Only = p[Keys.frameRate5060] ?: d.frameRate5060Only,
            frameRateSwitchDelayMs = (p[Keys.frameRateDelay] ?: d.frameRateSwitchDelayMs).coerceIn(0, 5_000),
            channelListOk = enumOr(p[Keys.channelListOk], d.channelListOk),
            watchingOk = enumOr(p[Keys.watchingOk], d.watchingOk),
            watchingUpDown = enumOr(p[Keys.watchingUpDown], d.watchingUpDown),
            groupsLeft = enumOr(p[Keys.groupsLeft], d.groupsLeft),
            subtitleStyle = SubtitleStyle(
                size = enumOr(p[Keys.subSize], d.subtitleStyle.size),
                background = enumOr(p[Keys.subBackground], d.subtitleStyle.background),
                color = enumOr(p[Keys.subColor], d.subtitleStyle.color),
                bottomPaddingPercent = p[Keys.subPadding] ?: d.subtitleStyle.bottomPaddingPercent,
            ),
            vodDiskCache = p[Keys.vodDiskCache] ?: d.vodDiskCache,
            privateViewing = p[Keys.privateViewing] ?: d.privateViewing,
            phoneRemote = p[Keys.phoneRemote] ?: d.phoneRemote,
            posterDepth = p[Keys.posterDepth] ?: d.posterDepth,
            livePreviews = p[Keys.livePreviews] ?: d.livePreviews,
            guideLook = com.magstrem.core.model.GuideLook.decode(p[Keys.guideLook]),
            guideFixes = com.magstrem.core.model.GuideFixes.decode(p[Keys.guideFixes]),
            vodEngine = enumOr(p[Keys.vodEngine], d.vodEngine),
            remoteButtons = com.magstrem.core.model.RemoteButtons.decode(p[Keys.remoteButtons]),
            mpv = com.magstrem.core.model.MpvSettings(
                picture = enumOr(p[Keys.mpvPicture], d.mpv.picture),
                deband = p[Keys.mpvDeband] ?: d.mpv.deband,
                scaling = enumOr(p[Keys.mpvScaling], d.mpv.scaling),
                upscaler = enumOr(p[Keys.mpvUpscaler], d.mpv.upscaler),
                sharpness = (p[Keys.mpvSharpness] ?: d.mpv.sharpness).coerceIn(0, 100),
            ),
            pictureInPicture = p[Keys.pictureInPicture] ?: d.pictureInPicture,
            pictureMode = enumOr(p[Keys.pictureMode], d.pictureMode),
            audioDelayMs = com.magstrem.core.model.AudioSync.clamp(p[Keys.audioDelay] ?: d.audioDelayMs),
            preferredAudioLanguage = p[Keys.audioLang]?.takeIf { it.isNotBlank() },
            preferredSubtitleLanguage = p[Keys.subtitleLang]?.takeIf { it.isNotBlank() },
            hideScores = p[Keys.hideScores] ?: d.hideScores,
            // Only the offered lengths: a value from elsewhere (an edited backup) falls back to the usual one.
            skip = com.magstrem.core.model.SkipSteps(
                p[Keys.skipShort]?.takeIf { it in com.magstrem.core.model.SkipSteps.SHORT } ?: d.skip.shortSeconds,
                p[Keys.skipLong]?.takeIf { it in com.magstrem.core.model.SkipSteps.LONG } ?: d.skip.longSeconds,
            ),
            reminderSwitches = p[Keys.reminderSwitches] ?: d.reminderSwitches,
            normalCaseNames = p[Keys.normalCaseNames] ?: d.normalCaseNames,
            passthroughOff = p[Keys.passthroughOff]?.split(',')
                ?.mapNotNull { n -> com.magstrem.core.model.PassthroughFormat.entries.firstOrNull { it.name == n } }?.toSet() ?: d.passthroughOff,
            stereoDownmix = p[Keys.stereoDownmix] ?: d.stereoDownmix,
            captions = CaptionSettings(
                provider = enumOr(p[Keys.capProvider], d.captions.provider),
                cloudBaseUrl = p[Keys.capUrl] ?: d.captions.cloudBaseUrl,
                cloudModel = p[Keys.capModel] ?: d.captions.cloudModel,
                language = p[Keys.capLang] ?: d.captions.language,
                translateToEnglish = p[Keys.capTranslate] ?: d.captions.translateToEnglish,
                delaySeconds = p[Keys.capDelay] ?: d.captions.delaySeconds,
                consentHost = p[Keys.capConsent],
            ),
            tunneledPlayback = p[Keys.tunneling] ?: d.tunneledPlayback,
            softwareAudioDecoder = p[Keys.softwareAudio] ?: d.softwareAudioDecoder,
            dnsProvider = enumOr(p[Keys.dnsProvider], d.dnsProvider),
            userAgent = enumOr(p[Keys.userAgent], d.userAgent),
            skipSegments = p[Keys.skipSegments] ?: d.skipSegments,
            adBreaks = enumOr(p[Keys.adBreaks], d.adBreaks),
            osdTimeoutSeconds = (p[Keys.osdTimeout] ?: d.osdTimeoutSeconds).let { if (it == 0) 0 else it.coerceIn(2, 10) },
            appearance = com.magstrem.core.model.AppearanceSettings.decode(p[Keys.appearance]),
            showFrameCounter = p[Keys.frameCounter] ?: d.showFrameCounter,
            autoStopMinutes = (p[Keys.autoStop] ?: d.autoStopMinutes).coerceIn(0, 720),
            deadChannelCheck = p[Keys.deadCheck] ?: d.deadChannelCheck,
            hideDeadChannels = p[Keys.hideDead] ?: d.hideDeadChannels,
            spatialPosters = com.magstrem.core.model.SpatialPostersPrefs(
                enabled = p[Keys.spEnabled] ?: d.spatialPosters.enabled,
                baseUrl = p[Keys.spUrl] ?: d.spatialPosters.baseUrl,
                badgeStyle = enumOr(p[Keys.spStyle], d.spatialPosters.badgeStyle),
                badges = p[Keys.spBadges] ?: d.spatialPosters.badges,
                rankings = p[Keys.spRankings] ?: d.spatialPosters.rankings,
                shareTmdbKey = p[Keys.spShareKey] ?: d.spatialPosters.shareTmdbKey,
            ),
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
    /** The MLB and NHL league feeds as sports sources (on unless switched off). */
    val leagueFeedsEnabled: Flow<Boolean> = store.data.map { it[Keys.leagueFeeds] ?: true }
    suspend fun setLeagueFeedsEnabled(enabled: Boolean) = store.edit { it[Keys.leagueFeeds] = enabled }

    /** Score ticker at the bottom of the TV screens. */
    val tickerEnabled: Flow<Boolean> = store.data.map { it[Keys.tickerEnabled] ?: true }
    suspend fun setTickerEnabled(enabled: Boolean) = store.edit { it[Keys.tickerEnabled] = enabled }

    /** Ticker categories; unknown names (from a newer or older version) are ignored. */
    val tickerFeeds: Flow<Set<com.magstrem.core.model.TickerFeed>> = store.data.map { p ->
        p[Keys.tickerFeeds]?.split(',')?.mapNotNull { n -> com.magstrem.core.model.TickerFeed.entries.firstOrNull { it.name == n.trim() } }?.toSet()
            ?: com.magstrem.core.model.TickerFeed.DEFAULT
    }
    suspend fun setTickerFeeds(feeds: Set<com.magstrem.core.model.TickerFeed>) = store.edit { it[Keys.tickerFeeds] = feeds.joinToString(",") { f -> f.name } }

    /** The ticker's background, position, and whether it also shows over live channels; unknown values fall back. */
    val tickerLook: Flow<com.magstrem.core.model.TickerLook> = store.data.map { p ->
        val d = com.magstrem.core.model.TickerLook()
        com.magstrem.core.model.TickerLook(
            opacity = com.magstrem.core.model.TickerOpacity.entries.firstOrNull { it.name == p[Keys.tickerOpacity] } ?: d.opacity,
            position = com.magstrem.core.model.TickerPosition.entries.firstOrNull { it.name == p[Keys.tickerPosition] } ?: d.position,
            overChannels = p[Keys.tickerOverChannels] ?: d.overChannels,
        )
    }.distinctUntilChanged()
    suspend fun setTickerLook(look: com.magstrem.core.model.TickerLook) = store.edit {
        it[Keys.tickerOpacity] = look.opacity.name
        it[Keys.tickerPosition] = look.position.name
        it[Keys.tickerOverChannels] = look.overChannels
    }

    suspend fun setTimeshiftMinutes(minutes: Int) = store.edit { it[Keys.timeshiftMinutes] = minutes.coerceIn(0, 120) }

    val recordingStorageId: Flow<String?> = store.data.map { it[Keys.recordingStorage] }
    suspend fun setRecordingStorage(id: String) = store.edit { it[Keys.recordingStorage] = id }
    suspend fun setRecordingPadding(preMinutes: Int, postMinutes: Int) = store.edit {
        it[Keys.recordingPre] = preMinutes.coerceIn(0, 30)
        it[Keys.recordingPost] = postMinutes.coerceIn(0, 120)
    }

    /** Live channels. On-demand follows until it has been set on its own ([setFrameRateModeVod]). */
    suspend fun setFrameRateMode(mode: FrameRateMode) = store.edit {
        if (it[Keys.frameRateModeVod] == null) it[Keys.frameRateModeVod] = it[Keys.frameRateMode] ?: FrameRateMode.SEAMLESS.name
        it[Keys.frameRateMode] = mode.name
    }
    suspend fun setFrameRateModeVod(mode: FrameRateMode) = store.edit { it[Keys.frameRateModeVod] = mode.name }
    suspend fun setFrameRate5060Only(enabled: Boolean) = store.edit { it[Keys.frameRate5060] = enabled }
    suspend fun setFrameRateSwitchDelayMs(ms: Int) = store.edit { it[Keys.frameRateDelay] = ms.coerceIn(0, 5_000) }
    suspend fun setChannelListOk(mode: com.magstrem.core.model.ChannelListOk) = store.edit { it[Keys.channelListOk] = mode.name }
    suspend fun setWatchingOk(mode: com.magstrem.core.model.WatchingOk) = store.edit { it[Keys.watchingOk] = mode.name }
    suspend fun setWatchingUpDown(mode: com.magstrem.core.model.WatchingUpDown) = store.edit { it[Keys.watchingUpDown] = mode.name }
    suspend fun setDnsProvider(provider: com.magstrem.core.model.DnsProvider) = store.edit { it[Keys.dnsProvider] = provider.name }
    suspend fun setUserAgent(choice: com.magstrem.core.model.UserAgentChoice) = store.edit { it[Keys.userAgent] = choice.name }
    suspend fun setGroupsLeft(mode: com.magstrem.core.model.GroupsLeft) = store.edit { it[Keys.groupsLeft] = mode.name }
    suspend fun setSubtitleStyle(style: SubtitleStyle) = store.edit {
        it[Keys.subSize] = style.size.name
        it[Keys.subBackground] = style.background.name
        it[Keys.subColor] = style.color.name
        it[Keys.subPadding] = style.bottomPaddingPercent.coerceIn(0, 30)
    }
    suspend fun setVodDiskCache(enabled: Boolean) = store.edit { it[Keys.vodDiskCache] = enabled }
    suspend fun setPrivateViewing(enabled: Boolean) = store.edit { it[Keys.privateViewing] = enabled }
    suspend fun setPhoneRemote(enabled: Boolean) = store.edit { it[Keys.phoneRemote] = enabled }
    suspend fun setPosterDepth(enabled: Boolean) = store.edit { it[Keys.posterDepth] = enabled }
    suspend fun setLivePreviews(enabled: Boolean) = store.edit { it[Keys.livePreviews] = enabled }
    suspend fun setGuideLook(look: com.magstrem.core.model.GuideLook) = store.edit { it[Keys.guideLook] = look.encode() }

    /** Changes the guide corrections in one read-modify-write, so two quick changes never lose one another. */
    suspend fun updateGuideFixes(change: (com.magstrem.core.model.GuideFixes) -> com.magstrem.core.model.GuideFixes) = store.edit {
        it[Keys.guideFixes] = change(com.magstrem.core.model.GuideFixes.decode(it[Keys.guideFixes])).encode()
    }
    suspend fun setVodEngine(engine: com.magstrem.core.model.VodEngine) = store.edit { it[Keys.vodEngine] = engine.name }
    /** Sets what [keyCode] does; null gives the button back its normal use. */
    suspend fun setRemoteButton(keyCode: Int, action: com.magstrem.core.model.RemoteAction?) = store.edit {
        val map = com.magstrem.core.model.RemoteButtons.decode(it[Keys.remoteButtons]).toMutableMap()
        if (action == null) map.remove(keyCode) else if (com.magstrem.core.model.RemoteButtons.canRemap(keyCode)) map[keyCode] = action
        it[Keys.remoteButtons] = com.magstrem.core.model.RemoteButtons.encode(map)
    }
    suspend fun setMpvSettings(m: com.magstrem.core.model.MpvSettings) = store.edit {
        it[Keys.mpvPicture] = m.picture.name
        it[Keys.mpvDeband] = m.deband
        it[Keys.mpvScaling] = m.scaling.name
        it[Keys.mpvUpscaler] = m.upscaler.name
        it[Keys.mpvSharpness] = m.sharpness.coerceIn(0, 100)
    }
    suspend fun setPictureInPicture(enabled: Boolean) = store.edit { it[Keys.pictureInPicture] = enabled }
    suspend fun setPictureMode(mode: com.magstrem.core.model.PictureMode) = store.edit { it[Keys.pictureMode] = mode.name }
    suspend fun setAudioDelayMs(ms: Int) = store.edit { it[Keys.audioDelay] = com.magstrem.core.model.AudioSync.clamp(ms) }
    suspend fun setPreferredAudioLanguage(code: String?) = store.edit { if (code == null) it.remove(Keys.audioLang) else it[Keys.audioLang] = code }
    suspend fun setPreferredSubtitleLanguage(code: String?) = store.edit { if (code == null) it.remove(Keys.subtitleLang) else it[Keys.subtitleLang] = code }
    suspend fun setSkipShort(seconds: Int) = store.edit { it[Keys.skipShort] = seconds }
    suspend fun setSkipLong(seconds: Int) = store.edit { it[Keys.skipLong] = seconds }
    suspend fun setReminderSwitches(on: Boolean) = store.edit { it[Keys.reminderSwitches] = on }
    suspend fun setNormalCaseNames(on: Boolean) = store.edit { it[Keys.normalCaseNames] = on }
    suspend fun setHideScores(hide: Boolean) = store.edit { it[Keys.hideScores] = hide }
    suspend fun setTunneledPlayback(enabled: Boolean) = store.edit { it[Keys.tunneling] = enabled }
    suspend fun setSoftwareAudioDecoder(enabled: Boolean) = store.edit { it[Keys.softwareAudio] = enabled }
    suspend fun setSkipSegments(enabled: Boolean) = store.edit { it[Keys.skipSegments] = enabled }
    suspend fun setAdBreaks(mode: com.magstrem.core.model.AdBreakMode) = store.edit { it[Keys.adBreaks] = mode.name }
    /**
     * Channels the viewer marked "low latency", as `playlistId:remoteId`. Per channel on purpose: playing close to
     * the live edge stalls more on a shaky stream, so it is a choice for the channels that can take it.
     */
    val lowLatencyChannels: Flow<Set<String>> = store.data.map { it[Keys.lowLatency] ?: emptySet() }
    suspend fun setLowLatency(playlistId: Long, remoteId: String, enabled: Boolean) = store.edit {
        val key = "$playlistId:$remoteId"
        it[Keys.lowLatency] = (it[Keys.lowLatency] ?: emptySet()).let { set -> if (enabled) set + key else set - key }
    }
    /** Parental locks (see ParentalLocks in core:data): channels as `playlistId:remoteId`, groups as `playlistId:name`. */
    val parentalChannels: Flow<Set<String>> = store.data.map { it[Keys.parentalChannels] ?: emptySet() }
    val parentalGroups: Flow<Set<String>> = store.data.map { it[Keys.parentalGroups] ?: emptySet() }
    suspend fun setParentalChannel(key: String, locked: Boolean) = store.edit { it[Keys.parentalChannels] = (it[Keys.parentalChannels] ?: emptySet()).let { s -> if (locked) s + key else s - key } }
    suspend fun setParentalGroup(key: String, locked: Boolean) = store.edit { it[Keys.parentalGroups] = (it[Keys.parentalGroups] ?: emptySet()).let { s -> if (locked) s + key else s - key } }
    suspend fun setAutoStopMinutes(minutes: Int) = store.edit { it[Keys.autoStop] = minutes.coerceIn(0, 720) }
    suspend fun setShowFrameCounter(enabled: Boolean) = store.edit { it[Keys.frameCounter] = enabled }
    /** Replaces the whole appearance at once (one write, so a reset or a theme change is never half applied). */
    suspend fun setAppearance(a: com.magstrem.core.model.AppearanceSettings) = store.edit { it[Keys.appearance] = a.encode() }
    suspend fun updateAppearance(change: (com.magstrem.core.model.AppearanceSettings) -> com.magstrem.core.model.AppearanceSettings) =
        store.edit { it[Keys.appearance] = change(com.magstrem.core.model.AppearanceSettings.decode(it[Keys.appearance])).encode() }
    /** The validators a guide source's server sent with its last full download, and when (epoch ms). */
    suspend fun epgValidators(sourceId: Long): Pair<Long, String>? = store.data.first()[Keys.epgValidators].orEmpty()
        .firstOrNull { it.startsWith("$sourceId|") }?.split('|', limit = 3)?.takeIf { it.size == 3 }?.let { (it[1].toLongOrNull() ?: 0L) to it[2] }

    /** Servers that broke downloads over HTTP/2, each with when that was seen ("host|millis"). */
    suspend fun http1Hosts(): Map<String, Long> = store.data.first()[Keys.http1Hosts].orEmpty()
        .mapNotNull { e -> e.split('|', limit = 2).takeIf { it.size == 2 }?.let { (h, t) -> t.toLongOrNull()?.let { h to it } } }.toMap()

    suspend fun setHttp1Host(host: String, at: Long?) = store.edit { prefs ->
        val rest = prefs[Keys.http1Hosts].orEmpty().filterNot { it.substringBefore('|') == host }.toSet()
        prefs[Keys.http1Hosts] = if (at == null) rest else rest + "$host|$at"
    }

    suspend fun setEpgValidators(sourceId: Long, fetchedAt: Long, encoded: String?) = store.edit { prefs ->
        val rest = prefs[Keys.epgValidators].orEmpty().filterNot { it.startsWith("$sourceId|") }.toSet()
        prefs[Keys.epgValidators] = if (encoded == null) rest else rest + "$sourceId|$fetchedAt|$encoded"
    }

    /** Rows the viewer hid on Movies / TV Shows; shown again by switching them back on. */
    val hiddenRows: Flow<Set<String>> = store.data.map { it[Keys.hiddenRows] ?: emptySet() }
    suspend fun setRowHidden(id: String, hidden: Boolean) = store.edit {
        val cur = it[Keys.hiddenRows] ?: emptySet()
        it[Keys.hiddenRows] = if (hidden) cur + id else cur - id
    }

    /** The viewer's row order on one tab (row ids, top first); empty = the app's own order. */
    fun rowOrder(type: com.magstrem.core.model.VodContentType): Flow<List<String>> =
        store.data.map { p -> p[stringPreferencesKey("row_order_${type.name}")].orEmpty().split('\n').filter { it.isNotBlank() } }
    suspend fun setRowOrder(type: com.magstrem.core.model.VodContentType, ids: List<String>) =
        store.edit { it[stringPreferencesKey("row_order_${type.name}")] = ids.joinToString("\n") }

    /** Rows the viewer made by merging catalog rows (both tabs). */
    val customRows: Flow<List<com.magstrem.core.model.CustomRow>> = store.data.map { com.magstrem.core.model.CustomRow.decode(it[Keys.customRows]) }
    suspend fun setCustomRows(rows: List<com.magstrem.core.model.CustomRow>) = store.edit { it[Keys.customRows] = com.magstrem.core.model.CustomRow.encode(rows) }

    /**
     * On-demand sources in the viewer's order (source ids, first preferred; providers, servers and add-ons alike);
     * empty = the order they were added. Add-ons keep their relative order from it for streams and catalog rows.
     */
    val addonOrder: Flow<List<Long>> = store.data.map { p -> p[Keys.addonOrder].orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() } }
    suspend fun setAddonOrder(ids: List<Long>) = store.edit { it[Keys.addonOrder] = ids.joinToString(",") }

    /** The same order under its wider name: every on-demand source, not only add-ons. */
    val sourceOrder: Flow<List<Long>> get() = addonOrder
    suspend fun setSourceOrder(ids: List<Long>) = setAddonOrder(ids)

    /** Title page: show only streams that play here (on by default), remembered between visits. */
    val onlyPlayable: Flow<Boolean> = store.data.map { it[Keys.onlyPlayable] ?: true }
    suspend fun setOnlyPlayable(on: Boolean) = store.edit { it[Keys.onlyPlayable] = on }

    /** Which links films and episodes play from: the viewer's provider, add-ons, or both (and which first). */
    val vodLinks: Flow<com.magstrem.core.model.VodLinks> = store.data.map { com.magstrem.core.model.VodLinks.of(it[Keys.vodLinks]) }
    suspend fun setVodLinks(links: com.magstrem.core.model.VodLinks) = store.edit { it[Keys.vodLinks] = links.name }

    /** The TMDB invitation on Movies / TV Shows was answered with Not now (it does not come back). */
    val tmdbBannerDismissed: Flow<Boolean> = store.data.map { it[Keys.tmdbBannerDismissed] ?: false }
    suspend fun setTmdbBannerDismissed(dismissed: Boolean = true) = store.edit { it[Keys.tmdbBannerDismissed] = dismissed }

    /** Expanding a trailer turns its sound on (other playback is lowered, not paused). On by default. */
    val trailerAutoUnmute: Flow<Boolean> = store.data.map { it[Keys.trailerAutoUnmute] ?: true }
    suspend fun setTrailerAutoUnmute(on: Boolean) = store.edit { it[Keys.trailerAutoUnmute] = on }

    /** The last channel and unfinished titles in the TV's Play Next row (on unless turned off). */
    val homeScreenRow: Flow<Boolean> = store.data.map { it[Keys.homeScreenRow] ?: true }
    suspend fun setHomeScreenRow(on: Boolean) = store.edit { it[Keys.homeScreenRow] = on }

    /** Fan View opens by itself when the programme on now is matched to a live game (off by default). */
    val fanViewAutoOpen: Flow<Boolean> = store.data.map { it[Keys.fanViewAutoOpen] ?: false }
    suspend fun setFanViewAutoOpen(on: Boolean) = store.edit { it[Keys.fanViewAutoOpen] = on }

    /** Developer option (honoured in debug builds only, see DeveloperOptions): Fan View plays a simulated game. */
    val simulateLiveSports: Flow<Boolean> = store.data.map { it[Keys.simulateLiveSports] ?: false }
    suspend fun setSimulateLiveSports(on: Boolean) = store.edit { it[Keys.simulateLiveSports] = on }

    /** Width of the picture in Fan View, in percent of the screen: 65 (default) or 70. */
    val fanViewSplit: Flow<Int> = store.data.map { (it[Keys.fanViewSplit] ?: 65).let { v -> if (v == 70) 70 else 65 } }
    suspend fun setFanViewSplit(percent: Int) = store.edit { it[Keys.fanViewSplit] = if (percent == 70) 70 else 65 }

    /** Set once the setup wizard finished or was skipped, so it never comes back on its own. */
    val onboardingDone: Flow<Boolean> = store.data.map { it[Keys.onboardingDone] ?: false }
    suspend fun setOnboardingDone(done: Boolean = true) = store.edit { it[Keys.onboardingDone] = done }

    /** Media sources switched off for one on-demand tab ([type] MOVIE or SERIES). */
    val vodExcluded: Flow<Set<String>> = store.data.map { it[Keys.vodExcluded] ?: emptySet() }

    suspend fun vodExcludedSources(type: com.magstrem.core.model.VodContentType): Set<Long> =
        vodExcluded.first().mapNotNull { e -> e.split(':').takeIf { it.size == 2 && it[1] == type.name }?.get(0)?.toLongOrNull() }.toSet()

    suspend fun setVodSourceEnabled(sourceId: Long, type: com.magstrem.core.model.VodContentType, enabled: Boolean) = store.edit {
        val key = "$sourceId:${type.name}"
        val cur = it[Keys.vodExcluded] ?: emptySet()
        it[Keys.vodExcluded] = if (enabled) cur - key else cur + key
    }

    /** Which on-demand tab the remote's on-demand button opens: MOVIE (default), SERIES or LAST. */
    val vodLanding: Flow<String> = store.data.map { it[Keys.vodLanding] ?: "MOVIE" }
    val vodLastTab: Flow<String> = store.data.map { it[Keys.vodLast] ?: "MOVIE" }
    suspend fun setVodLanding(value: String) = store.edit { it[Keys.vodLanding] = value }
    suspend fun setVodLastTab(value: String) = store.edit { it[Keys.vodLast] = value }

    suspend fun setDeadChannelCheck(enabled: Boolean) = store.edit { it[Keys.deadCheck] = enabled }
    suspend fun setHideDeadChannels(enabled: Boolean) = store.edit { it[Keys.hideDead] = enabled }
    suspend fun setOsdTimeoutSeconds(seconds: Int) = store.edit { it[Keys.osdTimeout] = if (seconds == 0) 0 else seconds.coerceIn(2, 10) }
    /** Saves the SpatialPosters choices. A different server address drops the consent to send it the TMDB key. */
    suspend fun setSpatialPosters(sp: com.magstrem.core.model.SpatialPostersPrefs) = store.edit {
        val url = sp.baseUrl.trim()
        val sameServer = it[Keys.spUrl].orEmpty() == url
        it[Keys.spEnabled] = sp.enabled
        it[Keys.spUrl] = url
        it[Keys.spStyle] = sp.badgeStyle.name
        it[Keys.spBadges] = sp.badges
        it[Keys.spRankings] = sp.rankings
        it[Keys.spShareKey] = sp.shareTmdbKey && sameServer
    }

    /**
     * "Set up for this TV": the values the setup replaced, as `name=value` pairs, so it can be undone; null
     * when nothing was applied (or it was undone).
     */
    val deviceSetupUndo: Flow<Map<String, String>?> = store.data.map { p ->
        p[Keys.setupUndo]?.split(';')?.mapNotNull { kv -> kv.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }?.toMap()
    }

    /** Writes the settings the device setup owns in one step; [undo] is what to restore later, null clears it. */
    suspend fun writeDeviceSetup(s: AppSettings, undo: Map<String, String>?) = store.edit {
        it[Keys.bufferProfile] = s.bufferProfile.name
        it[Keys.frameRateMode] = s.frameRateMode.name
        it[Keys.frameRateModeVod] = s.frameRateModeVod.name
        it[Keys.livePreviews] = s.livePreviews
        it[Keys.posterDepth] = s.posterDepth
        it[Keys.vodDiskCache] = s.vodDiskCache
        it[Keys.timeshiftMinutes] = s.timeshiftMinutes.coerceIn(0, 120)
        if (undo == null) it.remove(Keys.setupUndo) else it[Keys.setupUndo] = undo.entries.joinToString(";") { (k, v) -> "$k=$v" }
    }
    suspend fun setPassthroughOff(formats: Set<com.magstrem.core.model.PassthroughFormat>) =
        store.edit { it[Keys.passthroughOff] = formats.joinToString(",") { f -> f.name } }
    suspend fun setStereoDownmix(on: Boolean) = store.edit { it[Keys.stereoDownmix] = on }

    /** Saves caption settings. Changing the service address clears consent: a new host must be agreed to again. */
    suspend fun setCaptions(c: CaptionSettings) = store.edit {
        val oldUrl = it[Keys.capUrl].orEmpty()
        it[Keys.capProvider] = c.provider.name
        it[Keys.capUrl] = c.cloudBaseUrl.trim()
        it[Keys.capModel] = c.cloudModel.trim()
        it[Keys.capLang] = c.language.trim().lowercase()
        it[Keys.capTranslate] = c.translateToEnglish
        it[Keys.capDelay] = c.delaySeconds.coerceIn(0, 10)
        val consent = if (oldUrl != c.cloudBaseUrl.trim()) null else c.consentHost
        if (consent == null) it.remove(Keys.capConsent) else it[Keys.capConsent] = consent
    }

    /** Records explicit consent to send audio to [host] (only for the currently configured service). */
    suspend fun grantCaptionConsent(host: String?) = store.edit { if (host == null) it.remove(Keys.capConsent) else it[Keys.capConsent] = host }

    /**
     * Every setting as text, for a backup. Left out: what only makes sense on this TV or for profile ids that a
     * restore renumbers (active profile, last channel, per-profile Home layouts, internal keyed values).
     */
    suspend fun exportPreferences(): Map<String, String> = store.data.first().asMap().mapNotNull { (k, v) ->
        if (k.name in LOCAL_ONLY || k.name.startsWith("home_rows_") || k.name.startsWith("kv_")) return@mapNotNull null
        val encoded = when (v) {
            is Boolean -> "b:$v"
            is Int -> "i:$v"
            is Long -> "l:$v"
            is String -> "s:$v"
            else -> return@mapNotNull null
        }
        k.name to encoded
    }.toMap()

    /** Writes settings from a backup ([exportPreferences]); unknown kinds and local-only keys are skipped. */
    suspend fun importPreferences(values: Map<String, String>) = store.edit { p ->
        values.forEach { (name, encoded) ->
            if (name in LOCAL_ONLY || name.startsWith("home_rows_") || name.startsWith("kv_") || encoded.length < 2 || encoded[1] != ':') return@forEach
            val raw = encoded.substring(2)
            when (encoded[0]) {
                'b' -> raw.toBooleanStrictOrNull()?.let { p[booleanPreferencesKey(name)] = it }
                'i' -> raw.toIntOrNull()?.let { p[intPreferencesKey(name)] = it }
                'l' -> raw.toLongOrNull()?.let { p[longPreferencesKey(name)] = it }
                's' -> p[stringPreferencesKey(name)] = raw
            }
        }
    }

    /** Small keyed values that do not deserve their own schema (pinned versions, throughput estimates). */
    suspend fun keyed(name: String): String? = store.data.first()[stringPreferencesKey("kv_$name")]
    suspend fun setKeyed(name: String, value: String?) = store.edit { if (value == null) it.remove(stringPreferencesKey("kv_$name")) else it[stringPreferencesKey("kv_$name")] = value }

    private inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E =
        name?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: default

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
    suspend fun setStartUp(startUp: com.magstrem.core.model.StartUp) = store.edit { it[Keys.startUp] = startUp.name }
    suspend fun setContinueUnfinished(on: Boolean) = store.edit { it[Keys.continueUnfinished] = on }
    suspend fun setAutoUpdate(on: Boolean) = store.edit { it[Keys.autoUpdate] = on }

    /** Where the viewer was as the app went to the background (for "Where you left off" and unfinished films). */
    suspend fun leftPlace(): com.magstrem.core.model.LeftPlace? = com.magstrem.core.model.LeftPlace.decode(store.data.first()[Keys.leftPlace])
    suspend fun setLeftPlace(place: com.magstrem.core.model.LeftPlace?) = store.edit { if (place == null) it.remove(Keys.leftPlace) else it[Keys.leftPlace] = place.encode() }
}

/** Settings a backup never carries (they belong to this TV or to profile ids a restore renumbers). */
// phone_remote: a backup or transfer from another TV never opens this one to phones on its network.
private val LOCAL_ONLY = setOf("active_profile_id", "last_channel_id", "left_place", "phone_remote")
