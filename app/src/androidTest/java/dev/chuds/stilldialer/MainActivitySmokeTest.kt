package dev.chuds.stilldialer

import android.Manifest
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivitySmokeTest {

    // READ_CALL_LOG is RESTRICTION_INSTALLER_EXEMPT and cannot be granted via
    // GrantPermissionRule unless we hold the default-dialer role; we deliberately
    // leave it out so the launch-time prompt overlays the UI. assertExists() still
    // resolves Compose nodes behind that system window.
    @get:Rule(order = 0)
    val permissionRule: GrantPermissionRule = GrantPermissionRule.grant(
        Manifest.permission.POST_NOTIFICATIONS,
        Manifest.permission.READ_CONTACTS,
        Manifest.permission.CALL_PHONE,
        Manifest.permission.READ_PHONE_STATE,
        Manifest.permission.ANSWER_PHONE_CALLS,
    )

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun dialPadRendersOnLaunch() {
        composeRule.waitForIdle()
        composeRule.onNodeWithText("still dialer").assertExists()
        composeRule.onNodeWithText("1").assertExists()
        composeRule.onNodeWithText("2").assertExists()
        composeRule.onNodeWithText("3").assertExists()
    }
}
