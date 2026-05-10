package dev.chuds.stilldialer.screening

import android.telecom.Call
import android.telecom.CallScreeningService

/**
 * Stub CallScreeningService for 0.1.
 *
 * The manifest must declare a CallScreeningService for RoleManager.ROLE_DIALER to accept
 * us. 0.1 returns the empty default response (no disallow / silence / skip flags set),
 * meaning every call rings normally. The real block-list + regex-rule wiring lands in
 * 0.3 — at which point this file consumes BlockListRepository + ScreeningRulesRepository
 * and reloads them on every onScreenCall (cheap; the files are small).
 */
class StillCallScreeningService : CallScreeningService() {

    override fun onScreenCall(callDetails: Call.Details) {
        // 0.3: load BlockListRepository + ScreeningRulesRepository, evaluate against the
        // E.164-normalized handle, and assemble a CallResponse with the matching
        // setDisallowCall / setSilenceCall flags.
        respondToCall(callDetails, CallResponse.Builder().build())
    }
}
