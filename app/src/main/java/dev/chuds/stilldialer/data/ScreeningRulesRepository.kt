package dev.chuds.stilldialer.data

/*
 * ScreeningRulesRepository — plaintext JSON in filesDir/screening-rules.json.
 *
 * Format (matches SPEC §screening rules verbatim):
 *
 *   {
 *     "rules": [
 *       {"pattern": "^800",     "action": "silence"},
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

class ScreeningRulesRepository(context: Context) {

    private val file: File = File(context.applicationContext.filesDir, "screening-rules.json")
    private val _state = MutableStateFlow<List<ScreeningRule>>(emptyList())
    val rules: StateFlow<List<ScreeningRule>> = _state.asStateFlow()

    init {
        // Off-main initial load: same rationale as BlockListRepository — Compose
        // calls the constructor on the main thread, the file is tiny, but
        // touching disk on the UI thread is the kind of pattern reviewers flag.
        // Editor screens collect the StateFlow so a missed-by-one-frame initial
        // population is invisible. CallScreeningService bypasses this path
        // entirely with freshFromDisk() on each call.
        Thread { _state.value = readDisk() }.start()
    }

    suspend fun add(rule: ScreeningRule) = withContext(Dispatchers.IO) {
        val updated = (_state.value + rule).distinctBy { it.pattern to it.action }
        persist(updated)
    }

    suspend fun remove(pattern: String) = withContext(Dispatchers.IO) {
        val updated = _state.value.filterNot { it.pattern == pattern }
        persist(updated)
    }

    suspend fun replaceAll(rules: List<ScreeningRule>) = withContext(Dispatchers.IO) {
        persist(rules)
    }

    /**
     * Read the rules straight from disk, bypassing any in-memory cache. Called by
     * StillCallScreeningService.onScreenCall so a fresh edit from the rules editor
     * is honored on the very next inbound call.
     */
    fun freshFromDisk(): List<ScreeningRule> = readDisk()

    private fun persist(values: List<ScreeningRule>) {
        _state.value = values
        val arr = JSONArray()
        values.forEach { rule ->
            val obj = JSONObject()
                .put("pattern", rule.pattern)
                .put("action", rule.action.name.lowercase())
            arr.put(obj)
        }
        val root = JSONObject().put("rules", arr)
        file.writeText(root.toString(2))
    }

    private fun readDisk(): List<ScreeningRule> {
        if (!file.exists()) return emptyList()
        return runCatching {
            val text = file.readText()
            if (text.isBlank()) return@runCatching emptyList<ScreeningRule>()
            val arr = JSONObject(text).optJSONArray("rules") ?: JSONArray()
            val out = ArrayList<ScreeningRule>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val pattern = obj.optString("pattern").orEmpty().takeIf { it.isNotBlank() } ?: continue
                val action = parseAction(obj.optString("action").orEmpty())
                out += ScreeningRule(pattern, action)
            }
            out
        }.getOrDefault(emptyList())
    }

    private fun parseAction(raw: String): ScreeningAction = when (raw.lowercase().trim()) {
        "reject" -> ScreeningAction.Reject
        else -> ScreeningAction.Silence
    }
}
