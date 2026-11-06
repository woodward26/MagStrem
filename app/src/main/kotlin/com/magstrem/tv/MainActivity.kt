package com.magstrem.tv

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.tv.material3.Icon
import androidx.tv.material3.NavigationDrawer
import androidx.tv.material3.NavigationDrawerItem
import androidx.tv.material3.Text
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.designsystem.MagStremTheme
import com.magstrem.feature.home.HomeRoute
import com.magstrem.feature.home.homeScreen
import com.magstrem.feature.livetv.LiveTvRoute
import com.magstrem.feature.livetv.PlayerRoute
import com.magstrem.feature.livetv.liveTvScreens
import com.magstrem.feature.settings.AddSourceRoute
import com.magstrem.feature.settings.DiagnosticsRoute
import com.magstrem.feature.settings.EpgReviewRoute
import com.magstrem.feature.settings.SettingsRoute
import com.magstrem.feature.settings.SourceKind
import com.magstrem.feature.settings.settingsScreens
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var settings: SettingsRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MagStremTheme { MagStremNavHost(settings, firstLaunch = savedInstanceState == null) }
        }
    }
}

private data class TopLevel(val label: String, val icon: ImageVector, val route: Any)

private val topLevel = listOf(
    TopLevel("Home", Icons.Filled.Home, HomeRoute),
    TopLevel("Live TV", Icons.AutoMirrored.Filled.List, LiveTvRoute()),
    TopLevel("Settings", Icons.Filled.Settings, SettingsRoute),
)

@Composable
private fun MagStremNavHost(settings: SettingsRepository, firstLaunch: Boolean) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val destination = entry?.destination
    val inPlayer = destination?.hasRoute<PlayerRoute>() == true

    var autoPlayChecked by rememberSaveable { mutableStateOf(!firstLaunch) }
    LaunchedEffect(Unit) {
        if (autoPlayChecked) return@LaunchedEffect
        autoPlayChecked = true
        val s = settings.current()
        val last = s.lastChannelId
        if (s.autoPlayLastChannel && last != null) nav.navigate(PlayerRoute(last))
    }

    NavigationDrawer(
        drawerContent = {
            if (!inPlayer) {
                Column(Modifier.fillMaxHeight().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp, androidx.compose.ui.Alignment.CenterVertically)) {
                    topLevel.forEach { item ->
                        val selected = when (item.route) {
                            HomeRoute -> destination?.hasRoute<HomeRoute>() == true
                            SettingsRoute -> destination?.hasRoute<SettingsRoute>() == true
                            else -> destination?.hasRoute<LiveTvRoute>() == true
                        }
                        NavigationDrawerItem(
                            selected = selected,
                            onClick = { nav.navigateTopLevel(item.route) },
                            leadingContent = { Icon(item.icon, contentDescription = null) },
                        ) { Text(item.label) }
                    }
                }
            }
        },
    ) {
        NavHost(navController = nav, startDestination = HomeRoute, modifier = Modifier) {
            homeScreen(
                onPlay = { nav.navigate(PlayerRoute(it)) },
                onOpenCategory = { p, c -> nav.navigate(LiveTvRoute(p, c)) },
                onAddPlaylist = { nav.navigate(AddSourceRoute(SourceKind.M3U.name)) },
            )
            liveTvScreens(
                onPlay = { nav.navigate(PlayerRoute(it)) },
                onAddPlaylist = { nav.navigate(AddSourceRoute(SourceKind.M3U.name)) },
                onExitPlayer = { if (!nav.popBackStack()) nav.navigate(HomeRoute) },
            )
            settingsScreens(
                onAddSource = { nav.navigate(AddSourceRoute(it.name)) },
                onOpenEpgReview = { nav.navigate(EpgReviewRoute) },
                onOpenDiagnostics = { nav.navigate(DiagnosticsRoute) },
                onBack = { nav.popBackStack() },
            )
        }
    }
}

private fun NavHostController.navigateTopLevel(route: Any) = navigate(route) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

