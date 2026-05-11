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
 * Multi-call: 0.2 surfaces only the foreground call (Telecom's "primary" concept).
 *   A secondary inbound call gets a banner in InCallScreen but no separate surface.
 *   That decision lives in SPEC §"Multi-call handling".
 */

import android.os.Build
import android.os.OutcomeReceiver
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.CallEndpoint
import android.telecom.CallEndpointException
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
)

object CallStateRepository {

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
    }

    internal fun onPrimaryCall(call: Call?, snapshot: InCallSnapshot?) {
        currentCall = call
        _snapshot.value = snapshot
    }

    /** Pre-API-34 audio-state callback. Gives us mute + route + supported routes in one shot. */
    internal fun mergeAudioState(state: CallAudioState) {
        _snapshot.update { current ->
            current?.copy(
                isMuted = state.isMuted,
                audioRoute = state.route,
                supportedRoutes = state.supportedRouteMask,
            )
        }
    }

    /**
     * API 34+ available-endpoints callback. We translate to the legacy ROUTE_* bitmask
     * so InCallScreen's existing speaker check (`audioRoute and ROUTE_SPEAKER`) keeps
     * working without touching the UI layer.
     */
    internal fun mergeAvailableEndpoints(endpoints: List<CallEndpoint>) {
        availableEndpoints = endpoints
        val mask = endpoints.fold(0) { acc, ep -> acc or endpointTypeToRouteBit(ep.endpointType) }
        _snapshot.update { current -> current?.copy(supportedRoutes = mask) }
    }

    /** API 34+ current-endpoint callback. */
    internal fun mergeCurrentEndpoint(endpoint: CallEndpoint) {
        currentEndpoint = endpoint
        val bit = endpointTypeToRouteBit(endpoint.endpointType)
        _snapshot.update { current -> current?.copy(audioRoute = bit) }
    }

    /** API 34+ mute callback (split out from CallAudioState). */
    internal fun mergeMute(isMuted: Boolean) {
        _snapshot.update { current -> current?.copy(isMuted = isMuted) }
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
        val targetType = if (on) CallEndpoint.TYPE_SPEAKER else CallEndpoint.TYPE_EARPIECE

        // API 34+ path: pick the matching CallEndpoint from the live list, then ask
        // Telecom to switch via requestCallEndpointChange. The OutcomeReceiver is
        // mostly informational — the actual UI update lands in onCallEndpointChanged.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val endpoint = availableEndpoints.firstOrNull { it.endpointType == targetType }
            if (endpoint != null) {
                runCatching {
                    service.requestCallEndpointChange(
                        endpoint,
                        endpointExecutor,
                        object : OutcomeReceiver<Void, CallEndpointException> {
                            override fun onResult(result: Void?) = Unit
                            override fun onError(error: CallEndpointException) = Unit
                        },
                    )
                }
                return
            }
            // No matching endpoint (target route unavailable on this device right now).
            // Fall through to the legacy path as a last resort — Telecom may still
            // honor the route bitmask even on API 34+.
        }

        @Suppress("DEPRECATION")
        val target = if (on) CallAudioState.ROUTE_SPEAKER else CallAudioState.ROUTE_EARPIECE
        @Suppress("DEPRECATION")
        service.setAudioRoute(target)
    }

    fun playDtmf(char: Char) {
        val call = currentCall ?: return
        call.playDtmfTone(char)
        // The system stops the tone on its own after a short interval, but we also stop
        // explicitly the moment our caller releases — InCallScreen's keypad calls
        // playDtmf on press and the Telecom side wraps the stop. Calling stopDtmfTone
        // here is a no-op if no tone is playing.
        call.stopDtmfTone()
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
    @Suppress("DEPRECATION")
    private fun endpointTypeToRouteBit(type: Int): Int = when (type) {
        CallEndpoint.TYPE_EARPIECE -> CallAudioState.ROUTE_EARPIECE
        CallEndpoint.TYPE_SPEAKER -> CallAudioState.ROUTE_SPEAKER
        CallEndpoint.TYPE_BLUETOOTH -> CallAudioState.ROUTE_BLUETOOTH
        CallEndpoint.TYPE_WIRED_HEADSET -> CallAudioState.ROUTE_WIRED_HEADSET
        else -> 0
    }
}
