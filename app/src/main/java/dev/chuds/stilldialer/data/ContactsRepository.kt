package dev.chuds.stilldialer.data

/*
 * ContactsRepository — dial-pad search via the system contacts provider.
 *
 * Per SPEC §release plan, 0.5 lands "contact search from dial pad" — as the user types
 * digits, we surface matches by name (T9-style) or by number substring.
 *
 * Mechanism: ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI does both jobs
 * for us. The provider matches the filter argument against:
 *   - the phone number (substring / prefix on the digits)
 *   - the contact display name, T9-encoded (so "266" matches "Bob", "Cob", etc.)
 *
 * That's the same mechanism AOSP Dialer / Fossify Phone use; we deliberately don't
 * roll our own T9 matcher since the platform's locale handling (Cyrillic, CJK
 * pinyin-T9, etc.) is not something a small dialer should reinvent.
 *
 * Permission: READ_CONTACTS. Already requested at launch (StillDialerApp).
 *
 * Privacy: results are deduplicated by phone number so a contact with three numbers
 * doesn't return three rows. We cap at 8 — the dial pad isn't a contact list, and a
 * longer scroll would compete with the keypad for tap real estate.
 */

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val MAX_RESULTS = 8

data class ContactMatch(
    val displayName: String,
    val number: String,
)

class ContactsRepository(private val context: Context) {

    suspend fun searchByDigits(digits: String): List<ContactMatch> {
        if (digits.isBlank()) return emptyList()
        val granted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.READ_CONTACTS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) return emptyList()

        return withContext(Dispatchers.IO) {
            val uri: Uri = Uri.withAppendedPath(
                ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI,
                Uri.encode(digits),
            )
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
            )
            val out = ContactMatchAccumulator(MAX_RESULTS)
            runCatching {
                context.contentResolver.query(
                    uri,
                    projection,
                    null,
                    null,
                    "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY} ASC",
                )?.use { cursor ->
                    while (cursor.moveToNext() && !out.isFull) {
                        out.add(
                            displayName = cursor.getString(0),
                            number = cursor.getString(1),
                        )
                    }
                }
            }
            out.toList()
        }
    }
}

internal class ContactMatchAccumulator(private val maxResults: Int = MAX_RESULTS) {
    private val matches = LinkedHashMap<String, ContactMatch>(maxResults)

    val isFull: Boolean
        get() = matches.size >= maxResults

    fun add(displayName: String?, number: String?) {
        if (isFull) return
        val cleanName = displayName?.trim()?.takeIf { it.isNotBlank() } ?: return
        val cleanNumber = number?.trim()?.takeIf { it.isNotBlank() } ?: return
        val key = NumberNormalizer.normalize(cleanNumber) ?: cleanNumber
        if (matches.containsKey(key)) return
        matches[key] = ContactMatch(displayName = cleanName, number = cleanNumber)
    }

    fun toList(): List<ContactMatch> = matches.values.toList()
}
