package com.magstrem.feature.epg

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import kotlinx.serialization.Serializable

/** -1 means "not specified". [categoryId] opens the guide on one group (Home's category row). */
@Serializable data class GuideRoute(val playlistId: Long = -1, val categoryId: Long = -1)
@Serializable data class AssignGuideRoute(val channelId: Long)
@Serializable data object RecordingsRoute

fun NavGraphBuilder.epgScreens(
    onPlay: (Long) -> Unit, onPlayRecording: (Long) -> Unit, onBack: () -> Unit, onAssignGuide: (Long) -> Unit = {}, onCustomize: () -> Unit = {},
    /** Plays a catch-up item (an encoded media key) in the on-demand player. */
    onPlayCatchup: (String) -> Unit = {},
) {
    composable<GuideRoute> { GuideScreen(onPlay = onPlay, onAssignGuide = onAssignGuide, onCustomize = onCustomize, onPlayCatchup = onPlayCatchup, onExit = onBack) }
    composable<RecordingsRoute> { RecordingsScreen(onPlay = onPlayRecording) }
    composable<AssignGuideRoute> { AssignGuideScreen(onDone = onBack) }
}
