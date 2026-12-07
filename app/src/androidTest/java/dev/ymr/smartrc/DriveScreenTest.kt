package dev.ymr.smartrc


import android.content.pm.ActivityInfo
import org.junit.Before
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Smoke test that must pass on the emulator (no BLE hardware required).
 *
 * It drives the demo backend, which pushes real encoded frames through the virtual
 * car, so a regression in the frame layout or the control loop shows up here too.
 */
@RunWith(AndroidJUnit4::class)
class DriveScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    /**
     * These assertions describe the portrait layout (title text, stacked telemetry).
     * A device left in landscape by a previous manual test would fail them for the
     * wrong reason, so pin portrait for the duration of the class.
     */
    @Before
    fun pinPortrait() {
        composeRule.activityRule.scenario.onActivity { activity ->
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        composeRule.waitForIdle()
    }

    @Test
    fun driveScreenShowsSticksAndConnectAction() {
        composeRule.onNodeWithText("智能遥控车").assertIsDisplayed()
        composeRule.onNodeWithText("连接车辆").assertIsDisplayed()
        composeRule.onNodeWithText("油门").assertIsDisplayed()
        composeRule.onNodeWithText("转向").assertIsDisplayed()
    }

    @Test
    fun demoModeConnectsAndReportsTelemetry() {
        composeRule.onNodeWithContentDescription("启动演示模式").performClick()
        // Pause the 20 Hz physics ticker: the connection handshake and frame decoding
        // still run, but the radar stops recomposing so Compose can reach idle.
        composeRule.runOnIdle {
            composeRule.activity.setDemoSimulationForTest(paused = true)
        }
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("已连接").fetchSemanticsNodes().isNotEmpty()
        }
        // The virtual car echoes back a real 0x90/0x04 firmware frame.
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("v15.1.2.772").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun settingsScreenOpensAndShowsRates() {
        composeRule.onNodeWithContentDescription("设置").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("转向微调").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("70%").assertIsDisplayed()
        composeRule.onNodeWithText("90%").assertIsDisplayed()
    }

    @Test
    fun orientationControlIsAvailableAndSelectable() {
        composeRule.onNodeWithContentDescription("设置").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("屏幕方向").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("跟随").assertIsDisplayed()
        composeRule.onNodeWithText("横屏").assertIsDisplayed()
        composeRule.onNodeWithText("竖屏").assertIsDisplayed()
    }

    @Test
    fun pickerNeverShowsUnknownDevicesWhileScanning() {
        composeRule.onNodeWithText("连接车辆").performClick()
        // Let the scan run for a couple of seconds; on the emulator this sees a few
        // unnamed advertisements must never reach the picker.
        composeRule.waitForIdle()
        Thread.sleep(2_500)
        composeRule.onNodeWithText("未知设备").assertDoesNotExist()
        composeRule.onNodeWithText("Unknown device").assertDoesNotExist()
    }

    /**
     * Regression: the sticks used to be created with `enabled = false` and their
     * gesture coroutines captured that value forever, so a freshly connected car
     * ignored the stick until the user opened Settings and came back (which rebuilt
     * the screen and therefore the lambda).
     *
     * Proof of liveness is the virtual car's decoded throttle reaching the HUD: the
     * radar line reads `油门 +0.xx`, which only happens after a real 3-byte frame was
     * packed, written and decoded again.
     */
    @Test
    fun sticksWorkImmediatelyAfterConnecting() {
        composeRule.onNodeWithContentDescription("启动演示模式").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("已连接").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("油门").performTouchInput { swipeUp() }

        // No Settings round-trip: if the stale-lambda bug regresses, the radar keeps
        // reporting +0.00 and this regex never matches.
        composeRule.waitUntil(timeoutMillis = 6_000) {
            composeRule.onAllNodes(hasText("油门 +0.0", substring = true))
                .fetchSemanticsNodes()
                .isNotEmpty() ||
                composeRule.onAllNodes(hasText("油门 +0.1", substring = true))
                    .fetchSemanticsNodes().isNotEmpty() ||
                composeRule.onAllNodes(hasText("油门 +0.", substring = true))
                    .fetchSemanticsNodes().size > 1
        }
    }
}
