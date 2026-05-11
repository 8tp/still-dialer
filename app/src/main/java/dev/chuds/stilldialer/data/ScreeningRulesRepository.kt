package dev.chuds.stilldialer.data

/*
 * ScreeningRulesRepository — plaintext JSON in filesDir/screening-rules.json.
 *
 * Format (matches SPEC §screening rules verbatim):
 *
 *   {
 *     "rules": [
 *       {"pattern": "^\\+1800", "action": "silence"},
 *       {"pattern": "^\\+1900", "action": "reject"}
 *     ]
 *   }
 *
 * The repository exposes both:
 *   - `rules` StateFlow for the editor UI to observe live edits
 *   - `freshFromDisk()` for StillCallScreeningService — per SPEC, rules are reloaded
 *     from disk on every `onScreenCall` so edits from the rules editor hot-reload
 *     without restarting the screening service. The service builds its own short-lived
 *     repository instance per bind, so a freshFromDisk() also covers the cross-instance
 *     case where the editor's in-memory cache isn't visible to the service.
 *
 * Patterns are stored as the user typed them (regex source). At match time we compile
 * with `Regex(pattern)` against the (possibly normalized) E.164 number. Compilation is
 * cheap and re-running it per call avoids carrying invalid regexes around in memory.
 *
 * Action enum values are the canonical SPEC strings ("silence", "reject"). Anything
 * else in the file is treated as "silence" (the more conservative default — never drop
 * a call you can't categorize).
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

enum class ScreeningAction { Silence, Reject }

data class ScreeningRule(
    val pattern: String,
    val action: ScreeningAction,
)

class ScreeningRulesRepository private constructor(
    private val file: File,
) {

    constructor(context: Context) : this(File(context.applicationContext.filesDir, "screening-rules.json"))
    internal constructor(filesRoot: File, marker: Unit = Unit) : this(File(filesRoot, "screening-rules.json"))

    private val diskLock = lockFor(file)
    private val _state = MutableStateFlow<List<ScreeningRule>>(emptyList())
    val rules: StateFlow<List<ScreeningRule>> = _state.asStateFlow()

    init {
        // Cheap, synchronous, and intentionally loaded before writes are allowed so a
        // quick first edit/import cannot overwrite an existing on-disk rule list.
        loadFromDisk()
    }

    suspend fun add(rule: ScreeningRule) = withContext(Dispatchers.IO) {
        synchronized(diskLock) {
            val updated = (readDisk() + rule).distinctBy { it.pattern to it.action }
            persistLocked(updated)
        }
    }

    suspend fun remove(pattern: String) = withContext(Dispatchers.IO) {
        synchronized(diskLock) {
            val updated = readDisk().filterNot { it.pattern == pattern }
            persistLocked(updated)
        }
    }

    suspend fun replaceAll(rules: List<ScreeningRule>) = withContext(Dispatchers.IO) {
        synchronized(diskLock) {
            persistLocked(rules)
        }
    }

    suspend fun appendAll(rules: List<ScreeningRule>) = withContext(Dispatchers.IO) {
        if (rules.isEmpty()) return@withContext
        synchronized(diskLock) {
            val updated = (readDisk() + rules).distinctBy { it.pattern to it.action }
            persistLocked(updated)
        }
    }

    /**
     * Read the rules straight from disk, bypassing any in-memory cache. Called by
     * StillCallScreeningService.onScreenCall so a fresh edit from the rules editor
     * is honored on the very next inbound call.
     */
    fun freshFromDisk(): List<ScreeningRule> = synchronized(diskLock) {
        readDisk().also { _state.value = it }
    }

    private fun loadFromDisk() {
        synchronized(diskLock) {
            _state.value = readDisk()
        }
    }

    private fun persistLocked(values: List<ScreeningRule>) {
        _state.value = values
        file.writeText(ScreeningRulesCodec.toJson(values))
    }

    private fun readDisk(): List<ScreeningRule> {
        if (!file.exists()) return emptyList()
        return ScreeningRulesCodec.parseJson(file.readText(), strict = false)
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

internal object ScreeningRulesCodec {
    private const val IMPORT_ERROR_LIMIT = 96

    fun toJson(values: List<ScreeningRule>): String {
        val arr = JSONArray()
        values.forEach { rule ->
            val obj = JSONObject()
                .put("pattern", rule.pattern)
                .put("action", rule.action.name.lowercase())
            arr.put(obj)
        }
        return JSONObject().put("rules", arr).toString(2)
    }

    fun parseJson(text: String, strict: Boolean = true): List<ScreeningRule> =
        runCatching {
            if (text.isBlank()) return emptyList()
            val arr = JSONObject(text).optJSONArray("rules") ?: JSONArray()
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i)
                    if (obj == null) {
                        if (strict) throw IllegalArgumentException("rule ${i + 1} is not an object")
                        continue
                    }
                    val pattern = obj.optString("pattern").orEmpty().trim()
                    if (pattern.isBlank()) {
                        if (strict) throw IllegalArgumentException("rule ${i + 1} has no pattern")
                        continue
                    }
                    val action = parseAction(obj.optString("action").orEmpty(), strict)
                    validatePattern(pattern, i + 1, strict)
                    add(ScreeningRule(pattern, action))
                }
            }
        }.getOrElse { error ->
            if (strict) {
                throw IllegalArgumentException("screening rules file is invalid: ${error.message}", error)
            }
            emptyList()
        }

    fun parsePlainText(text: String): List<ScreeningRule> =
        buildList {
            text.lineSequence().forEachIndexed { index, raw ->
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed
                val parts = line.split(Regex("\\s+"), limit = 2)
                val pattern = parts[0].takeIf { it.isNotBlank() }
                    ?: throw IllegalArgumentException("line ${index + 1} has no pattern")
                val action = parseAction(parts.getOrNull(1).orEmpty(), strict = true)
                validatePattern(pattern, index + 1, strict = true)
                add(ScreeningRule(pattern, action))
            }
        }

    fun importErrorMessage(error: Throwable): String {
        val raw = error.message
            ?.lineSequence()
            ?.firstOrNull()
            ?.trim()
            .orEmpty()
            .removePrefix("screening rules file is invalid:")
            .trim()
            .ifBlank { error::class.java.simpleName.ifBlank { "unknown error" } }
        val clipped = if (raw.length > IMPORT_ERROR_LIMIT) {
            raw.take(IMPORT_ERROR_LIMIT - 3).trimEnd() + "..."
        } else {
            raw
        }
        return "import failed: $clipped"
    }

    private fun parseAction(raw: String, strict: Boolean): ScreeningAction {
        val normalized = raw.lowercase().trim()
        return when (normalized) {
            "", "silence" -> ScreeningAction.Silence
            "reject" -> ScreeningAction.Reject
            else -> {
                if (strict) throw IllegalArgumentException("unknown action '$raw'")
                ScreeningAction.Silence
            }
        }
    }

    private fun validatePattern(pattern: String, line: Int, strict: Boolean) {
        if (!strict) return
        runCatching { Regex(pattern) }.getOrElse { error ->
            throw IllegalArgumentException("rule $line has invalid regex '$pattern': ${error.message}")
        }
    }
}
