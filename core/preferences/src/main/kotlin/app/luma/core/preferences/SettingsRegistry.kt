package app.luma.core.preferences

import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

/**
 * The settings inventory: pages, rows and stored keys (generated from registry.js). Lookups are
 * precomputed maps; nothing here allocates per call.
 */
object SettingsRegistry {
    val pages: ImmutableList<SettingsPage> = GeneratedPages
    val descriptors: ImmutableList<SettingDescriptor> = GeneratedDescriptors

    private val pageById = pages.associateBy { it.id }
    private val descriptorById = descriptors.associateBy { it.id }

    /** Stored settings that count toward "changed from default" (§3.3). */
    val countedKeys: ImmutableList<SettingKey<*>> =
        descriptors.filter { it.countsAsChanged }.mapNotNull { it.key }.toImmutableList()

    fun page(id: String): SettingsPage? = pageById[id]

    fun descriptor(id: String): SettingDescriptor? = descriptorById[id]

    /** Descriptor for a concrete per-provider id (`provider.<pid>.<field>`) or a plain id. */
    fun resolve(id: String): SettingDescriptor? =
        descriptorById[id] ?: ProviderKeys.parse(id)?.let { descriptorById[it.second] }

    /** Root rooms in order, then About (§1.2). */
    val rooms: ImmutableList<SettingsPage> =
        listOf("appearance", "library", "editing", "ai", "wardrobe", "privacy", "about")
            .map { pageById.getValue(it) }
            .toImmutableList()

    /** Breadcrumb from the root's child down to [pageId] (excluding "root"). */
    fun path(pageId: String): List<SettingsPage> {
        val out = ArrayList<SettingsPage>(4)
        var p = pageById[pageId]
        while (p != null && p.id != "root") {
            out.add(0, p)
            p = p.parent?.let(pageById::get)
        }
        return out
    }
}

/** Per-provider keys: `provider.<providerId>.<field>`, built from the `provider.*` templates. */
object ProviderKeys {
    private const val PREFIX = "provider."

    fun <T> of(providerId: String, template: SettingKey<T>): SettingKey<T> {
        require(template.id.startsWith(PREFIX)) { "${template.id} is not a provider template" }
        return template.withId(PREFIX + providerId + "." + template.id.removePrefix(PREFIX))
    }

    /** `provider.openrouter.api_key` -> ("openrouter", "provider.api_key"). */
    fun parse(id: String): Pair<String, String>? {
        if (!id.startsWith(PREFIX)) return null
        val rest = id.removePrefix(PREFIX)
        val dot = rest.indexOf('.')
        if (dot <= 0) return null
        return rest.substring(0, dot) to PREFIX + rest.substring(dot + 1)
    }

    /** Every stored per-provider template (for removing a provider's values). */
    val templates: List<SettingKey<*>> = SettingKeys.all.filter { it.id.startsWith(PREFIX) }
}
