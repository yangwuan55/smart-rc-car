package dev.ymr.smartrc

import android.content.pm.ActivityInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.ymr.smartrc.data.AppOrientation
import dev.ymr.smartrc.ui.RcCarApp
import dev.ymr.smartrc.ui.RcViewModel
import dev.ymr.smartrc.ui.theme.SmartRcTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            SmartRcTheme {
                val rcViewModel: RcViewModel = viewModel()
                viewModelRef = rcViewModel
                RcCarApp(
                    viewModel = rcViewModel,
                    onOrientationChange = ::applyOrientation,
                )
            }
        }
    }

    /**
     * Pins or releases the activity orientation.
     *
     * `requestedOrientation` has to be set on the Activity, so the Compose settings
     * screen calls this through a callback instead of touching the window itself.
     * `SCREEN_ORIENTATION_USER` is used for "follow system" so a rotation-lock the
     * user set at OS level is still respected.
     */
    private fun applyOrientation(orientation: AppOrientation) {
        requestedOrientation = when (orientation) {
            AppOrientation.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            AppOrientation.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            AppOrientation.SYSTEM -> ActivityInfo.SCREEN_ORIENTATION_USER
        }
    }

    /**
     * The active view model, exposed so instrumented tests can freeze the demo
     * physics ticker. Null until the first composition completes.
     */
    internal var viewModelRef: RcViewModel? = null
        private set

    /** Test hook: pauses the virtual car so Compose can reach idle. */
    internal fun setDemoSimulationForTest(paused: Boolean) {
        viewModelRef?.setDemoSimulationPaused(paused)
    }
}
