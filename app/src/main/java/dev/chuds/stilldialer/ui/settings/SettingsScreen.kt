package dev.chuds.stilldialer.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.chuds.stilldialer.data.DialerSettings
import dev.chuds.stilldialer.data.FontPreset
import dev.chuds.stilldialer.ui.components.StillDivider
import dev.chuds.stilldialer.ui.components.StillMenuItem
import dev.chuds.stilldialer.ui.components.StillVerb
import dev.chuds.stilldialer.ui.theme.StillColors
import dev.chuds.stilldialer.ui.theme.StillTypography

/**
 * Settings shell.
 *
 * 0.1 ships a minimal three-row version (font preset, 24-hour timestamps, haptic
 * feedback). 0.3 adds "screening rules" + "blocked numbers" rows. 0.4 adds "export
 * call log" + multi-SIM picker.
 */
@Composable
fun SettingsScreen(
    settings: DialerSettings,
    isDefaultDialer: Boolean,
    onCycleFont: () -> Unit,
    onToggle24h: () -> Unit,
    onToggleHaptics: () -> Unit,
    onOpenBlockList: () -> Unit,
    onOpenScreening: () -> Unit,
    onExportCallLog: () -> Unit,
    onRequestDefault: () -> Unit,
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
                    text = "settings",
                    style = StillTypography.Kicker,
                    color = StillColors.MutedWhite,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            StillDivider()

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (!isDefaultDialer) {
                    StillMenuItem(
                        title = "make default phone app",
                        subtitle = "required for live call screening",
                        onClick = onRequestDefault,
                    )
                    StillDivider()
                }

                StillMenuItem(
                    title = "font",
                    subtitle = fontSubtitle(settings.fontPreset),
                    onClick = onCycleFont,
                )
                StillDivider()

                StillMenuItem(
                    title = "24-hour timestamps",
                    subtitle = if (settings.twentyFourHour) "on" else "off",
                    onClick = onToggle24h,
                )
                StillDivider()

                StillMenuItem(
                    title = "haptic feedback",
                    subtitle = if (settings.hapticsEnabled) "on" else "off",
                    onClick = onToggleHaptics,
                )
                StillDivider()

                StillMenuItem(
                    title = "screening rules",
                    subtitle = "regex patterns + silence/reject actions",
                    onClick = onOpenScreening,
                )
                StillDivider()

                StillMenuItem(
                    title = "blocked numbers",
                    subtitle = "manage the block list",
                    onClick = onOpenBlockList,
                )
                StillDivider()

                StillMenuItem(
                    title = "export call log",
                    subtitle = "csv via saf",
                    onClick = onExportCallLog,
                )
            }
        }
    }
}

private fun fontSubtitle(preset: FontPreset): String = when (preset) {
    FontPreset.System -> "system"
    FontPreset.Editorial -> "editorial — cormorant + inter + plex mono"
    FontPreset.Terminal -> "terminal — plex mono throughout"
    FontPreset.Grotesk -> "grotesk — instrument serif + space grotesk"
}
