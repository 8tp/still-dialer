package dev.chuds.stilldialer.incall

/*
 * Dedicated activity for the in-call surface. Separate from MainActivity because:
 *   - showWhenLocked + turnScreenOn are activity-level flags; we want them ON here
 *     and OFF for the dial pad.
 *   - The full-screen-intent contract launches a single Activity; bundling it with
 *     MainActivity's task graph would put the dial pad into the back-stack of an
 *     incoming call, which is the wrong shape.
 *   - When the call ends, we finish() this activity and the launcher returns to
 *     whatever the user was doing (call log, dial pad, another app entirely).
 */

import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.lifecycleScope
import dev.chuds.stilldialer.data.DialerSettings
import dev.chuds.stilldialer.data.PreferencesRepository
import dev.chuds.stilldialer.ui.components.rememberHapticsPerformer
import dev.chuds.stilldialer.ui.incall.InCallScreen
import dev.chuds.stilldialer.ui.theme.LocalHaptics
import dev.chuds.stilldialer.ui.theme.LocalStillTypography
import dev.chuds.stilldialer.ui.theme.StillTheme
import dev.chuds.stilldialer.ui.theme.stillTypographyFor
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class InCallActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Show over the lockscreen + wake the screen on incoming. Flags are equivalent
        // to FLAG_SHOW_WHEN_LOCKED / FLAG_TURN_SCREEN_ON but the Activity APIs are the
        // post-O recommended path.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                    or android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                    or android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            )
        }

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )

        // Mirror the provider setup from StillDialerApp so the user's font preset and
        // haptics settings apply to the in-call surface too. Without this, the in-call
        // screen would always render in the System font and verb taps would be silent.
        val prefs = PreferencesRepository(applicationContext)

        setContent {
            val scope = rememberCoroutineScope()
            val settingsFlow = remember(prefs) {
                prefs.settings.stateIn(
                    scope = scope,
                    started = SharingStarted.Eagerly,
                    initialValue = DialerSettings(),
                )
            }
            val settings by settingsFlow.collectAsState()
            val typography = remember(settings.fontPreset) { stillTypographyFor(settings.fontPreset) }
            val haptics = rememberHapticsPerformer(settings.hapticsEnabled)

            StillTheme {
                CompositionLocalProvider(
                    LocalStillTypography provides typography,
                    LocalHaptics provides haptics,
                ) {
                    val snapshot by CallStateRepository.snapshot.collectAsState()
                    InCallScreen(snapshot = snapshot)
                }
            }
        }

        // When the snapshot drops to null (the service cleared it after the call
        // ended), close ourselves so the user lands back on the dial pad / launcher.
        lifecycleScope.launch {
            var sawCallState = false
            CallStateRepository.snapshot.collectLatest { snap ->
                if (snap == null) {
                    if (sawCallState) {
                        finishAndRemoveTask()
                    } else {
                        delay(1_500L)
                        if (CallStateRepository.snapshot.value == null) finishAndRemoveTask()
                    }
                    return@collectLatest
                }
                sawCallState = true
                val terminal = snap.state == InCallState.Disconnected ||
                    snap.state == InCallState.Disconnecting
                if (terminal) finishAndRemoveTask()
            }
        }
    }
}
