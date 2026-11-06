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

enum class SourceKind { M3U, XTREAM, EPG }

fun NavGraphBuilder.settingsScreens(
    onAddSource: (SourceKind) -> Unit,
    onOpenEpgReview: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenProfiles: () -> Unit,
    onOpenHomeLayout: () -> Unit,
    onOpenHidden: () -> Unit,
    onBack: () -> Unit,
) {
    composable<SettingsRoute> { SettingsScreen(onAddSource, onOpenEpgReview, onOpenDiagnostics, onOpenProfiles, onOpenHomeLayout, onOpenHidden) }
    composable<HomeLayoutRoute> { HomeLayoutScreen() }
    composable<HiddenChannelsRoute> { HiddenChannelsScreen() }
    composable<AddSourceRoute> { AddSourceScreen(onDone = onBack) }
    composable<EpgReviewRoute> { EpgReviewScreen() }
    composable<DiagnosticsRoute> { DiagnosticsScreen() }
}
