package com.magstrem.core.data

import com.magstrem.core.data.media.KeyTestResult
import com.magstrem.core.data.media.MetadataRepository
import com.magstrem.core.data.wetrakr.WeTrakrRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keys a paired phone may send to the TV (Settings → API keys & scrobbling, or the phone's "API keys" tab). Each is
 * checked with the service before it is saved; the phone gets the answer, never a stored key back.
 */
interface CompanionKeyActions {
    /** Masks and statuses only. */
    fun state(): ByokConfigState
    suspend fun setTmdb(apiKey: String?, readToken: String?): KeyTestResult
    suspend fun setOmdb(key: String): KeyTestResult
    suspend fun setWeTrakrAppKey(appKey: String): KeyTestResult
}

@Singleton
class DefaultCompanionKeyActions @Inject constructor(
    private val vault: ByokCredentialStore,
    private val metadata: MetadataRepository,
    private val weTrakr: WeTrakrRepository,
) : CompanionKeyActions {
    override fun state() = vault.state.value
    override suspend fun setTmdb(apiKey: String?, readToken: String?) = metadata.testTmdb(apiKey, readToken)
    override suspend fun setOmdb(key: String): KeyTestResult {
        // OMDb has no free check that does not spend the viewer's daily quota: saved as given.
        if (key.isBlank()) return KeyTestResult(false, "Enter an OMDb key")
        vault.setOmdb(key)
        return KeyTestResult(true, "OMDb key saved")
    }
    override suspend fun setWeTrakrAppKey(appKey: String) = weTrakr.testAppKey(appKey)
}

@Module
@InstallIn(SingletonComponent::class)
abstract class CompanionKeysModule {
    @Binds abstract fun bind(impl: DefaultCompanionKeyActions): CompanionKeyActions
}
