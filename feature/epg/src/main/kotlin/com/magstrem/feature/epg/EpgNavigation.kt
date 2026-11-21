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
    /** Opens the three-pane catch-up guide on a channel (-1: the first). */
    onCatchupGuide: (Long) -> Unit = {},
    /** Plays one of the viewer's own channels (Custom TV) in the on-demand player. */
    onPlayCustomChannel: (Long) -> Unit = {},
    onCustomTv: () -> Unit = {},
) {
    composable<GuideRoute> { GuideScreen(onPlay = onPlay, onAssignGuide = onAssignGuide, onCustomize = onCustomize, onPlayCatchup = onPlayCatchup, onExit = onBack, onCatchupGuide = onCatchupGuide, onCustomTv = onCustomTv) }
    composable<CustomTvRoute> { CustomTvScreen(onPlay = onPlayCustomChannel, onBack = onBack) }
    composable<CatchupGuideRoute> { CatchupGuideScreen(onPlay = onPlay, onPlayCatchup = onPlayCatchup, onBack = onBack) }
    composable<RecordingsRoute> { RecordingsScreen(onPlay = onPlayRecording) }
    composable<AssignGuideRoute> { AssignGuideScreen(onDone = onBack) }
}
