package app.luma.core.preferences

/** Stored app state that is not a user-facing setting (not in the registry, never "changed"). */
object InternalKeys {
    /** Labs unlocked by tapping Version 7 times (About). */
    val LabsEnabled: SettingKey<Boolean> = SettingKey.boolean("internal.labs_enabled", false)

    /** The optional Wardrobe reference-photo prompt was skipped during setup. */
    val ReferenceSetupSkipped: SettingKey<Boolean> =
        SettingKey.boolean("internal.reference_setup_skipped", false)

    /** The monthly-limit offer was shown once (generation-providers section 4.4, D23). */
    val SpendOfferShown: SettingKey<Boolean> =
        SettingKey.boolean("internal.spend_offer_shown", false)

    /**
     * The first-use Locked setup was explained, chosen and proved once. Until this is true, a Move
     * to Locked opens the setup instead of silently moving the photo.
     */
    val VaultSetupComplete: SettingKey<Boolean> =
        SettingKey.boolean("internal.vault_setup_complete", false)

    /** The unlock method the owner chose in that setup (`biometric` or `credential`). */
    val VaultUnlockMethod: SettingKey<String> =
        SettingKey.string("internal.vault_unlock_method", "biometric")
}
