package dev.chuds.stilldialer.incall

/*
 * CallStateRepository — the single place where StillInCallService (process service) and
 * InCallActivity (process UI) meet.
 *
 * Why a process-wide object (singleton) instead of binding the activity to the service
 * over IPC:
 *   They live in the same process. The system Telecom stack binds the service from
 *   another process, but our Activity and Service share Application's JVM. A plain
 *   `object` with a MutableStateFlow is the simplest correct shape — no AIDL ceremony,
 *   no LocalBinder, no leaks (the service clears state in onCallRemoved, the activity
 *   only reads).
 *
 * Why we hold the Call by reference rather than ID:
 *   Telecom's Call has no stable cross-process ID we can reverse — and we don't need
 *   one. The service-owned reference is the same instance the activity actions
 *   (answer / hangUp / mute / playDtmf) get forwarded to. WeakReference on the service
 *   so a swap of InCallService instances (Telecom can rebind) doesn't leak.
 *
 * Multi-call: 0.2 surfaces only one foreground call. StillInCallService chooses the
 *   most urgent call from Telecom's live call set (ringing first, then active), so a
 *   call-waiting ring is actionable without adding a full multi-call control surface.
 */

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.OutcomeReceiver
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.CallEndpoint
import android.telecom.CallEndpointException
import androidx.annotation.RequiresApi
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class InCallState {
    Ringing,
    Dialing,
    Connecting,
    Active,
    Holding,
    Disconnecting,
    Disconnected,
    Unknown,
}

data class InCallSnapshot(
    val displayName: String?,
    val number: String?,
    val state: InCallState,
    val startedAtElapsedMs: Long?,   // SystemClock.elapsedRealtime() when state first hit ACTIVE
    val isMuted: Boolean,
    val audioRoute: Int,             // CallAudioState.ROUTE_* (or 0 if unknown)
    val supportedRoutes: Int,        // bitmask of CallAudioState.ROUTE_*
    val bluetoothEndpoints: List<BluetoothEndpoint> = emptyList(),
    // Friendly name of the active bluetooth device when audio is routed there
    // (API 34+ only — pre-34 Telecom does not expose per-device names). Null on every
    // other route. Surfaced under the duration as part of the "on bluetooth · <name>"
    // status line so the user knows where the audio is actually going.
    val currentBluetoothName: String? = null,
)

/**
 * A bluetooth audio destination available to route the active call to. The picker shown
 * on long-press of the speaker pill lists these by `name` and reports back the
 * `identifier` so the repository can pick the right `CallEndpoint` (API 34+) or fall
 * back to the legacy `ROUTE_BLUETOOTH` bit (pre-34, where Telecom does not expose
 * per-device names through CallAudioState).
 */
data class BluetoothEndpoint(val identifier: String, val name: String) {
    companion object {
        /** Sentinel used on pre-34 where Telecom only knows "some bluetooth route exists". */
        const val LEGACY_IDENTIFIER = "legacy-bluetooth"
    }
}

object CallStateRepository {
    private const val DTMF_TONE_MS = 160L

    internal data class CallAudioProjection(
        val isMuted: Boolean,
        val audioRoute: Int,
        val supportedRoutes: Int,
        val bluetoothEndpoints: List<BluetoothEndpoint>,
        val currentBluetoothName: String?,
    )

    private val _snapshot = MutableStateFlow<InCallSnapshot?>(null)
    val snapshot: StateFlow<InCallSnapshot?> = _snapshot.asStateFlow()

    @Volatile
    private var currentCall: Call? = null

    @Volatile
    private var serviceRef: WeakReference<StillInCallService>? = null

    // CallEndpoint state (API 34+ path). We keep the live list of available endpoints
    // and the current one so setSpeaker() can pick the right CallEndpoint to request
    // without re-querying the service. Empty / null on pre-34 devices, where the
    // setAudioRoute fallback runs instead.
    @Volatile
    private var availableEndpoints: List<CallEndpoint> = emptyList()

    @Volatile
    private var currentEndpoint: CallEndpoint? = null

    @Volatile
    private var lastIsMuted = false

    @Volatile
    private var lastAudioRoute = 0

    @Volatile
    private var lastSupportedRoutes = 0

    @Volatile
    private var lastBluetoothEndpoints: List<BluetoothEndpoint> = emptyList()

    @Volatile
    private var lastCurrentBluetoothName: String? = null

    private val dtmfHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var pendingDtmfStop: Runnable? = null

    // Single-thread executor for requestCallEndpointChange's OutcomeReceiver. Telecom
    // posts the receiver back here; we don't need parallelism since route changes are
    // serialized by the user tapping a verb.
    private val endpointExecutor by lazy { Executors.newSingleThreadExecutor() }

    internal fun bindService(service: StillInCallService) {
        serviceRef = WeakReference(service)
    }

