package dev.chuds.stilldialer.data

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import androidx.core.content.ContextCompat

/**
 * Outbound-call entry point.
 *
 * 0.1 takes the simplest path that works: TelecomManager.placeCall. Telecom owns the
 * actual ConnectionService PSTN routing — we never touch the AudioManager, modem, or
 * carrier APIs directly.
 *
 * If CALL_PHONE is denied at runtime, fall back to ACTION_DIAL so the user lands in
 * a populated dial-screen instead of getting silently dropped.
 *
 * 0.4 lands a `simAccount` argument and threads in the saved default-SIM preference.
 */
object CallPlacer {

    /** Fire the call. Returns true if Telecom accepted the placeCall request. */
    fun place(context: Context, rawNumber: String, simAccount: PhoneAccountHandle? = null): Boolean {
        val number = rawNumber.trim()
        if (number.isEmpty()) return false
        val uri = Uri.fromParts("tel", number, null)

        val canCall = ContextCompat.checkSelfPermission(
            context, Manifest.permission.CALL_PHONE,
        ) == PackageManager.PERMISSION_GRANTED

        if (!canCall) {
            // Fall back to the dialer-chooser surface so the number isn't lost.
            runCatching {
                val dial = Intent(Intent.ACTION_DIAL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(dial)
            }
            return false
        }

        val telecom = context.getSystemService(TelecomManager::class.java) ?: return false
        val extras = Bundle().apply {
            simAccount?.let {
                putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, it)
            }
        }
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                telecom.placeCall(uri, extras)
            } else {
                @Suppress("DEPRECATION")
                context.startActivity(
                    Intent(Intent.ACTION_CALL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
            true
        }.getOrDefault(false)
    }
}
