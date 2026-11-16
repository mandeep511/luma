package app.luma.feature.all

import app.luma.core.vault.VaultAuthAvailability
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The door's copy table. The prompt configuration and the platform error mapping live in
 * `core:vault`; this file owns only the choice of which sentence the door shows.
 */
class VaultAuthStateTest {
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
