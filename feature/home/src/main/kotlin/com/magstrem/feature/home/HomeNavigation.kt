package com.magstrem.feature.home

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import kotlinx.serialization.Serializable

@Serializable
data object HomeRoute

fun NavGraphBuilder.homeScreen(
    onPlay: (Long) -> Unit,
    onOpenCategory: (playlistId: Long, categoryId: Long) -> Unit,
    onAddPlaylist: () -> Unit,
    onSwitchProfile: () -> Unit,
    onSearch: () -> Unit,
    onGuide: () -> Unit,
    onPlayReminder: (com.magstrem.core.model.Reminder) -> Unit,
    onResume: (com.magstrem.core.model.ResumeEntry) -> Unit,
    onOpenMedia: (com.magstrem.core.model.MediaItem) -> Unit,
    onOpenFixture: (String) -> Unit,
    onMultiView: (Long) -> Unit,
    onDeviceSetup: () -> Unit = {},
) {
    composable<HomeRoute> { HomeScreen(onPlay, onOpenCategory, onAddPlaylist, onSwitchProfile, onSearch, onGuide, onPlayReminder, onResume, onOpenMedia, onOpenFixture, onMultiView, onDeviceSetup = onDeviceSetup) }
}
