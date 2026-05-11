package dev.chuds.stilldialer.data

object NumberNormalizer {
    fun normalize(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null

        val hasLeadingPlus = trimmed.firstOrNull() == '+'
        val digits = trimmed.filter { it.isDigit() }
        if (digits.isEmpty()) return null

        return if (hasLeadingPlus) "+$digits" else digits
    }
}
