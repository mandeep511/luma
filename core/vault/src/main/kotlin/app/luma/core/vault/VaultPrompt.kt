package app.luma.core.vault

import android.app.KeyguardManager
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.util.concurrent.Executor

/**
 * One prompt configuration for the whole app.
 *
 * The rule this file exists for: when `DEVICE_CREDENTIAL` is one of the allowed authenticators the
 * system draws its own "Use PIN / pattern / password" affordance, and `PromptInfo.Builder.build()`
 * throws `IllegalArgumentException: Negative text must not be set if device credential
 * authentication is allowed` if a negative button is also set. So
 * [VaultPromptConfig.negativeButton] is true only when the credential is not allowed at all.
 */
internal data class VaultPromptConfig(
    /** For API 30+: the `BiometricManager.Authenticators` bitmask. */
    val allowedAuthenticators: Int,
    /** For API 29: `setDeviceCredentialAllowed`. */
    val deviceCredentialAllowed: Boolean,
    val negativeButton: Boolean,
) {
    /** True when the platform owns the credential affordance, so no negative button may be set. */
    val credentialAllowed: Boolean
        get() =
            deviceCredentialAllowed ||
                allowedAuthenticators and BiometricManager.Authenticators.DEVICE_CREDENTIAL != 0
}

/** Pure rule table; unit tested so a negative button can never travel with the credential again. */
internal fun vaultPromptConfig(
    method: VaultUnlockMethod,
    availability: VaultAuthAvailability,
): VaultPromptConfig {
    val credential = availability != VaultAuthAvailability.NoSecureLock
    val biometricOnly =
        VaultPromptConfig(
            allowedAuthenticators = BiometricManager.Authenticators.BIOMETRIC_WEAK,
            deviceCredentialAllowed = false,
            negativeButton = true,
        )
    if (!credential) return biometricOnly
    if (
        method == VaultUnlockMethod.ScreenLockOnly ||
            availability == VaultAuthAvailability.CredentialOnly
    ) {
        return VaultPromptConfig(
            allowedAuthenticators = BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            deviceCredentialAllowed = true,
            negativeButton = false,
        )
    }
    return VaultPromptConfig(
        allowedAuthenticators =
            BiometricManager.Authenticators.BIOMETRIC_WEAK or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL,
        deviceCredentialAllowed = true,
        negativeButton = false,
    )
}

/**
 * The door's platform half. Every method is total: availability failures become
 * [VaultAuthAvailability.NoSecureLock], prompt failures become [VaultAuthResult], and nothing here
 * throws into a click handler. Copy is supplied by the screen so the two surfaces cannot drift.
 */
class VaultPrompt(private val activity: FragmentActivity) {
    private val executor: Executor = ContextCompat.getMainExecutor(activity)

