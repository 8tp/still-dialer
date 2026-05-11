package dev.chuds.stilldialer.data

/*
 * VoicemailCountRepository — surfaces the carrier message-waiting-indicator count.
 *
 * Source: `TelephonyManager.getVoiceMessageCount()`. This is the MWI value the SIM
 * receives from the carrier's network (HLR/VLR notifications). It's the cheapest,
 * least-invasive way to know "how many voicemails are waiting" without touching any
 * carrier-private visual-voicemail API.
 *
 * Per SPEC §what we explicitly do not ship:
 *   "No visual voicemail. Visual VM is carrier-specific and proprietary […]. Show the
 *   count from the voicemail intent and tap-to-dial *86 / *123 / voicemail: URI; let
 *   the carrier handle the rest."
 *
 * Permission: READ_PHONE_STATE (already required for multi-SIM detection). On API 26+
 * the default-dialer role also grants read access without prompting.
 *
 * Update strategy: there's no platform broadcast for MWI flips (carriers send a
 * USSD-style notification that the framework absorbs silently), so we poll on app
 * resume + on a long-ish interval. Polling rate is generous (60s) — the count rarely
 * changes during a session, and even a 5-minute lag is acceptable for a UI hint.
 *
 * Multi-SIM: 0.5 reads from the default subscription only. A future revision could sum
 * per-sub counts via TelephonyManager.createForSubscriptionId — the SPEC doesn't ask
 * for per-SIM breakdown and the action ("dial voicemail:") is system-routed anyway.
 */

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class VoicemailCountRepository(private val context: Context) {

    private val _count = MutableStateFlow(readNow())
    val count: StateFlow<Int> = _count.asStateFlow()

    /** Re-read from TelephonyManager. Call on resume / on permission-grant flips. */
    fun refresh() {
        _count.value = readNow()
    }

    private fun readNow(): Int {
        val granted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.READ_PHONE_STATE,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) return 0
        val tm = context.getSystemService(TelephonyManager::class.java) ?: return 0
        // TelephonyManager.getVoiceMessageCount() exists on the platform from API 14+
        // but was removed from the public SDK stub somewhere around API 30 — it's
        // hidden in API 34/36 android.jar, so a direct Kotlin call won't compile.
        // Reflection is the only way to reach it from a non-system app. On hardened
        // builds (GrapheneOS, recent Pixel stock) the hidden-API allowlist may block
        // the reflection at runtime; we runCatching back to 0 in that case, which
        // means the dial-pad just hides the voicemail row — graceful degradation.
        return runCatching {
            val method = tm.javaClass.getMethod("getVoiceMessageCount")
            (method.invoke(tm) as? Int) ?: 0
        }.getOrDefault(0).coerceAtLeast(0)
    }
}
