package dev.chuds.stilldialer.ui.incall

/*
 * In-call surface (full-screen). State machine per SPEC §in-call service:
 *
 *   RINGING                          -> answer / decline
 *   DIALING / CONNECTING             -> hang up (with "00:00" placeholder duration)
 *   ACTIVE                           -> mute / keypad / speaker / hang up
 *   HOLDING                          -> resume / hang up
 *   DISCONNECTING / DISCONNECTED     -> activity finishes; we render briefly
 *
 * Layout follows the family lexicon — top kicker, large display name, secondary state
 * line, footer of bordered verbs. No icons, no glyphs other than what verbs name.
 *
 * Long-press the duration to copy elapsed call time to the clipboard. Useful for
 * call-record notes and matches still-clock's elapsed-time long-press behavior.
 */

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.SystemClock
import android.telecom.CallAudioState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.chuds.stilldialer.incall.CallStateRepository
import dev.chuds.stilldialer.incall.InCallSnapshot
import dev.chuds.stilldialer.incall.InCallState
import dev.chuds.stilldialer.ui.components.StillAction
import dev.chuds.stilldialer.ui.components.StillActionSheet
import dev.chuds.stilldialer.ui.components.StillDivider
import dev.chuds.stilldialer.ui.components.StillVerb
import dev.chuds.stilldialer.ui.theme.StillColors
import dev.chuds.stilldialer.ui.theme.StillTypography
import kotlinx.coroutines.delay

@Composable
fun InCallScreen(snapshot: InCallSnapshot?) {
    var keypadOpen by remember { mutableStateOf(false) }
    // Reset keypad state on every fresh call lifecycle (snapshot identity changes).
    val callKey = snapshot?.startedAtElapsedMs ?: snapshot?.state?.name
    LaunchedEffect(callKey) { keypadOpen = false }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(StillColors.OledBlack)
            .statusBarsPadding(),
    ) {
        if (snapshot == null) {
            // Brief gap between bind and first state push. Keep it visually quiet — no
            // spinner, no "loading…" — just the kicker so the surface doesn't flash empty.
            HeaderRow(stateLabel = "connecting")
            return@Box
        }

        Column(modifier = Modifier.fillMaxSize()) {
            HeaderRow(stateLabel = stateKicker(snapshot.state))

            Spacer(modifier = Modifier.height(48.dp))

            // Display name (or raw number) — large, single line, ellipsizes if needed.
            Text(
                text = snapshot.displayName ?: snapshot.number ?: "unknown",
                style = StillTypography.Display,
                color = StillColors.SoftWhite,
                textAlign = TextAlign.Center,
                maxLines = 2,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
            )

            // Secondary line: number when we have a name, plus the live duration on
            // active. Long-press copies the duration to the clipboard.
            Spacer(modifier = Modifier.height(12.dp))
            SubLine(snapshot)

            Spacer(modifier = Modifier.weight(1f))

            if (keypadOpen && snapshot.state == InCallState.Active) {
                DtmfPad(onClose = { keypadOpen = false })
            } else {
                Footer(snapshot, onOpenKeypad = { keypadOpen = true })
            }
        }
    }
}

@Composable
private fun HeaderRow(stateLabel: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(
            text = "still dialer",
            style = StillTypography.Kicker,
            color = StillColors.MutedWhite,
        )
        Text(
            text = stateLabel,
            style = StillTypography.Kicker,
            color = StillColors.MutedWhite,
        )
    }
    StillDivider()
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SubLine(snapshot: InCallSnapshot) {
    val context = LocalContext.current
    val source = remember { MutableInteractionSource() }

    // Live tick for the duration. Recomposes once a second; the ticker only fires while
    // the call is in a state that warrants a clock.
    var nowMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val ticking = snapshot.state == InCallState.Active || snapshot.state == InCallState.Holding
    LaunchedEffect(ticking, snapshot.startedAtElapsedMs) {
        if (!ticking || snapshot.startedAtElapsedMs == null) return@LaunchedEffect
        while (true) {
            nowMs = SystemClock.elapsedRealtime()
            delay(1000)
        }
    }

    val durationLabel = formatDuration(snapshot.startedAtElapsedMs, nowMs)
    val numberLine = snapshot.number?.takeIf {
        // Hide number when it is identical to the displayed name (already shown above).
        it != snapshot.displayName
    }

    val routeStatus = audioRouteStatus(snapshot)

    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (numberLine != null) {
            Text(
                text = numberLine,
                style = StillTypography.Body,
                color = StillColors.MutedWhite,
                textAlign = TextAlign.Center,
            )
        }
        if (durationLabel != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = durationLabel,
                style = StillTypography.Body,
                color = StillColors.MutedWhite,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .combinedClickable(
                        interactionSource = source,
                        indication = null,
                        onClick = {},
                        onLongClick = {
                            copyToClipboard(context, "call duration", durationLabel)
                        },
                    )
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
        // Audio-route status line — only when the route isn't the default earpiece.
        // Tells the user where the call audio is actually going when it's somewhere
        // less obvious (speaker, bluetooth headset, wired headset). Pinned just under
        // the duration so it reads as another piece of "what is true right now,"
        // alongside the running clock.
        if (routeStatus != null) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = routeStatus,
                style = StillTypography.Caption,
                color = StillColors.MutedWhite,
                textAlign = TextAlign.Center,
            )
        }
    }
}

