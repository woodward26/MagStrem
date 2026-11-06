package com.magstrem.core.common

import javax.inject.Qualifier

enum class MagDispatcher { IO, DEFAULT }

@Qualifier
@Retention(AnnotationRetention.RUNTIME)
annotation class Dispatcher(val value: MagDispatcher)

/** Application-lifetime scope for work that must outlive a screen (e.g. persisting a watch event). */
@Qualifier
@Retention(AnnotationRetention.RUNTIME)
annotation class ApplicationScope
