package com.magstrem.core.model

enum class RecordingState { SCHEDULED, RECORDING, COMPLETED, FAILED, CANCELLED }

data class Recording(
    val id: Long,
    val playlistId: Long,
    val channelRemoteId: String,
    val channelName: String,
    val title: String,
    val episode: String?,
    val description: String?,
    val startMillis: Long,
    val stopMillis: Long,
    val prePaddingMs: Long,
    val postPaddingMs: Long,
    val state: RecordingState,
    val filePath: String?,
    val storageId: String,
    val bytes: Long,
    val recordedMs: Long,
    val error: String?,
    val seriesRuleId: Long?,
) {
    val recordFrom: Long get() = startMillis - prePaddingMs
    val recordUntil: Long get() = stopMillis + postPaddingMs
    val isPlayable: Boolean get() = filePath != null && bytes > 0 && (state == RecordingState.COMPLETED || state == RecordingState.RECORDING || state == RecordingState.FAILED)
}

data class SeriesRecordingRule(
    val id: Long,
    val playlistId: Long,
    /** The show, or with [byWord] the word every matching programme has in its title. */
    val title: String,
    /** Null = any channel on the playlist. */
    val channelRemoteId: String?,
    val newOnly: Boolean,
    val byWord: Boolean = false,
)

/** A programme a word rule would record, to show before it is saved. */
data class WordMatch(val title: String, val subTitle: String?, val channelName: String, val startMillis: Long, val stopMillis: Long)

sealed interface ScheduleResult {
    /** Saved. [conflicts] lists overlapping recordings that exceed the connection limit (saved anyway, flagged). */
    data class Scheduled(val recording: Recording, val conflicts: List<Recording>) : ScheduleResult
    data class AlreadyScheduled(val recording: Recording) : ScheduleResult
    data class Rejected(val reason: String) : ScheduleResult
}
