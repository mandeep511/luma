package app.luma.feature.onboarding.vault

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.luma.core.vault.VaultAuthAvailability
import app.luma.core.vault.VaultAuthResult
import app.luma.core.vault.VaultPrompt
import app.luma.core.vault.VaultUnlockMethod
import app.luma.core.vault.findFragmentActivity
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaRadioCard
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.onboarding.R

private const val EXPLAIN = 0
private const val FIND = 1
private const val CHOOSE = 2
private const val PROVE = 3

/**
 * The first-use Locked setup. Today a Move to Locked is the first time the owner learns the folder
 * exists; this inverts that: one decision per screen, three honest lines about what the lock does
 * and does not do, where it lives, the chosen method, one real system check, then the pending move.
 *
 * Cancelling anywhere is not a skip — it drops the pending move, so the photo is still in the grid
 * exactly where it was. Nothing here is persisted until a check actually succeeds.
 */
@Composable
fun VaultSetupSheet(
    onCancel: () -> Unit,
    onComplete: (VaultUnlockMethod) -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val activity = remember(context) { context.findFragmentActivity() }
    val prompt = remember(activity) { activity?.let(::VaultPrompt) }
    var availability by remember(prompt) { mutableStateOf(prompt?.availability()) }
    val weakOnly = remember(prompt) { prompt?.onlyWeakBiometrics() == true }
    var step by rememberSaveable { mutableIntStateOf(EXPLAIN) }
    var method by rememberSaveable { mutableStateOf(VaultUnlockMethod.BiometricOrScreenLock) }
    var message by remember { mutableStateOf<String?>(null) }
    var offerCredential by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    val noLock = prompt == null || availability == VaultAuthAvailability.NoSecureLock

    // A device without enrolled biometrics starts on the screen lock instead of pretending.
    LaunchedEffect(availability) {
        if (availability != VaultAuthAvailability.Ready) method = VaultUnlockMethod.ScreenLockOnly
    }

    fun runCheck(checkMethod: VaultUnlockMethod) {
        val systemPrompt = prompt ?: return
        checking = true
        message = null
        offerCredential = false
        systemPrompt.authenticate(
            method = checkMethod,
            title = resources.getString(R.string.onb_vault_title),
            subtitle = resources.getString(R.string.onb_vault_prove_body),
        ) { result ->
            checking = false
            when (result) {
                VaultAuthResult.Unlocked -> onComplete(method)
                VaultAuthResult.Cancelled ->
                    message = resources.getString(R.string.onb_vault_prove_cancelled)
                VaultAuthResult.LockedOut -> {
                    message = resources.getString(R.string.onb_vault_prove_locked_out)
                    offerCredential = true
                }
                VaultAuthResult.PermanentlyLockedOut -> {
                    message = resources.getString(R.string.onb_vault_prove_locked_out_permanent)
                    offerCredential = true
                }
                VaultAuthResult.NoScreenLock -> {
                    availability = systemPrompt.availability()
                    message = resources.getString(R.string.onb_vault_no_lock_body)
                }
                is VaultAuthResult.Unavailable -> {
                    message = resources.getString(R.string.onb_vault_prove_unavailable)
                    offerCredential = true
                }
                is VaultAuthResult.Failed -> {
                    message = resources.getString(R.string.onb_vault_prove_unavailable)
                    offerCredential = true
                }
            }
        }
    }

    LaunchedEffect(step) {
        if (step == PROVE && !noLock) runCheck(method)
    }

    val title =
        when {
            noLock -> stringResource(R.string.onb_vault_no_lock_title)
            step == EXPLAIN -> stringResource(R.string.onb_vault_title)
            step == FIND -> stringResource(R.string.onb_vault_find_title)
            step == CHOOSE -> stringResource(R.string.onb_vault_choose_title)
            else -> stringResource(R.string.onb_vault_prove_title)
        }

    LumaBottomSheet(
        visible = true,
        // The system check owns the screen while it is up; a scrim tap must not strand it.
        onDismissRequest = { if (!checking) onCancel() },
        title = title,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (noLock) {
                LumaText(
                    stringResource(R.string.onb_vault_no_lock_body),
                    style = LumaTheme.typography.body,
                    color = LumaTheme.colors.contentSecondary,
                )
                LumaButton(
                    text = stringResource(R.string.onb_vault_open_security),
                    onClick = {
                        context.startActivity(
                            Intent(Settings.ACTION_SECURITY_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                LumaButton(
                    text = stringResource(R.string.onb_vault_not_now),
                    onClick = onCancel,
                    style = LumaButtonStyle.Text,
                    modifier = Modifier.fillMaxWidth(),
                )
                return@Column
            }

            when (step) {
                EXPLAIN -> {
                    Point(stringResource(R.string.onb_vault_point_hidden))
                    Point(stringResource(R.string.onb_vault_point_locks))
                    Point(stringResource(R.string.onb_vault_point_not_encrypted))
                    LumaButton(
                        text = stringResource(R.string.onb_vault_continue),
                        onClick = { step = FIND },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    LumaButton(
                        text = stringResource(R.string.onb_vault_not_now),
                        onClick = onCancel,
                        style = LumaButtonStyle.Text,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                FIND -> {
                    LumaText(
                        stringResource(R.string.onb_vault_find_body),
                        style = LumaTheme.typography.body,
                        color = LumaTheme.colors.contentSecondary,
                    )
                    LockedEntryIllustration()
                    LumaText(
                        stringResource(R.string.onb_vault_find_caption),
                        style = LumaTheme.typography.caption,
                        color = LumaTheme.colors.contentSecondary,
                    )
                    LumaButton(
                        text = stringResource(R.string.onb_vault_continue),
                        onClick = { step = CHOOSE },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    LumaButton(
                        text = stringResource(R.string.onb_vault_not_now),
                        onClick = onCancel,
                        style = LumaButtonStyle.Text,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                CHOOSE -> {
                    val biometricsEnrolled = availability == VaultAuthAvailability.Ready
                    if (biometricsEnrolled) {
                        LumaRadioCard(
                            title = stringResource(R.string.onb_vault_choose_biometric),
                            supporting =
                                stringResource(
                                    if (weakOnly) R.string.onb_vault_choose_biometric_weak
                                    else R.string.onb_vault_choose_biometric_support
                                ),
                            selected = method == VaultUnlockMethod.BiometricOrScreenLock,
                            onClick = { method = VaultUnlockMethod.BiometricOrScreenLock },
                        )
                    } else {
                        LumaText(
                            stringResource(R.string.onb_vault_choose_none_enrolled),
                            style = LumaTheme.typography.caption,
                            color = LumaTheme.colors.contentSecondary,
                        )
                    }
                    LumaRadioCard(
                        title = stringResource(R.string.onb_vault_choose_credential),
                        supporting = stringResource(R.string.onb_vault_choose_credential_support),
                        selected = method == VaultUnlockMethod.ScreenLockOnly,
                        onClick = { method = VaultUnlockMethod.ScreenLockOnly },
                    )
                    LumaText(
                        stringResource(R.string.onb_vault_choose_note),
                        style = LumaTheme.typography.caption,
                        color = LumaTheme.colors.contentSecondary,
                    )
                    LumaButton(
                        text = stringResource(R.string.onb_vault_continue),
                        onClick = { step = PROVE },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    LumaButton(
                        text = stringResource(R.string.onb_vault_not_now),
                        onClick = onCancel,
                        style = LumaButtonStyle.Text,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                else -> {
                    LumaText(
                        stringResource(R.string.onb_vault_prove_body),
                        style = LumaTheme.typography.body,
                        color = LumaTheme.colors.contentSecondary,
                    )
                    message?.let {
                        // A cancel or a lockout is a state, not an error: no red styling here.
                        LumaText(
                            it,
                            style = LumaTheme.typography.body,
                            color = LumaTheme.colors.content,
                        )
                    }
                    if (!checking) {
                        if (message != null) {
                            val useCredential =
                                offerCredential && method != VaultUnlockMethod.ScreenLockOnly
                            LumaButton(
                                text =
                                    stringResource(
                                        if (useCredential) R.string.onb_vault_prove_use_screen_lock
                                        else R.string.onb_vault_prove_try_again
                                    ),
                                onClick = {
                                    runCheck(
                                        if (useCredential) VaultUnlockMethod.ScreenLockOnly
                                        else method
                                    )
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        LumaButton(
                            text = stringResource(R.string.onb_vault_not_now),
                            onClick = onCancel,
                            style = LumaButtonStyle.Text,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Point(text: String) {
    LumaText(
        text = text,
        style = LumaTheme.typography.body,
        color = LumaTheme.colors.content,
    )
}
