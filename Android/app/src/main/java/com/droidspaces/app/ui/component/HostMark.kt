package com.droidspaces.app.ui.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp

/** The launcher's three bays open with the device details. The top plate carries the host verdict. */
@Composable
internal fun HostMark(expanded: Boolean, healthy: Boolean, base: Color, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val accent = if (healthy) colors.primary else colors.error
    val cutout = if (healthy) colors.onPrimary else colors.onError
    val spread = animateFloatAsState(
        if (expanded) 1f else 0f, MaterialTheme.motionScheme.defaultSpatialSpec(), label = "rack"
    )
    val plate = remember {
        Path().apply {
            moveTo(-43f, -3f)
            lineTo(-6f, -18f)
            quadraticTo(0f, -20f, 6f, -18f)
            lineTo(43f, -3f)
            quadraticTo(50f, 0f, 43f, 3f)
            lineTo(6f, 18f)
            quadraticTo(0f, 20f, -6f, 18f)
            lineTo(-43f, 3f)
            quadraticTo(-50f, 0f, -43f, -3f)
            close()
        }
    }
    val body = remember {
        Path().apply {
            moveTo(-46.5f, 0f)
            lineTo(-46.5f, 10f)
            quadraticTo(-46.5f, 12f, -43f, 13f)
            lineTo(-6f, 28f)
            quadraticTo(0f, 30f, 6f, 28f)
            lineTo(43f, 13f)
            quadraticTo(46.5f, 12f, 46.5f, 10f)
            lineTo(46.5f, 0f)
            close()
        }
    }
    Canvas(modifier.aspectRatio(104f / 92f)) {
        // Work in the same viewport at both sizes so the small mark retains its weight.
        val unit = size.width / 104f
        scale(unit, unit, pivot = Offset.Zero) {
            for (bay in 1 downTo -1) {
                translate(52f, 41f + bay * (14f + 6f * spread.value)) {
                    val face = lerp(base, accent, 0.69f - bay * 0.14f)
                    drawPath(body, face)
                    drawPath(plate, if (bay == -1) accent else lerp(base, accent, 0.22f))
                    drawCircle(cutout, 1.9f, Offset(-38f, 10f))
                    drawLine(cutout, Offset(26f, 15f), Offset(38f, 10f), 2f, StrokeCap.Round, alpha = 0.65f)
                    if (bay == -1) {
                        if (healthy) {
                            drawLine(cutout, Offset(-13f, 0f), Offset(-4f, 5f), 4f, StrokeCap.Round)
                            drawLine(cutout, Offset(-4f, 5f), Offset(13f, -5f), 4f, StrokeCap.Round)
                        } else {
                            drawLine(cutout, Offset(0f, -7f), Offset(0f, 1f), 4f, StrokeCap.Round)
                            drawCircle(cutout, 2f, Offset(0f, 7f))
                        }
                    }
                }
            }
        }
    }
}
