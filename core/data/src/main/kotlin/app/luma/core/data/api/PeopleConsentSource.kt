package app.luma.core.data.api

/**
 * Whether the user consented to on-device face grouping, as seen by memories. Person stories are
 * the only thing behind this gate; date-based memories never require consent.
 *
 * The implementation reads the same `ai.faces` setting as [PeopleRepository], so turning faces off
 * removes person memories even if an older consent record still says granted.
 */
fun interface PeopleConsentSource {
    suspend fun granted(): Boolean
}
