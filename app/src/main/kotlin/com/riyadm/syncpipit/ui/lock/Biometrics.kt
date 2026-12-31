package com.riyadm.syncpipit.ui.lock

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricPrompt
import androidx.fragment.app.FragmentActivity
import com.riyadm.syncpipit.R

enum class BiometricSupport { READY, NOT_ENROLLED, NONE }

fun biometricSupport(context: Context): BiometricSupport = when (BiometricManager.from(context).canAuthenticate(BIOMETRIC_WEAK)) {
    BiometricManager.BIOMETRIC_SUCCESS -> BiometricSupport.READY
    BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> BiometricSupport.NOT_ENROLLED
    else -> BiometricSupport.NONE
}

/** [onDismissed] gets a message for the user, or null when they closed the prompt themselves. */
fun askBiometric(activity: FragmentActivity, title: String, onSuccess: () -> Unit, onDismissed: (String?) -> Unit) {
    val callback = object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onSuccess()

        override fun onAuthenticationError(errorCode: Int, message: CharSequence) {
            val byUser = errorCode == BiometricPrompt.ERROR_USER_CANCELED || errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                errorCode == BiometricPrompt.ERROR_CANCELED
            onDismissed(message.toString().takeUnless { byUser })
        }
    }
    BiometricPrompt(activity, callback).authenticate(
        BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setNegativeButtonText(activity.getString(R.string.lock_use_pin))
            .setAllowedAuthenticators(BIOMETRIC_WEAK)
            .setConfirmationRequired(false)
            .build(),
    )
}
