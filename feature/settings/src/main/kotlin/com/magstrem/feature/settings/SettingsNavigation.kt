package com.magstrem.feature.settings

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import kotlinx.serialization.Serializable

@Serializable data object SettingsRoute
@Serializable data class AddSourceRoute(val kind: String)
@Serializable data object EpgReviewRoute
@Serializable data object DiagnosticsRoute
@Serializable data object HomeLayoutRoute
@Serializable data object HiddenChannelsRoute
@Serializable data object ParentalLocksRoute
@Serializable data object MediaSourcesRoute
@Serializable data class AddServerRoute(val kind: String)
@Serializable data object PlexLinkRoute
@Serializable data object MetadataKeysRoute
@Serializable data object LicensesRoute
@Serializable data object CaptionSettingsRoute
@Serializable data object CompanionRoute
@Serializable data object DeviceSetupRoute
@Serializable data object GuideLookRoute
@Serializable data object RemoteButtonsRoute
@Serializable data object SpatialPostersRoute

enum class SourceKind { M3U, XTREAM, EPG }

fun NavGraphBuilder.settingsScreens(
    onAddSource: (SourceKind) -> Unit,
    onOpenEpgReview: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenProfiles: () -> Unit,
    onOpenHomeLayout: () -> Unit,
    onOpenHidden: () -> Unit,
    onOpenMediaSources: () -> Unit,
    onAddServer: (MediaServerKind) -> Unit,
    onPlexLink: () -> Unit,
    onMetadataKeys: () -> Unit,
    onOpenSports: () -> Unit,
    onOpenLicenses: () -> Unit,
    onOpenCaptions: () -> Unit,
    onOpenCompanion: () -> Unit,
    onBack: () -> Unit,
    onOpenDeviceSetup: () -> Unit = {},
    onOpenGuideLook: () -> Unit = {},
    onOpenRemoteButtons: () -> Unit = {},
    onOpenSpatialPosters: () -> Unit = {},
    onOpenParental: () -> Unit = {},
    onOpenProviderHealth: () -> Unit = {},
    onOpenPerformanceCheck: () -> Unit = {},
    /** The one entry screen for keys and add-on addresses (QR from a phone, paste, or typed). */
    onEnterSecret: (com.magstrem.core.data.integrations.SecretKind) -> Unit = {},
    /** Row order, visibility and merged rows of one on-demand tab. */
    onEditRows: (com.magstrem.core.model.VodContentType) -> Unit = {},
) {
    composable<RowEditorRoute> { LargeRows { RowEditorScreen() } }
    composable<SettingsRoute> { LargeRows { SettingsScreen(onAddSource, onOpenEpgReview, onOpenDiagnostics, onOpenProfiles, onOpenHomeLayout, onOpenHidden, onOpenMediaSources, onMetadataKeys, onOpenSports, onOpenLicenses, onOpenCaptions, onOpenCompanion, onOpenDeviceSetup = onOpenDeviceSetup, onOpenGuideLook = onOpenGuideLook, onOpenRemoteButtons = onOpenRemoteButtons, onOpenSpatialPosters = onOpenSpatialPosters, onOpenParental = onOpenParental, onOpenProviderHealth = onOpenProviderHealth, onOpenPerformanceCheck = onOpenPerformanceCheck, onAddAddon = { onAddServer(MediaServerKind.ADDON) }, onEditRows = onEditRows) } }
    composable<PerformanceCheckRoute> { LargeRows { PerformanceCheckScreen() } }
    composable<SpatialPostersRoute> { LargeRows { SpatialPostersSettingsScreen(onEnterSecret = onEnterSecret) } }
    composable<ProviderHealthRoute> { LargeRows { ProviderHealthScreen(onEdit = onBack) } }
    composable<ApiKeyEntryRoute> { LargeRows { ApiKeyEntryScreen(onSaved = onBack, onCancelled = onBack) } }
    composable<RemoteButtonsRoute> { LargeRows { RemoteButtonsScreen() } }
    composable<GuideLookRoute> { LargeRows { GuideLookScreen() } }
    composable<CompanionRoute> { LargeRows { CompanionScreen() } }
    composable<DeviceSetupRoute> { LargeRows { DeviceSetupScreen() } }
    composable<CaptionSettingsRoute> { LargeRows { CaptionSettingsScreen() } }
    composable<LicensesRoute> { LargeRows { LicensesScreen() } }
    composable<MediaSourcesRoute> { LargeRows { MediaSourcesScreen(onAddServer, onPlexLink, onMetadataKeys, onEditRows) } }
    composable<AddServerRoute> { LargeRows { AddServerScreen(onDone = onBack) } }
    composable<PlexLinkRoute> { LargeRows { PlexLinkScreen(onDone = onBack) } }
    composable<MetadataKeysRoute> { LargeRows { ApiKeysSettingsScreen(onEnterSecret = onEnterSecret) } }
    composable<HomeLayoutRoute> { LargeRows { HomeLayoutScreen() } }
    composable<HiddenChannelsRoute> { LargeRows { HiddenChannelsScreen() } }
    composable<ParentalLocksRoute> { LargeRows { ParentalLocksScreen() } }
    composable<AddSourceRoute> { LargeRows { AddSourceScreen(onDone = onBack) } }
    composable<EpgReviewRoute> { LargeRows { EpgReviewScreen() } }
    composable<DiagnosticsRoute> { LargeRows { DiagnosticsScreen() } }
}

/** Every settings screen reads from across the room: bigger rows, the focused row's whole description. */
@androidx.compose.runtime.Composable
private fun LargeRows(content: @androidx.compose.runtime.Composable () -> Unit) =
    androidx.compose.runtime.CompositionLocalProvider(com.magstrem.core.designsystem.LocalLargeRows provides true, content = content)
