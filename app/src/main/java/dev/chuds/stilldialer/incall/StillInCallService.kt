package dev.chuds.stilldialer.incall

/*
 * Real StillInCallService — replaces the 0.1 stub.
 *
 * Lifecycle in this process:
 *   onBind         -> register with CallStateRepository (singleton)
 *   onCallAdded    -> attach Call.Callback, choose the foreground call, post notification,
 *                     launch InCallActivity
 *   onCallRemoved  -> detach callback, republish remaining calls or clear state
 *   onUnbind       -> drop the service ref
 *
 * onCallAudioStateChanged routes audio-state changes (mute, route, supported routes)
 * into the repository so InCallScreen reflects them without us polling.
 *
 * We only ever surface ONE call. Multi-call controls are explicitly out of scope for
 * 0.2 (see SPEC), but call waiting still needs a user-visible path. A ringing second
 * call temporarily becomes the foreground call so answer/decline work; when it leaves,
 * the active or held call is republished.
 */

import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.CallEndpoint
import android.telecom.InCallService
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.util.IdentityHashMap
import java.util.LinkedHashMap

class StillInCallService : InCallService() {

    private val trackedCalls: LinkedHashMap<Call, Long> = LinkedHashMap()
    private var arrivalCounter: Long = 0L
    private val activeStartedAtMs = IdentityHashMap<Call, Long>()
    private var foreground: Call? = null

