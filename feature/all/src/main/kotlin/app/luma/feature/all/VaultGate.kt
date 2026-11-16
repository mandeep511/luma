package app.luma.feature.all

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.fragment.app.FragmentActivity
import app.luma.core.data.api.VaultAuthAvailability
import app.luma.core.data.api.VaultAuthResult
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.component.LumaStatePlacement
import app.luma.designsystem.theme.LumaTheme
import java.text.NumberFormat

/**
 * The door. One kind of check — the device's own screen lock — and no invented state: the platform
 * owns enrolment, attempts and lockout. When no screen lock exists, the only control opens Android
 * security settings; a dead Unlock button would be a lie.
 */
@Composable
internal fun VaultDoor(
    count: Int,
    onUnlocked: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findFragmentActivity() }
    val authenticator = remember(activity) { activity?.let(::VaultAuthenticator) }
    var availability by remember(authenticator) { mutableStateOf(authenticator?.availability()) }
    var message by remember { mutableStateOf<String?>(null) }

    val numbers = remember { NumberFormat.getIntegerInstance() }
    val countLine =
        if (count > 0) {
            pluralStringResource(R.plurals.all_locked_count, count, numbers.format(count)) +
                " · " +
                stringResource(R.string.all_locked_locks_when_you_leave)
        } else {
            stringResource(R.string.all_locked_empty_title)
        }
    val state = availability
    // No screen lock is the door's own state, not a failed unlock: the row still opens this door
    // and the door names the missing prerequisite instead of pretending an Unlock can work.
    val copy = vaultDoorCopy(state, message)
    val title =
        stringResource(
            if (copy == VaultDoorCopy.NoScreenLock) R.string.all_locked_no_lock
            else R.string.all_locked
        )
    val body =
        when (copy) {
            VaultDoorCopy.NoScreenLock -> stringResource(R.string.all_locked_no_lock_body)
            VaultDoorCopy.Message -> message.orEmpty()
            VaultDoorCopy.Default -> "$countLine. ${stringResource(R.string.all_locked_door_body)}"
        }
    LumaStatePanel(
        kind = app.luma.designsystem.component.LumaStateKind.Empty,
        title = title,
        body = body,
        modifier = modifier.fillMaxSize(),
        placement = LumaStatePlacement.LowerStart,
        // The door is type and space, not a padlock illustration competing with the photos.
        material = app.luma.designsystem.component.LumaStateMaterial.None,
        action = {
            when (state) {
                VaultAuthAvailability.NoSecureLock ->
                    LumaButton(
                        text = stringResource(R.string.all_locked_open_security),
                        onClick = {
                            context.startActivity(
                                Intent(Settings.ACTION_SECURITY_SETTINGS)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        },
                    )
                null,
                VaultAuthAvailability.Ready,
                VaultAuthAvailability.CredentialOnly -> {
                    // A null activity means the host is not a FragmentActivity; do not fake a
                    // prompt. The honest action is the platform security surface.
                    if (authenticator == null || activity == null) {
                        LumaButton(
                            text = stringResource(R.string.all_locked_open_security),
                            onClick = {
                                context.startActivity(
                                    Intent(Settings.ACTION_SECURITY_SETTINGS)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            },
                        )
                    } else {
                        LumaButton(
                            text =
                                stringResource(
                                    if (state == VaultAuthAvailability.CredentialOnly)
                                        R.string.all_locked_unlock_credential
                                    else R.string.all_locked_unlock
                                ),
                            onClick = {
                                authenticator.authenticate(activity) { result ->
                                    when (result) {
                                        VaultAuthResult.Unlocked -> onUnlocked()
                                        VaultAuthResult.Cancelled -> message = null
                                        VaultAuthResult.LockedOut ->
                                            message = context.getString(R.string.all_locked_lockout)
                                        VaultAuthResult.PermanentlyLockedOut ->
                                            message =
                                                context.getString(
                                                    R.string.all_locked_lockout_permanent
                                                )
                                        is VaultAuthResult.Unavailable -> {
                                            availability = authenticator.availability()
                                            message =
                                                context.getString(R.string.all_locked_error_body)
                                        }
                                        is VaultAuthResult.Failed ->
                                            message =
                                                context.getString(R.string.all_locked_error_body)
                                    }
                                }
                            },
                        )
                    }
                }
            }
        },
        secondaryAction = {
            LumaButton(
                text = stringResource(R.string.all_cancel),
                onClick = onExit,
                style = LumaButtonStyle.Text,
            )
        },
    )
}

/** Which copy the door shows. Pure so the no-screen-lock edge is testable without a sensor. */
internal enum class VaultDoorCopy {
    NoScreenLock,
    Message,
    Default,
}

internal fun vaultDoorCopy(
    availability: VaultAuthAvailability?,
    message: String?,
): VaultDoorCopy =
    when {
        // The missing prerequisite outranks a stale error from an earlier attempt.
        availability == VaultAuthAvailability.NoSecureLock -> VaultDoorCopy.NoScreenLock
        message != null -> VaultDoorCopy.Message
        else -> VaultDoorCopy.Default
    }

/** Prompt wrapper. All platform error strings are replaced by the copy table in the design doc. */
private class VaultAuthenticator(private val activity: FragmentActivity) {
    fun availability(): VaultAuthAvailability {
        val manager = BiometricManager.from(activity)
        val both =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                manager.canAuthenticate(
                    BiometricManager.Authenticators.BIOMETRIC_WEAK or
                        BiometricManager.Authenticators.DEVICE_CREDENTIAL
                )
            else BiometricManager.Authenticators.BIOMETRIC_WEAK
        val credential = manager.canAuthenticate(credentialAuthenticator())
        return LiveAvailability.of(both, credential, activity)
    }

    fun authenticate(activity: FragmentActivity, onResult: (VaultAuthResult) -> Unit) {
        val availability = availability()
        val allowed =
            if (availability == VaultAuthAvailability.CredentialOnly) credentialAuthenticator()
            else
                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
        val builder =
            BiometricPrompt.PromptInfo.Builder()
                .setTitle(activity.getString(R.string.all_locked))
                .setSubtitle(activity.getString(R.string.all_locked_sheet_description))
                .setNegativeButtonText(activity.getString(R.string.all_cancel))
                .setConfirmationRequired(false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setAllowedAuthenticators(allowed)
        } else {
            builder.setDeviceCredentialAllowed(true)
        }
        val prompt =
            BiometricPrompt(
                activity,
                androidx.core.content.ContextCompat.getMainExecutor(activity),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(
                        result: BiometricPrompt.AuthenticationResult
                    ) = onResult(VaultAuthResult.Unlocked)

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        onResult(vaultAuthResult(errorCode))
                    }

                    override fun onAuthenticationFailed() {
                        // A single non-matching finger is not terminal: the platform keeps the
                        // prompt open. Do not invent an error state or dismiss the prompt.
                    }
                },
            )
        prompt.authenticate(builder.build())
    }

    private fun credentialAuthenticator(): Int =
        BiometricManager.Authenticators.DEVICE_CREDENTIAL
}