private fun audioRouteStatus(snapshot: InCallSnapshot): String? {
    val route = snapshot.audioRoute
    return when {
        (route and CallAudioState.ROUTE_SPEAKER) != 0 -> "on speaker"
        (route and CallAudioState.ROUTE_BLUETOOTH) != 0 -> {
            val name = snapshot.currentBluetoothName?.takeIf { it.isNotBlank() }
            if (name != null) "on bluetooth · $name" else "on bluetooth"
        }
        @Suppress("DEPRECATION")
        (route and CallAudioState.ROUTE_WIRED_HEADSET) != 0 -> "on wired headset"
        else -> null
    }
}

@Composable
private fun Footer(snapshot: InCallSnapshot, onOpenKeypad: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(StillColors.OledBlack)
            .navigationBarsPadding()
            .padding(bottom = 24.dp, top = 16.dp),
    ) {
        when (snapshot.state) {
            InCallState.Ringing -> RingingActions()
            InCallState.Active -> ActiveActions(snapshot, onOpenKeypad)
            InCallState.Holding -> HoldingActions()
            InCallState.Dialing,
            InCallState.Connecting,
            -> DialingActions()
            else -> Unit
        }
    }
}

@Composable
private fun RingingActions() {
    // Mirror the active footer's two-row shape: audio-route pills sit on top, the
    // emphasized accept / decline pair below. Both are CallEnd / Call glyphs so the
    // user reads the action by glyph alone — the labels are reinforcement, not the
    // primary signal.
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconPill(
            icon = Icons.Filled.CallEnd,
            label = "decline",
            onClick = { CallStateRepository.decline() },
            emphasized = true,
        )
        IconPill(
            icon = Icons.Filled.Call,
            label = "answer",
            onClick = { CallStateRepository.answer() },
            emphasized = true,
        )
    }
}

@Composable
private fun DialingActions() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
    ) {
        IconPill(
            icon = Icons.Filled.CallEnd,
            label = "hang up",
            onClick = { CallStateRepository.hangUp() },
            emphasized = true,
        )
    }
}

@Composable
private fun HoldingActions() {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconPill(
            icon = Icons.Filled.PlayArrow,
            label = "resume",
            onClick = { CallStateRepository.resume() },
        )
        IconPill(
            icon = Icons.Filled.CallEnd,
            label = "hang up",
            onClick = { CallStateRepository.hangUp() },
            emphasized = true,
        )
    }
}

@Composable
private fun ActiveActions(snapshot: InCallSnapshot, onOpenKeypad: () -> Unit) {
    val speakerOn = (snapshot.audioRoute and CallAudioState.ROUTE_SPEAKER) != 0
    var routeSheetOpen by remember { mutableStateOf(false) }

    // Conventional in-call layout: row of three audio-route pills (mute / keypad /
    // speaker), then an emphasized hang-up pill below. Each pill is a 64dp rounded
    // hairline rectangle with a 24dp glyph stacked over the lowercase label — same
    // lexicon as the rest of the family, just denser in this surface where the user
    // wants thumb targets at a glance.
    //
    // The speaker pill is a stateful switch: tap toggles speaker on/off (`active`
    // flips its fill so the current state reads at a glance), long-press surfaces a
    // bluetooth picker — but only when bluetooth devices are actually available, so
    // the long-press is invisible in the common single-handset case.
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconPill(
                icon = if (snapshot.isMuted) Icons.Filled.MicOff else Icons.Filled.Mic,
                label = "mute",
                subLabel = if (snapshot.isMuted) "on" else "off",
                onClick = { CallStateRepository.toggleMute() },
                active = snapshot.isMuted,
            )
            IconPill(
                icon = Icons.Filled.Dialpad,
                label = "keypad",
                onClick = onOpenKeypad,
            )
            IconPill(
                icon = if (speakerOn) Icons.Filled.VolumeUp else Icons.Filled.VolumeOff,
                label = "speaker",
                subLabel = if (speakerOn) "on" else "off",
                onClick = { CallStateRepository.setSpeaker(!speakerOn) },
                onLongClick = if (snapshot.bluetoothEndpoints.isNotEmpty()) {
                    { routeSheetOpen = true }
                } else null,
                active = speakerOn,
            )
        }
        IconPill(
            icon = Icons.Filled.CallEnd,
            label = "hang up",
            onClick = { CallStateRepository.hangUp() },
            emphasized = true,
        )
    }

    if (routeSheetOpen) {
        StillActionSheet(
            title = "route to",
            actions = snapshot.bluetoothEndpoints.map { endpoint ->
                StillAction(
                    label = endpoint.name,
                    onClick = { CallStateRepository.setRouteToBluetooth(endpoint.identifier) },
                )
            },
            onDismiss = { routeSheetOpen = false },
        )
    }
}

