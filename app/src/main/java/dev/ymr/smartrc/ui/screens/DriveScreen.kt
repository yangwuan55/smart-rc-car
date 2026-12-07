package dev.ymr.smartrc.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ymr.smartrc.ble.DemoTelemetry
import dev.ymr.smartrc.protocol.RcFrameEncoder
import dev.ymr.smartrc.ui.RcUiState
import dev.ymr.smartrc.ui.components.AnalogStick
import dev.ymr.smartrc.ui.components.ConnectionPill
import dev.ymr.smartrc.ui.components.DemoRadar
import dev.ymr.smartrc.ui.components.LevelBar
import dev.ymr.smartrc.ui.components.Metric
import dev.ymr.smartrc.ui.components.RoundIconAction
import dev.ymr.smartrc.ui.components.StickAxis
import dev.ymr.smartrc.ui.theme.SmartRcTheme

/**
 * The driving surface.
 *
 * Layout note: two thumb sticks need far less screen estate than a slider pair,
 * can be mirrored for left- or right-handed use, and both spring back to neutral
 * on release.
 */
@Composable
fun DriveScreen(
    state: RcUiState,
    demoTelemetry: DemoTelemetry?,
    onStartDemo: () -> Unit,
    onSteering: (Int) -> Unit,
    onThrottle: (Int) -> Unit,
    onRelease: () -> Unit,
    onToggleLight: () -> Unit,
    onToggleBrake: () -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenGarage: () -> Unit,
    onRequestPermission: () -> Unit = {},
    onOpenBluetoothSettings: () -> Unit = {},
) {
    var stickX by remember { mutableIntStateOf(RcFrameEncoder.AXIS_NEUTRAL) }
    var stickY by remember { mutableIntStateOf(RcFrameEncoder.AXIS_NEUTRAL) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        MaterialTheme.colorScheme.background,
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                        MaterialTheme.colorScheme.background,
                    ),
                ),
            ),
    ) {
        val isLandscape = LocalConfiguration.current.screenWidthDp >
            LocalConfiguration.current.screenHeightDp

        if (isLandscape) {
            LandscapeController(
                state = state,
                demoTelemetry = demoTelemetry,
                stickX = stickX,
                stickY = stickY,
                onSteeringChange = {
                    stickX = it
                    onSteering(it)
                },
                onThrottleChange = {
                    stickY = it
                    onThrottle(it)
                },
                onToggleLight = onToggleLight,
                onToggleBrake = onToggleBrake,
                onConnect = onConnect,
                onDisconnect = onDisconnect,
                onStartDemo = onStartDemo,
                onOpenSettings = onOpenSettings,
                onRequestPermission = onRequestPermission,
                onOpenBluetoothSettings = onOpenBluetoothSettings,
            )
        } else {
            PortraitController(
                state = state,
                demoTelemetry = demoTelemetry,
                stickX = stickX,
                stickY = stickY,
                onSteeringChange = {
                    stickX = it
                    onSteering(it)
                },
                onThrottleChange = {
                    stickY = it
                    onThrottle(it)
                },
                onToggleLight = onToggleLight,
                onToggleBrake = onToggleBrake,
                onConnect = onConnect,
                onDisconnect = onDisconnect,
                onStartDemo = onStartDemo,
                onOpenSettings = onOpenSettings,
                onRequestPermission = onRequestPermission,
                onOpenBluetoothSettings = onOpenBluetoothSettings,
            )
        }
    }
}

/**
 * Landscape layout: throttle hard against the left edge, steering hard against the
 * right edge, and a narrow information column between them.
 *
 * The sticks own the full height so a thumb can rest anywhere on its half; nothing
 * else overlaps them, because a transmitter you have to look at is a transmitter you
 * cannot drive.
 */
