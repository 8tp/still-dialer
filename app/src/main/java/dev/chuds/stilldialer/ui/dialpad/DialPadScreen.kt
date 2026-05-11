package dev.chuds.stilldialer.ui.dialpad

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.chuds.stilldialer.data.ContactMatch
import dev.chuds.stilldialer.ui.components.StillDivider
import dev.chuds.stilldialer.ui.components.StillVerb
import kotlinx.coroutines.delay
import dev.chuds.stilldialer.ui.theme.LocalHaptics
import dev.chuds.stilldialer.ui.theme.StillColors
import dev.chuds.stilldialer.ui.theme.StillTypography

/**
 * Dial-pad surface (default tab in 0.1).
 *
 * Layout follows SPEC §DialPadScreen:
 *   - Top row: digit display + backspace verb (top-right).
 *   - Body: 3x4 grid of monospace digits with `*` and `#`. Long-press 0 inserts `+`,
 *     long-press 1 fires the carrier voicemail intent (caller-supplied handler).
 *   - Footer: bordered `call` verb (text only — no phone glyph).
 *
 * No favorites carousel. Contact search is a small inline list projected from the
 * current digit string and capped before it can become a second contacts app.
 *
 * The whole pad is laid out with .weight(1f) on the body so the keys stretch to fill
 * the screen, regardless of device. Pixel 8a (1080×2400 @ 420dpi) reads as ~411dp wide
 * — three-column key cells land at ~115dp each, comfortable for thumb tapping.
 */
