package dev.ymr.smartrc.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ymr.smartrc.ble.DemoTelemetry
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Top-down radar that plots where the virtual car is and which way it points.
 *
 * Only shown in demo mode: with a real car over BLE there is no position feedback at
 * all (the protocol has no odometry), so drawing one would be a lie.
 */
@Composable
fun DemoRadar(
    telemetry: DemoTelemetry,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    val trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
            .padding(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "虚拟车 · 闭环验证",
                style = MaterialTheme.typography.labelSmall,
                color = accent,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = "%.1f km/h".format(telemetry.speedKmh),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Spacer(Modifier.height(6.dp))
        Box(modifier = Modifier.fillMaxWidth().height(132.dp)) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val centre = Offset(size.width / 2f, size.height / 2f)
                val radius = minOf(size.width, size.height) / 2f - 6f

                // range rings + cross hair
                for (i in 1..3) {
                    drawCircle(
                        color = trackColor,
                        radius = radius * i / 3f,
                        center = centre,
                        style = Stroke(width = 1f),
                    )
                }
                drawLine(trackColor, Offset(centre.x - radius, centre.y), Offset(centre.x + radius, centre.y), 1f)
                drawLine(trackColor, Offset(centre.x, centre.y - radius), Offset(centre.x, centre.y + radius), 1f)

                // heading slice
                val headingRadius = radius * 0.92f
                val hx = centre.x + (sin(telemetry.heading) * headingRadius).toFloat()
                val hy = centre.y - (cos(telemetry.heading) * headingRadius).toFloat()
                drawLine(
                    brush = Brush.linearGradient(listOf(accent.copy(alpha = 0.15f), accent)),
                    start = centre,
                    end = Offset(hx, hy),
                    strokeWidth = 3f,
                )

                // car glyph
                rotate(degrees = (telemetry.heading * 180 / Math.PI).toFloat(), pivot = centre) {
                    val bodyWidth = radius * 0.34f
                    val bodyHeight = radius * 0.52f
                    val body = Path().apply {
                        moveTo(centre.x - bodyWidth / 2, centre.y + bodyHeight / 2)
                        lineTo(centre.x, centre.y - bodyHeight / 2)
                        lineTo(centre.x + bodyWidth / 2, centre.y + bodyHeight / 2)
                        close()
                    }
                    drawPath(body, brush = Brush.radialGradient(listOf(accent, accent.copy(alpha = 0.55f)), center = centre, radius = bodyHeight))
                    drawPath(body, color = Color.Black.copy(alpha = 0.4f), style = Stroke(width = 2f))
                }

                // speed arc
                val sweep = (telemetry.speedKmh / 22.0).coerceIn(0.0, 1.0) * 300
                drawArc(
                    color = accent.copy(alpha = 0.55f),
                    startAngle = 120f,
                    sweepAngle = sweep.toFloat(),
                    useCenter = false,
                    topLeft = Offset(centre.x - radius, centre.y - radius),
                    size = androidx.compose.ui.geometry.Size(radius * 2, radius * 2),
                    style = Stroke(width = 4f),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "转向 %+.2f".format(telemetry.steerNormalised),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = "油门 %+.2f".format(telemetry.throttleNormalised),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = "帧 ${telemetry.frames}",
                style = MaterialTheme.typography.labelSmall,
                color = accent.copy(alpha = 0.8f),
                fontSize = 10.sp,
            )
        }
    }
}

/** Convenience so callers can convert radians to a compass bearing. */
fun headingBearing(heading: Double): Double = atan2(sin(heading), cos(heading))
