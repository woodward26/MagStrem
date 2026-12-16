package com.magstrem.tv

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.magstrem.core.data.sports.SportsRepository
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.TickerItem
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Feeds the score ticker. It fetches only while the ticker is on a screen ([setActive]): during full-screen
 * playback only when the viewer has it shown over live channels (one small request a minute beside the stream).
 * Scores refresh every minute; the repository refreshes headlines every ten.
 */
@HiltViewModel
class TickerViewModel @Inject constructor(private val sports: SportsRepository, settings: SettingsRepository) : ViewModel() {
    private val active = MutableStateFlow(false)
    private val _items = MutableStateFlow<List<TickerItem>>(emptyList())
    val items: StateFlow<List<TickerItem>> = _items.asStateFlow()
    val enabled: StateFlow<Boolean> = settings.tickerEnabled.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val look: StateFlow<com.magstrem.core.model.TickerLook> = settings.tickerLook.stateIn(viewModelScope, SharingStarted.Eagerly, com.magstrem.core.model.TickerLook())
    private var lastFetch = 0L

    init {
        viewModelScope.launch {
            combine(active, settings.tickerEnabled, settings.tickerFeeds) { a, e, f -> Triple(a, e, f) }.collectLatest { (on, enabled, feeds) ->
                if (!enabled || feeds.isEmpty()) { _items.value = emptyList(); return@collectLatest }
                if (!on) return@collectLatest
                // Moving between screens toggles the ticker; do not refetch on every move.
                val since = System.currentTimeMillis() - lastFetch
                if (since < REFRESH_MS && _items.value.isNotEmpty()) delay(REFRESH_MS - since)
                while (true) {
                    runCatching { sports.ticker(feeds) }.onSuccess { _items.value = it }
                    lastFetch = System.currentTimeMillis()
                    delay(REFRESH_MS)
                }
            }
        }
    }

    fun setActive(on: Boolean) { active.value = on }

    private companion object { const val REFRESH_MS = 60_000L }
}
