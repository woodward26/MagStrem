package com.magstrem.core.data.di

import android.util.Xml
import com.magstrem.core.common.ApplicationScope
import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.data.playlists.PlaylistParser
import com.magstrem.data.xmltv.XmltvParser
import com.magstrem.data.xtream.XtreamClient
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

const val DEFAULT_USER_AGENT = "MagStremAI/0.1 (Android TV)"

@Module
@InstallIn(SingletonComponent::class)
object DataModule {
    @Provides @Dispatcher(MagDispatcher.IO) fun ioDispatcher(): CoroutineDispatcher = Dispatchers.IO
    @Provides @Dispatcher(MagDispatcher.DEFAULT) fun defaultDispatcher(): CoroutineDispatcher = Dispatchers.Default

    @Provides @Singleton @ApplicationScope
    fun appScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * One shared client (connection pool + dispatcher). No logging interceptor: request URLs carry
     * credentials. Long read timeout because playlist/XMLTV bodies can be tens of megabytes.
     */
    /** The resolver every request goes through; switched at run time from Settings (see DnsSwitch). */
    @Provides @Singleton
    fun switchableDns(): com.magstrem.core.data.net.SwitchableDns = com.magstrem.core.data.net.SwitchableDns()

    @Provides @Singleton
    fun cachingDns(dns: com.magstrem.core.data.net.SwitchableDns): com.magstrem.core.data.net.CachingDns = com.magstrem.core.data.net.CachingDns(delegate = dns)

    @Provides @Singleton
    fun okHttp(dns: com.magstrem.core.data.net.CachingDns): OkHttpClient = OkHttpClient.Builder()
        // Name lookups are remembered for five minutes; a failed connection forgets the address it used.
        .dns(dns).eventListenerFactory(dns.events)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.MINUTES)
        .retryOnConnectionFailure(true)
        .build()

    @Provides fun playlistParser(): PlaylistParser {
        // Told once if the native parsers cannot be used (missing ABI, load error, a failure in the library): the
        // Kotlin parsers then do the work. Logged on the TV only.
        com.magstrem.core.nativecore.NativeBridge.listener = { android.util.Log.w("MagNative", it) }
        return PlaylistParser { Xml.newPullParser() }
    }
    @Provides fun xmltvParser(): XmltvParser = XmltvParser { Xml.newPullParser() }
    @Provides fun xtream(http: OkHttpClient): XtreamClient = XtreamClient(http, DEFAULT_USER_AGENT)
}

/** Base URLs of the online services, in their own module so tests can point them at local servers. */
@Module
@InstallIn(SingletonComponent::class)
object EndpointsModule {
    @Provides fun mediaEndpoints() = com.magstrem.core.data.media.MediaEndpoints()
    @Provides fun metadataEndpoints() = com.magstrem.core.data.media.MetadataEndpoints()
    @Provides fun sportsEndpoints() = com.magstrem.core.data.sports.SportsEndpoints()
    @Provides fun weTrakrEndpoints() = com.magstrem.core.data.wetrakr.WeTrakrEndpoints()
}
