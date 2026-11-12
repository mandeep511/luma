package app.luma.feature.settings

import app.luma.core.model.MediaAccessLevel
import app.luma.core.preferences.SettingDescriptor
import app.luma.core.preferences.SettingKey
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SettingType
import app.luma.feature.settings.ai.ModelState
import java.text.NumberFormat
import java.util.Locale
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/** Copy helpers and value-derived subtitles (docs/design/settings.md section 8). */
object SettingsCopy {
    private val grouping: NumberFormat = NumberFormat.getIntegerInstance(Locale.getDefault())

    fun count(n: Int): String = grouping.format(n)

    fun money(cents: Int?): String =
        if (cents == null) "No limit"
        else "$" + (cents / 100) + "." + (cents % 100).toString().padStart(2, '0')

    fun bytes(b: Long): String =
        when {
            b >= 1_000_000_000L -> "%.1f GB".format(Locale.US, b / 1e9)
            b >= 1_000_000L ->
                if (b >= 100_000_000L) "${b / 1_000_000} MB"
                else "%.1f MB".format(Locale.US, b / 1e6)
            b >= 1_000L -> "${b / 1_000} KB"
            else -> "$b B"
        }

    /** "6 minutes", "1 hour 5 min". */
    fun duration(minutes: Int): String =
        when {
            minutes <= 1 -> "a minute"
            minutes < 60 -> "$minutes minutes"
            else ->
                "${minutes / 60} hour${if (minutes / 60 == 1) "" else "s"}" +
                    (if (minutes % 60 > 0) " ${minutes % 60} min" else "")
        }

    /** Ids whose registry subtitle is a mock value; [dynamicSubtitle] supplies the live one. */
    val liveIds: Set<String> =
        setOf(
            "library.photo_access",
            "library.trash_open",
            "library.internal",
            "library.include_sd",
            "ai.finish_now",
            "ai.delete_faces",
            "ai.models",
            "gen.activity",
            "privacy.delete_diagnostics",
            "privacy.clear_searches",
        )

    fun plural(n: Int, one: String, many: String = one + "s"): String =
        "${count(n)} ${if (n == 1) one else many}"

    /** Human label for a stored token of [d]: the option label, On/Off, money, list size. */
    fun valueLabel(d: SettingDescriptor, token: String?): String {
        val t = token ?: d.key?.defaultToken
        d.options
            .firstOrNull { it.token == t }
            ?.let {
                return it.label
            }
        return when (d.type) {
            SettingType.Switch -> if (t == "true") "On" else "Off"
            SettingType.Money ->
                money(if (t == null || t == SettingKey.NULL_TOKEN) null else t.toIntOrNull())
            SettingType.List -> if (t.isNullOrEmpty()) "None" else t.split('\u001F').size.toString()
            else -> if (t == null || t == SettingKey.NULL_TOKEN || t.isEmpty()) "Not set" else t
        }
    }

    fun <T> valueLabel(d: SettingDescriptor, key: SettingKey<T>, value: T): String =
        valueLabel(d, key.encode(value))

    fun batterySentence(floor: Int, chargingOnly: Boolean, firstPassDone: Boolean): String =
        when {
            chargingOnly ->
                "Waits for a charger. Turn off Only while charging to use the battery too."
            !firstPassDone ->
                "The first pass waits for a charger. After that, keeps going until $floor%."
            else -> "Keeps going until $floor%, then waits for a charger."
        }

