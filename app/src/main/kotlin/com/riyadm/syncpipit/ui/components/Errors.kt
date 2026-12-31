package com.riyadm.syncpipit.ui.components

import androidx.annotation.StringRes
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.core.model.ErrorKind

/** What went wrong, in one plain sentence. */
@get:StringRes
val ErrorKind.sentence: Int
    get() = when (this) {
        ErrorKind.NO_NETWORK -> R.string.err_no_network
        ErrorKind.HOST_NOT_FOUND -> R.string.err_host_not_found
        ErrorKind.TIMEOUT -> R.string.err_timeout
        ErrorKind.SIGN_IN_EXPIRED -> R.string.err_sign_in_expired
        ErrorKind.ACCESS_DENIED -> R.string.err_access_denied
        ErrorKind.QUOTA_FULL -> R.string.err_quota_full
        ErrorKind.DEVICE_FULL -> R.string.err_device_full
        ErrorKind.RATE_LIMITED -> R.string.err_rate_limited
        ErrorKind.LOCAL_FOLDER_MISSING -> R.string.err_local_folder_missing
        ErrorKind.REMOTE_FOLDER_MISSING -> R.string.err_remote_folder_missing
        ErrorKind.LOCAL_NOT_WRITABLE -> R.string.err_local_not_writable
        ErrorKind.FILE_CHANGED -> R.string.err_file_changed
        ErrorKind.FILE_TOO_LARGE -> R.string.err_file_too_large
        ErrorKind.INVALID_NAME -> R.string.err_invalid_name
        ErrorKind.CERTIFICATE -> R.string.err_certificate
        ErrorKind.HOST_KEY -> R.string.err_host_key
        ErrorKind.NOT_ENCRYPTED -> R.string.err_not_encrypted
        ErrorKind.VERIFY_FAILED -> R.string.err_verify_failed
        ErrorKind.STORAGE_PERMISSION -> R.string.err_storage_permission
        ErrorKind.SERVER_ERROR -> R.string.err_server_error
        ErrorKind.CANCELLED -> R.string.err_cancelled
        ErrorKind.TIMES_NOT_KEPT -> R.string.err_times_not_kept
        ErrorKind.UNKNOWN -> R.string.err_unknown
    }

/** What the user can do about it. */
@get:StringRes
val ErrorKind.advice: Int
    get() = when (this) {
        ErrorKind.NO_NETWORK -> R.string.fix_no_network
        ErrorKind.HOST_NOT_FOUND -> R.string.fix_host_not_found
        ErrorKind.TIMEOUT -> R.string.fix_timeout
        ErrorKind.SIGN_IN_EXPIRED -> R.string.fix_sign_in_expired
        ErrorKind.ACCESS_DENIED -> R.string.fix_access_denied
        ErrorKind.QUOTA_FULL -> R.string.fix_quota_full
        ErrorKind.DEVICE_FULL -> R.string.fix_device_full
        ErrorKind.RATE_LIMITED -> R.string.fix_rate_limited
        ErrorKind.LOCAL_FOLDER_MISSING -> R.string.fix_local_folder_missing
        ErrorKind.REMOTE_FOLDER_MISSING -> R.string.fix_remote_folder_missing
        ErrorKind.LOCAL_NOT_WRITABLE -> R.string.fix_local_not_writable
        ErrorKind.FILE_CHANGED -> R.string.fix_file_changed
        ErrorKind.FILE_TOO_LARGE -> R.string.fix_file_too_large
        ErrorKind.INVALID_NAME -> R.string.fix_invalid_name
        ErrorKind.CERTIFICATE -> R.string.fix_certificate
        ErrorKind.HOST_KEY -> R.string.fix_host_key
        ErrorKind.NOT_ENCRYPTED -> R.string.fix_not_encrypted
        ErrorKind.VERIFY_FAILED -> R.string.fix_verify_failed
        ErrorKind.STORAGE_PERMISSION -> R.string.fix_storage_permission
        ErrorKind.SERVER_ERROR -> R.string.fix_server_error
        ErrorKind.CANCELLED -> R.string.fix_cancelled
        ErrorKind.TIMES_NOT_KEPT -> R.string.fix_times_not_kept
        ErrorKind.UNKNOWN -> R.string.fix_unknown
    }
