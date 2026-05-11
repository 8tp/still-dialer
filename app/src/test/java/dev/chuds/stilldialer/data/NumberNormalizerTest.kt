package dev.chuds.stilldialer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NumberNormalizerTest {
    @Test
    fun same_number_formats_normalize_to_same_key() {
        val expected = "+15551234567"

        assertEquals(expected, NumberNormalizer.normalize("+1 (555) 123-4567"))
        assertEquals(expected, NumberNormalizer.normalize("+1-555-123-4567"))
        assertEquals(expected, NumberNormalizer.normalize("+15551234567"))
    }

    @Test
    fun national_number_formats_are_not_block_keys() {
        assertNull(NumberNormalizer.normalize("(555) 123-4567"))
        assertNull(NumberNormalizer.normalize("555.123.4567"))
        assertNull(NumberNormalizer.normalize("15551234567"))
    }

    @Test
    fun blank_or_non_numeric_values_are_not_keys() {
        assertNull(NumberNormalizer.normalize(""))
        assertNull(NumberNormalizer.normalize("not a number"))
        assertNull(NumberNormalizer.normalize("+0123456789"))
    }

    @Test
    fun rejects_embedded_prefixes_and_extensions() {
        assertNull(NumberNormalizer.normalize("from:+15551234567"))
        assertNull(NumberNormalizer.normalize("+15551234567;ext=8"))
        assertNull(NumberNormalizer.normalize("555-123-4567x8"))
        assertNull(NumberNormalizer.normalize("1+5551234567"))
    }

    @Test
    fun numericEquivalents_returnsE164AndBareDigitsForBothInputForms() {
        assertEquals(
            setOf("+15551234567", "15551234567"),
            NumberNormalizer.numericEquivalents("+15551234567"),
        )
        assertEquals(
            setOf("+15551234567", "15551234567"),
            NumberNormalizer.numericEquivalents("15551234567"),
        )
        assertEquals(
            setOf("+15551234567", "15551234567"),
            NumberNormalizer.numericEquivalents("+1 (555) 123-4567"),
        )
    }

    @Test
    fun numericEquivalents_rejectsAlphanumericAndEmbeddedInput() {
        assertTrue(NumberNormalizer.numericEquivalents("not a number").isEmpty())
        assertTrue(NumberNormalizer.numericEquivalents("from:+15551234567").isEmpty())
        assertTrue(NumberNormalizer.numericEquivalents("").isEmpty())
        assertTrue(NumberNormalizer.numericEquivalents("+0123456789").isEmpty())
    }
}
