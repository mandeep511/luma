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
    val activity = remember(context) { context.findFragmentActivity() }
    val prompt = remember(activity) { activity?.let(::VaultPrompt) }
    var availability by remember(prompt) { mutableStateOf(prompt?.availability()) }
    var message by remember { mutableStateOf<String?>(null) }

    val numbers = remember { NumberFormat.getIntegerInstance() }
    val state = availability
    val noLock = state == null || state == VaultAuthAvailability.NoSecureLock
    val title =
        if (noLock) stringResource(R.string.all_locked_no_lock)
        else stringResource(R.string.all_locked)
    val countLine =
        if (count > 0) {
            pluralStringResource(R.plurals.all_locked_count, count, numbers.format(count)) +
                " · " +
                stringResource(R.string.all_locked_locks_when_you_leave)
        } else {
            stringResource(R.string.all_locked_empty_title)
        }
    val body =
        when {
            message != null -> message
            noLock -> stringResource(R.string.all_locked_no_lock_body)
            else -> "$countLine. ${stringResource(R.string.all_locked_door_body)}"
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
                            title = context.getString(R.string.all_locked),
                            subtitle = context.getString(R.string.all_locked_sheet_description),
                        ) { result ->
                            when (result) {
                                VaultAuthResult.Unlocked -> onUnlocked()
                                VaultAuthResult.Cancelled -> message = null
                                VaultAuthResult.LockedOut ->
                                    message = context.getString(R.string.all_locked_lockout)
                                VaultAuthResult.PermanentlyLockedOut ->
                                    message =
                                        context.getString(R.string.all_locked_lockout_permanent)
                                VaultAuthResult.NoScreenLock -> {
                                    availability = prompt.availability()
                                    message = context.getString(R.string.all_locked_no_lock_body)
                                }
                                is VaultAuthResult.Unavailable -> {
                                    availability = prompt.availability()
                                    message = context.getString(R.string.all_locked_error_body)
                                }
                                is VaultAuthResult.Failed ->
                                    message = context.getString(R.string.all_locked_error_body)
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
