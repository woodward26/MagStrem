package com.magstrem.tv

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.magstrem.core.datastore.SettingsRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.runBlocking
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

@EntryPoint
@InstallIn(SingletonComponent::class)
interface TestSettingsEntryPoint { fun settings(): SettingsRepository }

/**
 * Marks the setup wizard as done before the activity starts, so a test begins on Home as a returning viewer would
 * (with "When the app opens" on Home and nothing left unfinished).
 * Tests whose name starts with "first launch" keep a fresh install, wizard and all. Goes after the Hilt rule.
 */
class OnboardingRule : TestRule {
    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            // Settings live in a process-wide store, so a "first launch" test must also undo what earlier tests set.
            val fresh = description.methodName.orEmpty().startsWith("first launch")
            val app = ApplicationProvider.getApplicationContext<Context>()
            runBlocking {
                val settings = EntryPointAccessors.fromApplication(app, TestSettingsEntryPoint::class.java).settings()
                settings.setOnboardingDone(!fresh)
                // Every test opens on Home: no start-up choice or place left over from an earlier test (a film left
                // in the player would otherwise reopen, as it does for a viewer).
                settings.setStartUp(com.magstrem.core.model.StartUp.HOME)
                settings.setLeftPlace(null)
            }
            base.evaluate()
        }
    }
}
