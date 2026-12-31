package com.riyadm.syncpipit.ui.settings

import android.app.AlarmManager
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.syncpipit.LocalApp
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.Schedule
import com.riyadm.syncpipit.core.model.SyncRun
import com.riyadm.syncpipit.core.util.ScheduleCalculator
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.nav.Route
import com.riyadm.syncpipit.ui.components.Notice
import com.riyadm.syncpipit.ui.components.Section
import com.riyadm.syncpipit.ui.components.Tone
import com.riyadm.syncpipit.ui.components.pipitItem
import java.time.DayOfWeek
import java.time.ZoneId
import java.time.format.TextStyle

private val intervals = listOf(5, 15, 30, 60, 120, 240, 360, 720, 1440)

@Composable
fun ScheduleSettingsScreen(nav: Navigator) {
    val app = LocalApp.current
    val pairs by app.pairs.pairs.collectAsStateWithLifecycle(emptyList())
    val lastRuns by app.activity.lastRunPerPair().collectAsStateWithLifecycle(emptyMap())
    SettingsScreen(stringResource(R.string.schedule_title), nav::back) { settings ->
        val s = settings.value
        item { NextRun(s.schedule, s.autosync, pairs, lastRuns, { nav.open(Route.SyncSettings) }, Modifier.pipitItem()) }
        item { ScheduleEditor(s.schedule, { schedule -> settings.update { it.copy(schedule = schedule) } }, Modifier.pipitItem()) }
        if (s.schedule is Schedule.Weekly) item { ExactTimes(Modifier.pipitItem()) }
        val own = pairs.count { it.schedule != null }
        if (own > 0) item { FootNote(pluralStringResource(R.plurals.schedule_own, own, own), Modifier.pipitItem()) }
    }
}

/** Android 14 and later let apps wake up at an exact time only if the user agrees. */
@Composable
private fun ExactTimes(modifier: Modifier) {
    if (Build.VERSION.SDK_INT < 31) return
    val context = LocalContext.current
    val alarms = context.getSystemService(AlarmManager::class.java)
    var allowed by remember { mutableStateOf(alarms.canScheduleExactAlarms()) }
    LifecycleResumeEffect(Unit) {
        allowed = alarms.canScheduleExactAlarms()
        onPauseOrDispose {}
    }
    if (allowed) return
    Notice(stringResource(R.string.schedule_exact), Tone.NEUTRAL, modifier, icon = painterResource(R.drawable.ic_schedule)) {
        TextButton({ context.openOrElse(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, "package:${context.packageName}".toUri())) {} }) { Text(stringResource(R.string.action_allow)) }
    }
}

@Composable
private fun NextRun(schedule: Schedule, autosync: Boolean, pairs: List<FolderPair>, lastRuns: Map<String, SyncRun>, onAutosync: () -> Unit, modifier: Modifier) {
    val now = System.currentTimeMillis()
    val zone = ZoneId.systemDefault()
    val following = pairs.filter { it.enabled && it.schedule == null }
    val next = if (following.isEmpty()) {
        ScheduleCalculator.next(schedule, now, now, zone)
    } else {
        following.mapNotNull { ScheduleCalculator.next(schedule, lastRuns[it.id]?.startedAt, now, zone) }.minOrNull()
    }
    if (!autosync) {
        Notice(stringResource(R.string.schedule_autosync_off), Tone.WARNING, modifier, icon = painterResource(R.drawable.ic_sync_disabled)) {
            TextButton(onAutosync) { Text(stringResource(R.string.schedule_open_sync)) }
        }
        return
    }
    val text = when {
        next == null -> stringResource(R.string.schedule_next_never)
        next <= now -> stringResource(R.string.schedule_next_soon)
        else -> dayAndTime(next)
    }
    Notice(text, Tone.NEUTRAL, modifier, title = stringResource(R.string.schedule_next), icon = painterResource(R.drawable.ic_schedule))
}

