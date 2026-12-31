package com.riyadm.syncpipit.ui.main.common

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.contract.Blocker
import com.riyadm.syncpipit.core.contract.SyncPhase
import com.riyadm.syncpipit.core.model.HoldReason
import com.riyadm.syncpipit.core.model.PairHold
import com.riyadm.syncpipit.core.model.ProviderGroup
import com.riyadm.syncpipit.core.model.RunResult
import com.riyadm.syncpipit.core.model.SkipReason
import com.riyadm.syncpipit.core.model.SyncMethod
import com.riyadm.syncpipit.core.model.SyncRun
import com.riyadm.syncpipit.core.model.Trigger
import com.riyadm.syncpipit.ui.components.Tone
import com.riyadm.syncpipit.ui.components.sentence

@get:StringRes
val SyncMethod.title: Int
    get() = when (this) {
        SyncMethod.TWO_WAY -> R.string.method_two_way
        SyncMethod.UPLOAD_ONLY -> R.string.method_upload_only
        SyncMethod.UPLOAD_THEN_DELETE -> R.string.method_upload_then_delete
        SyncMethod.UPLOAD_MIRROR -> R.string.method_upload_mirror
        SyncMethod.DOWNLOAD_ONLY -> R.string.method_download_only
        SyncMethod.DOWNLOAD_THEN_DELETE -> R.string.method_download_then_delete
        SyncMethod.DOWNLOAD_MIRROR -> R.string.method_download_mirror
    }

/** One sentence that names every place where files can disappear. */
@get:StringRes
val SyncMethod.explanation: Int
    get() = when (this) {
        SyncMethod.TWO_WAY -> R.string.method_two_way_text
        SyncMethod.UPLOAD_ONLY -> R.string.method_upload_only_text
        SyncMethod.UPLOAD_THEN_DELETE -> R.string.method_upload_then_delete_text
        SyncMethod.UPLOAD_MIRROR -> R.string.method_upload_mirror_text
        SyncMethod.DOWNLOAD_ONLY -> R.string.method_download_only_text
        SyncMethod.DOWNLOAD_THEN_DELETE -> R.string.method_download_then_delete_text
        SyncMethod.DOWNLOAD_MIRROR -> R.string.method_download_mirror_text
    }

@get:DrawableRes
val SyncMethod.arrow: Int
    get() = when {
        this == SyncMethod.TWO_WAY -> R.drawable.ic_arrow_both
        uploads -> R.drawable.ic_arrow_down
        else -> R.drawable.ic_arrow_up
    }

/** Whether sync itself can remove files from the remote. */
val SyncMethod.deletesRemote: Boolean
    get() = this == SyncMethod.TWO_WAY || this == SyncMethod.UPLOAD_MIRROR || this == SyncMethod.DOWNLOAD_THEN_DELETE

@get:DrawableRes
val ProviderGroup.icon: Int
    get() = when (this) {
        ProviderGroup.CLOUD -> R.drawable.ic_cloud
        ProviderGroup.SELF_HOSTED -> R.drawable.ic_dns
        ProviderGroup.NETWORK -> R.drawable.ic_lan
        ProviderGroup.OBJECT_STORAGE -> R.drawable.ic_database
    }

/** Why a pair is not syncing by itself, short enough for a pill. */
@get:StringRes
val Blocker.short: Int
    get() = when (this) {
        Blocker.AUTOSYNC_OFF -> R.string.blocker_autosync_off
        Blocker.PAIR_OFF -> R.string.blocker_pair_off
        Blocker.PAIR_AUTOSYNC_OFF -> R.string.blocker_pair_autosync_off
        Blocker.NEEDS_REVIEW -> R.string.blocker_needs_review
        Blocker.STORAGE_PERMISSION -> R.string.blocker_storage_permission
        Blocker.SIGN_IN_REQUIRED -> R.string.blocker_sign_in
        Blocker.NO_INTERNET -> R.string.blocker_no_internet
        Blocker.WAITING_FOR_WIFI -> R.string.blocker_waiting_for_wifi
        Blocker.METERED_WIFI -> R.string.blocker_metered_wifi
        Blocker.WIFI_NOT_ALLOWED -> R.string.blocker_wifi_not_allowed
        Blocker.WIFI_NAME_UNKNOWN -> R.string.blocker_wifi_name_unknown
        Blocker.ROAMING -> R.string.blocker_roaming
        Blocker.SLOW_MOBILE -> R.string.blocker_slow_mobile
        Blocker.NOT_CHARGING -> R.string.blocker_not_charging
        Blocker.BATTERY_LOW -> R.string.blocker_battery_low
        Blocker.BATTERY_SAVER -> R.string.blocker_battery_saver
        Blocker.ACCOUNT_WIFI_ONLY -> R.string.blocker_account_wifi_only
    }

