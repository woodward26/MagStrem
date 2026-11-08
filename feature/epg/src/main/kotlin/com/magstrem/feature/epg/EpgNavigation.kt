package com.magstrem.feature.epg

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import kotlinx.serialization.Serializable

@Serializable data class GuideRoute(val playlistId: Long = -1)
@Serializable data class AssignGuideRoute(val channelId: Long)
@Serializable data object RecordingsRoute

fun NavGraphBuilder.epgScreens(onPlay: (Long) -> Unit, onPlayRecording: (Long) -> Unit, onBack: () -> Unit) {
    composable<GuideRoute> { GuideScreen(onPlay = onPlay) }
    composable<RecordingsRoute> { RecordingsScreen(onPlay = onPlayRecording) }
    composable<AssignGuideRoute> { AssignGuideScreen(onDone = onBack) }
}