@Composable
private fun LandscapeController(
    state: RcUiState,
    demoTelemetry: DemoTelemetry?,
    stickX: Int,
    stickY: Int,
    onSteeringChange: (Int) -> Unit,
    onThrottleChange: (Int) -> Unit,
    onToggleLight: () -> Unit,
    onToggleBrake: () -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onStartDemo: () -> Unit,
    onOpenSettings: () -> Unit,
    onRequestPermission: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // ---- far left: throttle ------------------------------------------------
        ThrottleStick(
            value = stickY,
            enabled = state.isConnected,
            modifier = Modifier
                .weight(THROTTLE_WEIGHT)
                .fillMaxHeight(),
        ) { onThrottleChange(it) }

        // ---- centre: a narrow instrument strip ---------------------------------
        // Deliberately minimal: on a transmitter the middle of the screen is the
        // least useful real estate, so it carries only status, the two numbers that
        // matter (battery, speed) and the switches. The radar is portrait-only.
        Column(
            modifier = Modifier
                .weight(CENTRE_WEIGHT)
                .fillMaxHeight()
                .padding(horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ConnectionPill(
                    state = state.connection,
                    deviceName = state.settings.lastDeviceName,
                    modifier = Modifier.weight(1f),
                )
                RoundIconAction(
                    icon = Icons.Filled.Settings,
                    contentDescription = "设置",
                    onClick = onOpenSettings,
                    modifier = Modifier.size(34.dp),
                )
            }

            CompactTelemetry(
                batteryPercent = state.batteryPercent,
                speedKmh = demoTelemetry?.speedKmh,
                frames = state.framesSent,
            )

            dev.ymr.smartrc.ui.BluetoothNotice(
                missingPermission = state.needsBluetoothPermission,
                disabled = state.bluetoothDisabled,
                onRequestPermission = onRequestPermission,
                onOpenSettings = onOpenBluetoothSettings,
            )

            Spacer(Modifier.weight(1f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RoundIconAction(
                    icon = if (state.lightOn) Icons.Filled.Lightbulb else Icons.Outlined.Lightbulb,
                    contentDescription = "车灯",
                    onClick = onToggleLight,
                    active = state.lightOn,
                    activeColor = MaterialTheme.colorScheme.secondary,
                    enabled = state.isConnected,
                    modifier = Modifier.size(38.dp),
                )
                RoundIconAction(
                    icon = Icons.Filled.Bolt,
                    contentDescription = "辅助刹车",
                    onClick = onToggleBrake,
                    active = state.dragBrake,
                    activeColor = MaterialTheme.colorScheme.tertiary,
                    enabled = state.isConnected,
                    modifier = Modifier.size(38.dp),
                )
            }

            ConnectionAction(
                state = state,
                onConnect = onConnect,
                onDisconnect = onDisconnect,
                onStartDemo = onStartDemo,
            )
        }

        // ---- far right: steering ----------------------------------------------
        SteeringStick(
            value = stickX,
            enabled = state.isConnected,
            modifier = Modifier
                .weight(STEER_WEIGHT)
                .fillMaxHeight(),
        ) { onSteeringChange(it) }
    }
}

/** Portrait layout: everything stacked, both sticks side by side at the bottom. */
@Composable
private fun PortraitController(
    state: RcUiState,
    demoTelemetry: DemoTelemetry?,
    stickX: Int,
    stickY: Int,
    onSteeringChange: (Int) -> Unit,
    onThrottleChange: (Int) -> Unit,
    onToggleLight: () -> Unit,
    onToggleBrake: () -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onStartDemo: () -> Unit,
    onOpenSettings: () -> Unit,
    onRequestPermission: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "智能遥控车",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = if (state.isDemoMode) "演示模式 · 无蓝牙硬件" else "BLE 直连 · 20 ms 帧率",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            ConnectionPill(
                state = state.connection,
                deviceName = state.settings.lastDeviceName,
            )
            RoundIconAction(
                icon = Icons.Filled.Settings,
                contentDescription = "设置",
                onClick = onOpenSettings,
            )
        }

        TelemetryStrip(state)

        dev.ymr.smartrc.ui.BluetoothNotice(
            missingPermission = state.needsBluetoothPermission,
            disabled = state.bluetoothDisabled,
            onRequestPermission = onRequestPermission,
            onOpenSettings = onOpenBluetoothSettings,
        )

        if (demoTelemetry != null) {
            DemoRadar(
                telemetry = demoTelemetry,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val stickWeight = Modifier.weight(1f)
            if (!state.settings.rightHandLayout) {
                SteeringStick(stickX, state.isConnected, stickWeight, onSteeringChange)
            }
            ThrottleStick(stickY, state.isConnected, stickWeight, onThrottleChange)
            if (state.settings.rightHandLayout) {
                SteeringStick(stickX, state.isConnected, stickWeight, onSteeringChange)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundIconAction(
                icon = if (state.lightOn) Icons.Filled.Lightbulb else Icons.Outlined.Lightbulb,
                contentDescription = "车灯",
                onClick = onToggleLight,
                active = state.lightOn,
                activeColor = MaterialTheme.colorScheme.secondary,
                enabled = state.isConnected,
            )
            RoundIconAction(
                icon = Icons.Filled.Bolt,
                contentDescription = "辅助刹车",
                onClick = onToggleBrake,
                active = state.dragBrake,
                activeColor = MaterialTheme.colorScheme.tertiary,
                enabled = state.isConnected,
            )
            SpeedChip(lowSpeed = state.settings.lowSpeed)
            Spacer(Modifier.weight(1f))
            ConnectionAction(
                state = state,
                onConnect = onConnect,
                onDisconnect = onDisconnect,
                onStartDemo = onStartDemo,
            )
        }
    }
}

