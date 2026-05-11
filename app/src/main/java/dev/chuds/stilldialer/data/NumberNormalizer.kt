package dev.chuds.stilldialer.data

object NumberNormalizer {
    private val e164 = Regex("^\\+[1-9]\\d{1,14}$")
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
}
