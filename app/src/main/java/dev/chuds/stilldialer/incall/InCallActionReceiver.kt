package dev.chuds.stilldialer.incall

/*
 * Receiver that the in-call notification actions fan into. Lives as a BroadcastReceiver
 * (rather than a Service) so the system delivers the action even when the screen is
 * locked and InCallActivity hasn't been resumed.
 *
 * All three actions just funnel into CallStateRepository, which holds the live Call
 * reference. The receiver itself owns no state.
 */

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class InCallActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_ANSWER -> CallStateRepository.answer()
            ACTION_DECLINE -> CallStateRepository.decline()
            ACTION_HANGUP -> CallStateRepository.hangUp()
        }
    }

    companion object {
        const val ACTION_ANSWER = "dev.chuds.stilldialer.action.ANSWER"
        const val ACTION_DECLINE = "dev.chuds.stilldialer.action.DECLINE"
        const val ACTION_HANGUP = "dev.chuds.stilldialer.action.HANGUP"
    }
}
