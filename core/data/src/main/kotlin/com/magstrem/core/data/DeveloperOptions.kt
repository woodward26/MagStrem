package com.magstrem.core.data

import android.content.Context
import android.content.pm.ApplicationInfo
import com.magstrem.core.datastore.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Tools for developing the app, present in debug builds only. A release build is not debuggable, so [available] is
 * false there and every option reads as off, whatever was stored (a restored backup cannot switch one on).
 */
@Singleton
class DeveloperOptions internal constructor(
    val available: Boolean,
    private val settings: SettingsRepository,
) {
    @Inject constructor(@ApplicationContext context: Context, settings: SettingsRepository) :
        this((context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0, settings)

    /** "Simulate Live Sports Data": Fan View offers a made-up game on any channel, fed by the mock provider. */
    val simulateLiveSports: Flow<Boolean> = if (available) settings.simulateLiveSports else flowOf(false)

    suspend fun simulatingLiveSports(): Boolean = available && settings.simulateLiveSports.first()

    suspend fun setSimulateLiveSports(on: Boolean) {
        if (available) settings.setSimulateLiveSports(on)
    }
}
