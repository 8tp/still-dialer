package dev.chuds.stilldialer.data

/**
 * One row out of CallLog.Calls, in the shape our UI consumes.
 *
 * direction is the abstract one the SPEC asks for ("outgoing" / "incoming" / "missed");
 * the integer constants live in CallLog.Calls and are bucketed inside CallLogRepository.
 */
data class CallLogEntry(
    val id: Long,
    val number: String,
    /** Whatever the system cached at insertion time; we fall back to a live ContactsContract
     *  lookup if this is blank. */
    val cachedName: String?,
    /** Resolved at query time via ContactNameResolver (live, current). null if no match
     *  or READ_CONTACTS denied. */
    val resolvedName: String?,
    val timestamp: Long,
    val durationSec: Long,
    val direction: CallDirection,
) {
    /** What the UI prefers to render; falls back through resolved → cached → raw number. */
    val displayName: String?
        get() = resolvedName?.takeIf { it.isNotBlank() }
            ?: cachedName?.takeIf { it.isNotBlank() }
}

enum class CallDirection { Outgoing, Incoming, Missed, Rejected, Blocked, Voicemail }