    /** What the device can do right now. Re-read after a lockout or a settings trip. */
    fun availability(): VaultAuthAvailability {
        val manager = BiometricManager.from(activity)
        val secure = keyguard()?.isDeviceSecure == true
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val both = runCatching {
                manager.canAuthenticate(
                    BiometricManager.Authenticators.BIOMETRIC_WEAK or
                        BiometricManager.Authenticators.DEVICE_CREDENTIAL
                )
            }
                .getOrDefault(BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED)
            if (both == BiometricManager.BIOMETRIC_SUCCESS) VaultAuthAvailability.Ready
            else if (secure) VaultAuthAvailability.CredentialOnly
            else VaultAuthAvailability.NoSecureLock
        } else {
            // API 29 cannot ask for DEVICE_CREDENTIAL alone; the keyguard is the honest answer.
            val biometric = runCatching {
                manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK)
            }
                .getOrDefault(BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED)
            when {
                biometric == BiometricManager.BIOMETRIC_SUCCESS && secure ->
                    VaultAuthAvailability.Ready
                secure -> VaultAuthAvailability.CredentialOnly
                else -> VaultAuthAvailability.NoSecureLock
            }
        }
    }

    /**
     * True when the device has biometrics but only the weak class (Class 2 face, for example). The
     * setup says so and lets the screen lock carry the check instead of failing the enrolment.
     */
    fun onlyWeakBiometrics(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val manager = BiometricManager.from(activity)
        val strong = runCatching {
            manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        }
            .getOrDefault(BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED)
        val weak = runCatching {
            manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK)
        }
            .getOrDefault(BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED)
        return strong != BiometricManager.BIOMETRIC_SUCCESS &&
            weak == BiometricManager.BIOMETRIC_SUCCESS
    }

    /**
     * Runs one system prompt. [method] is the owner's choice; the device's own availability wins
     * over it (a lost enrolment falls back to the credential rather than failing).
     */
    fun authenticate(
        method: VaultUnlockMethod,
        title: String,
        subtitle: String?,
        onResult: (VaultAuthResult) -> Unit,
    ) {
        val availability = availability()
        if (availability == VaultAuthAvailability.NoSecureLock) {
            onResult(VaultAuthResult.NoScreenLock)
            return
        }
        val config = vaultPromptConfig(method, availability)
        val info =
            try {
                BiometricPrompt.PromptInfo.Builder()
                    .setTitle(title)
                    .apply { if (subtitle != null) setSubtitle(subtitle) }
                    .setConfirmationRequired(false)
                    .apply {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            setAllowedAuthenticators(config.allowedAuthenticators)
                        } else if (config.deviceCredentialAllowed) {
                            setDeviceCredentialAllowed(true)
                        }
                        // Never set both: the credential brings the system's own negative action.
                        if (config.negativeButton) {
                            setNegativeButtonText(activity.getString(android.R.string.cancel))
                        }
                    }
                    .build()
            } catch (error: RuntimeException) {
                // A malformed configuration must land on the door, not in a crash.
                onResult(VaultAuthResult.Failed(error.message))
                return
            }
        val prompt =
            try {
                BiometricPrompt(
                    activity,
                    executor,
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(
                            result: BiometricPrompt.AuthenticationResult
                        ) {
                            onResult(VaultAuthResult.Unlocked)
                        }

                        override fun onAuthenticationError(
                            errorCode: Int,
                            errString: CharSequence,
                        ) {
                            onResult(vaultAuthResult(errorCode))
                        }

                        override fun onAuthenticationFailed() {
                            // A single non-matching finger is not terminal: the platform keeps the
                            // prompt open. Do not invent an error state or dismiss the prompt.
                        }
                    },
                )
            } catch (error: RuntimeException) {
                onResult(VaultAuthResult.Failed(error.message))
                return
            }
        try {
            prompt.authenticate(info)
        } catch (error: IllegalArgumentException) {
            // Includes a configuration the platform rejects and a second prompt while one shows.
            onResult(VaultAuthResult.Failed(error.message))
        } catch (error: IllegalStateException) {
            onResult(VaultAuthResult.Failed(error.message))
        }
    }

    private fun keyguard(): KeyguardManager? =
        activity.getSystemService(KeyguardManager::class.java)
}

/**
 * Pure mapping from `BiometricPrompt` error codes to the door's states. Every documented code is
 * named; an unknown code is a failure with no platform text, never a raw number on screen.
 */
fun vaultAuthResult(errorCode: Int): VaultAuthResult =
    when (errorCode) {
        BiometricPrompt.ERROR_NEGATIVE_BUTTON,
        BiometricPrompt.ERROR_CANCELED,
        BiometricPrompt.ERROR_USER_CANCELED -> VaultAuthResult.Cancelled
        BiometricPrompt.ERROR_LOCKOUT -> VaultAuthResult.LockedOut
        BiometricPrompt.ERROR_LOCKOUT_PERMANENT -> VaultAuthResult.PermanentlyLockedOut
        BiometricPrompt.ERROR_NO_BIOMETRICS -> VaultAuthResult.Unavailable("no biometrics")
        BiometricPrompt.ERROR_HW_NOT_PRESENT -> VaultAuthResult.Unavailable("hardware absent")
        BiometricPrompt.ERROR_HW_UNAVAILABLE -> VaultAuthResult.Unavailable("hardware busy")
        BiometricPrompt.ERROR_SECURITY_UPDATE_REQUIRED ->
            VaultAuthResult.Unavailable("security update required")
        BiometricPrompt.ERROR_UNABLE_TO_PROCESS -> VaultAuthResult.Unavailable("sensor failed")
        BiometricPrompt.ERROR_TIMEOUT -> VaultAuthResult.Unavailable("timed out")
        else -> VaultAuthResult.Failed(null)
    }
