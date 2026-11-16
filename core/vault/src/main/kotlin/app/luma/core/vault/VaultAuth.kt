package app.luma.core.vault

import android.content.Context
import android.content.ContextWrapper
import androidx.fragment.app.FragmentActivity

/**
 * How the door asks. Chosen once during the first-use setup, then used directly by every later
 * open. The screen lock is always the fallback; there is no app-level password to forget.
 */
enum class VaultUnlockMethod(val token: String) {
    /** Enrolled fingerprint/face first, with the screen lock always offered by the same prompt. */
    BiometricOrScreenLock("biometric"),

    /** The screen lock credential (PIN, pattern or password) only. */
    ScreenLockOnly("credential");

    companion object {
        fun fromToken(token: String?): VaultUnlockMethod =
            entries.firstOrNull { it.token == token } ?: BiometricOrScreenLock
    }
}

/**
 * What the device can actually do. Never inferred from a setting: the platform answers, and the
 * screen maps the answer to copy (no dead Unlock button).
 */
sealed interface VaultAuthAvailability {
    /** Biometric or device credential is enrolled. */
    data object Ready : VaultAuthAvailability

    /** No usable biometric, but the device has a secure lock screen. */
    data object CredentialOnly : VaultAuthAvailability

    /** No biometric and no secure lock: Locked cannot be opened until one is set. */
    data object NoSecureLock : VaultAuthAvailability
}

/** User-facing outcome of the system prompt; copy is owned by the screen, never by the platform. */
sealed interface VaultAuthResult {
    data object Unlocked : VaultAuthResult

    data object Cancelled : VaultAuthResult

    /** Too many attempts; the device credential remains the platform's fallback. */
    data object LockedOut : VaultAuthResult

    /** Biometrics disabled by policy until the user unlocks with a credential/PIN. */
    data object PermanentlyLockedOut : VaultAuthResult

    /** The device lost its screen lock between the button and the prompt. */
    data object NoScreenLock : VaultAuthResult

    data class Unavailable(val reason: String?) : VaultAuthResult

    data class Failed(val message: String?) : VaultAuthResult
}

/** Pure mapping from the platform's availability codes; unit tested. */
fun vaultAuthAvailability(
    biometricCode: Int,
    canUseCredential: Boolean,
): VaultAuthAvailability =
    when {
        biometricCode == 0 -> VaultAuthAvailability.Ready
        canUseCredential -> VaultAuthAvailability.CredentialOnly
        else -> VaultAuthAvailability.NoSecureLock
    }

/**
 * `BiometricPrompt` needs a `FragmentActivity`, not the Compose context wrapper. Walking the base
 * contexts is the one supported lookup; null is honest (the caller must not fake a prompt).
 */
fun Context.findFragmentActivity(): FragmentActivity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is FragmentActivity) return current
        current = current.baseContext
    }
    return current as? FragmentActivity
}
