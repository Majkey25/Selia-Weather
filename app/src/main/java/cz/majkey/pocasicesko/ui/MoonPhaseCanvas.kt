package cz.majkey.pocasicesko.ui

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import cz.majkey.pocasicesko.astro.MoonDetails
import kotlin.math.abs
import kotlin.math.min

@Composable
internal fun MoonPhaseCanvas(details: MoonDetails, modifier: Modifier = Modifier) {
    val outline = MaterialTheme.colorScheme.outline
    Canvas(modifier) {
        val radius = min(size.width, size.height) / 2f - 3f
        val center = Offset(size.width / 2f, size.height / 2f)
        val disk = Rect(
            center.x - radius,
            center.y - radius,
            center.x + radius,
            center.y + radius,
        )
        drawCircle(Color(0xFF111923), radius, center)
        rotate(moonRotationDegrees(details.brightLimbAngleDegrees, details.waxing), center) {
            val terminator = moonTerminatorX(
                details.illuminatedFraction,
                details.waxing,
                radius,
            )
            val light = Path().apply {
                moveTo(center.x, center.y - radius)
                arcTo(
                    disk,
                    -90f,
                    if (details.waxing) 180f else -180f,
                    false,
                )
                // The edge of the shadow is half an ellipse as tall as the disk.
                arcTo(
                    Rect(center.x - abs(terminator), disk.top, center.x + abs(terminator), disk.bottom),
                    90f,
                    if (terminator >= 0f) -180f else 180f,
                    false,
                )
                close()
            }
            drawPath(light, Color(0xFFF4F1DF))
        }
        drawCircle(
            outline,
            radius,
            center,
            style = Stroke(width = 2f),
        )
    }
}

/** The path is drawn lit on the right when waxing and on the left when waning. The limb angle runs counterclockwise from the top. */
internal fun moonRotationDegrees(brightLimbAngleDegrees: Double, waxing: Boolean): Float =
    (-brightLimbAngleDegrees + if (waxing) -90.0 else 90.0).toFloat()

internal fun moonTerminatorX(fraction: Double, waxing: Boolean, radius: Float): Float {
    val direction = if (waxing) 1f else -1f
    return direction * radius * (1f - 2f * fraction.coerceIn(0.0, 1.0).toFloat())
}