/** The same as a full sentence, saying what will make it sync again. */
@get:StringRes
val Blocker.sentence: Int
    get() = when (this) {
        Blocker.AUTOSYNC_OFF -> R.string.blocker_autosync_off_text
        Blocker.PAIR_OFF -> R.string.blocker_pair_off_text
        Blocker.PAIR_AUTOSYNC_OFF -> R.string.blocker_pair_autosync_off_text
        Blocker.NEEDS_REVIEW -> R.string.blocker_needs_review_text
        Blocker.STORAGE_PERMISSION -> R.string.blocker_storage_permission_text
        Blocker.SIGN_IN_REQUIRED -> R.string.blocker_sign_in_text
        Blocker.NO_INTERNET -> R.string.blocker_no_internet_text
        Blocker.WAITING_FOR_WIFI -> R.string.blocker_waiting_for_wifi_text
        Blocker.METERED_WIFI -> R.string.blocker_metered_wifi_text
        Blocker.WIFI_NOT_ALLOWED -> R.string.blocker_wifi_not_allowed_text
        Blocker.WIFI_NAME_UNKNOWN -> R.string.blocker_wifi_name_unknown_text
        Blocker.ROAMING -> R.string.blocker_roaming_text
        Blocker.SLOW_MOBILE -> R.string.blocker_slow_mobile_text
        Blocker.NOT_CHARGING -> R.string.blocker_not_charging_text
        Blocker.BATTERY_LOW -> R.string.blocker_battery_low_text
        Blocker.BATTERY_SAVER -> R.string.blocker_battery_saver_text
        Blocker.ACCOUNT_WIFI_ONLY -> R.string.blocker_account_wifi_only_text
    }

@get:DrawableRes
val Blocker.icon: Int
    get() = when (this) {
        Blocker.AUTOSYNC_OFF, Blocker.PAIR_OFF, Blocker.PAIR_AUTOSYNC_OFF -> R.drawable.ic_sync_disabled
        Blocker.NEEDS_REVIEW -> R.drawable.ic_preview
        Blocker.STORAGE_PERMISSION -> R.drawable.ic_folder
        Blocker.SIGN_IN_REQUIRED -> R.drawable.ic_key
        Blocker.NO_INTERNET -> R.drawable.ic_cloud_off
        Blocker.WAITING_FOR_WIFI, Blocker.METERED_WIFI, Blocker.WIFI_NOT_ALLOWED, Blocker.WIFI_NAME_UNKNOWN, Blocker.ACCOUNT_WIFI_ONLY -> R.drawable.ic_wifi
        Blocker.ROAMING, Blocker.SLOW_MOBILE -> R.drawable.ic_signal
        Blocker.NOT_CHARGING -> R.drawable.ic_charging
        Blocker.BATTERY_LOW, Blocker.BATTERY_SAVER -> R.drawable.ic_battery_alert
    }

data class StatusLook(val text: String, val tone: Tone, @DrawableRes val icon: Int)

@Composable
fun PairStatus.look(): StatusLook = when (this) {
    PairStatus.Syncing -> StatusLook(stringResource(R.string.status_syncing), Tone.ACCENT, R.drawable.ic_sync)
    PairStatus.Queued -> StatusLook(stringResource(R.string.status_queued), Tone.ACCENT, R.drawable.ic_schedule)
    PairStatus.Off -> StatusLook(stringResource(R.string.status_off), Tone.NEUTRAL, R.drawable.ic_pause)
    PairStatus.Held -> StatusLook(stringResource(R.string.status_held), Tone.WARNING, R.drawable.ic_warning)
    PairStatus.NeedsReview -> StatusLook(stringResource(R.string.status_needs_review), Tone.WARNING, R.drawable.ic_preview)
    PairStatus.SignIn -> StatusLook(stringResource(R.string.status_sign_in), Tone.ERROR, R.drawable.ic_key)
    PairStatus.StoragePermission -> StatusLook(stringResource(R.string.status_storage), Tone.ERROR, R.drawable.ic_error)
    is PairStatus.Failed ->
        if (run.result == RunResult.PARTIAL) {
            StatusLook(pluralStringResource(R.plurals.status_files_failed, run.failed, run.failed), Tone.ERROR, R.drawable.ic_sync_problem)
        } else {
            StatusLook(stringResource(R.string.status_failed), Tone.ERROR, R.drawable.ic_sync_problem)
        }
    is PairStatus.Conflicts -> StatusLook(pluralStringResource(R.plurals.status_conflicts, count, count), Tone.WARNING, R.drawable.ic_conflict)
    is PairStatus.Waiting -> StatusLook(stringResource(blocker.short), Tone.NEUTRAL, blocker.icon)
    PairStatus.NeverSynced -> StatusLook(stringResource(R.string.status_never), Tone.NEUTRAL, R.drawable.ic_schedule)
    PairStatus.UpToDate -> StatusLook(stringResource(R.string.status_up_to_date), Tone.SUCCESS, R.drawable.ic_check_circle)
}

