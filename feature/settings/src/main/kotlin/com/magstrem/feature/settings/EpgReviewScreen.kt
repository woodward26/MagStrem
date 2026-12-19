package com.magstrem.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.data.EpgRepository
import com.magstrem.core.model.EpgSuggestion
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.GlassPanel
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.StateMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class EpgReviewViewModel @Inject constructor(private val epg: EpgRepository) : ViewModel() {
    val suggestions: StateFlow<List<EpgSuggestion>?> = epg.observeSuggestions()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun confirm(row: EpgSuggestion) = viewModelScope.launch { epg.confirm(row.playlistId, row.remoteId) }
    fun reject(row: EpgSuggestion) = viewModelScope.launch { epg.reject(row.playlistId, row.remoteId) }
}

@Composable
fun EpgReviewScreen(viewModel: EpgReviewViewModel = hiltViewModel()) {
    val rows by viewModel.suggestions.collectAsStateWithLifecycle()
    AmbientBackground {
        val list = rows ?: return@AmbientBackground
        if (list.isEmpty()) {
            StateMessage("Nothing to review", "All guide links are either exact or confident matches.", Modifier.align(Alignment.Center))
            return@AmbientBackground
        }
        LazyColumn(contentPadding = PaddingValues(horizontal = com.magstrem.core.designsystem.Spacing.PageHorizontal, vertical = 40.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item {
                Column(Modifier.padding(bottom = 8.dp)) {
                    Text("Review guide matches", style = MaterialTheme.typography.displaySmall)
                    Text("Confirm to use the guide for a channel, or reject a wrong match. Rejected pairs are not suggested again.", style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary)
                }
            }
            items(list, key = { "${it.playlistId}:${it.remoteId}" }) { row ->
                GlassPanel(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(row.channelName, style = MaterialTheme.typography.titleLarge)
                            Text(
                                "→ ${row.epgDisplayName ?: row.epgChannelId}  (${row.epgChannelId})",
                                style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary,
                            )
                            Text("Confidence ${(row.confidence * 100).toInt()}%\u2003${row.reason}", style = MaterialTheme.typography.labelMedium, color = MagColors.TextSecondary)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MagButton("Confirm", { viewModel.confirm(row) })
                            MagButton("Reject", { viewModel.reject(row) })
                        }
                    }
                }
            }
        }
    }
}
