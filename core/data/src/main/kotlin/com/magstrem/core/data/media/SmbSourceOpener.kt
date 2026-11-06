package com.magstrem.core.data.media

import com.magstrem.core.model.SeekableSource
import com.magstrem.core.model.SeekableSourceOpener
import com.magstrem.data.mediaservers.SmbMediaClient
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import kotlinx.coroutines.runBlocking
import java.io.IOException
import javax.inject.Inject

/** Lets the player open `smb://<sourceId>/<path>` URIs through the source's cached share connection. */
class SmbSourceOpener @Inject constructor(private val sources: MediaSourceRepository) : SeekableSourceOpener {
    override fun canOpen(uri: String) = uri.startsWith("smb://")

    // Called on Media3's loader thread (never the main thread), so blocking here is acceptable.
    override fun open(uri: String): SeekableSource {
        val (sourceId, path) = SmbMediaClient.parseUri(uri) ?: throw IOException("Malformed share URI")
        return runBlocking { sources.shareFor(sourceId) }.open(path)
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class MediaBindings {
    @Binds @IntoSet abstract fun smbOpener(opener: SmbSourceOpener): SeekableSourceOpener
}
