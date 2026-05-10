package dev.chuds.stilldialer.data

import android.content.Context
import android.net.Uri
import android.provider.ContactsContract
import android.telephony.PhoneNumberUtils
import java.util.concurrent.ConcurrentHashMap

/**
 * Resolve raw E.164 / human numbers to a display name via ContactsContract.PhoneLookup.
 * Cache hits live for the process lifetime — names rarely change mid-session, the next
 * process gets a fresh map regardless.
 *
 * READ_CONTACTS is requested at runtime; without it the lookup quietly returns null and
 * the UI falls back to the raw number.
 *
 * Note: still-sms's ContactNameResolver also returns a photoUri. Per SPEC, the dialer
 * call log uses an initials-only disc, so we deliberately don't carry the photo here.
 */
class ContactNameResolver(private val context: Context) {

    private val cache = ConcurrentHashMap<String, String>()
    private val NEGATIVE = "" // empty-string sentinel: cached "no name" lookup

    fun displayName(address: String?): String? {
        if (address.isNullOrBlank()) return null
        val key = normalize(address)
        cache[key]?.let { return it.takeIf { v -> v != NEGATIVE } }
        val name = query(address) ?: NEGATIVE
        cache[key] = name
        return name.takeIf { it != NEGATIVE }
    }

    fun invalidate() {
        cache.clear()
    }

    private fun query(address: String): String? {
        val uri = Uri.withAppendedPath(
            ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
            Uri.encode(address),
        )
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                cursor.getString(0)?.takeIf { it.isNotBlank() }
            }
        }.getOrNull()
    }

    private fun normalize(address: String): String =
        PhoneNumberUtils.normalizeNumber(address) ?: address
}
