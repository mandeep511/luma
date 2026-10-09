package app.luma.feature.settings.search

import androidx.compose.runtime.Immutable
import app.luma.core.preferences.SettingDescriptor
import app.luma.core.preferences.SettingType
import app.luma.core.preferences.SettingsPage
import app.luma.core.preferences.SettingsRegistry
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/** One ranked result. [key] is the setting (or `page:<id>`) id: stable across queries. */
@Immutable
class SearchResult(
    val key: String,
    val descriptor: SettingDescriptor?,
    val page: SettingsPage?,
    val label: String,
    val path: String,
    /** Matched character ranges in [label] (highlighted bronze + underline). */
    val highlights: ImmutableList<IntRange>,
    val score: Int,
) {
    val isSwitch: Boolean
        get() = descriptor?.type == SettingType.Switch
}

/**
 * Search index over every row, action and page title (docs/design/settings.md section 1.4). Build
 * it once off the main thread; [rank] is pure and allocation-light, run it on Default.
 */
class SettingsSearchIndex private constructor(private val entries: List<Entry>) {
    private class Entry(
        val key: String,
        val descriptor: SettingDescriptor?,
        val page: SettingsPage?,
        val label: String,
        val labelLc: String,
        val labelWords: List<String>,
        val synonyms: List<String>,
        val options: List<String>,
        val other: String,
        val path: String,
        val hidden: Boolean,
        val order: Int,
    )

    fun rank(
        query: String,
        includeHidden: Boolean = false,
        limit: Int = 12,
    ): ImmutableList<SearchResult> {
        val phrase = query.trim().lowercase()
        if (phrase.isEmpty()) return persistentListOf()
        val tokens = phrase.split(' ', ',', '.').filter { it.isNotEmpty() && it !in STOP_WORDS }
        val scored = ArrayList<Pair<Entry, Int>>()
        for (e in entries) {
            if (e.hidden && !includeHidden) continue
            var score = 0
            // Whole phrase against label and synonyms ("turn off ai", "stop using battery").
            val phraseLabel = labelScore(e, phrase)
            val phraseSyn = if (e.synonyms.any { it.contains(phrase) }) 7 else 0
            val phraseHit = phraseLabel > 0 || phraseSyn > 0
            if (phraseHit) score += (phraseLabel + phraseSyn) * 2
            var allTokens = tokens.isNotEmpty()
            for (t in tokens) {
                val s =
                    maxOf(
                        labelScore(e, t),
                        if (e.synonyms.any { syn -> syn.startsWith(t) || syn.contains(" $t") }) 7
                        else 0,
                        if (e.options.any { it.contains(t) }) 4 else 0,
                        if (e.other.contains(t)) 2 else 0,
                    )
                if (s == 0) allTokens = false
                score += s
            }
            if (phraseHit || allTokens) scored.add(e to score)
        }
        scored.sortWith(
            compareByDescending<Pair<Entry, Int>> { it.second }.thenBy { it.first.order }
        )
        return scored
            .take(limit)
            .map { (e, s) ->
                SearchResult(e.key, e.descriptor, e.page, e.label, e.path, highlights(e, tokens), s)
            }
            .toImmutableList()
    }

    private fun labelScore(e: Entry, t: String): Int =
        when {
            e.labelLc.startsWith(t) -> 12
            e.labelWords.any { it.startsWith(t) } -> 9
            e.labelLc.contains(t) -> 5
            else -> 0
        }

    private fun highlights(e: Entry, tokens: List<String>): ImmutableList<IntRange> =
        tokens
            .mapNotNull { t ->
                val i = wordStartIndex(e.labelLc, t).takeIf { it >= 0 } ?: e.labelLc.indexOf(t)
                if (i >= 0) i until i + t.length else null
            }
            .toImmutableList()

    private fun wordStartIndex(s: String, t: String): Int {
        var i = s.indexOf(t)
        while (i > 0 && s[i - 1].isLetterOrDigit()) i =
            s.indexOf(t, i + 1).takeIf { it >= 0 } ?: return -1
        return i
    }

    companion object {
        val STOP_WORDS =
            setOf("the", "my", "on", "turn", "change", "stop", "use", "using", "a", "to", "of")

        fun pathOf(pageId: String): String =
            SettingsRegistry.path(pageId).joinToString(" › ") { it.title }

        /** Builds the index; call on Dispatchers.Default. */
        fun build(): SettingsSearchIndex {
            val entries = ArrayList<Entry>(160)
            var order = 0
            for (d in SettingsRegistry.descriptors) {
                if (d.perProvider || d.label.isEmpty()) continue
                if (d.type == SettingType.Block && d.synonyms.isEmpty()) continue
                val lc = d.label.lowercase()
                entries +=
                    Entry(
                        key = d.id,
                        descriptor = d,
                        page = null,
                        label = d.label,
                        labelLc = lc,
                        labelWords = lc.split(' ', '-', '·').filter { it.isNotEmpty() },
                        synonyms = d.synonyms.map { it.lowercase() },
                        options = d.options.map { it.label.lowercase() },
                        other =
                            listOfNotNull(pathOf(d.page), d.subtitle, d.why)
                                .joinToString(" ")
                                .lowercase(),
                        path = pathOf(d.page),
                        hidden = d.hidden,
                        order = order++,
                    )
            }
            for (p in SettingsRegistry.pages) {
                if (p.id == "root" || p.id == "provider") continue
                val lc = p.title.lowercase()
                entries +=
                    Entry(
                        key = "page:" + p.id,
                        descriptor = null,
                        page = p,
                        label = p.title,
                        labelLc = lc,
                        labelWords = lc.split(' ').filter { it.isNotEmpty() },
                        synonyms = emptyList(),
                        options = emptyList(),
                        other = (p.lead ?: "").lowercase(),
                        path = pathOf(p.parent ?: "root"),
                        hidden = p.id == "labs",
                        order = order++,
                    )
            }
            return SettingsSearchIndex(entries)
        }
    }
}
