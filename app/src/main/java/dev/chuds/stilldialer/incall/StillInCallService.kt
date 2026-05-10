package dev.chuds.stilldialer.incall

import android.telecom.Call
import android.telecom.InCallService

/**
 * Stub InCallService for 0.1.
 *
 * The manifest must declare an InCallService for RoleManager.ROLE_DIALER to accept us.
 * 0.1 lets the system Telecom in-call UI handle calls — onCallAdded/onCallRemoved are
 * intentionally pass-through, which means the system surface fires for incoming and
 * active calls. 0.2 adds the InCallScreen + a full-screen-intent notification.
 *
 * Side effect of being a registered InCallService while no-op-ing: Telecom still
 * routes audio for us. We just don't render our own surface yet.
 */
class StillInCallService : InCallService() {

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        // 0.2: register a Call.Callback, push state into CallStateRepository, and launch
        // InCallActivity via setFullScreenIntent.
    }

    override fun onCallRemoved(call: Call) {
        super.onCallRemoved(call)
        // 0.2: dismiss notification, finish InCallActivity if visible.
    }
}