    /**
     * Value-dependent subtitles (registry.js `sub` functions). Null when the descriptor has a
     * static subtitle or none.
     */
    fun dynamicSubtitle(d: SettingDescriptor, c: SettingsController): Flow<String>? {
        val s = c.env.store
        val f = c.env.facts
        return when (d.id) {
            "appearance.grid_columns" ->
                s.observe(SettingKeys.AppearanceGridColumns).map {
                    "$it per row. Pinch the grid to change it any time."
                }
            "library.sources" ->
                combine(s.observe(SettingKeys.LibraryConnectedFolders), f.library) { folders, lib ->
                    "Internal storage · " +
                        plural(folders.size, "connected folder") +
                        when (lib.sdCardAvailable) {
                            true -> " · SD card"
                            false -> " · SD card unavailable"
                            null -> " · SD card status unavailable"
                        }
                }
            "library.excluded" ->
                s.observe(SettingKeys.LibraryExcludedList).map {
                    if (it.isEmpty()) "None"
                    else "${it.size} folders hidden from All, search and AI"
                }
            "library.trash_days" ->
                s.observe(SettingKeys.LibraryTrashDays).map {
                    "$it days on SD cards and connected folders. Android keeps its own trash for 30 days."
                }
            "edit.pinned_ratios" ->
                s.observe(SettingKeys.EditPinnedRatios).map {
                    if (it.isEmpty()) "None" else it.joinToString(", ") + " · shown first in Crop"
                }
            "ai.understanding" ->
                combine(
                    s.observe(SettingKeys.AiUnderstandEnabled),
                    s.observe(SettingKeys.AiChargingOnly),
                    s.observe(SettingKeys.AiBatteryFloor),
                ) { on, charging, floor ->
                    when {
                        !on -> "Off"
                        charging -> "Only while charging"
                        else -> "First pass while charging, then on battery above $floor%"
                    }
                }
            "ai.battery_floor" ->
                s.observe(SettingKeys.AiBatteryFloor).map {
                    "After the first pass, keeps going until the battery reaches $it%, then waits for a charger"
                }
            "ai.people" ->
                combine(
                    s.observe(SettingKeys.AiFaces),
                    s.observe(SettingKeys.AiThisIsMe),
                    c.env.ai.people,
                ) { faces, me, people ->
                    if (!faces) "Off"
                    else
                        "On · " +
                            (if (people.isEmpty()) "no people yet"
                            else plural(people.size, "person", "people")) +
                            (me?.let { " · this is you: $it" } ?: "")
                }
            "ai.this_is_me" ->
                s.observe(SettingKeys.AiThisIsMe).map {
                    if (it != null) "$it · used for Wardrobe and reference suggestions"
                    else "Not chosen"
                }
            "ai.hidden_people" -> kotlinx.coroutines.flow.flowOf("Managed in People")
            "ai.provenance" ->
                s.observe(SettingKeys.AiProvMarker).map {
                    when (it) {
                        "labelled" -> "Marked when certain or labelled"
                        "never" -> "Never marked in the grid"
                        else -> "Marked when it's certain"
                    }
                }
            "wardrobe.generation" ->
                combine(
                    s.observe(SettingKeys.GenEnabled),
                    f.firstProvider,
                    f.spentCents,
                    s.observe(SettingKeys.GenMonthlyCap),
                ) { on, provider, spent, cap ->
                    when {
                        !on -> "Off"
                        provider == null -> "No provider yet"
                        spent == null -> "$provider · monthly spend isn't available yet"
                        else -> "$provider · ${money(spent)} of ${money(cap)} this month"
                    }
                }
            "wardrobe.reference" ->
                combine(
                    s.observe(SettingKeys.ReferenceSlots),
                    s.observe(SettingKeys.ReferenceIncludeDefault),
                ) { slots, include ->
                    if ("full" !in slots) "Not added"
                    else
                        (if ("face" in slots) "Full body and face" else "Full body") +
                            if (include) " · included by default" else " · not included by default"
                }
            "privacy.diagnostics" ->
                s.observe(SettingKeys.PrivacyDiagnostics).map {
                    if (it == "off") "Nothing is recorded"
                    else "Numbers only, never photos, names or places. Stays on this phone."
                }
            "privacy.collector" ->
                combine(s.observe(SettingKeys.CollectorEndpoint), f.collectorHost) { endpoint, host
                    ->
                    when {
                        endpoint.isEmpty() -> "Off"
                        host == null -> "Delivery isn't available yet"
                        else -> "Sending every 6 hours to $host"
                    }
                }
            "storage.preview_cap" ->
                s.observe(SettingKeys.StoragePreviewCap).map {
                    "Up to ${if (it >= 1000) "1 GB" else "$it MB"}. Saved previews are never removed."
                }
            "library.photo_access" ->
                f.library.map {
                    when (it.access) {
                        MediaAccessLevel.Full -> "All photos"
                        MediaAccessLevel.Partial ->
                            it.photosVisible?.let { n ->
                                "Selected photos · Android shows Gallery ${count(n)} photos"
                            } ?: "Selected photos · some photos stay hidden from Gallery"
                        MediaAccessLevel.None -> "No photo access"
                        null -> "Access isn't available yet"
                    }
                }
            "library.trash_open" ->
                f.library.map {
                    val items = it.trashItems
                    val size = it.trashBytes
                    when {
                        items == null -> "Trash count isn't available yet"
                        items == 0 -> "Trash is empty"
                        size != null -> "${plural(items, "item")} · ${bytes(size)} still on this phone"
                        else -> "${plural(items, "item")} in Trash"
                    }
                }
            "library.internal" ->
                f.library.map {
                    val free = it.internalFreeBytes
                    val total = it.internalTotalBytes
                    when {
                        free != null && total != null ->
                            "${bytes(free)} available of ${bytes(total)} · " +
                                (it.photosVisible?.let { n -> plural(n, "photo") }
                                    ?: "photo count unavailable")
                        free != null -> "${bytes(free)} available"
                        else -> "Storage size isn't available yet"
                    }
                }
            "library.include_sd" ->
                f.library.map {
                    when (it.sdCardAvailable) {
                        true -> "Attached. Photos on it are included."
                        false -> "No SD card attached."
                        null -> "SD card status isn't available yet."
                    }
                }
            "ai.finish_now" ->
                f.indexing.map { idx ->
                    when {
                        !idx.searchModelOnDisk -> "Waiting for the search model"
                        idx.total <= 0 -> "Nothing is indexed yet"
                        idx.left == 0 -> "Every photo is understood"
                        idx.waitingForCharger ->
                            "${plural(idx.left, "photo")} left · waits for a charger"
                        else -> "${plural(idx.left, "photo")} left · finishes while charging"
                    }
                }
            "ai.delete_faces" ->
                c.env.ai.people.map { people ->
                    if (people.isEmpty())
                        "Removes face groups and names from this phone. Photos stay."
                    else
                        "Removes face groups and names for " +
                            "${plural(people.size, "person", "people")}. Photos stay."
                }
            "ai.models" ->
                c.env.ai.models.map { ms ->
                    val available = ms.filter { it.state != ModelState.Unavailable }
                    if (ms.isEmpty()) "No models in this build"
                    else
                        "${plural(ms.size, "pack")} · " +
                            "${bytes(available.sumOf { it.downloadedBytes })} of " +
                            bytes(available.sumOf { it.totalBytes })
                }
            "gen.activity" ->
                combine(c.env.wardrobe.activity, f.spentCents) { rows, spent ->
                    val count = "${plural(rows.size, "preview")} this month"
                    if (spent == null) count else "$count · ${money(spent)}"
                }
            "privacy.delete_diagnostics" ->
                f.diagnosticsBytes.map { size ->
                    if (size == null) "Recorded on this phone. Size isn't available yet."
                    else
                        bytes(size) +
                            " recorded" +
                            (f.diagnosticsSinceLabel
                                .takeIf { s -> s.isNotEmpty() }
                                ?.let { s -> " since $s" } ?: "")
                }
            "privacy.clear_searches" ->
                c.env.privacy.recentSearchCount.map { plural(it, "search", "searches") }
            else -> null
        }
    }