    internal fun unbindService(service: StillInCallService) {
        if (serviceRef?.get() === service) serviceRef = null
        availableEndpoints = emptyList()
        currentEndpoint = null
        resetAudioProjection()
    }

    internal fun onPrimaryCall(call: Call?, snapshot: InCallSnapshot?) {
        if (call == null && snapshot == null) resetAudioProjection()
        currentCall = call
        _snapshot.value = snapshot
    }

    internal fun audioProjection(): CallAudioProjection = CallAudioProjection(
        isMuted = lastIsMuted,
        audioRoute = lastAudioRoute,
        supportedRoutes = lastSupportedRoutes,
        bluetoothEndpoints = lastBluetoothEndpoints,
        currentBluetoothName = lastCurrentBluetoothName,
    )

    /**
     * Pre-API-34 audio-state callback. Gives us mute + route + supported routes in one
     * shot. On API 34+ the same callback still fires for legacy compatibility, but the
     * caller passes `includeMute = false` so mute updates only flow through
     * `mergeMute` (driven by `onMuteStateChanged`) — single source of truth, no double
     * recomposition per toggle.
     */
    internal fun mergeAudioState(state: CallAudioState, includeMute: Boolean = true) {
        @Suppress("DEPRECATION")
        val bt = if ((state.supportedRouteMask and CallAudioState.ROUTE_BLUETOOTH) != 0) {
            // Pre-34 Telecom only tells us "a bluetooth route exists" — no per-device
            // names. Surface a single generic row so the long-press picker still works.
            listOf(BluetoothEndpoint(BluetoothEndpoint.LEGACY_IDENTIFIER, "bluetooth"))
        } else {
            emptyList()
        }
        if (includeMute) lastIsMuted = state.isMuted
        lastAudioRoute = state.route
        lastSupportedRoutes = state.supportedRouteMask
        lastBluetoothEndpoints = bt
        lastCurrentBluetoothName = null
        _snapshot.update { current ->
            current?.copy(
                isMuted = if (includeMute) state.isMuted else current.isMuted,
                audioRoute = state.route,
                supportedRoutes = state.supportedRouteMask,
                bluetoothEndpoints = bt,
                currentBluetoothName = null,
            )
        }
    }

    /**
     * API 34+ available-endpoints callback. We translate to the legacy ROUTE_* bitmask
     * so InCallScreen's existing speaker check (`audioRoute and ROUTE_SPEAKER`) keeps
     * working without touching the UI layer, and also project the bluetooth endpoints
     * (with their device names) into the snapshot for the long-press picker.
     */
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    internal fun mergeAvailableEndpoints(endpoints: List<CallEndpoint>) {
        availableEndpoints = endpoints
        val mask = endpoints.fold(0) { acc, ep -> acc or endpointTypeToRouteBit(ep.endpointType) }
        val bt = endpoints
            .filter { it.endpointType == CallEndpoint.TYPE_BLUETOOTH }
            .map { ep ->
                BluetoothEndpoint(
                    identifier = ep.identifier.toString(),
                    name = ep.endpointName.toString().takeIf { it.isNotBlank() } ?: "bluetooth",
                )
            }
        lastSupportedRoutes = mask
        lastBluetoothEndpoints = bt
        _snapshot.update { current ->
            current?.copy(supportedRoutes = mask, bluetoothEndpoints = bt)
        }
    }

    /** API 34+ current-endpoint callback. */
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    internal fun mergeCurrentEndpoint(endpoint: CallEndpoint) {
        currentEndpoint = endpoint
        val bit = endpointTypeToRouteBit(endpoint.endpointType)
        val btName = if (endpoint.endpointType == CallEndpoint.TYPE_BLUETOOTH) {
            endpoint.endpointName.toString().takeIf { it.isNotBlank() }
        } else {
            null
        }
        lastAudioRoute = bit
        lastCurrentBluetoothName = btName
        _snapshot.update { current ->
            current?.copy(audioRoute = bit, currentBluetoothName = btName)
        }
    }

    /** API 34+ mute callback (split out from CallAudioState). */
    internal fun mergeMute(isMuted: Boolean) {
        lastIsMuted = isMuted
        _snapshot.update { current -> current?.copy(isMuted = isMuted) }
    }

    private fun resetAudioProjection() {
        lastIsMuted = false
        lastAudioRoute = 0
        lastSupportedRoutes = 0
        lastBluetoothEndpoints = emptyList()
        lastCurrentBluetoothName = null
    }

    // ---- Actions invoked from the InCallScreen ----

    fun answer() {
        currentCall?.answer(android.telecom.VideoProfile.STATE_AUDIO_ONLY)
    }

