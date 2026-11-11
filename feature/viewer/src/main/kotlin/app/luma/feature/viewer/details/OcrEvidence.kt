package app.luma.feature.viewer.details

import kotlinx.collections.immutable.toImmutableList

/**
 * Turns a committed OCR string into the sheet's text block. Pure and conservative: it only marks
 * substrings that look sensitive (card number, email, phone) so the sheet can say "looks like it
 * includes..." instead of leaking an alarm. Sensitive detection is a display hint, never a claim
 * that the rest is safe.
 */
internal fun ocrTextFacts(text: String): OcrText? {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return null
    val matches = sensitiveMatches(trimmed)
    return OcrText(
        text = trimmed,
        marks = matches.map { it.value }.distinct().take(MAX_MARKS).toImmutableList(),
        sensitive = matches.firstOrNull()?.kind,
    )
}

internal data class SensitiveMatch(val kind: SensitiveKind, val value: String)

/** First (highest precedence) category per match, ordered card > email > phone, then position. */
internal fun sensitiveMatches(text: String): List<SensitiveMatch> {
    val out = ArrayList<SensitiveMatch>(4)
    fun scan(kind: SensitiveKind, regex: Regex) {
        for (m in regex.findAll(text)) {
            val value = m.value.trim()
            if (value.isNotEmpty()) out += SensitiveMatch(kind, value)
            if (out.size >= MAX_MARKS) return
        }
    }
    scan(SensitiveKind.CardNumber, CARD)
    scan(SensitiveKind.Email, EMAIL)
    scan(SensitiveKind.PhoneNumber, PHONE)
    return out
        .distinctBy { it.kind to it.value }
        .sortedBy { PRECEDENCE.indexOf(it.kind) }
        .take(MAX_MARKS)
}

private const val MAX_MARKS = 6

/** 13–19 digits, optionally grouped by single spaces or dashes. */
private val CARD = Regex("(?<!\\d)(?:\\d[ -]?){13,19}(?!\\d)")

private val EMAIL = Regex("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}")

/** A run of 8+ digits that is not part of a longer number, tolerating +, spaces, brackets, dashes. */
private val PHONE = Regex("(?<!\\d)\\+?\\d(?:[\\d ()-]{6,}\\d)(?!\\d)")

private val PRECEDENCE =
    listOf(SensitiveKind.CardNumber, SensitiveKind.Email, SensitiveKind.PhoneNumber)
