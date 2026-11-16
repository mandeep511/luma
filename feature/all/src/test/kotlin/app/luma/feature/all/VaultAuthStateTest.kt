package app.luma.feature.all

import androidx.biometric.BiometricPrompt
import app.luma.core.data.api.VaultAuthAvailability
import app.luma.core.data.api.VaultAuthResult
import org.junit.Assert.assertEquals
import org.junit.Test

/** The door's copy table: no platform string reaches the user unscoped. */
class VaultAuthStateTest {
    @Test
    fun cancelAndNegativeButtonStayOnTheDoorWithoutAnError() {
        assertEquals(
            VaultAuthResult.Cancelled,
            vaultAuthResult(BiometricPrompt.ERROR_NEGATIVE_BUTTON),
        )
        assertEquals(VaultAuthResult.Cancelled, vaultAuthResult(BiometricPrompt.ERROR_CANCELED))
        assertEquals(
            VaultAuthResult.Cancelled,
            vaultAuthResult(BiometricPrompt.ERROR_USER_CANCELED),
        )
    }

    @Test
    fun lockoutAndPermanentLockoutAreDifferentProducts() {
        assertEquals(VaultAuthResult.LockedOut, vaultAuthResult(BiometricPrompt.ERROR_LOCKOUT))
        assertEquals(
            VaultAuthResult.PermanentlyLockedOut,
            vaultAuthResult(BiometricPrompt.ERROR_LOCKOUT_PERMANENT),
        )
    }

    @Test
    fun unavailableHardwareOffersTheFallbackPath() {
        assertEquals(
            VaultAuthResult.Unavailable(null),
            vaultAuthResult(BiometricPrompt.ERROR_NO_BIOMETRICS),
        )
        assertEquals(
            VaultAuthResult.Unavailable(null),
            vaultAuthResult(BiometricPrompt.ERROR_HW_NOT_PRESENT),
        )
    }

    @Test
    fun anUnknownPlatformErrorIsAFailureNotSilence() {
        assertEquals(VaultAuthResult.Failed(null), vaultAuthResult(9999))
    }

    @Test
    fun noScreenLockIsNamedEvenAfterAStaleError() {
        assertEquals(
            VaultDoorCopy.NoScreenLock,
            vaultDoorCopy(VaultAuthAvailability.NoSecureLock, "Couldn't check just now."),
        )
    }

    @Test
    fun anErrorOnlyReplacesTheBodyWhenTheDoorCanOpen() {
        assertEquals(
            VaultDoorCopy.Message,
            vaultDoorCopy(VaultAuthAvailability.Ready, "Couldn't check just now."),
        )
        assertEquals(
            VaultDoorCopy.Message,
            vaultDoorCopy(VaultAuthAvailability.CredentialOnly, "Too many attempts."),
        )
        assertEquals(VaultDoorCopy.Default, vaultDoorCopy(VaultAuthAvailability.Ready, null))
    }
}
