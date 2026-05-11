package dev.chuds.stilldialer.screening

import android.os.Build
import dev.chuds.stilldialer.data.ScreeningAction
import org.junit.Assert.assertEquals
import org.junit.Test

class ScreeningResponsePlanTest {
    @Test
    fun silenceUsesNativeSilenceOnApi29AndNewer() {
        val plan = screeningResponsePlan(ScreeningAction.Silence, sdkInt = Build.VERSION_CODES.Q)

        assertEquals(
            ScreeningResponsePlan(silenceCall = true),
            plan,
        )
    }

    @Test
    fun silenceBlocksWithoutRejectingOnApi28Fallback() {
        val plan = screeningResponsePlan(ScreeningAction.Silence, sdkInt = Build.VERSION_CODES.P)

        assertEquals(
            ScreeningResponsePlan(
                disallowCall = true,
                rejectCall = false,
                skipCallLog = false,
                skipNotification = false,
            ),
            plan,
        )
    }

    @Test
    fun rejectDropsCallAndSuppressesNotification() {
        val plan = screeningResponsePlan(ScreeningAction.Reject, sdkInt = Build.VERSION_CODES.P)

        assertEquals(
            ScreeningResponsePlan(
                disallowCall = true,
                rejectCall = true,
                skipCallLog = false,
                skipNotification = true,
            ),
            plan,
        )
    }
}
