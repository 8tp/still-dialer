package dev.chuds.stilldialer.ui.calllog

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.chuds.stilldialer.data.CallDirection
import dev.chuds.stilldialer.data.CallLogEntry
import dev.chuds.stilldialer.data.DialerSettings
import dev.chuds.stilldialer.data.TimeFormat
import dev.chuds.stilldialer.ui.components.StillDivider
import dev.chuds.stilldialer.ui.components.StillInitialDisc
import dev.chuds.stilldialer.ui.components.StillVerb
import dev.chuds.stilldialer.ui.theme.StillColors
import dev.chuds.stilldialer.ui.theme.StillTypography

/**
 * Recent calls list (the second tab in 0.1).
 *
 * Layout per SPEC §CallLogScreen:
 *   - List rows: display name (or raw number), direction glyph (→/←/✗), timestamp,
 *     duration. Monospace for the direction glyph so it stays aligned.
 *   - Long-press fires the action sheet (handled by the parent route — we just hand
 *     up the entry).
 *   - Footer "clear log" verb (overflow per SPEC; rendered inline for 0.1 since we
 *     don't yet have an overflow surface).
 */
@Composable
fun CallLogScreen(
    entries: List<CallLogEntry>,
    settings: DialerSettings,
    onEntryClick: (CallLogEntry) -> Unit,
    onEntryLongPress: (CallLogEntry) -> Unit,
    onClearAll: () -> Unit,
    onBack: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(StillColors.OledBlack)
            .statusBarsPadding(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                StillVerb(label = "back", onClick = onBack)
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = "recents",
                    style = StillTypography.Kicker,
                    color = StillColors.MutedWhite,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            StillDivider()

            if (entries.isEmpty()) {
                EmptyState()
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(bottom = 80.dp),
                ) {
                    items(entries, key = { it.id }) { entry ->
                        CallLogRow(
                            entry = entry,
                            settings = settings,
                            onClick = { onEntryClick(entry) },
                            onLongClick = { onEntryLongPress(entry) },
                        )
                        StillDivider()
                    }
                }
            }
        }

        if (entries.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(StillColors.OledBlack)
                    .padding(bottom = 16.dp, top = 8.dp),
            ) {
                StillVerb(
                    label = "clear log",
                    bordered = true,
                    onClick = onClearAll,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CallLogRow(
    entry: CallLogEntry,
    settings: DialerSettings,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val (glyph, glyphColor) = directionGlyph(entry.direction)
    val title = entry.displayName ?: entry.number.ifBlank { "unknown" }
    val emphasized = entry.direction == CallDirection.Missed

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                interactionSource = source,
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        StillInitialDisc(displayName = entry.displayName)
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = glyph,
                    style = StillTypography.Caption,
                    color = glyphColor,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = title,
                    style = StillTypography.Title.copy(
                        fontWeight = if (emphasized) FontWeight.Normal else FontWeight.Light,
                    ),
                    color = if (emphasized) StillColors.SoftWhite else StillColors.MutedWhite,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // Subline: raw number + duration (when there was a connect).
            val subParts = buildList {
                if (entry.displayName != null && entry.number.isNotBlank()) add(entry.number)
                if (entry.durationSec > 0) add(TimeFormat.durationShort(entry.durationSec))
            }
            if (subParts.isNotEmpty()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subParts.joinToString(" · "),
                    style = StillTypography.Small,
                    color = StillColors.Gray,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = TimeFormat.listRow(entry.timestamp, settings.twentyFourHour),
            style = StillTypography.Caption,
            color = StillColors.DimGray,
        )
    }
}

/** Glyph + color for a direction. Monospace for alignment in the row. */
private fun directionGlyph(direction: CallDirection): Pair<String, androidx.compose.ui.graphics.Color> =
    when (direction) {
        CallDirection.Outgoing -> "→" to StillColors.MutedWhite
        CallDirection.Incoming -> "←" to StillColors.MutedWhite
        CallDirection.Missed -> "✗" to StillColors.SoftWhite
        CallDirection.Rejected -> "⊘" to StillColors.Gray
        CallDirection.Blocked -> "⊘" to StillColors.Gray
        CallDirection.Voicemail -> "▶" to StillColors.Gray
    }

@Composable
private fun EmptyState() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "no calls yet",
            style = StillTypography.Body,
            color = StillColors.MutedWhite,
        )
    }
}
