package app.luma.feature.all

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.luma.core.vault.VaultAuthAvailability
import app.luma.core.vault.VaultAuthResult
import app.luma.core.vault.VaultPrompt
import app.luma.core.vault.VaultUnlockMethod
import app.luma.core.vault.findFragmentActivity
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.component.LumaStatePlacement
import java.text.NumberFormat

/**
 * The door. One kind of check — the device's own screen lock, with enrolled biometrics as the quick
 * path — and no invented state: the platform owns enrolment, attempts and lockout. When no screen
 * lock exists, the only control opens Android security settings; a dead Unlock button would be a
 * lie. Every prompt outcome lands on this panel; nothing throws out of a click.
 */
@Composable
internal fun VaultDoor(
    count: Int,
    method: VaultUnlockMethod,
    onUnlocked: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val activity = remember(context) { context.findFragmentActivity() }
    val prompt = remember(activity) { activity?.let(::VaultPrompt) }
    var availability by remember(prompt) { mutableStateOf(prompt?.availability()) }
    var message by remember { mutableStateOf<String?>(null) }

    val numbers = remember { NumberFormat.getIntegerInstance() }
    val state = availability
    val countLine =
        if (count > 0) {
            pluralStringResource(R.plurals.all_locked_count, count, numbers.format(count)) +
                " · " +
                stringResource(R.string.all_locked_locks_when_you_leave)
        } else {
            stringResource(R.string.all_locked_empty_title)
        }
    // No screen lock is the door's own state, not a failed unlock: the row still opens this door
    // and the door names the missing prerequisite instead of pretending an Unlock can work.
    val copy = vaultDoorCopy(state, message)
    val noLock = copy == VaultDoorCopy.NoScreenLock
    val title = stringResource(if (noLock) R.string.all_locked_no_lock else R.string.all_locked)
    val body =
        when (copy) {
            VaultDoorCopy.NoScreenLock -> stringResource(R.string.all_locked_no_lock_body)
            VaultDoorCopy.Message -> message.orEmpty()
            VaultDoorCopy.Default -> "$countLine. ${stringResource(R.string.all_locked_door_body)}"
        }

    LumaStatePanel(
        kind = app.luma.designsystem.component.LumaStateKind.Empty,
        title = title,
        body = body.orEmpty(),
        modifier = modifier.fillMaxSize(),
        placement = LumaStatePlacement.LowerStart,
        // The door is type and space, not a padlock illustration competing with the photos.
        material = app.luma.designsystem.component.LumaStateMaterial.None,
        action = {
            if (noLock || prompt == null) {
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
                val credentialCarries =
                    method == VaultUnlockMethod.ScreenLockOnly ||
                        state == VaultAuthAvailability.CredentialOnly
                LumaButton(
                    text =
                        stringResource(
                            if (credentialCarries) R.string.all_locked_unlock_credential
                            else R.string.all_locked_unlock
                        ),
                    onClick = {
                        prompt.authenticate(
                            method = method,
                            title = resources.getString(R.string.all_locked),
                            subtitle = resources.getString(R.string.all_locked_sheet_description),
                        ) { result ->
                            when (result) {
                                VaultAuthResult.Unlocked -> onUnlocked()
                                VaultAuthResult.Cancelled -> message = null
                                VaultAuthResult.LockedOut ->
                                    message = resources.getString(R.string.all_locked_lockout)
                                VaultAuthResult.PermanentlyLockedOut ->
                                    message =
                                        resources.getString(R.string.all_locked_lockout_permanent)
                                VaultAuthResult.NoScreenLock -> {
                                    availability = prompt.availability()
                                    message = resources.getString(R.string.all_locked_no_lock_body)
                                }
                                is VaultAuthResult.Unavailable -> {
                                    availability = prompt.availability()
                                    message = resources.getString(R.string.all_locked_error_body)
                                }
                                is VaultAuthResult.Failed ->
                                    message = resources.getString(R.string.all_locked_error_body)
                            }
                        }
                    },
                )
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
        // The missing prerequisite outranks a stale error from an earlier attempt. A null answer
        // means no host could run the prompt at all: still no lock, not a dead Unlock button.
        availability == null || availability == VaultAuthAvailability.NoSecureLock ->
            VaultDoorCopy.NoScreenLock
        message != null -> VaultDoorCopy.Message
        else -> VaultDoorCopy.Default
    }
