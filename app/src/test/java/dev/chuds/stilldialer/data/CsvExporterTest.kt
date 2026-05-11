package dev.chuds.stilldialer.data

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class CsvExporterTest {
    @Test
    fun synthetic_call_log_round_trips_through_csv_without_data_loss() {
        val zone = ZoneId.of("UTC")
        val entries = (0 until 10).map { index ->
            CallLogEntry(
                id = index.toLong(),
                number = "+1555123456$index",
                cachedName = if (index == 3) "Alice, \"quoted\"" else "caller $index",
                resolvedName = if (index == 5) "Resolved\nName" else null,
                timestamp = LocalDateTime.of(2026, 5, 11, 1, index, index)
                    .atZone(zone)
                    .toInstant()
                    .toEpochMilli(),
                durationSec = index * 7L,
                direction = CallDirection.entries[index % CallDirection.entries.size],
            )
        }

        val csv = CsvExporter.toCsv(entries, zone)
        val parsed = CsvExporter.fromCsv(csv, zone)

        assertEquals(entries.size, parsed.size)
        entries.zip(parsed).forEach { (expected, actual) ->
            assertEquals(expected.timestamp, actual.timestamp)
            assertEquals(expected.direction, actual.direction)
            assertEquals(expected.number, actual.number)
            assertEquals(expected.displayName, actual.name)
            assertEquals(expected.durationSec, actual.durationSec)
        }
    }
}
