package app.luma.core.vault

import androidx.biometric.BiometricPrompt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The door's copy table: no platform string reaches the user unscoped, no path throws. */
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
            VaultAuthResult.Unavailable("no biometrics"),
            vaultAuthResult(BiometricPrompt.ERROR_NO_BIOMETRICS),
        )
        assertEquals(
            VaultAuthResult.Unavailable("hardware absent"),
            vaultAuthResult(BiometricPrompt.ERROR_HW_NOT_PRESENT),
        )
        assertEquals(
            VaultAuthResult.Unavailable("hardware busy"),
            vaultAuthResult(BiometricPrompt.ERROR_HW_UNAVAILABLE),
        )
        assertEquals(
            VaultAuthResult.Unavailable("security update required"),
            vaultAuthResult(BiometricPrompt.ERROR_SECURITY_UPDATE_REQUIRED),
        )
    }

    @Test
    fun anUnknownPlatformErrorIsAFailureNotSilence() {
        assertEquals(VaultAuthResult.Failed(null), vaultAuthResult(9999))
    }

    @Test
    fun aCredentialPromptNeverCarriesANegativeButton() {
        // The crash this branch fixes: DEVICE_CREDENTIAL + negative text throws in build().
        for (method in VaultUnlockMethod.entries) {
            for (availability in AVAILABILITIES) {
                val config = vaultPromptConfig(method, availability)
                if (config.credentialAllowed) {
                    assertFalse(
                        "negative button with credential allowed: $method/$availability",
                        config.negativeButton,
                    )
                }
            }
        }
    }

    @Test
    fun screenLockOnlyAsksForTheCredentialAndNothingElse() {
        val config =
            vaultPromptConfig(VaultUnlockMethod.ScreenLockOnly, VaultAuthAvailability.Ready)
        assertEquals(
            androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            config.allowedAuthenticators,
        )
        assertTrue(config.deviceCredentialAllowed)
        assertFalse(config.negativeButton)
    }

    @Test
    fun biometricFirstStillLetsTheSystemOwnTheCredentialAffordance() {
        val config =
            vaultPromptConfig(
                VaultUnlockMethod.BiometricOrScreenLock,
                VaultAuthAvailability.Ready,
            )
        assertTrue(
            config.allowedAuthenticators and
                androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK != 0
        )
        assertTrue(
            config.allowedAuthenticators and
                androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL != 0
        )
        assertFalse(config.negativeButton)
    }

    @Test
    fun noSecureLockNeverPretendsThePromptCanRun() {
        for (method in VaultUnlockMethod.entries) {
            val config = vaultPromptConfig(method, VaultAuthAvailability.NoSecureLock)
            assertFalse(config.credentialAllowed)
        }
    }

    @Test
    fun availabilityMapsEveryPlatformAnswer() {
        assertEquals(
            VaultAuthAvailability.Ready,
            vaultAuthAvailability(biometricCode = 0, canUseCredential = true),
        )
        assertEquals(
            VaultAuthAvailability.CredentialOnly,
            vaultAuthAvailability(biometricCode = 1, canUseCredential = true),
        )
        assertEquals(
            VaultAuthAvailability.NoSecureLock,
            vaultAuthAvailability(biometricCode = 1, canUseCredential = false),
        )
    }

    @Test
    fun unlockMethodTokensRoundTrip() {
        for (method in VaultUnlockMethod.entries) {
            assertEquals(method, VaultUnlockMethod.fromToken(method.token))
        }
        assertEquals(VaultUnlockMethod.BiometricOrScreenLock, VaultUnlockMethod.fromToken(null))
        assertEquals(VaultUnlockMethod.BiometricOrScreenLock, VaultUnlockMethod.fromToken("nope"))
    }

    private companion object {
        val AVAILABILITIES =
            listOf(
                VaultAuthAvailability.Ready,
                VaultAuthAvailability.CredentialOnly,
                VaultAuthAvailability.NoSecureLock,
            )
    }
}