/** Pure mapping so the door's state table is testable without a sensor. */
internal object LiveAvailability {
    fun of(
        both: Int,
        credential: Int,
        context: Context,
    ): VaultAuthAvailability {
        if (both == BiometricManager.BIOMETRIC_SUCCESS) return VaultAuthAvailability.Ready
        val secure =
            credential == BiometricManager.BIOMETRIC_SUCCESS ||
                context
                    .getSystemService(android.app.KeyguardManager::class.java)
                    ?.isDeviceSecure == true
        return if (secure) VaultAuthAvailability.CredentialOnly
        else VaultAuthAvailability.NoSecureLock
    }
}

internal fun vaultAuthResult(errorCode: Int): VaultAuthResult =
    when (errorCode) {
        BiometricPrompt.ERROR_NEGATIVE_BUTTON,
        BiometricPrompt.ERROR_CANCELED,
        BiometricPrompt.ERROR_USER_CANCELED -> VaultAuthResult.Cancelled
        BiometricPrompt.ERROR_LOCKOUT -> VaultAuthResult.LockedOut
        BiometricPrompt.ERROR_LOCKOUT_PERMANENT -> VaultAuthResult.PermanentlyLockedOut
        BiometricPrompt.ERROR_HW_NOT_PRESENT,
        BiometricPrompt.ERROR_HW_UNAVAILABLE,
        BiometricPrompt.ERROR_NO_BIOMETRICS,
        BiometricPrompt.ERROR_SECURITY_UPDATE_REQUIRED,
        BiometricPrompt.ERROR_UNABLE_TO_PROCESS -> VaultAuthResult.Unavailable(null)
        else -> VaultAuthResult.Failed(null)
    }

private fun Context.findFragmentActivity(): FragmentActivity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is FragmentActivity) return current
        current = current.baseContext
    }
    return current as? FragmentActivity
}
