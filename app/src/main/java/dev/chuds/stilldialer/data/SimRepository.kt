package dev.chuds.stilldialer.data

/*
 * SimRepository — enumerate call-capable SIM accounts for the multi-SIM picker.
 *
 * Background:
 *   TelecomManager.getCallCapablePhoneAccounts() returns every PhoneAccountHandle the
 *   user has enabled for outbound calls. On a multi-SIM device that's typically two
 *   handles (one per SIM); on a single-SIM device it's one. The handles themselves
 *   are opaque — the user-visible label ("T-Mobile", "Personal", "SIM 1") lives on
 *   PhoneAccount, fetched separately via getPhoneAccount(handle).
 *
 *   We filter to SIM-subscription accounts (CAPABILITY_SIM_SUBSCRIPTION = 0x4) so VoIP
 *   / RCS / call-redirector accounts the user might have installed don't appear in the
 *   picker — the SPEC's "multi-SIM picker" is about physical/eSIM subscriptions.
 *
 * Permissions:
 *   getCallCapablePhoneAccounts requires READ_PHONE_STATE OR being the default dialer.
 *   We declare READ_PHONE_STATE in the manifest and request it at runtime, so on a
 *   non-default-dialer install the call is still legal. On a denial we return
 *   emptyList(); the call site falls back to the no-extras placeCall path.
 *
 * Returned shape:
 *   `SimChoice.shortLabel` is the kicker the action sheet renders ("sim 1"); `label`
 *   is the longer display string ("sim 1 — t-mobile") in case we ever want a richer
 *   row. PhoneAccount.label can be empty on some carriers / GrapheneOS profiles, so
 *   we fall back to "sim N" indexed in the order Telecom returns them — what FossifyOrg
 *   and most AOSP forks do.
 */

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import androidx.core.content.ContextCompat

data class SimChoice(
    val handle: PhoneAccountHandle,
    val label: String,
    val shortLabel: String,
)

object SimRepository {

    fun callableSims(context: Context): List<SimChoice> {
        val granted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.READ_PHONE_STATE,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) return emptyList()

        val telecom = context.getSystemService(TelecomManager::class.java) ?: return emptyList()
        val handles = runCatching { telecom.callCapablePhoneAccounts }.getOrDefault(emptyList())

        return handles.mapIndexedNotNull { index, handle ->
            val account = runCatching { telecom.getPhoneAccount(handle) }.getOrNull() ?: return@mapIndexedNotNull null
            if (!account.hasCapabilities(PhoneAccount.CAPABILITY_SIM_SUBSCRIPTION)) return@mapIndexedNotNull null
            val carrier = account.label?.toString()?.trim()?.lowercase().orEmpty()
            val short = "sim ${index + 1}"
            val long = if (carrier.isNotEmpty() && carrier != short) "$short — $carrier" else short
            SimChoice(handle = handle, label = long, shortLabel = short)
        }
    }
}
