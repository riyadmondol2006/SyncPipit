package com.riyadm.syncpipit.ui.components

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.model.Schedule
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

private val Intervals = listOf(5, 15, 30, 60, 120, 240, 360, 720, 1440)
private const val DAY = 24 * 60

@Composable
fun intervalText(minutes: Int): String = when {
    minutes % DAY == 0 -> pluralStringResource(R.plurals.sched_every_days, minutes / DAY, minutes / DAY)
    minutes % 60 == 0 -> pluralStringResource(R.plurals.sched_every_hours, minutes / 60, minutes / 60)
    else -> pluralStringResource(R.plurals.sched_every_minutes, minutes, minutes)
}

/** "Every 2 hours", or "Mon, Tue at 08:00, 20:00". */
@Composable
fun scheduleText(schedule: Schedule, formats: Formats): String = when (schedule) {
    Schedule.Manual -> stringResource(R.string.sched_manual)
    is Schedule.Every -> intervalText(schedule.minutes)
    is Schedule.Weekly -> {
        val times = schedule.minutesOfDay.sorted().joinToString { formats.minuteOfDay(it) }
        val locale = LocalConfiguration.current.locales[0]
        val days = if (schedule.days.size == 7) stringResource(R.string.sched_every_day) else weekDays().filter { it.value in schedule.days }.joinToString { it.short(locale) }
        stringResource(R.string.sched_days_at, days, times)
    }
}

/** Starts on the day the user's region starts the week. */
@Composable
private fun weekDays(): List<DayOfWeek> {
    val first = WeekFields.of(LocalConfiguration.current.locales[0]).firstDayOfWeek
    return List(7) { first.plus(it.toLong()) }
}

private fun DayOfWeek.short(locale: Locale): String = getDisplayName(TextStyle.SHORT_STANDALONE, locale)

/** Rows for a [Section]: manual, every so often, or fixed days and times. */
@Composable
fun ScheduleEditor(schedule: Schedule, formats: Formats, onChange: (Schedule) -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    val kinds = listOf(
        0 to stringResource(R.string.sched_kind_every),
        1 to stringResource(R.string.sched_kind_weekly),
        2 to stringResource(R.string.sched_manual),
    )
    val kind = when (schedule) { is Schedule.Every -> 0; is Schedule.Weekly -> 1; Schedule.Manual -> 2 }
    ChoiceRow(stringResource(R.string.sched_kind), kinds, kind, { chosen ->
        if (chosen != kind) {
            onChange(when (chosen) { 0 -> Schedule.Every(120); 1 -> Schedule.Weekly((1..7).toSet(), listOf(2 * 60)); else -> Schedule.Manual })
        }
    }, icon = painterResource(R.drawable.ic_schedule))

    when (schedule) {
        Schedule.Manual -> Unit
        is Schedule.Every -> {
            val custom = -1
            val shown = (Intervals + schedule.minutes).distinct().sorted().map { it to intervalText(it) } + (custom to stringResource(R.string.sched_custom))
            ChoiceRow(stringResource(R.string.sched_interval), shown, schedule.minutes, { if (it == custom) asking = true else onChange(Schedule.Every(it)) })
            if (asking) {
                val range = stringResource(R.string.sched_custom_range)
                TextDialog(
                    title = stringResource(R.string.sched_custom_title),
                    label = stringResource(R.string.sched_custom_label),
                    confirm = stringResource(R.string.main_ok),
                    onConfirm = { onChange(Schedule.Every(it.toInt())) },
                    onDismiss = { asking = false },
                    initial = schedule.minutes.toString(),
                    help = range,
                    number = true,
                    problem = { text -> range.takeIf { text.toIntOrNull() !in 5..30 * DAY } },
                )
            }
        }
        is Schedule.Weekly -> WeeklyRows(schedule, formats, onChange)
    }
}

@Composable
private fun WeeklyRows(schedule: Schedule.Weekly, formats: Formats, onChange: (Schedule) -> Unit) {
    var adding by rememberSaveable { mutableStateOf(false) }
    val locale = LocalConfiguration.current.locales[0]
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.sched_days), style = MaterialTheme.typography.bodyLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            weekDays().forEach { day ->
                val on = day.value in schedule.days
                // The last day stays: a schedule without days would silently never run.
                FilterChip(on, {
                    val days = if (on) schedule.days - day.value else schedule.days + day.value
                    if (days.isNotEmpty()) onChange(schedule.copy(days = days))
                }, { Text(day.short(locale)) })
            }
        }
        Text(stringResource(R.string.sched_times), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            schedule.minutesOfDay.sorted().forEach { minute ->
                val time = formats.minuteOfDay(minute)
                InputChip(
                    selected = false,
                    onClick = { if (schedule.minutesOfDay.size > 1) onChange(schedule.copy(minutesOfDay = schedule.minutesOfDay - minute)) },
                    label = { Text(time) },
                    trailingIcon = if (schedule.minutesOfDay.size > 1) {
                        { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.sched_remove_time, time), Modifier.size(18.dp)) }
                    } else null,
                )
            }
            AssistChip({ adding = true }, { Text(stringResource(R.string.sched_add_time)) }, leadingIcon = { Icon(painterResource(R.drawable.ic_add), null, Modifier.size(18.dp)) })
        }
    }
    if (adding) TimeDialog({ adding = false }) { minute -> onChange(schedule.copy(minutesOfDay = (schedule.minutesOfDay + minute).distinct().sorted())) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    val context = LocalContext.current
    val state = rememberTimePickerState(8, 0, DateFormat.is24HourFormat(context))
    TimePickerDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sched_add_time)) },
        confirmButton = { TextButton({ onDismiss(); onPick(state.hour * 60 + state.minute) }) { Text(stringResource(R.string.main_ok)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.main_cancel)) } },
    ) { TimePicker(state) }
}