/**
 * Two big numbers for landscape: battery and speed, plus the frame counter.
 *
 * The full [TelemetryStrip] needs horizontal room that the centre column does not
 * have once the sticks own most of the screen.
 */
@Composable
private fun CompactTelemetry(
    batteryPercent: Int?,
    speedKmh: Double?,
    frames: Long,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "电量",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = batteryPercent?.let { "$it%" } ?: "--",
                style = MaterialTheme.typography.titleMedium,
                color = when {
                    batteryPercent == null -> MaterialTheme.colorScheme.onSurfaceVariant
                    batteryPercent <= 10 -> MaterialTheme.colorScheme.error
                    batteryPercent <= 25 -> MaterialTheme.colorScheme.secondary
                    else -> MaterialTheme.colorScheme.primary
                },
            )
        }
        LevelBar(
            fraction = (batteryPercent ?: 0) / 100f,
            modifier = Modifier.fillMaxWidth(),
            color = when {
                (batteryPercent ?: 100) <= 10 -> MaterialTheme.colorScheme.error
                (batteryPercent ?: 100) <= 25 -> MaterialTheme.colorScheme.secondary
                else -> MaterialTheme.colorScheme.primary
            },
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "速度",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = speedKmh?.let { "%.1f km/h".format(it) } ?: "--",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Text(
            text = "$frames 帧",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Connect / disconnect buttons, shared by both orientations. */
@Composable
private fun ConnectionAction(
    state: RcUiState,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onStartDemo: () -> Unit,
) {
    if (state.isConnected) {
        OutlinedButton(
            onClick = onDisconnect,
            shape = RoundedCornerShape(50),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = MaterialTheme.colorScheme.error,
            ),
        ) {
            Icon(
                imageVector = Icons.Filled.BluetoothDisabled,
                contentDescription = "断开",
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(5.dp))
            Text("断开", fontSize = 12.sp, maxLines = 1)
        }
    } else {
        AssistChip(
            onClick = onStartDemo,
            label = { Text("演示", fontSize = 12.sp, maxLines = 1) },
            modifier = Modifier
                .widthIn(max = 92.dp)
                .semantics { contentDescription = "启动演示模式" },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                )
            },
        )
        Button(
            onClick = onConnect,
            shape = RoundedCornerShape(50),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ),
        ) {
            Icon(
                imageVector = Icons.Filled.Bluetooth,
                contentDescription = null,
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(5.dp))
            Text("连接车辆", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

private const val THROTTLE_WEIGHT = 1f
private const val CENTRE_WEIGHT = 0.62f
private const val STEER_WEIGHT = 1f

/**
 * Throttle stick: vertical only, springs back to neutral on release.
 *
 * Extracted so portrait and landscape share one definition; the landscape layout
 * pins this one to the far left, portrait puts it mid/right depending on handedness.
 */
@Composable
private fun ThrottleStick(
    value: Int,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onValue: (Int) -> Unit,
) {
    StickPane(
        modifier = modifier,
        title = "油门",
        hint = "上下回中",
        valueX = RcFrameEncoder.AXIS_NEUTRAL,
        valueY = value,
        onDelta = { _, y -> onValue(y) },
        onRelease = { onValue(RcFrameEncoder.AXIS_NEUTRAL) },
        axes = setOf(StickAxis.Vertical),
        accent = MaterialTheme.colorScheme.primary,
        enabled = enabled,
    )
}

/** Steering stick: horizontal only, springs back to centre on release. */
@Composable
private fun SteeringStick(
    value: Int,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onValue: (Int) -> Unit,
) {
    StickPane(
        modifier = modifier,
        title = "转向",
        hint = "左右回中",
        valueX = value,
        valueY = RcFrameEncoder.AXIS_NEUTRAL,
        onDelta = { x, _ -> onValue(x) },
        onRelease = { onValue(RcFrameEncoder.AXIS_NEUTRAL) },
        axes = setOf(StickAxis.Horizontal),
        accent = MaterialTheme.colorScheme.secondary,
        enabled = enabled,
    )
}

/** Compact low-speed indicator that never pushes the primary action off screen. */
@Composable
private fun SpeedChip(lowSpeed: Boolean) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(
                if (lowSpeed) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
            )
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = Icons.Filled.Speed,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = if (lowSpeed) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = if (lowSpeed) "70%" else "100%",
            fontSize = 11.sp,
            color = if (lowSpeed) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun TelemetryStrip(state: RcUiState) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Metric(
            label = "电量",
            value = state.batteryPercent?.let { "$it%" } ?: "--",
            valueColor = when {
                state.batteryPercent == null -> MaterialTheme.colorScheme.onSurfaceVariant
                state.batteryPercent!! <= 10 -> MaterialTheme.colorScheme.error
                state.batteryPercent!! <= 25 -> MaterialTheme.colorScheme.secondary
                else -> MaterialTheme.colorScheme.primary
            },
        )
        Metric(label = "固件", value = state.firmwareVersion ?: "--")
        Metric(label = "已发送", value = "${state.framesSent} 帧")
        Column(modifier = Modifier.width(96.dp)) {
            Text(
                text = "电量",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            LevelBar(
                fraction = (state.batteryPercent ?: 0) / 100f,
                modifier = Modifier.fillMaxWidth(),
                color = when {
                    (state.batteryPercent ?: 100) <= 10 -> MaterialTheme.colorScheme.error
                    (state.batteryPercent ?: 100) <= 25 -> MaterialTheme.colorScheme.secondary
                    else -> MaterialTheme.colorScheme.primary
                },
            )
        }
    }
}

@Composable
private fun StickPane(
    title: String,
    hint: String,
    valueX: Int,
    valueY: Int,
    onDelta: (Int, Int) -> Unit,
    onRelease: () -> Unit,
    axes: Set<StickAxis>,
    accent: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(26.dp))
            .background(
                Brush.verticalGradient(
                    listOf(
                        accent.copy(alpha = 0.10f),
                        Color.Transparent,
                    ),
                ),
            )
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = accent,
        )
        Text(
            text = hint,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        AnalogStick(
            valueX = valueX,
            valueY = valueY,
            // Do NOT gate inside the lambda: the gesture coroutine is created once
            // and would capture this closure's `enabled` forever. AnalogStick gates
            // internally through rememberUpdatedState instead.
            onDelta = onDelta,
            onRelease = onRelease,
            axes = axes,
            accent = if (enabled) accent else MaterialTheme.colorScheme.outline,
            enabled = enabled,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF0E1116)
@Composable
private fun DriveScreenPreview() {
    SmartRcTheme {
        DriveScreen(
            state = RcUiState(),
            demoTelemetry = null,
            onStartDemo = {},
            onSteering = {},
            onThrottle = {},
            onRelease = {},
            onToggleLight = {},
            onToggleBrake = {},
            onConnect = {},
            onDisconnect = {},
            onOpenSettings = {},
            onOpenGarage = {},
        )
    }
}
