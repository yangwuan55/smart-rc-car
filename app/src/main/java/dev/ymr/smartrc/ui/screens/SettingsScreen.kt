package dev.ymr.smartrc.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.StayCurrentPortrait
import androidx.compose.material.icons.filled.StayCurrentLandscape
import dev.ymr.smartrc.data.AppOrientation
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ymr.smartrc.protocol.AxisShaper
import dev.ymr.smartrc.protocol.RcFrameDecoder
import dev.ymr.smartrc.protocol.RcFrameEncoder
import dev.ymr.smartrc.ui.RcUiState

/**
 * Settings surface: steering trim and rates, handling, orientation, sound and
 * haptics, vehicle info and about.
 */
@Composable
fun SettingsScreen(
    state: RcUiState,
    onBack: () -> Unit,
    onTrim: (Int) -> Unit,
    onSteeringDualRate: (Int) -> Unit,
    onThrottleDualRate: (Int) -> Unit,
    onLowSpeed: (Boolean) -> Unit,
    onRightHand: (Boolean) -> Unit,
    onTilt: (Boolean) -> Unit,
    onOrientation: (AppOrientation) -> Unit,
    onSoundEnabled: (Boolean) -> Unit,
    onEngineSound: (Boolean) -> Unit,
    onHaptics: (Boolean) -> Unit,
    onRefreshTelemetry: () -> Unit,
) {
    val settings = state.settings
    val shaper = AxisShaper(
        steerDr = settings.steeringDualRate,
        throttleDr = settings.throttleDualRate,
        trim = settings.steeringTrim,
        lowSpeed = settings.lowSpeed,
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
            Text(
                text = "设置",
                style = MaterialTheme.typography.headlineSmall,
            )
        }

        // ------------------------------------------------------------ adjusting
        SectionCard(
            icon = Icons.Filled.Tune,
            title = "转向微调",
            subtitle = "让车辆直线行走；中位 45 不偏移",
        ) {
            LabeledSlider(
                label = "转向中位",
                value = settings.steeringTrim,
                range = 0f..90f,
                steps = 89,
                valueLabel = when (val offset = (settings.steeringTrim - 45) * 10) {
                    0 -> "中位 45"
                    else -> "${settings.steeringTrim} (${if (offset > 0) "+" else ""}$offset)"
                },
                onValueChange = { onTrim(it.toInt()) },
            )
            LabeledSlider(
                label = "转向行程",
                value = settings.steeringDualRate,
                range = 0f..100f,
                steps = 99,
                valueLabel = "${shaper.steerEndpointPercent}%",
                onValueChange = { onSteeringDualRate(it.toInt()) },
            )
            LabeledSlider(
                label = "油门行程",
                value = settings.throttleDualRate,
                range = 0f..100f,
                steps = 99,
                valueLabel = "${shaper.throttleEndpointPercent}%",
                onValueChange = { onThrottleDualRate(it.toInt()) },
            )
        }

        // ------------------------------------------------------------- handling
        SectionCard(
            icon = Icons.Filled.Speed,
            title = "操控",
            subtitle = "限速与手柄布局",
        ) {
            SettingSwitch(
                title = "限速模式",
                subtitle = "最高速度为 70%，适合室内或新手",
                checked = settings.lowSpeed,
                onCheckedChange = onLowSpeed,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
            SettingSwitch(
                title = "右手布局",
                subtitle = "关闭后油门在左、转向在右",
                checked = settings.rightHandLayout,
                onCheckedChange = onRightHand,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
            SettingSwitch(
                title = "重力感应转向",
                subtitle = "左右倾斜手机控制方向，油门仍用手柄",
                checked = settings.tiltSteering,
                onCheckedChange = onTilt,
            )
        }

        // ------------------------------------------------------------ display
        SectionCard(
            icon = Icons.Filled.ScreenRotation,
            title = "屏幕方向",
            subtitle = "横屏时左右手空间更大，竖屏便于单手操作",
        ) {
            OrientationPicker(
                selected = settings.orientation,
                onSelect = onOrientation,
            )
        }

        // --------------------------------------------------------------- sound
        SectionCard(
            icon = Icons.Filled.GraphicEq,
            title = "音效与震动",
            subtitle = "引擎声由程序实时合成，不占安装包体积",
        ) {
            SettingSwitch(
                title = "开启音效与震动",
                subtitle = "关闭后引擎声与震动反馈全部停止",
                checked = settings.soundEnabled,
                onCheckedChange = onSoundEnabled,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
            SettingSwitch(
                title = "引擎声",
                subtitle = "音调跟随估计转速，松油门后缓慢回落",
                checked = settings.engineSound,
                onCheckedChange = onEngineSound,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
            SettingSwitch(
                title = "震动反馈",
                subtitle = "急加速或急刹时短促震动；协议无碰撞回传",
                checked = settings.haptics,
                onCheckedChange = onHaptics,
            )
        }

        // ------------------------------------------------------------- telemetry
        SectionCard(
            icon = Icons.Filled.Bluetooth,
            title = "车辆信息",
            subtitle = "固件与序列号由车位协议 0x90 帧回传",
        ) {
            InfoRow("固件版本", state.firmwareVersion ?: "未读取")
            InfoRow("序列号", state.serialNumber ?: "未读取")
            InfoRow("电量", state.batteryPercent?.let { "$it%" } ?: "未读取")
            InfoRow("辅助刹车", if (state.dragBrake) "已开启" else "已关闭")
            InfoRow("已发送帧", "${state.framesSent}")
            Spacer(Modifier.height(4.dp))
            Button(
                onClick = onRefreshTelemetry,
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
            ) {
                Text("重新读取", fontSize = 13.sp)
            }
        }

        // ---------------------------------------------------------------- about
        SectionCard(
            icon = Icons.Filled.Bolt,
            title = "关于",
            subtitle = "开源 Android 遥控客户端",
        ) {
            Text(
                text = "本应用是一个开源的「智能遥控车」Android 遥控客户端，" +
                    "通过 BLE 与车辆通信，不含后台推送、广告与统计 SDK。协议常量见 " +
                    "RcGattProfile，帧编码见 RcFrameEncoder。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "序列号帧示例: 90 05 " + "52 43 46 41 4E 53",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun SectionCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            Column {
                Text(text = title, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        content()
    }
}

@Composable
private fun LabeledSlider(
    label: String,
    value: Int,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    valueLabel: String,
    onValueChange: (Float) -> Unit,
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = valueLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Slider(
            value = value.toFloat(),
            onValueChange = onValueChange,
            valueRange = range,
            steps = steps,
        )
    }
}

@Composable
private fun SettingSwitch(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 13.sp),
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** Three-way segmented control for the screen orientation. */
@Composable
private fun OrientationPicker(
    selected: AppOrientation,
    onSelect: (AppOrientation) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.55f))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        AppOrientation.entries.forEach { option ->
            val active = option == selected
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(50))
                    .background(
                        if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                        else Color.Transparent,
                    )
                    .clickable { onSelect(option) }
                    .padding(vertical = 9.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = when (option) {
                        AppOrientation.SYSTEM -> Icons.Filled.ScreenRotation
                        AppOrientation.PORTRAIT -> Icons.Filled.StayCurrentPortrait
                        AppOrientation.LANDSCAPE -> Icons.Filled.StayCurrentLandscape
                    },
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                    tint = if (active) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = when (option) {
                        AppOrientation.SYSTEM -> "跟随"
                        AppOrientation.PORTRAIT -> "竖屏"
                        AppOrientation.LANDSCAPE -> "横屏"
                    },
                    fontSize = 11.sp,
                    color = if (active) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
    }
}
