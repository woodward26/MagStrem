package com.magstrem.feature.livetv

/** The Timeshift on/off button's rules, apart from the player so they are unit-tested. */
internal object TimeshiftToggle {
    /** The buffer length when the viewer turns timeshift on with none set in Settings. */
    const val DEFAULT_MINUTES = 30

    /** Minutes of timeshift to run: the viewer's choice for this visit when made, else Settings (0 = off). */
    fun minutes(settingMinutes: Int, override: Int?): Int = (override ?: settingMinutes).coerceAtLeast(0)

    /** The override after one press: on becomes off; off becomes on, with the Settings length or the default. */
    fun toggled(settingMinutes: Int, override: Int?): Int =
        if (minutes(settingMinutes, override) > 0) 0 else settingMinutes.takeIf { it > 0 } ?: DEFAULT_MINUTES
}
