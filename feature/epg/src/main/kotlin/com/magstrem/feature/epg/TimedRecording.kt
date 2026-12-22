package com.magstrem.feature.epg

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.designsystem.GlassPanel
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.requestWhenReady
import com.magstrem.core.designsystem.tvRowGroup
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.Locale

/** The start and length picked for a recording at a set time. The start is never in the past, nor over two weeks away. */
data class TimedPick(val start: ZonedDateTime, val minutes: Int) {
    val startMs: Long get() = start.toInstant().toEpochMilli()
    val stopMs: Long get() = startMs + minutes * 60_000L

    /** Another day at the same clock time; a day that is out of range changes nothing. */
    fun moveDay(days: Long, nowMs: Long): TimedPick {
        val to = start.plusDays(days)
        return if (to.isBefore(earliest(nowMs, start.zone)) || to.isAfter(latest(nowMs, start.zone))) this else copy(start = to)
    }

    fun moveStart(minutes: Long, nowMs: Long): TimedPick =
        copy(start = start.plusMinutes(minutes).coerceIn(earliest(nowMs, start.zone), latest(nowMs, start.zone)))

    fun longer(minutes: Int): TimedPick = copy(minutes = (this.minutes + minutes).coerceIn(MIN_MINUTES, MAX_MINUTES))

    val lengthLabel: String
        get() = listOfNotNull((minutes / 60).takeIf { it > 0 }?.let { "$it h" }, (minutes % 60).takeIf { it > 0 }?.let { "$it min" }).joinToString(" ")

    fun dayLabel(today: LocalDate, locale: Locale = Locale.getDefault()): String = when (ChronoUnit.DAYS.between(today, start.toLocalDate())) {
        0L -> "Today"
        1L -> "Tomorrow"
        else -> start.format(DateTimeFormatter.ofPattern("EEEE d MMMM", locale))
    }

    companion object {
        const val MIN_MINUTES = 5
        const val MAX_MINUTES = 12 * 60
        private const val DAYS_AHEAD = 14L

        /** A programme still to come is offered with its own times; otherwise the next five minutes, for an hour. */
        fun opening(nowMs: Long, slotStart: Long?, slotStop: Long?, zone: ZoneId = ZoneId.systemDefault()): TimedPick =
            if (slotStart != null && slotStop != null && slotStart > nowMs) {
                TimedPick(Instant.ofEpochMilli(slotStart).atZone(zone), ((slotStop - slotStart) / 60_000).toInt().coerceIn(MIN_MINUTES, MAX_MINUTES))
            } else {
                TimedPick(earliest(nowMs, zone), 60)
            }

        /** The next whole five minutes. */
        private fun earliest(nowMs: Long, zone: ZoneId): ZonedDateTime {
            val now = Instant.ofEpochMilli(nowMs).atZone(zone).truncatedTo(ChronoUnit.MINUTES)
            return now.plusMinutes(5L - now.minute % 5)
        }

        private fun latest(nowMs: Long, zone: ZoneId): ZonedDateTime = earliest(nowMs, zone).plusDays(DAYS_AHEAD)
    }
}

/** "Record at a set time": a day, a start and a length for one channel, for when the guide has nothing (or is wrong). */
@Composable
internal fun TimedRecordingPanel(
    channelName: String,
    pick: TimedPick,
    fmt: java.text.DateFormat,
    onChange: ((TimedPick) -> TimedPick) -> Unit,
    onRecord: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier,
) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestWhenReady() }
    fun now() = System.currentTimeMillis()

    @Composable
    fun Choice(label: String, value: String, vararg steps: Pair<String, () -> Unit>) {
        Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp))
        Text(value, Modifier.testTag("timed-${label.lowercase()}"), style = MaterialTheme.typography.headlineSmall)
        Row(Modifier.tvRowGroup().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            steps.forEach { (text, act) -> MagButton(text, act, compact = true) }
        }
    }

    GlassPanel(modifier.fillMaxHeight().width(520.dp).padding(vertical = 16.dp, horizontal = 12.dp)) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text("Record at a set time", style = MaterialTheme.typography.headlineSmall)
                Text(channelName, style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
            }
            item {
                Choice(
                    "Day", pick.dayLabel(LocalDate.now(pick.start.zone)),
                    "Day before" to { onChange { it.moveDay(-1, now()) } }, "Day after" to { onChange { it.moveDay(1, now()) } },
                )
            }
            item {
                Choice(
                    "Start", fmt.format(Date(pick.startMs)),
                    "−1 h" to { onChange { it.moveStart(-60, now()) } }, "+1 h" to { onChange { it.moveStart(60, now()) } },
                    "−5 min" to { onChange { it.moveStart(-5, now()) } }, "+5 min" to { onChange { it.moveStart(5, now()) } },
                )
            }
            item {
                Choice(
                    "Length", pick.lengthLabel,
                    "−15 min" to { onChange { it.longer(-15) } }, "+15 min" to { onChange { it.longer(15) } }, "+1 h" to { onChange { it.longer(60) } },
                )
                Text(
                    "Ends at ${fmt.format(Date(pick.stopMs))}. Records exactly these times.",
                    style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary, modifier = Modifier.padding(top = 6.dp),
                )
            }
            item {
                Row(Modifier.tvRowGroup().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    MagButton("Record", onRecord, Modifier.focusRequester(first))
                    MagButton("Close", onClose)
                }
            }
        }
    }
}
