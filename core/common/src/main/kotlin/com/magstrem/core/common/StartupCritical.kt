package com.magstrem.core.common

/**
 * Marks work that runs before the first frame (Application.onCreate / MainActivity.onCreate). Everything else is
 * lazy by default. Keep this list short and each item cheap (well under 16 ms on a low-end TV); grep for it to
 * audit the startup path. See docs/V1_SCOPE.md, "Startup".
 */
@Retention(AnnotationRetention.SOURCE)
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.CLASS)
annotation class StartupCritical(val why: String)
