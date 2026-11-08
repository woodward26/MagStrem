package com.magstrem.core.data

import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * The app-wide client caps a whole call at 10 minutes (right for playlist and guide downloads). Live
 * streams, timeshift and recordings are single calls that last for hours, so they use this variant:
 * no total-call limit, but a 30 s read timeout so a stalled server is still noticed and retried.
 * Shares the connection pool and dispatcher with the base client.
 */
fun OkHttpClient.forStreaming(): OkHttpClient = newBuilder()
    .callTimeout(0, TimeUnit.MILLISECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .build()