    /** Root room summaries (section 8 templates). One flow per room, each feeding one leaf text. */
    fun roomSummary(pageId: String, c: SettingsController): Flow<String> {
        val s = c.env.store
        val f = c.env.facts
        return when (pageId) {
            "appearance" ->
                combine(
                    s.observe(SettingKeys.AppearanceTheme),
                    s.observe(SettingKeys.AppearanceGridColumns),
                ) { theme, cols ->
                    val t =
                        when (theme) {
                            "light" -> "Light"
                            "dark" -> "Dark"
                            else -> "Match Android"
                        }
                    "$t · $cols per row"
                }
            "library" ->
                combine(f.library, s.observe(SettingKeys.LibraryTrashDays)) { lib, days ->
                    val sources =
                        lib.sourceCount?.let { plural(it, "source") }
                            ?: "Source count unavailable"
                    "$sources · trash keeps $days days"
                }
            "editing" ->
                s.observe(SettingKeys.ShareRemoveLocation).map {
                    "Keeps originals · ${if (it) "removes" else "keeps"} location when sharing"
                }
            "ai" ->
                combine(s.observe(SettingKeys.AiUnderstandEnabled), f.indexing) { on, idx ->
                    when {
                        !on -> "Photo understanding is off"
                        !idx.searchModelOnDisk -> "Waiting for the search model"
                        !idx.hasCoverage -> "Not indexed yet"
                        idx.left == 0 -> "Every photo understood · ${plural(idx.done, "photo")} indexed"
                        else ->
                            "Search ready · ${count(idx.done)} of ${count(idx.total)} photos indexed"
                    }
                }
            "wardrobe" ->
                combine(
                    s.observe(SettingKeys.GenEnabled),
                    f.firstProvider,
                    f.spentCents,
                    s.observe(SettingKeys.GenMonthlyCap),
                ) { on, provider, spent, cap ->
                    when {
                        !on -> "Previews off"
                        provider == null -> "No provider yet"
                        spent == null -> "$provider · spend unavailable"
                        else -> "$provider · ${money(spent)} of ${money(cap)} this month"
                    }
                }
            "privacy" ->
                combine(
                    s.observe(SettingKeys.PrivacyDiagnostics),
                    f.collectorHost,
                    f.diagnosticsBytes,
                ) { level, host, size ->
                    when {
                        level == "off" -> "Diagnostics off"
                        host != null -> "Diagnostics also go to your collector"
                        size == null -> "Diagnostics stay on this phone"
                        else -> "Diagnostics stay on this phone · ${bytes(size)}"
                    }
                }
            else -> kotlinx.coroutines.flow.flowOf("Version ${f.versionName}")
        }
    }

    /**
     * Status sentence: (first clause, rest). Priority per section 1.3. Consent alone is never
     * readiness: a missing search model or zero Visual coverage says so plainly, and a partial
     * index never claims completion.
     */
    fun statusSentence(enabled: Boolean, idx: IndexingFacts): Pair<String, String> =
        when {
            !enabled -> "Photo understanding is off." to " Search finds dates, places and folders."
            !idx.searchModelOnDisk ->
                "Search needs its model." to
                    " It downloads on Wi-Fi, or when you allow mobile data."
            !idx.hasCoverage ->
                "Nothing is indexed yet." to
                    " Understanding starts when your phone is idle and charging."
            idx.left == 0 -> "Every photo is understood." to ""
            idx.waitingForCharger ->
                "Search is ready." to
                    " ${count(idx.done)} photos understood; ${count(idx.left)} wait for a charger."
            else ->
                "Search is ready." to
                    " ${count(idx.done)} photos understood; ${count(idx.left)} to go."
        }
}
