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

    private fun directionLabel(d: CallDirection): String = when (d) {
        CallDirection.Outgoing -> "outgoing"
        CallDirection.Incoming -> "incoming"
        CallDirection.Missed -> "missed"
        CallDirection.Rejected -> "rejected"
        CallDirection.Blocked -> "blocked"
        CallDirection.Voicemail -> "voicemail"
    }

    private fun escape(field: String): String {
        val needsQuoting = field.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        return if (!needsQuoting) field
        else "\"" + field.replace("\"", "\"\"") + "\""
    }
}