    fun decline() {
        // REJECT_REASON_DECLINED exists from API 30+. We pass the legacy reject() before
        // that — same observable behavior.
        val call = currentCall ?: return
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            call.reject(Call.REJECT_REASON_DECLINED)
        } else {
            @Suppress("DEPRECATION")
            call.reject(false, null)
        }
    }

    fun hangUp() {
        currentCall?.disconnect()
    }

    fun hold() {
        currentCall?.hold()
    }

    fun resume() {
        currentCall?.unhold()
    }

    fun toggleMute() {
        val service = serviceRef?.get() ?: return
        val muted = _snapshot.value?.isMuted == true
        service.setMuted(!muted)
    }

    fun setSpeaker(on: Boolean) {
        val service = serviceRef?.get() ?: return

        // API 34+ path: pick the matching CallEndpoint from the live list, then ask
        // Telecom to switch via requestCallEndpointChange. The OutcomeReceiver is
        // mostly informational — the actual UI update lands in onCallEndpointChanged.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            requestSpeakerEndpoint(service, on)
        ) {
            return
        }

        @Suppress("DEPRECATION")
        val target = if (on) CallAudioState.ROUTE_SPEAKER else CallAudioState.ROUTE_EARPIECE
        @Suppress("DEPRECATION")
        service.setAudioRoute(target)
    }

    /**
     * Route the call to a specific bluetooth endpoint. On API 34+ we look up the
     * matching `CallEndpoint` by its stringified identifier so devices with the same
     * display name (two pairs of the same earbuds) still resolve uniquely. On pre-34,
     * or if the picker passes the legacy sentinel, we fall back to `setAudioRoute`
     * with the `ROUTE_BLUETOOTH` bit — Telecom picks whichever bluetooth device the
     * audio framework considers active.
     */
    fun setRouteToBluetooth(identifier: String) {
        val service = serviceRef?.get() ?: return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            identifier != BluetoothEndpoint.LEGACY_IDENTIFIER &&
            requestBluetoothEndpoint(service, identifier)
        ) {
            return
        }

        @Suppress("DEPRECATION")
        service.setAudioRoute(CallAudioState.ROUTE_BLUETOOTH)
    }

    fun playDtmf(char: Char) {
        val call = currentCall ?: return
        pendingDtmfStop?.let(dtmfHandler::removeCallbacks)
        call.stopDtmfTone()
        call.playDtmfTone(char)
        val stop = Runnable {
            if (currentCall === call) call.stopDtmfTone()
            pendingDtmfStop = null
        }
        pendingDtmfStop = stop
        dtmfHandler.postDelayed(stop, DTMF_TONE_MS)
    }

    /**
     * Map a CallEndpoint type to the legacy CallAudioState.ROUTE_* bit.
     *
     * The two enums use different numeric encodings — CallEndpoint uses sequential ints
     * (1..5), CallAudioState uses a bitmask (1, 2, 4, 8, 16). InCallScreen consumes the
     * bitmask shape, so all incoming endpoint events translate to that. TYPE_STREAMING
     * and TYPE_UNKNOWN have no CallAudioState equivalent — return 0 (the "unknown
     * route" sentinel the snapshot already carries).
     */
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun requestSpeakerEndpoint(service: StillInCallService, on: Boolean): Boolean {
        val targetType = if (on) CallEndpoint.TYPE_SPEAKER else CallEndpoint.TYPE_EARPIECE
        val endpoint = availableEndpoints.firstOrNull { it.endpointType == targetType }
            ?: return false
        return requestEndpointChange(service, endpoint)
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun requestBluetoothEndpoint(service: StillInCallService, identifier: String): Boolean {
        val endpoint = availableEndpoints.firstOrNull {
            it.endpointType == CallEndpoint.TYPE_BLUETOOTH &&
                it.identifier.toString() == identifier
        } ?: return false
        return requestEndpointChange(service, endpoint)
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun requestEndpointChange(service: StillInCallService, endpoint: CallEndpoint): Boolean =
        runCatching {
            service.requestCallEndpointChange(
                endpoint,
                endpointExecutor,
                object : OutcomeReceiver<Void, CallEndpointException> {
                    override fun onResult(result: Void?) = Unit
                    override fun onError(error: CallEndpointException) = Unit
                },
            )
        }.isSuccess

    @Suppress("DEPRECATION")
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun endpointTypeToRouteBit(type: Int): Int = when (type) {
        CallEndpoint.TYPE_EARPIECE -> CallAudioState.ROUTE_EARPIECE
        CallEndpoint.TYPE_SPEAKER -> CallAudioState.ROUTE_SPEAKER
        CallEndpoint.TYPE_BLUETOOTH -> CallAudioState.ROUTE_BLUETOOTH
        CallEndpoint.TYPE_WIRED_HEADSET -> CallAudioState.ROUTE_WIRED_HEADSET
        else -> 0
    }
}
