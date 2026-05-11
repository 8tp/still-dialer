package dev.chuds.stilldialer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactMatchAccumulatorTest {
    @Test
    fun deduplicates_normalized_number_formats() {
        val accumulator = ContactMatchAccumulator()

        accumulator.add("Alex formatted", "+1 (555) 123-4567")
        accumulator.add("Alex compact", "+15551234567")
        accumulator.add("Blair", "+15557654321")

        assertEquals(
            listOf(
                ContactMatch("Alex formatted", "+1 (555) 123-4567"),
                ContactMatch("Blair", "+15557654321"),
            ),
            accumulator.toList(),
        )
    }

    @Test
    fun skips_blank_rows_and_caps_results() {
        val accumulator = ContactMatchAccumulator(maxResults = 2)

        accumulator.add("", "+15550000000")
        accumulator.add("No number", "")
        accumulator.add("One", "+15550000001")
        accumulator.add("Two", "+15550000002")
        accumulator.add("Three", "+15550000003")

        assertTrue(accumulator.isFull)
        assertEquals(
            listOf(
                ContactMatch("One", "+15550000001"),
                ContactMatch("Two", "+15550000002"),
            ),
            accumulator.toList(),
        )
    }
}
