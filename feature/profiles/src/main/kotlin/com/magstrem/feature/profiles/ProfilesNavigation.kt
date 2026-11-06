package com.magstrem.feature.profiles

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import kotlinx.serialization.Serializable

@Serializable data object ProfilePickerRoute
@Serializable data object ManageProfilesRoute

fun NavGraphBuilder.profileScreens(onPicked: () -> Unit, onManage: () -> Unit) {
    composable<ProfilePickerRoute> { ProfilePickerScreen(onPicked = onPicked, onManage = onManage) }
    composable<ManageProfilesRoute> { ManageProfilesScreen() }
}