/** Interval, weekdays with times, or manual only. Used for the app-wide schedule, and usable for a pair's own. */
@Composable
fun ScheduleEditor(schedule: Schedule, onChange: (Schedule) -> Unit, modifier: Modifier = Modifier) {
    // Switching the kind back and forth brings back what was set before.
    var minutes by rememberSaveable { mutableIntStateOf((schedule as? Schedule.Every)?.minutes ?: 120) }
    var days by rememberSaveable { mutableStateOf((schedule as? Schedule.Weekly)?.days?.toList() ?: (1..7).toList()) }
    var times by rememberSaveable { mutableStateOf((schedule as? Schedule.Weekly)?.minutesOfDay ?: listOf(2 * 60)) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Section(stringResource(R.string.schedule_when)) {
            Column(Modifier.selectableGroup().padding(horizontal = 16.dp)) {
                RadioLine(stringResource(R.string.schedule_interval), schedule is Schedule.Every) { onChange(Schedule.Every(minutes)) }
                RadioLine(stringResource(R.string.schedule_weekly), schedule is Schedule.Weekly) { onChange(Schedule.Weekly(days.toSet(), times)) }
                RadioLine(stringResource(R.string.schedule_manual), schedule is Schedule.Manual, summary = stringResource(R.string.schedule_manual_summary)) { onChange(Schedule.Manual) }
            }
        }
        when (schedule) {
            Schedule.Manual -> Unit
            is Schedule.Every -> {
                Section(stringResource(R.string.schedule_how_often)) {
                    Column(Modifier.selectableGroup().padding(horizontal = 16.dp)) {
                        (intervals + schedule.minutes).distinct().sorted().forEach { option ->
                            RadioLine(intervalText(option), option == schedule.minutes) { minutes = option; onChange(Schedule.Every(option)) }
                        }
                    }
                }
                FootNote(stringResource(if (schedule.minutes < 15) R.string.schedule_note_short else R.string.schedule_note))
            }
            is Schedule.Weekly -> {
                Section(stringResource(R.string.schedule_days)) {
                    DayPicker(schedule.days) { days = it.toList(); onChange(schedule.copy(days = it)) }
                }
                Section(stringResource(R.string.schedule_times)) {
                    TimePickerRow(schedule.minutesOfDay) { times = it; onChange(schedule.copy(minutesOfDay = it)) }
                }
                FootNote(stringResource(R.string.schedule_note))
            }
        }
    }
}

/** The last chosen day cannot be switched off; "manual" is the way to stop. */
@Composable
private fun DayPicker(days: Set<Int>, onChange: (Set<Int>) -> Unit) {
    val locale = locale()
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        weekDays(locale).forEach { day: DayOfWeek ->
            val chosen = day.value in days
            val full = day.getDisplayName(TextStyle.FULL_STANDALONE, locale)
            FilterChip(
                chosen,
                { if (!chosen) onChange(days + day.value) else if (days.size > 1) onChange(days - day.value) },
                { Text(day.getDisplayName(TextStyle.SHORT_STANDALONE, locale), Modifier.widthIn(min = 28.dp), textAlign = TextAlign.Center) },
                Modifier.heightIn(min = 40.dp).semantics { contentDescription = full },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimePickerRow(times: List<Int>, onChange: (List<Int>) -> Unit) {
    val context = LocalContext.current
    var adding by rememberSaveable { mutableStateOf(false) }
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        times.sorted().forEach { minute ->
            val text = timeText(context, minute)
            val remove = stringResource(R.string.schedule_remove_time, text)
            InputChip(
                selected = false,
                onClick = { if (times.size > 1) onChange(times - minute) },
                label = { Text(text) },
                modifier = Modifier.heightIn(min = 40.dp).semantics { if (times.size > 1) contentDescription = remove },
                trailingIcon = if (times.size > 1) ({ Icon(painterResource(R.drawable.ic_close), null, Modifier.size(18.dp)) }) else null,
            )
        }
        AssistChip(
            { adding = true },
            { Text(stringResource(R.string.schedule_add_time)) },
            Modifier.heightIn(min = 40.dp),
            leadingIcon = { Icon(painterResource(R.drawable.ic_add), null, Modifier.size(18.dp)) },
        )
    }
    if (adding) {
        val state = rememberTimePickerState(8, 0, DateFormat.is24HourFormat(context))
        TimePickerDialog(
            onDismissRequest = { adding = false },
            confirmButton = {
                TextButton({ adding = false; onChange((times + (state.hour * 60 + state.minute)).distinct().sorted()) }) { Text(stringResource(R.string.schedule_add_time)) }
            },
            title = { Text(stringResource(R.string.schedule_add_time), style = MaterialTheme.typography.labelLarge) },
            dismissButton = { TextButton({ adding = false }) { Text(stringResource(R.string.action_cancel)) } },
        ) { TimePicker(state) }
    }
}
