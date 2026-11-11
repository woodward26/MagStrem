package com.magstrem.feature.profiles

import com.magstrem.core.designsystem.tvRowGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import com.magstrem.core.designsystem.TvLazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.GlassPanel
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.MagFocusSurface
import com.magstrem.core.designsystem.TvTextField
import com.magstrem.core.model.Profile

@Composable
fun ProfileAvatar(profile: Profile, size: androidx.compose.ui.unit.Dp = 96.dp) {
    Box(
        Modifier.size(size).clip(CircleShape).background(MagColors.profile(profile.colorIndex)),
        contentAlignment = Alignment.Center,
    ) {
        Text(profile.name.take(1).uppercase().ifEmpty { "?" }, style = MaterialTheme.typography.displaySmall, color = Color(0xFF101318))
    }
}

/** "Who's watching?" — shown at launch when more than one profile exists, and from the Home header. */
@Composable
fun ProfilePickerScreen(onPicked: () -> Unit, onManage: () -> Unit, viewModel: ProfilesViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    AmbientBackground {
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(32.dp)) {
            Text("Who's watching?", style = MaterialTheme.typography.displaySmall)
            TvLazyRow(horizontalArrangement = Arrangement.spacedBy(28.dp), contentPadding = PaddingValues(16.dp)) {
                items(s.profiles, key = { it.id }) { p ->
                    MagFocusSurface(onClick = { viewModel.pick(p, onPicked) }, modifier = Modifier.width(170.dp)) {
                        Column(Modifier.fillMaxWidth().padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            ProfileAvatar(p)
                            Text(p.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (p.id == s.activeId) Text("Current", style = MaterialTheme.typography.labelMedium, color = MagColors.TextSecondary)
                        }
                    }
                }
            }
            MagButton("Manage profiles", onManage)
        }
    }
}

@Composable
fun ManageProfilesScreen(viewModel: ProfilesViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    AmbientBackground {
        LazyColumn(contentPadding = PaddingValues(horizontal = 56.dp, vertical = 40.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Profiles", style = MaterialTheme.typography.displaySmall)
                    Text("Each profile has its own favourites, watch history, hidden channels, reminders and home layout. Playlists and guides are shared.", style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary)
                }
            }
            items(s.profiles, key = { it.id }) { p ->
                GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        ProfileAvatar(p, 56.dp)
                        Text(p.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        MagButton("Edit", { viewModel.startEdit(p) })
                        MagButton(if (s.pendingDelete == p.id) "Press again to delete" else "Delete", { viewModel.delete(p) }, enabled = s.profiles.size > 1)
                    }
                }
            }
            item { MagButton("Add profile", viewModel::startCreate, Modifier.padding(top = 8.dp)) }
            s.message?.let { item { Text(it, color = MagColors.Live, style = MaterialTheme.typography.bodyLarge) } }
            s.editing?.let { editing ->
                item {
                    GlassPanel(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Text(if (editing.id == 0L) "New profile" else "Edit profile", style = MaterialTheme.typography.headlineSmall)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                                ProfileAvatar(Profile(0, s.draftName, s.draftColor), 72.dp)
                                MagButton("Change colour", viewModel::nextColor)
                            }
                            TvTextField(s.draftName, viewModel::setName, "Name", Modifier.width(520.dp), onImeAction = { viewModel.save() })
                            Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                MagButton("Save", { viewModel.save() })
                                MagButton("Cancel", viewModel::cancelEdit)
                            }
                        }
                    }
                }
            }
        }
    }
}
