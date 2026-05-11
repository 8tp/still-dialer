package dev.chuds.stilldialer.data

/*
 * CsvExporter — render a CallLog snapshot to CSV.
 *
 * Format matches SPEC §export verbatim:
 *
 *   timestamp,direction,number,name,duration_sec
 *   2026-04-12T14:32:01,outgoing,+15551234567,Alice,42
 *   2026-04-12T15:10:55,missed,+18005551212,,0
 *
 * Timestamp is local time (no zone suffix) at second precision — what the user sees
 * in the recents list, not UTC. This matches how the SPEC sample is written and is
 * the most useful default for an export the user is likely to read by eye.
 *
 * Escape rules follow RFC 4180 with one deviation: line endings are \n rather than
 * \r\n. Every consumer this is likely to land in (sqlite import, pandas, awk,
 * spreadsheet apps) handles LF without complaint.
 *
 *   - Fields containing comma, quote, CR, or LF are wrapped in double quotes.
 *   - Embedded quotes are doubled ("smith ""big"" john").
 *   - Numbers and timestamps never need escaping but go through the same path so the
 *     branch is dead-but-correct.
 */

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

object CsvExporter {

    private val timestampFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")

    fun toCsv(entries: List<CallLogEntry>, zone: ZoneId = ZoneId.systemDefault()): String {
        val sb = StringBuilder()
        sb.append("timestamp,direction,number,name,duration_sec\n")
        for (entry in entries) {
            val ts = Instant.ofEpochMilli(entry.timestamp).atZone(zone).format(timestampFormatter)
            sb.append(escape(ts)).append(',')
            sb.append(escape(directionLabel(entry.direction))).append(',')
            sb.append(escape(entry.number)).append(',')
            sb.append(escape(entry.displayName.orEmpty())).append(',')
            sb.append(entry.durationSec.toString()).append('\n')
        }
        return sb.toString()
    }

    fun fromCsv(csv: String, zone: ZoneId = ZoneId.systemDefault()): List<ExportedCallLogRow> {
        val rows = parseRows(csv)
        if (rows.isEmpty()) return emptyList()
        require(rows.first() == listOf("timestamp", "direction", "number", "name", "duration_sec")) {
            "unexpected csv header: ${rows.first().joinToString(",")}"
        }

        return rows.drop(1).mapIndexed { index, fields ->
            require(fields.size == 5) { "row ${index + 2} has ${fields.size} fields" }
            ExportedCallLogRow(
                timestamp = LocalDateTime.parse(fields[0], timestampFormatter)
                    .atZone(zone)
                    .toInstant()
                    .toEpochMilli(),
                direction = parseDirection(fields[1]),
                number = fields[2],
                name = fields[3].takeIf { it.isNotBlank() },
                durationSec = fields[4].toLong(),
            )
        }
    }

    private fun directionLabel(d: CallDirection): String = when (d) {
        CallDirection.Outgoing -> "outgoing"
        CallDirection.Incoming -> "incoming"
        CallDirection.Missed -> "missed"
        CallDirection.Rejected -> "rejected"
        CallDirection.Blocked -> "blocked"
        CallDirection.Voicemail -> "voicemail"
    }

    private fun parseDirection(label: String): CallDirection = when (label) {
        "outgoing" -> CallDirection.Outgoing
        "incoming" -> CallDirection.Incoming
        "missed" -> CallDirection.Missed
        "rejected" -> CallDirection.Rejected
        "blocked" -> CallDirection.Blocked
        "voicemail" -> CallDirection.Voicemail
        else -> error("unknown call direction: $label")
    }

    private fun escape(field: String): String {
        val needsQuoting = field.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        return if (!needsQuoting) field
        else "\"" + field.replace("\"", "\"\"") + "\""
    }

    private fun parseRows(csv: String): List<List<String>> {
        val rows = ArrayList<List<String>>()
        val out = ArrayList<String>()
        val current = StringBuilder()
        var quoted = false
        var i = 0
        while (i < csv.length) {
            val char = csv[i]
            when {
                quoted && char == '"' && i + 1 < csv.length && csv[i + 1] == '"' -> {
                    current.append('"')
                    i++
                }
                char == '"' -> quoted = !quoted
                char == ',' && !quoted -> {
                    out += current.toString()
                    current.clear()
                }
                (char == '\n' || char == '\r') && !quoted -> {
                    if (char == '\r' && i + 1 < csv.length && csv[i + 1] == '\n') i++
                    out += current.toString()
                    current.clear()
                    if (out.any { it.isNotEmpty() }) rows += out.toList()
                    out.clear()
                }
                else -> current.append(char)
            }
            i++
        }
        require(!quoted) { "unterminated csv quote" }
        if (current.isNotEmpty() || out.isNotEmpty()) {
            out += current.toString()
            if (out.any { it.isNotEmpty() }) rows += out.toList()
        }
        return rows
    }
}

data class ExportedCallLogRow(
    val timestamp: Long,
    val direction: CallDirection,
    val number: String,
    val name: String?,
    val durationSec: Long,
)
