package dev.chuds.stilldialer.data

/*
 * BlockListRepository — plaintext JSON in filesDir/blocked.json.
 *
 * Format mirrors still-sms's block list verbatim, deliberately, so the two apps can share
 * a single block list later without a migration:
 *
 *   {"blocked": ["+15551234567", "+15552223333"]}
 *
 * On read we normalize to E.164 via PhoneNumberUtils.normalizeNumber so the UI can show
 * what the user typed but CallScreeningService's drop-decision works against canonical
 * strings. Lands fully wired in 0.3 — exposed already because the 0.1 settings shell
 * surfaces "blocked numbers" the same way still-sms does.
 */

import android.content.Context
import android.telephony.PhoneNumberUtils
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class BlockListRepository(context: Context) {

    private val file: File = File(context.applicationContext.filesDir, "blocked.json")
    private val _state = MutableStateFlow<Set<String>>(emptySet())
    val blocked: StateFlow<Set<String>> = _state.asStateFlow()

    init {
        // Cheap (a few hundred bytes of JSON), but we still hop off the constructor's
        // thread so the call site — usually a Compose setContent on the main thread —
        // never blocks on disk. Editor screens collect the StateFlow, so the disk
        // contents land on the next recomposition (sub-millisecond in practice).
        // CallScreeningService doesn't depend on this — it explicitly calls
        // freshFromDisk() on every onScreenCall, which is synchronous on its binder
        // thread.
        Thread { loadFromDisk() }.start()
    }

    suspend fun add(rawAddress: String) = withContext(Dispatchers.IO) {
        val n = normalize(rawAddress) ?: return@withContext
        val updated = _state.value + n
        _state.value = updated
        write(updated)
    }

    suspend fun remove(rawAddress: String) = withContext(Dispatchers.IO) {
        val n = normalize(rawAddress) ?: return@withContext
        val updated = _state.value - n
        _state.value = updated
        write(updated)
    }

    /** Hot-path check for CallScreeningService. */
    fun isBlocked(rawAddress: String?): Boolean {
        val n = rawAddress?.let { normalize(it) } ?: return false
        return _state.value.contains(n)
    }

    /**
     * Re-read the block list from disk and update in-memory state. Called by
     * StillCallScreeningService.onScreenCall (running on a binder thread) so a
     * number added through the BlockList editor takes effect on the very next
     * inbound call, even if the screening service is already bound and the
     * editor lives in a different repository instance. Synchronous because the
     * call site is already off-main and the file is a few hundred bytes.
     */
    fun freshFromDisk() = loadFromDisk()

    /** Exposed for screens that want a synchronously-readable snapshot. */
    fun snapshot(): Set<String> = _state.value

    private fun loadFromDisk() {
        if (!file.exists()) {
            _state.value = emptySet()
            return
        }
        runCatching {
            val text = file.readText()
            if (text.isBlank()) return@runCatching emptySet<String>()
            val arr = JSONObject(text).optJSONArray("blocked") ?: JSONArray()
            buildSet {
                for (i in 0 until arr.length()) {
                    val raw = arr.optString(i).orEmpty()
                    normalize(raw)?.let { add(it) }
                }
            }
        }.onSuccess { set -> _state.value = set }
            .onFailure { _state.value = emptySet() }
    }

    private fun write(values: Set<String>) {
        val arr = JSONArray()
        values.sorted().forEach { arr.put(it) }
        val obj = JSONObject().put("blocked", arr)
        file.writeText(obj.toString(2))
    }

    private fun normalize(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        return PhoneNumberUtils.normalizeNumber(trimmed) ?: trimmed
    }
}
