package dev.chuds.stilldialer.data

import java.text.Normalizer

object T9Encoder {
    fun encodeName(name: String): String {
        val decomposed = Normalizer.normalize(name, Normalizer.Form.NFD)
        val out = StringBuilder()
        var lastWasSpace = false

        for (char in decomposed) {
            when {
                char.isWhitespace() -> {
                    if (out.isNotEmpty() && !lastWasSpace) {
                        out.append(' ')
                        lastWasSpace = true
                    }
                }
                Character.getType(char) == Character.NON_SPACING_MARK.toInt() -> Unit
                char == '-' || char == '\'' || char == 8217.toChar() -> Unit
                else -> digitFor(char)?.let {
                    out.append(it)
                    lastWasSpace = false
                }
            }
        }

        return out.toString().trim()
    }

    private fun digitFor(char: Char): Char? = when (char.uppercaseChar()) {
        in 'A'..'C' -> '2'
        in 'D'..'F' -> '3'
        in 'G'..'I' -> '4'
        in 'J'..'L' -> '5'
        in 'M'..'O' -> '6'
        in 'P'..'S' -> '7'
        in 'T'..'V' -> '8'
        in 'W'..'Z' -> '9'
        else -> null
    }
}
