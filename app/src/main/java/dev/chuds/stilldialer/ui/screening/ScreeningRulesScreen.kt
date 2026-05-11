package dev.chuds.stilldialer.ui.screening

/*
 * ScreeningRulesScreen — list of regex/prefix rules with action toggle.
 *
 * Layout per SPEC §ScreeningRulesScreen:
 *   - Header row: back verb + "screening" kicker
 *   - Add row: pattern field + action picker (silence/reject) + add verb
 *   - Import verb: SAF picker for a plaintext file (one rule per line, format
 *     "<pattern>  <action>" or just "<pattern>" defaulting to silence)
 *   - List: pattern + action label per row, long-press to remove (matches the
 *     BlockListScreen / still-sms gesture)
 *
 * Patterns are stored as the user typed them; matching happens in the screening
 * service. We deliberately don't compile-test here — letting an obviously-broken
 * regex sit in the editor is more diagnostic than silently rejecting it.
 */

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import dev.chuds.stilldialer.data.ScreeningAction
import dev.chuds.stilldialer.data.ScreeningRule
import dev.chuds.stilldialer.ui.components.StillDivider
import dev.chuds.stilldialer.ui.components.StillVerb
import dev.chuds.stilldialer.ui.theme.StillColors
import dev.chuds.stilldialer.ui.theme.StillTypography

@Composable
fun ScreeningRulesScreen(
    rules: List<ScreeningRule>,
    onAdd: (ScreeningRule) -> Unit,
    onRemove: (String) -> Unit,
    onImport: () -> Unit,
    onBack: () -> Unit,
) {
    var pattern by rememberSaveable { mutableStateOf("") }
    var action by rememberSaveable { mutableStateOf(ScreeningAction.Silence) }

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
                    text = "screening",
                    style = StillTypography.Kicker,
                    color = StillColors.MutedWhite,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            StillDivider()

            // Add row: pattern field + action toggle + add verb
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                BasicTextField(
                    value = pattern,
                    onValueChange = { pattern = it },
                    singleLine = true,
                    textStyle = StillTypography.Body.copy(color = StillColors.SoftWhite),
                    cursorBrush = SolidColor(StillColors.SoftWhite),
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                )
                StillVerb(
                    label = action.name.lowercase(),
                    onClick = {
                        action = if (action == ScreeningAction.Silence) ScreeningAction.Reject
                        else ScreeningAction.Silence
                    },
                )
                StillVerb(
                    label = "add",
                    onClick = {
                        if (pattern.isNotBlank()) {
                            onAdd(ScreeningRule(pattern.trim(), action))
                            pattern = ""
                        }
                    },
                    enabled = pattern.isNotBlank(),
                )
            }
            StillDivider()

            // Import row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                StillVerb(label = "import", onClick = onImport)
            }
            StillDivider()

            if (rules.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "no rules yet",
                        style = StillTypography.Body,
                        color = StillColors.MutedWhite,
                    )
                }
            } else {
                LazyColumn {
                    items(rules, key = { it.pattern + ":" + it.action.name }) { rule ->
                        RuleRow(rule, onRemove = { onRemove(rule.pattern) })
                        StillDivider()
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RuleRow(rule: ScreeningRule, onRemove: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                interactionSource = source,
                indication = null,
                onClick = {},
                onLongClick = onRemove,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(
            text = rule.pattern,
            style = StillTypography.Body,
            color = StillColors.SoftWhite,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = rule.action.name.lowercase(),
            style = StillTypography.Caption,
            color = StillColors.MutedWhite,
        )
    }
}
