package dev.chuds.stilldialer.incall

/*
 * Notification plumbing for the in-call surface.
 *
 * Two channels, named exactly per SPEC §notifications:
 *   - calls_incoming  (IMPORTANCE_HIGH, full-screen-intent eligible)
 *   - calls_ongoing   (IMPORTANCE_LOW,  ongoing sticky while the call is active)
 *
 * The full-screen intent points at InCallActivity. When the screen is unlocked, Android
 * shows the heads-up notification instead — we mirror that with content + actions so a
 * tap from the shade still works. When the screen is locked, the FSI launches the
 * activity directly (this is the "ringer" path that has to keep working post-Android-14,
 * where USE_FULL_SCREEN_INTENT became gated). The default-dialer role auto-grants the
 * permission on API 34+ — we never need to prompt for it.
 *
 * IDs use a fixed value because there's at most one call surfaced at a time (multi-call
 * still shows one foreground notification; the second call is a banner in the UI).
 */

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import dev.chuds.stilldialer.R

object StillNotifications {

    const val CHANNEL_INCOMING = "calls_incoming"
    const val CHANNEL_ONGOING = "calls_ongoing"

    const val NOTIF_ID_INCOMING = 1001
    const val NOTIF_ID_ONGOING = 1002

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return

        if (nm.getNotificationChannel(CHANNEL_INCOMING) == null) {
            val incoming = NotificationChannel(
                CHANNEL_INCOMING,
                "Incoming calls",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Ringer for incoming calls."
                setBypassDnd(true)
                enableVibration(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(incoming)
        }
        if (nm.getNotificationChannel(CHANNEL_ONGOING) == null) {
            val ongoing = NotificationChannel(
                CHANNEL_ONGOING,
                "Ongoing calls",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Sticky notification while a call is active."
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(ongoing)
        }
    }

    fun buildIncoming(context: Context, displayName: String, number: String?): Notification {
        val activity = activityIntent(context)
        val fsi = PendingIntent.getActivity(
            context,
            0,
            activity,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val answer = actionPendingIntent(context, InCallActionReceiver.ACTION_ANSWER, 1)
        val decline = actionPendingIntent(context, InCallActionReceiver.ACTION_DECLINE, 2)
        return NotificationCompat.Builder(context, CHANNEL_INCOMING)
            .setSmallIcon(R.drawable.ic_still_dialer_notification)
            .setContentTitle(displayName)
            .setContentText(number ?: "incoming call")
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setFullScreenIntent(fsi, true)
            .setContentIntent(fsi)
            .addAction(0, "decline", decline)
            .addAction(0, "answer", answer)
            .setAutoCancel(false)
            .build()
    }

    fun buildOngoing(context: Context, displayName: String, number: String?, state: InCallState): Notification {
        val activity = activityIntent(context)
        val contentPI = PendingIntent.getActivity(
            context,
            0,
            activity,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val hangUp = actionPendingIntent(context, InCallActionReceiver.ACTION_HANGUP, 3)
        val stateLabel = when (state) {
            InCallState.Active -> "in call"
            InCallState.Holding -> "on hold"
            InCallState.Dialing, InCallState.Connecting -> "connecting"
            else -> "in call"
        }
        return NotificationCompat.Builder(context, CHANNEL_ONGOING)
            .setSmallIcon(R.drawable.ic_still_dialer_notification)
            .setContentTitle(displayName)
            .setContentText(stateLabel + (number?.let { " — $it" } ?: ""))
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setContentIntent(contentPI)
            .addAction(0, "hang up", hangUp)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun activityIntent(context: Context): Intent =
        Intent(context, InCallActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK
                    or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    or Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
        }

    private fun actionPendingIntent(context: Context, action: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, InCallActionReceiver::class.java).apply {
            this.action = action
            setPackage(context.packageName)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
