package dev.chuds.stilldialer.data

/*
 * CallLogRepository — the only thing that touches the system CallLog provider.
 *
 * Why we read straight from CallLog.Calls rather than maintaining a local mirror:
 *   The default-dialer role (and READ_CALL_LOG even without it) gives us the system
 *   provider, which is the single source of truth every other surface (recents in the
 *   system Telecom UI, contact details, share targets) reads from. Mirroring would
 *   invite drift.
 *
 * Why ContentObserver + a debounced re-query (vs. CursorAdapter, vs. paging):
 *   Same calculus as still-sms's ThreadRepository — a typical recents list is a few
 *   dozen rows, re-queries cost ~5 ms, and the debounce eats the burst the provider
 *   emits when a call ends and CallLog.Calls + CallLog.Calls.READ both flip in quick
 *   succession. 100 ms is the value still-sms landed on after watching the same race.
 *
 * Asymmetric URI gotcha (carried forward from still-sms): AOSP content provider matchers
 * are not symmetric. CallLog.Calls.CONTENT_URI accepts query/insert/delete just fine, but
 * any update path must go through specific column-bearing selections — verify mutation
 * URIs separately when 0.3 starts marking entries as "blocked / dropped silently".
 */

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.CallLog
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val OBSERVER_DEBOUNCE_MS = 100L
private const val MAX_ROWS = 500

class CallLogRepository(
    private val context: Context,
    private val contactResolver: ContactNameResolver,
) {

    private val resolver = context.contentResolver

    /** Newest-first. Updates whenever the CallLog provider notifies a change. */
    fun observe(): Flow<List<CallLogEntry>> = observeUri(CallLog.Calls.CONTENT_URI) {
        query()
    }

    /** One-shot snapshot. Used by 0.4's exporter, where Flow semantics are pointless. */
    suspend fun fetch(): List<CallLogEntry> = withContext(Dispatchers.IO) { query() }

    suspend fun deleteEntry(id: Long): Unit = withContext(Dispatchers.IO) {
        runCatching {
            resolver.delete(
                CallLog.Calls.CONTENT_URI,
                "${CallLog.Calls._ID} = ?",
                arrayOf(id.toString()),
            )
        }
    }

    suspend fun clearAll(): Unit = withContext(Dispatchers.IO) {
        runCatching { resolver.delete(CallLog.Calls.CONTENT_URI, null, null) }
    }

    private fun <T> observeUri(uri: Uri, block: suspend () -> T): Flow<T> = callbackFlow {
        val ticks = Channel<Unit>(capacity = Channel.CONFLATED)
        val handler = Handler(Looper.getMainLooper())
        val observer = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                ticks.trySend(Unit)
            }
        }
        // registerContentObserver against CallLog.Calls throws SecurityException if the
        // process doesn't yet hold READ_CALL_LOG. This flow is started eagerly from the
        // composable root, before the runtime permission dialog has resolved — so a fresh
        // install always loses the race once. Swallow the throw; we'll fall through to a
        // single empty query and the user will see the empty state until they navigate
        // back to the screen with permission granted (the parent restarts the flow on
        // permission flip).
        val registered = runCatching {
            resolver.registerContentObserver(uri, true, observer)
            true
        }.getOrDefault(false)

        val scope = MainScope()
        var refreshJob: Job? = null

        fun refresh() {
            refreshJob?.cancel()
            refreshJob = scope.launch(Dispatchers.IO) {
                try {
                    val data = block()
                    if (isActive) trySend(data)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // swallow — provider hiccups shouldn't tear the flow down.
                }
            }
        }

        refresh()

        scope.launch {
            for (signal in ticks) {
                delay(OBSERVER_DEBOUNCE_MS)
                refresh()
            }
        }

        awaitClose {
            if (registered) runCatching { resolver.unregisterContentObserver(observer) }
            scope.cancel()
        }
    }.flowOn(Dispatchers.Default).distinctUntilChanged()

    private fun query(): List<CallLogEntry> {
        val projection = arrayOf(
            CallLog.Calls._ID,
            CallLog.Calls.NUMBER,
            CallLog.Calls.CACHED_NAME,
            CallLog.Calls.DATE,
            CallLog.Calls.DURATION,
            CallLog.Calls.TYPE,
        )
        val results = mutableListOf<CallLogEntry>()
        // Note: passing `LIMIT N` inside the sortOrder string ("DATE DESC LIMIT 500") is
        // a SQLite-ism the CallLog provider on API 33+ silently refuses — the cursor
        // returns 0 rows even when matching data exists. Cap rows in code instead.
        runCatching {
            resolver.query(
                CallLog.Calls.CONTENT_URI,
                projection,
                null,
                null,
                "${CallLog.Calls.DATE} DESC",
            )?.use { cursor ->
                while (cursor.moveToNext() && results.size < MAX_ROWS) {
                    val id = cursor.getLong(0)
                    val number = cursor.getString(1).orEmpty()
                    val cachedName = cursor.getString(2)?.takeIf { it.isNotBlank() }
                    val date = cursor.getLong(3)
                    val duration = cursor.getLong(4)
                    val type = cursor.getInt(5)
                    val direction = bucketDirection(type)
                    val resolved = contactResolver.displayName(number)
                    results += CallLogEntry(
                        id = id,
                        number = number,
                        cachedName = cachedName,
                        resolvedName = resolved,
                        timestamp = date,
                        durationSec = duration,
                        direction = direction,
                    )
                }
            }
        }
        return results
    }

    private fun bucketDirection(type: Int): CallDirection = when (type) {
        CallLog.Calls.OUTGOING_TYPE -> CallDirection.Outgoing
        CallLog.Calls.INCOMING_TYPE -> CallDirection.Incoming
        CallLog.Calls.MISSED_TYPE -> CallDirection.Missed
        CallLog.Calls.REJECTED_TYPE -> CallDirection.Rejected
        CallLog.Calls.BLOCKED_TYPE -> CallDirection.Blocked
        CallLog.Calls.VOICEMAIL_TYPE -> CallDirection.Voicemail
        else -> CallDirection.Outgoing
    }
}
