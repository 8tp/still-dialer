package dev.chuds.stilldialer.data

/*
 * BlockListRepository — plaintext JSON in filesDir/blocked.json.
 *
 * Format mirrors still-sms's block list verbatim, deliberately, so the two apps can share
 * a single block list later without a migration:
 *
 *   {"blocked": ["+15551234567", "+15552223333"]}
 *
 * On read we normalize to strict E.164 (`+countrycode`) so CallScreeningService's
 * drop-decision works as an exact canonical set lookup. We deliberately do not infer
 * country codes from national numbers.
 */

import android.content.Context
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class BlockListRepository private constructor(
    private val file: File,
) {

    constructor(context: Context) : this(File(context.applicationContext.filesDir, "blocked.json"))
    internal constructor(filesRoot: File, marker: Unit = Unit) : this(File(filesRoot, "blocked.json"))

    private val diskLock = lockFor(file)
    private val _state = MutableStateFlow<Set<String>>(emptySet())
    val blocked: StateFlow<Set<String>> = _state.asStateFlow()

    init {
        // Cheap (a few hundred bytes of JSON), and intentionally loaded before writes are
        // allowed so a quick editor add cannot overwrite an existing on-disk block list.
        // CallScreeningService doesn't depend on this — it explicitly calls
        // freshFromDisk() on every onScreenCall, which is synchronous on its binder
        // thread.
        loadFromDisk()
    }

    suspend fun add(rawAddress: String): Boolean = withContext(Dispatchers.IO) {
        val n = normalize(rawAddress) ?: return@withContext false
        synchronized(diskLock) {
            val updated = readFromDisk() + n
            _state.value = updated
            write(updated)
            true
        }
    }

    suspend fun remove(rawAddress: String) = withContext(Dispatchers.IO) {
        val n = normalize(rawAddress) ?: return@withContext
        synchronized(diskLock) {
            val updated = readFromDisk() - n
            _state.value = updated
            write(updated)
        }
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
        synchronized(diskLock) {
            _state.value = readFromDisk()
        }
    }

    private fun readFromDisk(): Set<String> {
        if (!file.exists()) return emptySet()
        return runCatching {
            val text = file.readText()
            if (text.isBlank()) return@runCatching emptySet<String>()
            val arr = JSONObject(text).optJSONArray("blocked") ?: JSONArray()
            buildSet {
                for (i in 0 until arr.length()) {
                    val raw = arr.optString(i).orEmpty()
                    normalize(raw)?.let { add(it) }
                }
            }
        }.getOrDefault(emptySet())
    }

    private fun write(values: Set<String>) {
        val arr = JSONArray()
        values.sorted().forEach { arr.put(it) }
        val obj = JSONObject().put("blocked", arr)
        file.writeText(obj.toString(2))
    }

    private fun normalize(raw: String): String? {
        return NumberNormalizer.normalize(raw)
    }

    companion object {
        private val locks = mutableMapOf<String, Any>()

        @Synchronized
        private fun lockFor(file: File): Any {
            val key = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
            return locks.getOrPut(key) { Any() }
        }
    }
}
