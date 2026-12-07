package dev.ymr.smartrc.ui

import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import dev.ymr.smartrc.data.AppOrientation
import dev.ymr.smartrc.ui.screens.ConnectSheet
import dev.ymr.smartrc.ui.screens.DriveScreen
import dev.ymr.smartrc.ui.screens.SettingsScreen

private enum class Route { Drive, Settings }

@Composable
fun RcCarApp(
    viewModel: RcViewModel,
    onOrientationChange: (AppOrientation) -> Unit,
) {
    val state by viewModel.ui.collectAsState()
    val demoTelemetry by viewModel.demoTelemetry.collectAsState()
    val framesSent by viewModel.framesSent.collectAsState()
    var route by remember { mutableStateOf(Route.Drive) }
    var showConnect by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current

    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    LaunchedEffect(state.isConnected) {
        if (state.isConnected) showConnect = false
    }

    // Engine sound must never keep playing once the controller screen is gone.
    val lifecycleOwnerForAudio = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwnerForAudio) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> viewModel.onAppBackgrounded()
                Lifecycle.Event.ON_START -> viewModel.onAppForegrounded()
                else -> Unit
            }
        }
        lifecycleOwnerForAudio.lifecycle.addObserver(observer)
        onDispose { lifecycleOwnerForAudio.lifecycle.removeObserver(observer) }
    }

    // Re-check permission / radio state whenever the app comes back to the front,
    // because the user may have granted access or flipped Bluetooth in Settings.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            viewModel.refreshBluetoothReadiness()
        }
    }

    // Keep the Activity orientation in sync with the persisted preference.
    LaunchedEffect(state.settings.orientation) {
        onOrientationChange(state.settings.orientation)
    }

    // Back from Settings returns to the controller instead of leaving the app;
    // with a car connected, losing the screen mid-drive is the wrong default.
    BackHandler(enabled = route == Route.Settings) { route = Route.Drive }

    val scope = rememberCoroutineScope()

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        viewModel.onBluetoothPermissionResult(grants.values.all { it })
    }

    // Android 12+ forbids enabling the radio silently, but it does allow this
    // system prompt. It is the closest thing to "turn Bluetooth on automatically":
    // one tap, no screen change.
    val enableBluetoothLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.onBluetoothEnabled()
        } else {
            viewModel.refreshBluetoothReadiness()
        }
    }

    /**
     * Gets the radio ready: permission first, then switch Bluetooth on.
     *
     * Order matters for the "it should just turn on" expectation -- we try the
     * silent `enable()` first (works on many OEM builds) and only show the system
     * prompt when the platform refuses it.
     */
    val ensureBluetoothReady: () -> Unit = {
        viewModel.refreshBluetoothReadiness()
        if (state.needsBluetoothPermission) {
            permissionLauncher.launch(bluetoothPermissions())
        } else if (state.bluetoothDisabled) {
            scope.launch {
                if (viewModel.tryEnableBluetoothSilently()) {
                    viewModel.onBluetoothEnabled()
                } else {
                    // Last resort is the one-tap system prompt. We never navigate
                    // to Settings automatically -- that screen switch is what felt
                    // wrong. If the prompt itself cannot be shown the banner's
                    // "去开启" button still offers the manual route.
                    runCatching {
                        enableBluetoothLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                    }
                }
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            AnimatedContent(
                targetState = route,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "route",
            ) { current ->
                when (current) {
                    Route.Drive -> DriveScreen(
                        state = state.copy(framesSent = framesSent),
                        demoTelemetry = demoTelemetry,
                        onStartDemo = viewModel::startDemo,
                        onSteering = viewModel::setSteering,
                        onThrottle = viewModel::setThrottle,
                        onRelease = viewModel::releaseSticks,
                        onToggleLight = viewModel::toggleLight,
                        onToggleBrake = viewModel::toggleDragBrake,
                        onConnect = {
                            showConnect = true
                            ensureBluetoothReady()
                        },
                        onDisconnect = viewModel::disconnect,
                        onOpenSettings = { route = Route.Settings },
                        onOpenGarage = { route = Route.Settings },
                        onRequestPermission = {
                            if (state.needsBluetoothPermission) {
                                permissionLauncher.launch(bluetoothPermissions())
                            } else {
                                ensureBluetoothReady()
                            }
                        },
                        onOpenBluetoothSettings = { context.openBluetoothSettings() },
                    )

                    Route.Settings -> SettingsScreen(
                        state = state.copy(framesSent = framesSent),
                        onBack = { route = Route.Drive },
                        onTrim = viewModel::setTrim,
                        onSteeringDualRate = viewModel::setSteeringDualRate,
                        onThrottleDualRate = viewModel::setThrottleDualRate,
                        onLowSpeed = viewModel::setLowSpeed,
                        onRightHand = viewModel::setRightHandLayout,
                        onTilt = viewModel::setTiltSteering,
                        onOrientation = viewModel::setOrientation,
                        onSoundEnabled = viewModel::setSoundEnabled,
                        onEngineSound = viewModel::setEngineSound,
                        onHaptics = viewModel::setHaptics,
                        onRefreshTelemetry = viewModel::refreshTelemetry,
                    )
                }
            }
        }

        if (showConnect) {
            ConnectSheet(
                state = state,
                onScan = viewModel::startScan,
                onConnect = { address ->
                    viewModel.connect(address)
                    showConnect = false
                },
                onRequestPermission = {
                    if (state.needsBluetoothPermission) {
                        permissionLauncher.launch(bluetoothPermissions())
                    } else {
                        ensureBluetoothReady()
                    }
                },
                onOpenBluetoothSettings = { context.openBluetoothSettings() },
                onDismiss = {
                    viewModel.stopScan()
                    showConnect = false
                },
            )
        }
    }
}

/** Permissions the controller actually needs, per API level. */
private fun bluetoothPermissions(): Array<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
    arrayOf(
        android.Manifest.permission.BLUETOOTH_SCAN,
        android.Manifest.permission.BLUETOOTH_CONNECT,
    )
} else {
    arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION)
}

/**
 * Opens the system Bluetooth screen.
 *
 * Used as the fallback when the user declines the "turn on Bluetooth" prompt, or
 * when the OS refuses to show it.
 */
private fun Context.openBluetoothSettings() {
    runCatching { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
        .onFailure { startActivity(Intent(Settings.ACTION_SETTINGS)) }
}

/** Inline banner shown above the sticks when the radio or permission is missing. */
@Composable
internal fun BluetoothNotice(
    missingPermission: Boolean,
    disabled: Boolean,
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!missingPermission && !disabled) return
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (missingPermission) "需要蓝牙权限才能连接车辆" else "蓝牙未开启",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.secondary,
            )
            Text(
                text = if (missingPermission) {
                    "授权后即可搜索附近的遥控车"
                } else {
                    "Android 13+ 不允许应用静默开关蓝牙，点右侧一键开启"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp,
            )
        }
        TextButton(onClick = if (missingPermission) onRequestPermission else onOpenSettings) {
            Text(if (missingPermission) "授权" else "开启蓝牙", fontSize = 12.sp)
        }
    }
}
