package dev.ymr.smartrc.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ymr.smartrc.protocol.RcFrameEncoder

/**
 * A self-centering analog stick.
 *
 * Emits both axes as `0..2000` with `1000` neutral so the value can be handed
 * straight to [dev.ymr.smartrc.protocol.AxisShaper] without conversion.
 *
 * Only the axes listed in [axes] are live; the others stay neutral. Both sticks
 * spring back to neutral on release, so a lost touch can never leave the car
 * running.
 */
enum class StickAxis { Horizontal, Vertical }

@Composable
fun AnalogStick(
    valueX: Int,
    valueY: Int,
    onDelta: (x: Int, y: Int) -> Unit,
    onRelease: () -> Unit,
    modifier: Modifier = Modifier,
    axes: Set<StickAxis> = StickAxis.entries.toSet(),
    label: String? = null,
    accent: Color = Color(0xFF4ADE80),
    enabled: Boolean = true,
) {
    val density = LocalDensity.current
    var knob by remember { mutableFloatStateOf(0f) }

    val currentX by rememberUpdatedState(valueX)
    val currentY by rememberUpdatedState(valueY)
    // The gesture handlers below are created once (pointerInput(Unit)), so every
    // value they read must come through a rememberUpdatedState ref. Reading `onDelta`
    // directly captured the FIRST composition's lambda, which was the
    // `if (enabled) ...` wrapper with enabled == false -- the stick then stayed dead
    // until the screen was rebuilt (e.g. by visiting Settings).
    val currentOnDelta by rememberUpdatedState(onDelta)
    val currentOnRelease by rememberUpdatedState(onRelease)
    val currentAxes by rememberUpdatedState(axes)
    val currentEnabled by rememberUpdatedState(enabled)

    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        // The knob scales with the available slot (it used to be a fixed 34.dp),
        // so a short landscape row still yields a positive drawing radius.
        val knobRadius = with(density) { (minOf(maxWidth, maxHeight) * 0.22f).toPx() }
        val maxRadius = with(density) {
            (minOf(maxWidth, maxHeight) / 2).toPx() - knobRadius
        }

        val normalisedX = ((currentX - RcFrameEncoder.AXIS_NEUTRAL) / 1000f).coerceIn(-1f, 1f)
        val normalisedY = -((currentY - RcFrameEncoder.AXIS_NEUTRAL) / 1000f).coerceIn(-1f, 1f)

        val knobOffset = Offset(normalisedX * maxRadius, normalisedY * maxRadius)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { offset ->
                            if (!currentEnabled) return@detectDragGestures
                            val centre = Offset(size.width / 2f, size.height / 2f)
                            val delta = offset - centre
                            knob = delta.getDistance()
                            emit(delta, maxRadius, currentAxes, currentOnDelta)
                        },
                        onDrag = { change, _ ->
                            if (!currentEnabled) return@detectDragGestures
                            change.consume()
                            val centre = Offset(size.width / 2f, size.height / 2f)
                            // Track the absolute pointer so the stick never drifts.
                            val delta = change.position - centre
                            knob = delta.getDistance()
                            emit(delta, maxRadius, currentAxes, currentOnDelta)
                        },
                        onDragEnd = {
                            knob = 0f
                            currentOnRelease()
                        },
                        onDragCancel = {
                            knob = 0f
                            currentOnRelease()
                        },
                    )
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onPress = { offset ->
                            if (!currentEnabled) return@detectTapGestures
                            val centre = Offset(size.width / 2f, size.height / 2f)
                            emit(offset - centre, maxRadius, currentAxes, currentOnDelta)
                            tryAwaitRelease()
                            currentOnRelease()
                        },
                    )
                },
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val centre = Offset(size.width / 2f, size.height / 2f)
                // Landscape phones can hand this canvas a very short slot; a
                // non-positive radius makes RadialGradient throw
                // ("ending radius must be > 0"), so skip drawing entirely.
                val ring = minOf(size.width, size.height) / 2f - knobRadius
                if (ring <= 0f) return@Canvas
                val tint = if (enabled) accent else accent.copy(alpha = 0.35f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(tint.copy(alpha = 0.10f), Color.Transparent),
                        center = centre,
                        radius = ring * 1.4f,
                    ),
                    radius = ring * 1.4f,
                    center = centre,
                )
                drawCircle(
                    color = tint.copy(alpha = 0.18f),
                    radius = ring,
                    center = centre,
                    style = Stroke(width = 2f),
                )
                drawCircle(
                    color = tint.copy(alpha = 0.07f),
                    radius = ring * 0.62f,
                    center = centre,
                )
                drawLine(
                    color = accent.copy(alpha = 0.16f),
                    start = Offset(centre.x - ring, centre.y),
                    end = Offset(centre.x + ring, centre.y),
                    strokeWidth = 1f,
                )
                drawLine(
                    color = accent.copy(alpha = 0.16f),
                    start = Offset(centre.x, centre.y - ring),
                    end = Offset(centre.x, centre.y + ring),
                    strokeWidth = 1f,
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(tint, tint.copy(alpha = 0.65f)),
                        center = centre + knobOffset,
                        radius = knobRadius,
                    ),
                    radius = knobRadius,
                    center = centre + knobOffset,
                )
                drawCircle(
                    color = Color.Black.copy(alpha = 0.35f),
                    radius = knobRadius,
                    center = centre + knobOffset,
                    style = Stroke(width = 3f),
                )
            }

            if (label != null) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = label,
                        color = accent.copy(alpha = 0.85f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

private fun emit(
    delta: Offset,
    maxRadius: Float,
    axes: Set<StickAxis>,
    onDelta: (Int, Int) -> Unit,
) {
    if (maxRadius <= 0f) return
    val rawX = (delta.x / maxRadius).coerceIn(-1f, 1f)
    val rawY = (-delta.y / maxRadius).coerceIn(-1f, 1f)
    val x = if (StickAxis.Horizontal in axes) {
        (RcFrameEncoder.AXIS_NEUTRAL + rawX * 1000f).toInt()
    } else {
        RcFrameEncoder.AXIS_NEUTRAL
    }
    val y = if (StickAxis.Vertical in axes) {
        (RcFrameEncoder.AXIS_NEUTRAL + rawY * 1000f).toInt()
    } else {
        RcFrameEncoder.AXIS_NEUTRAL
    }
    onDelta(x, y)
}
