package app.luma.core.preferences

/** Stored app state that is not a user-facing setting (not in the registry, never "changed"). */
object InternalKeys {
    /** Labs unlocked by tapping Version 7 times (About). */
    val LabsEnabled: SettingKey<Boolean> = SettingKey.boolean("internal.labs_enabled", false)

    /** The monthly-limit offer was shown once (generation-providers section 4.4, D23). */
    val SpendOfferShown: SettingKey<Boolean> =
        SettingKey.boolean("internal.spend_offer_shown", false)
}
