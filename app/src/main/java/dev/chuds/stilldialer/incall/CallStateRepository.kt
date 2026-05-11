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

import android.telecom.Call
import android.telecom.CallAudioState
import java.lang.ref.WeakReference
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

    internal fun bindService(service: StillInCallService) {
        serviceRef = WeakReference(service)
    }

    internal fun unbindService(service: StillInCallService) {
        if (serviceRef?.get() === service) serviceRef = null
    }

    internal fun onPrimaryCall(call: Call?, snapshot: InCallSnapshot?) {
        currentCall = call
        _snapshot.value = snapshot
    }

    internal fun mergeAudioState(state: CallAudioState) {
        _snapshot.update { current ->
            current?.copy(
                isMuted = state.isMuted,
                audioRoute = state.route,
                supportedRoutes = state.supportedRouteMask,
            )
        }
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
        val target = if (on) CallAudioState.ROUTE_SPEAKER else CallAudioState.ROUTE_EARPIECE
        // setAudioRoute is deprecated on API 34+ in favor of requestCallEndpointChange,
        // which requires enumerating CallEndpoints first. The legacy method still works
        // and is what every shipping dialer uses; migration is parked for a later
        // milestone where multi-route + Bluetooth selection is the actual feature.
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
}
