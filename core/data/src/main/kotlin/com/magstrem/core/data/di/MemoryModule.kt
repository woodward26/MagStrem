package com.magstrem.core.data.di

import com.magstrem.core.common.Trimmable
import com.magstrem.core.data.EpgRepository
import com.magstrem.core.data.SkipSegmentsRepository
import com.magstrem.core.data.customtv.CustomTvRepository
import com.magstrem.core.data.media.LibraryRepository
import com.magstrem.core.data.sports.SportsRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet

/** The caches the [com.magstrem.core.common.MemoryManager] trims when Android asks for memory back. */
@Module
@InstallIn(SingletonComponent::class)
abstract class MemoryModule {
    @Binds abstract fun http1Hosts(h: com.magstrem.core.data.StoredHttp1Hosts): com.magstrem.core.data.Http1Hosts
    @Binds abstract fun watchSource(s: com.magstrem.core.data.RepositoryWatchSource): com.magstrem.core.data.WatchSource
    @Binds @IntoSet abstract fun epg(r: EpgRepository): Trimmable
    @Binds @IntoSet abstract fun library(r: LibraryRepository): Trimmable
    @Binds @IntoSet abstract fun skips(r: SkipSegmentsRepository): Trimmable
    @Binds @IntoSet abstract fun sports(r: SportsRepository): Trimmable
    @Binds @IntoSet abstract fun customTv(r: CustomTvRepository): Trimmable
    @Binds @IntoSet abstract fun people(r: com.magstrem.core.data.people.PersonRepository): Trimmable
}
