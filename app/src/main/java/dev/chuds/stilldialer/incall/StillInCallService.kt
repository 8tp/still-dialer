package dev.chuds.stilldialer.incall

/*
 * Real StillInCallService — replaces the 0.1 stub.
 *
 * Lifecycle in this process:
 *   onBind         -> register with CallStateRepository (singleton)
 *   onCallAdded    -> attach Call.Callback, push initial snapshot, post notification,
 *                     launch InCallActivity
 *   onCallRemoved  -> detach callback, clear snapshot, cancel notifications
 *   onUnbind       -> drop the service ref
 *
 * onCallAudioStateChanged routes audio-state changes (mute, route, supported routes)
 * into the repository so InCallScreen reflects them without us polling.
 *
 * We only ever surface ONE call. Multi-call surfaces are explicitly out of scope for
 * 0.2 (see SPEC); a second inbound call shows up as a banner inside InCallScreen,
 * which we'll add when we need it.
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

class StillInCallService : InCallService() {

    private var primary: Call? = null
    private var primaryStartedAtMs: Long? = null

    private val callback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            if (call !== primary) return
            republish()
        }

        override fun onDetailsChanged(call: Call, details: Call.Details) {
            if (call !== primary) return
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
        // 0.2 surfaces only the primary call. If we're already tracking one, ignore the
        // new arrival — it'll be available through getCalls() once 0.4 wires multi-call.
        if (primary != null) return
        primary = call
        primaryStartedAtMs = null
        call.registerCallback(callback)
        republish()
        launchActivity()
    }

    override fun onCallRemoved(call: Call) {
        super.onCallRemoved(call)
        if (call !== primary) return
        call.unregisterCallback(callback)
        primary = null
        primaryStartedAtMs = null
        CallStateRepository.onPrimaryCall(null, null)
        // Dismiss both possible notifications — only one is posted at a time but cancel
        // is idempotent and cheap.
        val nm = NotificationManagerCompat.from(this)
        nm.cancel(StillNotifications.NOTIF_ID_INCOMING)
        nm.cancel(StillNotifications.NOTIF_ID_ONGOING)
    }

    // Pre-API-34 audio-state callback. Telecom on API 26-33 calls this; on API 34+ it
    // calls the three CallEndpoint callbacks below instead. We override both so the
    // app is correct on every supported OS without duplicating state logic — each
    // path forwards to the repository, which holds the legacy ROUTE_* bitmask shape
    // InCallScreen reads.
    @Deprecated("CallEndpoint API replaces this on API 34+ — see onCallEndpointChanged")
    override fun onCallAudioStateChanged(audioState: CallAudioState) {
        @Suppress("DEPRECATION")
        super.onCallAudioStateChanged(audioState)
        CallStateRepository.mergeAudioState(audioState)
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
        val call = primary ?: return
        val rawState = call.details.state
        val state = mapState(rawState)
        if (state == InCallState.Active && primaryStartedAtMs == null) {
            primaryStartedAtMs = SystemClock.elapsedRealtime()
        }
        val handle = call.details.handle?.schemeSpecificPart
        val displayName = call.details.callerDisplayName
            ?.takeIf { it.isNotBlank() }
            ?: call.details.contactDisplayName
                ?.takeIf { it.isNotBlank() }
            ?: handle
            ?: "unknown"

        val current = CallStateRepository.snapshot.value
        val snapshot = InCallSnapshot(
            displayName = displayName,
            number = handle,
            state = state,
            startedAtElapsedMs = primaryStartedAtMs,
            isMuted = current?.isMuted == true,
            audioRoute = current?.audioRoute ?: 0,
            supportedRoutes = current?.supportedRoutes ?: 0,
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
