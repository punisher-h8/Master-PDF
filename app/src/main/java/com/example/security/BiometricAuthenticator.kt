package com.example.security

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

private const val ALLOWED_AUTHENTICATORS =
    BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL

/**
 * True if the device can authenticate the user right now via fingerprint/face or a device
 * PIN/pattern/password — i.e. whether the biometric app-lock setting can be turned on.
 */
fun isBiometricLockAvailable(context: Context): Boolean {
    val manager = BiometricManager.from(context)
    return manager.canAuthenticate(ALLOWED_AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS
}

/**
 * Shows the system biometric/device-credential prompt and reports the outcome. Must be called
 * with a [FragmentActivity] (required by [BiometricPrompt]) that is currently resumed.
 */
fun showBiometricPrompt(
    activity: FragmentActivity,
    title: String,
    subtitle: String,
    onSuccess: () -> Unit,
    onFailed: (String) -> Unit
) {
    val promptInfo = BiometricPrompt.PromptInfo.Builder()
        .setTitle(title)
        .setSubtitle(subtitle)
        .setAllowedAuthenticators(ALLOWED_AUTHENTICATORS)
        .build()

    val prompt = BiometricPrompt(
        activity,
        ContextCompat.getMainExecutor(activity),
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                onSuccess()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                onFailed(errString.toString())
            }

            override fun onAuthenticationFailed() {
                // A single failed attempt (e.g. unrecognized fingerprint); the system prompt
                // stays open and lets the user retry, so this is not reported as a final error.
            }
        }
    )

    prompt.authenticate(promptInfo)
}