@get:StringRes
val SyncPhase.label: Int
    get() = when (this) {
        SyncPhase.IDLE -> R.string.phase_idle
        SyncPhase.WAKING_SERVER -> R.string.phase_waking
        SyncPhase.SCANNING_DEVICE -> R.string.phase_scanning_device
        SyncPhase.SCANNING_REMOTE -> R.string.phase_scanning_remote
        SyncPhase.COMPARING -> R.string.phase_comparing
        SyncPhase.TRANSFERRING -> R.string.phase_transferring
        SyncPhase.CLEANING_UP -> R.string.phase_cleaning
        SyncPhase.CANCELLING -> R.string.phase_cancelling
    }

@get:StringRes
val Trigger.label: Int
    get() = when (this) {
        Trigger.MANUAL -> R.string.trigger_manual
        Trigger.SCHEDULE -> R.string.trigger_schedule
        Trigger.INSTANT -> R.string.trigger_instant
        Trigger.RETRY -> R.string.trigger_retry
        Trigger.AUTOMATION -> R.string.trigger_automation
        Trigger.PREVIEW -> R.string.trigger_preview
    }

@get:StringRes
val SkipReason.label: Int
    get() = when (this) {
        SkipReason.EXCLUDED -> R.string.skip_excluded
        SkipReason.HIDDEN -> R.string.skip_hidden
        SkipReason.NOT_INCLUDED -> R.string.skip_not_included
        SkipReason.TOO_LARGE -> R.string.skip_too_large
        SkipReason.DUPLICATE_ON_REMOTE -> R.string.skip_duplicate
        SkipReason.CASE_COLLISION -> R.string.skip_case
        SkipReason.INVALID_NAME -> R.string.skip_invalid_name
        SkipReason.UNREADABLE -> R.string.skip_unreadable
        SkipReason.WAITING_TO_DELETE -> R.string.skip_waiting_to_delete
        SkipReason.CHANGING -> R.string.skip_changing
        SkipReason.CONFLICT_PENDING -> R.string.skip_conflict
        SkipReason.SYMLINK -> R.string.skip_symlink
        SkipReason.HELD -> R.string.skip_held
    }

/** What was withheld, and why. */
@Composable
fun heldText(hold: PairHold): String = when (hold.reason) {
    HoldReason.MASS_DELETE -> pluralStringResource(R.plurals.held_mass_delete, hold.deletes, hold.deletes)
    HoldReason.SOURCE_EMPTY -> pluralStringResource(R.plurals.held_source_empty, hold.deletes, hold.deletes)
    HoldReason.NOT_REVIEWED -> stringResource(R.string.card_review_text)
}

@Composable
fun SyncRun.look(): StatusLook = when (result) {
    RunResult.RUNNING -> StatusLook(stringResource(R.string.run_running), Tone.ACCENT, R.drawable.ic_sync)
    RunResult.SUCCESS -> StatusLook(stringResource(R.string.run_success), Tone.SUCCESS, R.drawable.ic_check_circle)
    RunResult.PARTIAL ->
        if (failed > 0) {
            StatusLook(pluralStringResource(R.plurals.status_files_failed, failed, failed), Tone.ERROR, R.drawable.ic_sync_problem)
        } else {
            StatusLook(stringResource(R.string.run_partial), Tone.WARNING, R.drawable.ic_sync_problem)
        }
    RunResult.FAILED -> StatusLook(stringResource(R.string.run_failed), Tone.ERROR, R.drawable.ic_error)
    RunResult.CANCELLED -> StatusLook(stringResource(R.string.run_cancelled), Tone.NEUTRAL, R.drawable.ic_stop)
    RunResult.HELD -> StatusLook(stringResource(R.string.run_held), Tone.WARNING, R.drawable.ic_shield)
}

/** Why the last sync counts as failed. */
@Composable
fun failedText(run: SyncRun): String {
    val error = run.error
    return when {
        run.failed > 0 -> pluralStringResource(R.plurals.card_failed_files, run.failed, run.failed)
        error != null -> stringResource(error.kind.sentence)
        else -> stringResource(R.string.card_failed_text)
    }
}
