package app.luma.feature.people.model

/**
 * Names are user-provided only (spec). The rules are deliberately light: trim, collapse inner
 * whitespace, cap the length. An empty result means "no name" (the group becomes unnamed again).
 */
object NameRules {
    const val MAX_LENGTH: Int = 60

    private val whitespace = Regex("\\s+")

    /** The stored form of [input], or null for "no name". */
    fun clean(input: String): String? {
        val collapsed = input.trim().replace(whitespace, " ")
        if (collapsed.isEmpty()) return null
        return if (collapsed.length <= MAX_LENGTH) collapsed
        else collapsed.take(MAX_LENGTH).trimEnd()
    }

    /** True when typing more would exceed [MAX_LENGTH] (the field stops accepting characters). */
    fun accepts(input: String): Boolean = input.length <= MAX_LENGTH

    /**
     * Another person already uses this name (case-insensitive). Not an error: two people can share
     * a name, so the sheet only offers "Merge with {name}?" as a quiet hint.
     */
    fun duplicateOf(name: String?, others: Iterable<PersonCard>, self: Long): PersonCard? {
        val clean = name?.let(::clean) ?: return null
        return others.firstOrNull {
            it.key != self && it.name?.equals(clean, ignoreCase = true) == true
        }
    }
}
