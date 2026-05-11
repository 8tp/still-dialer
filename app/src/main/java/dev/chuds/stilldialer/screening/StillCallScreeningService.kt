package dev.chuds.stilldialer.screening

/*
 * Real StillCallScreeningService — replaces the 0.1 stub.
 *
 * Decision matrix per SPEC §call screening:
 *
 *   number ∈ block list             -> setDisallowCall + setRejectCall + setSkipNotification
 *                                      (skipCallLog = false: blocked entries still appear in
 *                                      the recents list as "blocked")
 *   matches a rule (action=reject)  -> same as block list
 *   matches a rule (action=silence) -> API 29+: setSilenceCall(true); API 26-28:
 *                                      block without reject and keep notification/log
 *   number ∈ contacts               -> default (no flags) — ring as usual
 *   otherwise                       -> default (no flags)
 *
 * Both repositories are constructed per service bind. Telecom keeps the screening
 * service alive briefly between calls, so a fresh repository each time is the
 * cheapest correct strategy and matches the SPEC requirement that rule edits hot-reload
 * "without restarting the screening service" — every onScreenCall calls
 * `freshFromDisk()` to pick up edits the editor flushed.
 *
 * Match strategy:
 *   1. Normalize the inbound handle to E.164 via PhoneNumberUtils.normalizeNumber.
 *   2. Block list comparison is exact (E.164-normalized).
 *   3. Rule comparison runs each rule's pattern as a Kotlin Regex against the normalized
 *      string AND the raw string, so the user can author patterns the way they think
 *      ("^\\+1800" matches E.164 toll-free handles; "^800" only matches raw handles
 *      that arrive without a country code). Invalid regexes are swallowed — the rule
 *      simply doesn't match.
 */

import android.os.Build
import android.telecom.Call
import android.telecom.CallScreeningService
import dev.chuds.stilldialer.data.BlockListRepository
import dev.chuds.stilldialer.data.ContactNameResolver
import dev.chuds.stilldialer.data.NumberNormalizer
import dev.chuds.stilldialer.data.ScreeningAction
import dev.chuds.stilldialer.data.ScreeningRule
import dev.chuds.stilldialer.data.ScreeningRulesRepository

class StillCallScreeningService : CallScreeningService() {

    private lateinit var blockList: BlockListRepository
    private lateinit var rulesRepo: ScreeningRulesRepository
    private lateinit var contactResolver: ContactNameResolver

    override fun onCreate() {
        super.onCreate()
        blockList = BlockListRepository(applicationContext)
        rulesRepo = ScreeningRulesRepository(applicationContext)
        contactResolver = ContactNameResolver(applicationContext)
    }

    override fun onScreenCall(callDetails: Call.Details) {
        val handle = callDetails.handle?.schemeSpecificPart
        val normalized = handle?.let { NumberNormalizer.normalize(it) }

        // Block list check first — it's the highest-confidence drop and a single hash lookup.
        // freshFromDisk reloads the on-disk JSON each call so adds from the BlockList editor
        // take effect immediately even if the screening service is already bound.
        blockList.freshFromDisk()
        if (handle != null && blockList.isBlocked(handle)) {
            respondToCall(callDetails, blockResponse())
            return
        }

        // Rule evaluation. Reload from disk so editor edits hot-apply without a service
        // restart. List is small (single-digit rules in practice) so the read is cheap.
        val rules = rulesRepo.freshFromDisk()
        val matched = rules.firstOrNull { ruleMatches(it, raw = handle, normalized = normalized) }
        if (matched != null) {
            respondToCall(callDetails, screeningResponseFor(matched.action))
            return
        }

        // Contact lookup — known contacts bypass the unknown-number fallthrough. There
        // is no cloud spam database or CNAM lookup in this path.
        if (handle != null && contactResolver.displayName(handle) != null) {
            respondToCall(callDetails, CallResponse.Builder().build())
            return
        }

        // Unknown number, no rule match — default ring.
        respondToCall(callDetails, CallResponse.Builder().build())
    }

    private fun blockResponse(): CallResponse =
        screeningResponseFor(ScreeningAction.Reject)

    private fun screeningResponseFor(action: ScreeningAction): CallResponse =
        screeningResponsePlan(action).toCallResponse()

    private fun ruleMatches(rule: ScreeningRule, raw: String?, normalized: String?): Boolean {
        if (raw == null && normalized == null) return false
        val regex = runCatching { Regex(rule.pattern) }.getOrNull() ?: return false
        return (raw != null && regex.containsMatchIn(raw)) ||
            (normalized != null && regex.containsMatchIn(normalized))
    }
}

internal data class ScreeningResponsePlan(
    val disallowCall: Boolean = false,
    val rejectCall: Boolean = false,
    val silenceCall: Boolean = false,
    val skipCallLog: Boolean = false,
    val skipNotification: Boolean = false,
)

internal fun screeningResponsePlan(
    action: ScreeningAction,
    sdkInt: Int = Build.VERSION.SDK_INT,
): ScreeningResponsePlan = when (action) {
    ScreeningAction.Reject -> ScreeningResponsePlan(
        disallowCall = true,
        rejectCall = true,
        // setSkipCallLog(false): blocked rows still land in the recents list so the
        // user can audit what was dropped and unblock false positives.
        skipCallLog = false,
        skipNotification = true,
    )
    ScreeningAction.Silence -> if (sdkInt >= Build.VERSION_CODES.Q) {
        ScreeningResponsePlan(silenceCall = true)
    } else {
        // Android 8/9 have no CallScreeningService silence API. The least-surprising
        // fallback is to stop the ring while still leaving an auditable notification/log.
        ScreeningResponsePlan(
            disallowCall = true,
            rejectCall = false,
            skipCallLog = false,
            skipNotification = false,
        )
    }
}

private fun ScreeningResponsePlan.toCallResponse(): CallScreeningService.CallResponse {
    val builder = CallScreeningService.CallResponse.Builder()
        .setDisallowCall(disallowCall)
        .setRejectCall(rejectCall)
        .setSkipCallLog(skipCallLog)
        .setSkipNotification(skipNotification)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && silenceCall) {
        builder.setSilenceCall(true)
    }
    return builder.build()
}