    private val callback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            republish()
        }

        override fun onDetailsChanged(call: Call, details: Call.Details) {
            republish()
        }
    }

    override fun onCreate() {
        super.onCreate()
        StillNotifications.ensureChannels(this)
        CallStateRepository.bindService(this)
    }

    override fun onDestroy() {
        CallStateRepository.unbindService(this)
        super.onDestroy()
    }

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        if (!trackedCalls.containsKey(call)) {
            trackedCalls[call] = arrivalCounter++
        }
        call.registerCallback(callback)
        republish()
        launchActivity()
    }

    override fun onCallRemoved(call: Call) {
        super.onCallRemoved(call)
        if (trackedCalls.remove(call) == null) return
        call.unregisterCallback(callback)
        activeStartedAtMs.remove(call)
        if (foreground === call) foreground = null

        if (trackedCalls.isEmpty()) {
            CallStateRepository.onPrimaryCall(null, null)
            // Dismiss both possible notifications — only one is posted at a time but
            // cancel is idempotent and cheap.
            val nm = NotificationManagerCompat.from(this)
            nm.cancel(StillNotifications.NOTIF_ID_INCOMING)
            nm.cancel(StillNotifications.NOTIF_ID_ONGOING)
        } else {
            republish()
        }
    }

    // Pre-API-34 audio-state callback. Telecom on API 26-33 calls this; on API 34+ it
    // calls the three CallEndpoint callbacks below instead, but still fires this for
    // legacy compatibility. To avoid a double mute update per toggle on API 34+, we
    // route mute through onMuteStateChanged exclusively on that path and let this
    // callback own only route / supported-routes.
    @Deprecated("CallEndpoint API replaces this on API 34+ — see onCallEndpointChanged")
    override fun onCallAudioStateChanged(audioState: CallAudioState) {
        @Suppress("DEPRECATION")
        super.onCallAudioStateChanged(audioState)
        val includeMute = Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE
        CallStateRepository.mergeAudioState(audioState, includeMute = includeMute)
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    override fun onAvailableCallEndpointsChanged(availableEndpoints: List<CallEndpoint>) {
        super.onAvailableCallEndpointsChanged(availableEndpoints)
        CallStateRepository.mergeAvailableEndpoints(availableEndpoints)
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    override fun onCallEndpointChanged(callEndpoint: CallEndpoint) {
        super.onCallEndpointChanged(callEndpoint)
        CallStateRepository.mergeCurrentEndpoint(callEndpoint)
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    override fun onMuteStateChanged(isMuted: Boolean) {
        super.onMuteStateChanged(isMuted)
        CallStateRepository.mergeMute(isMuted)
    }

    private fun republish() {
        val call = chooseVisibleCall(
            trackedCalls.keys,
            foreground,
            arrivalOf = { trackedCalls[it] ?: Long.MAX_VALUE },
        ) { mapState(currentState(it)) }
            ?: return
        foreground = call
        val rawState = currentState(call)
        val state = mapState(rawState)
        if (state == InCallState.Active && !activeStartedAtMs.containsKey(call)) {
            activeStartedAtMs[call] = SystemClock.elapsedRealtime()
        }
        val handle = call.details.handle?.schemeSpecificPart
        val displayName = call.details.callerDisplayName
            ?.takeIf { it.isNotBlank() }
            ?: contactDisplayName(call.details)?.takeIf { it.isNotBlank() }
            ?: handle
            ?: "unknown"

        val audio = CallStateRepository.audioProjection()
        val snapshot = InCallSnapshot(
            displayName = displayName,
            number = handle,
            state = state,
            startedAtElapsedMs = activeStartedAtMs[call],
            isMuted = audio.isMuted,
            audioRoute = audio.audioRoute,
            supportedRoutes = audio.supportedRoutes,
            bluetoothEndpoints = audio.bluetoothEndpoints,
            currentBluetoothName = audio.currentBluetoothName,
        )
        CallStateRepository.onPrimaryCall(call, snapshot)

        postNotificationFor(state, displayName, handle)

        if (state == InCallState.Disconnected) {
            val nm = NotificationManagerCompat.from(this)
            nm.cancel(StillNotifications.NOTIF_ID_INCOMING)
            nm.cancel(StillNotifications.NOTIF_ID_ONGOING)
        }
    }

    private fun postNotificationFor(state: InCallState, displayName: String, number: String?) {
        val nm = NotificationManagerCompat.from(this)
        when (state) {
            InCallState.Ringing -> {
                nm.cancel(StillNotifications.NOTIF_ID_ONGOING)
                val notif = StillNotifications.buildIncoming(this, displayName, number)
                safeNotify(StillNotifications.NOTIF_ID_INCOMING, notif)
            }
            InCallState.Dialing,
            InCallState.Connecting,
            InCallState.Active,
            InCallState.Holding,
            -> {
                nm.cancel(StillNotifications.NOTIF_ID_INCOMING)
                val notif = StillNotifications.buildOngoing(this, displayName, number, state)
                safeNotify(StillNotifications.NOTIF_ID_ONGOING, notif)
            }
            else -> Unit
        }
    }

    private fun safeNotify(id: Int, notification: android.app.Notification) {
        // Defensive guard: posting requires POST_NOTIFICATIONS on API 33+; the user may
        // have denied the runtime prompt. NotificationManagerCompat returns silently
        // when blocked, but a defensive permission check keeps lint quiet too.
        val granted = android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                this,
                android.Manifest.permission.POST_NOTIFICATIONS,
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted) {
            runCatching { NotificationManagerCompat.from(this).notify(id, notification) }
        }
    }

    private fun launchActivity() {
        val intent = Intent(this, InCallActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK
                    or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    or Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
        }
        // On API 34+ background-activity-start is restricted, but holding the default
        // dialer role grants the BAL exemption Telecom expects for in-call surfaces.
        runCatching { startActivity(intent) }
    }

    private fun currentState(call: Call): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            call.details.state
        } else {
            @Suppress("DEPRECATION")
            call.state
        }

    private fun contactDisplayName(details: Call.Details): String? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) details.contactDisplayName else null

    private fun mapState(rawState: Int): InCallState = when (rawState) {
        Call.STATE_RINGING -> InCallState.Ringing
        Call.STATE_DIALING -> InCallState.Dialing
        Call.STATE_CONNECTING -> InCallState.Connecting
        Call.STATE_ACTIVE -> InCallState.Active
        Call.STATE_HOLDING -> InCallState.Holding
        Call.STATE_DISCONNECTING -> InCallState.Disconnecting
        Call.STATE_DISCONNECTED -> InCallState.Disconnected
        else -> InCallState.Unknown
    }
}

internal fun visibleCallRank(state: InCallState): Int = when (state) {
    InCallState.Ringing -> 60
    InCallState.Active -> 50
    InCallState.Dialing,
    InCallState.Connecting,
    -> 40
    InCallState.Holding -> 30
    InCallState.Disconnecting -> 20
    InCallState.Disconnected -> 10
    InCallState.Unknown -> 0
}

internal fun <T : Any> chooseVisibleCall(
    calls: Iterable<T>,
    current: T?,
    arrivalOf: (T) -> Long = { 0L },
    stateOf: (T) -> InCallState,
): T? {
    var best: T? = null
    var bestScore = Int.MIN_VALUE
    var bestArrival = Long.MAX_VALUE
    for (call in calls) {
        val currentBias = if (current != null && call === current) 1 else 0
        val score = visibleCallRank(stateOf(call)) * 2 + currentBias
        val arrival = arrivalOf(call)
        if (score > bestScore || (score == bestScore && arrival < bestArrival)) {
            best = call
            bestScore = score
            bestArrival = arrival
        }
    }
    return best
}