/**
 * Round-rect hairline pill with a glyph stacked over a lowercase label.
 *
 * `emphasized = true` makes the pill wider — used for hang-up / answer / decline so
 * they read as the primary action without us reaching for color (we're monochrome).
 *
 * `active = true` flips the glyph + label color from MutedWhite to SoftWhite, used
 * for toggleable controls (mute when muted, speaker when on speaker) so the current
 * state reads at a glance.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun IconPill(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    emphasized: Boolean = false,
    active: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    subLabel: String? = null,
) {
    val source = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(20.dp)
    val width = if (emphasized) 168.dp else 96.dp
    // Emphasized pills (hang up / answer / decline) don't carry state, so their
    // shorter content stack fits in the original 72dp. Compact pills always reserve
    // room for a sub-label slot so toggleable pills (mute, speaker) can surface
    // "on" / "off" without resizing relative to their non-toggle neighbor (keypad).
    val pillHeight = if (emphasized) 72.dp else 96.dp
    val tint = if (active || emphasized) StillColors.SoftWhite else StillColors.MutedWhite
    val clickModifier = if (onLongClick != null) {
        Modifier.combinedClickable(
            interactionSource = source,
            indication = null,
            onClick = onClick,
            onLongClick = onLongClick,
        )
    } else {
        Modifier.clickable(
            interactionSource = source,
            indication = null,
            onClick = onClick,
        )
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .width(width)
            .height(pillHeight)
            .border(1.dp, StillColors.Hairline, shape)
            .then(clickModifier)
            .padding(vertical = 10.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(24.dp),
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = label,
            style = StillTypography.Caption,
            color = tint,
            textAlign = TextAlign.Center,
        )
        // Compact pills always reserve a sub-label line — `subLabel` text when the
        // pill carries state (mute/speaker), transparent placeholder otherwise. This
        // keeps icons and main labels aligned across the three-pill row even though
        // only two of them surface "on" / "off".
        if (!emphasized) {
            Text(
                text = subLabel ?: " ",
                style = StillTypography.Caption,
                color = when {
                    subLabel == null -> androidx.compose.ui.graphics.Color.Transparent
                    active -> StillColors.SoftWhite
                    else -> StillColors.Gray
                },
                textAlign = TextAlign.Center,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DtmfPad(onClose: () -> Unit) {
    val keys = listOf(
        listOf("1", "2", "3"),
        listOf("4", "5", "6"),
        listOf("7", "8", "9"),
        listOf("*", "0", "#"),
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(StillColors.OledBlack)
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            StillVerb(label = "close", onClick = onClose)
        }
        for (row in keys) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (key in row) {
                    DtmfKey(label = key)
                }
            }
        }
        StillVerb(
            label = "hang up",
            onClick = { CallStateRepository.hangUp() },
            bordered = true,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DtmfKey(label: String) {
    val source = remember { MutableInteractionSource() }
    Text(
        text = label,
        style = StillTypography.Digit,
        color = StillColors.SoftWhite,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .combinedClickable(
                interactionSource = source,
                indication = null,
                onClick = { CallStateRepository.playDtmf(label.first()) },
            ),
    )
}

private fun stateKicker(state: InCallState): String = when (state) {
    InCallState.Ringing -> "ringing"
    InCallState.Dialing -> "dialing"
    InCallState.Connecting -> "connecting"
    InCallState.Active -> "in call"
    InCallState.Holding -> "on hold"
    InCallState.Disconnecting,
    InCallState.Disconnected,
    -> "ended"
    InCallState.Unknown -> ""
}

private fun formatDuration(startedAtElapsedMs: Long?, nowMs: Long): String? {
    if (startedAtElapsedMs == null) return null
    val elapsed = ((nowMs - startedAtElapsedMs) / 1000L).coerceAtLeast(0)
    val minutes = elapsed / 60
    val seconds = elapsed % 60
    return "%d:%02d".format(minutes, seconds)
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}
