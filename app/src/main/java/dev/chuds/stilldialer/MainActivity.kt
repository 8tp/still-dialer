package dev.chuds.stilldialer

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.chuds.stilldialer.ui.theme.StillTheme

/**
 * Single Activity, hosts the Compose router. ACTION_DIAL with a tel: URI is consumed
 * here so the dial pad opens with the number pre-populated; the user still confirms
 * the call manually (we deliberately don't auto-place — see the LaunchedEffect note in
 * StillDialerApp).
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )

        val initialDial = consumeDialNumber(intent)

        setContent {
            StillTheme {
                StillDialerApp(initialDialNumber = initialDial)
            }
        }
    }

    private fun consumeDialNumber(intent: Intent?): String? {
        if (intent?.action != Intent.ACTION_DIAL && intent?.action != Intent.ACTION_VIEW) return null
        val data = intent.data ?: return null
        if (data.scheme != "tel") return null
        // tel: URIs encode the number after the scheme; URLDecoder handles the percent-
        // encoded `+` etc. that browsers like to send.
        val raw = data.schemeSpecificPart ?: return null
        return raw.takeIf { it.isNotBlank() }
    }
}
