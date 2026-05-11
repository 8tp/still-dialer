package dev.chuds.stilldialer.data

object NumberNormalizer {
    private val e164 = Regex("^\\+[1-9]\\d{1,14}$")
    private val bareDigits = Regex("^[1-9]\\d{1,14}$")
    private val ignoredSeparators = setOf(' ', '-', '.', '(', ')')

    fun normalize(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null

        val compact = StringBuilder(trimmed.length)
        for ((index, char) in trimmed.withIndex()) {
            when {
                char == '+' && index == 0 -> compact.append(char)
                char.isDigit() -> compact.append(char)
                char in ignoredSeparators -> Unit
                else -> return null
            }
        }

        val normalized = compact.toString()
        return normalized.takeIf { e164.matches(it) }
    }

    /**
     * Match-time helper for block-list lookup: returns the candidate canonical forms of a
     * raw address that should be considered equivalent. Strict E.164 (`+digits`) and the
     * bare-digit form (`digits`) of the same number resolve as one number, so a stored
     * `+15551234567` still matches an inbound `15551234567` delivered without the leading
     * `+`. Stored values stay strict E.164; this is read-only equivalence.
     */
    fun numericEquivalents(raw: String): Set<String> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptySet()

        val compact = StringBuilder(trimmed.length)
        for ((index, char) in trimmed.withIndex()) {
            when {
                char == '+' && index == 0 -> compact.append(char)
                char.isDigit() -> compact.append(char)
                char in ignoredSeparators -> Unit
                else -> return emptySet()
            }
        }

        val candidate = compact.toString()
        return when {
            e164.matches(candidate) -> setOf(candidate, candidate.removePrefix("+"))
            bareDigits.matches(candidate) -> setOf(candidate, "+$candidate")
            else -> emptySet()
        }
    }
}