@Composable
fun DialPadScreen(
    onPlaceCall: (String) -> Unit,
    onVoicemail: () -> Unit,
    onOpenCallLog: () -> Unit,
    onOpenSettings: () -> Unit,
    isDefaultDialer: Boolean,
    onRequestDefault: () -> Unit,
    initialEntry: String? = null,
    voicemailCount: Int = 0,
    searchByDigits: suspend (String) -> List<ContactMatch> = { emptyList() },
) {
    // rememberSaveable's initial value is only consulted on first composition (no saved
    // state present), so a cold launch from a tel: intent seeds the pad once and the
    // user's subsequent edits then survive rotation. We deliberately don't auto-place —
    // a third-party intent-fired call is a footgun (browser → forced dial), the user
    // taps "call" to confirm.
    var entry by rememberSaveable { mutableStateOf(initialEntry.orEmpty()) }

    // Contact-search results for the current entry. Debounced 150 ms so that a fast
    // burst of taps doesn't fire one provider query per digit. Cleared whenever the
    // entry is shorter than 2 chars (single-digit matches are noise).
    var searchResults by remember { mutableStateOf<List<ContactMatch>>(emptyList()) }
    LaunchedEffect(entry) {
        if (entry.length < 2) {
            searchResults = emptyList()
            return@LaunchedEffect
        }
        delay(150)
        searchResults = searchByDigits(entry)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(StillColors.OledBlack)
            .statusBarsPadding()
            .imePadding(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top app row: kicker on the left, recents + settings verbs on the right.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text(
                    text = "still dialer",
                    style = StillTypography.Kicker,
                    color = StillColors.MutedWhite,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
                Row {
                    StillVerb(label = "recents", onClick = onOpenCallLog)
                    StillVerb(label = "settings", onClick = onOpenSettings)
                }
            }

            if (!isDefaultDialer) {
                DefaultAppBanner(onRequestDefault)
            }

            // Voicemail-count hint. Only renders when the carrier MWI is non-zero;
            // tap routes through the same handler as long-press 1.
            if (voicemailCount > 0) {
                VoicemailRow(count = voicemailCount, onTap = onVoicemail)
            }

            // Display row + backspace.
            DisplayRow(
                entry = entry,
                onBackspace = { if (entry.isNotEmpty()) entry = entry.dropLast(1) },
                onLongPressBackspace = { entry = "" },
            )
            StillDivider()

            // Contact search results — sit between the entry display and the keypad
            // when the typed digits match anyone in contacts. Tapping a row places
            // the call against that contact's number directly.
            if (searchResults.isNotEmpty()) {
                ContactMatchList(matches = searchResults, onTap = onPlaceCall)
                StillDivider()
            }

            // Key grid takes the remaining height up to the footer.
            DialGrid(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                onKey = { ch -> entry += ch },
                onLongZero = { entry += "+" },
                onLongOne = { onVoicemail() },
            )

            // Footer: bordered call verb. navigationBarsPadding lifts it above the
            // gesture / 3-button nav bar.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(StillColors.OledBlack)
                    .navigationBarsPadding()
                    .padding(bottom = 16.dp, top = 8.dp),
            ) {
                StillVerb(
                    label = "call",
                    bordered = true,
                    enabled = entry.isNotBlank(),
                    onClick = { if (entry.isNotBlank()) onPlaceCall(entry) },
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DisplayRow(
    entry: String,
    onBackspace: () -> Unit,
    onLongPressBackspace: () -> Unit,
) {
    val haptics = LocalHaptics.current
    val backspaceSource = remember { MutableInteractionSource() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 16.dp),
    ) {
        Text(
            text = if (entry.isEmpty()) " " else entry,
            style = StillTypography.Display,
            color = StillColors.SoftWhite,
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.padding(horizontal = 4.dp))
        // Backspace as a lowercase verb — text "←" since the family avoids icons but
        // a glyph reads cleaner here than "back" (which would mean "navigate back").
        Text(
            text = "←",
            style = StillTypography.Display,
            color = if (entry.isEmpty()) StillColors.DimGray else StillColors.MutedWhite,
            modifier = Modifier
                .combinedClickable(
                    enabled = entry.isNotEmpty(),
                    interactionSource = backspaceSource,
                    indication = null,
                    onClick = {
                        haptics()
                        onBackspace()
                    },
                    onLongClick = {
                        haptics()
                        onLongPressBackspace()
                    },
                )
                .padding(horizontal = 12.dp, vertical = 4.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DialGrid(
    modifier: Modifier = Modifier,
    onKey: (String) -> Unit,
    onLongZero: () -> Unit,
    onLongOne: () -> Unit,
) {
    // 3 columns, 4 rows. Letter sub-labels match the standard ITU keypad (no letters
    // for 1, *, #, but the "+" hint on 0 is shown).
    val rows = listOf(
        listOf(KeySpec("1", null), KeySpec("2", "abc"), KeySpec("3", "def")),
        listOf(KeySpec("4", "ghi"), KeySpec("5", "jkl"), KeySpec("6", "mno")),
        listOf(KeySpec("7", "pqrs"), KeySpec("8", "tuv"), KeySpec("9", "wxyz")),
        listOf(KeySpec("*", null), KeySpec("0", "+"), KeySpec("#", null)),
    )

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (row in rows) {
            Row(
                modifier = Modifier.fillMaxWidth().weight(1f),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (key in row) {
                    DialKey(
                        spec = key,
                        modifier = Modifier.weight(1f).fillMaxSize(),
                        onClick = { onKey(key.digit) },
                        onLongClick = when (key.digit) {
                            "0" -> ({ onLongZero() })
                            "1" -> ({ onLongOne() })
                            else -> null
                        },
                    )
                }
            }
        }
    }
}

private data class KeySpec(val digit: String, val sub: String?)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DialKey(
    spec: KeySpec,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
) {
    val source = remember { MutableInteractionSource() }
    val haptics = LocalHaptics.current
    Box(
        modifier = modifier
            .combinedClickable(
                interactionSource = source,
                indication = null,
                onClick = {
                    haptics()
                    onClick()
                },
                onLongClick = onLongClick?.let {
                    {
                        haptics()
                        it()
                    }
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = spec.digit,
                style = StillTypography.Digit,
                color = StillColors.SoftWhite,
            )
            if (spec.sub != null) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = spec.sub,
                    style = StillTypography.Caption,
                    color = StillColors.DimGray,
                )
            }
        }
    }
}

@Composable
private fun ContactMatchList(matches: List<ContactMatch>, onTap: (String) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        for (match in matches) {
            val source = remember(match.number) { MutableInteractionSource() }
            val haptics = LocalHaptics.current
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = source,
                        indication = null,
                        onClick = {
                            haptics()
                            onTap(match.number)
                        },
                    )
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(
                    text = match.displayName,
                    style = StillTypography.Body,
                    color = StillColors.SoftWhite,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = match.number,
                    style = StillTypography.Caption,
                    color = StillColors.MutedWhite,
                )
            }
        }
    }
}

@Composable
private fun VoicemailRow(count: Int, onTap: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val haptics = LocalHaptics.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = source,
                indication = null,
                onClick = {
                    haptics()
                    onTap()
                },
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(
            text = "voicemail",
            style = StillTypography.Body,
            color = StillColors.SoftWhite,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = if (count == 1) "1 new" else "$count new",
            style = StillTypography.Caption,
            color = StillColors.MutedWhite,
        )
    }
    StillDivider()
}

@Composable
private fun DefaultAppBanner(onRequestDefault: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(StillColors.CodeSurface)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(
            text = "still dialer isn't your default phone app.",
            style = StillTypography.Small,
            color = StillColors.MutedWhite,
        )
        Text(
            text = "until it is, the call log + screening rules won't see live calls.",
            style = StillTypography.Small,
            color = StillColors.DimGray,
            modifier = Modifier.padding(top = 4.dp),
        )
        StillVerb(
            label = "make default",
            onClick = onRequestDefault,
            bordered = true,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
    StillDivider()
}
