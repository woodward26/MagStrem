package com.magstrem.feature.livetv

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import kotlinx.serialization.Serializable

/** -1 means "not specified" (navigation args must be non-null primitives to stay simple). */
@Serializable
data class LiveTvRoute(val playlistId: Long = -1, val categoryId: Long = -1)

@Serializable
data class PlayerRoute(val channelId: Long)

fun NavGraphBuilder.liveTvScreens(
    onPlay: (channelId: Long) -> Unit,
    onAddPlaylist: () -> Unit,
    onExitPlayer: () -> Unit,
    onOpenGuide: () -> Unit,
    onAssignGuide: (channelId: Long) -> Unit,
    onMultiView: (channelId: Long) -> Unit,
    onExitMultiView: () -> Unit,
    onMultiViewMany: (List<Long>) -> Unit = { ids -> ids.firstOrNull()?.let(onMultiView) },
    keepsPlayingOnExit: () -> Boolean = { false },
    backIsGuide: () -> Boolean = keepsPlayingOnExit,
    onPlayCatchup: (String) -> Unit = {},
    onExitCatchup: () -> Unit = onExitPlayer,
    /** "Watch live" from catch-up: the channel as it airs now. */
    onWatchLive: (channelId: Long) -> Unit = onPlay,
    onVoiceNavigate: (com.magstrem.core.model.VoiceDestination) -> Unit = {},
    onVoiceSearch: (String) -> Unit = {},
) {
    composable<LiveTvRoute> { ChannelBrowserScreen(onPlay = onPlay, onAddPlaylist = onAddPlaylist, onAssignGuide = onAssignGuide) }
    composable<PlayerRoute> { PlayerScreen(onExit = onExitPlayer, onOpenGuide = onOpenGuide, onMultiView = onMultiView, onMultiViewMany = onMultiViewMany, keepsPlayingOnExit = keepsPlayingOnExit, backIsGuide = backIsGuide, onPlayCatchup = onPlayCatchup, onVoiceNavigate = onVoiceNavigate, onVoiceSearch = onVoiceSearch) }
    composable<MultiViewRoute> { MultiViewScreen(onExit = onExitMultiView) }
    composable<CatchupRoute> { CatchupPlayerScreen(onExit = onExitCatchup, onWatchLive = onWatchLive) }
}
