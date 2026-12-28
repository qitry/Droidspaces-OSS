package com.droidspaces.app.ui.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.droidspaces.app.R
import com.droidspaces.app.util.ContainerOSInfoManager.OSInfo
import com.droidspaces.app.util.IconUtils
import com.droidspaces.app.util.ResourceLimits

@Composable
internal fun DistroMark(distro: String, running: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val tint by animateColorAsState(
        if (running) colors.primary else colors.onSurfaceVariant, motion.defaultEffectsSpec(), label = "distro"
    )
    // The distro mark scales with its tile throughout the transition to details.
    Icon(
        IconUtils.getDistroIcon(distro), null,
        modifier.background(tint.copy(alpha = if (running) 0.12f else 0.06f), RoundedCornerShape(12.dp)),
        tint = tint
    )
}

@Composable
internal fun UsageReading(label: String, text: String, fraction: Float?, color: Color, modifier: Modifier = Modifier) {
    val progress = animateFloatAsState(
        fraction?.coerceIn(0f, 1f) ?: 0f, MaterialTheme.motionScheme.slowEffectsSpec(), label = "resource"
    )
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"), fontWeight = FontWeight.SemiBold)
        if (fraction != null) LinearProgressIndicator(
            progress = { progress.value }, color = color, trackColor = color.copy(alpha = 0.14f),
            modifier = Modifier.padding(top = 4.dp).fillMaxWidth(), drawStopIndicator = {}
        )
    }
}

@Composable
private fun UsageDial(value: Double?, color: Color) {
    val fraction = animateFloatAsState(
        (value?.toFloat() ?: 0f) / 100f, MaterialTheme.motionScheme.slowEffectsSpec(), label = "usage"
    )
    Canvas(Modifier.size(12.dp)) {
        val stroke = Stroke(2.dp.toPx(), cap = StrokeCap.Round)
        drawCircle(color.copy(alpha = 0.2f), style = stroke)
        if (fraction.value > 0f) drawArc(color, -90f, fraction.value * 360f, false, style = stroke)
    }
}

@Composable
internal fun HomeReadings(live: OSInfo?, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum")
    val config = LocalConfiguration.current
    val wide = config.screenWidthDp / config.fontScale >= 360
    val cpu = live?.cpuUsage?.let { stringResource(R.string.home_cpu, it) }
    val ram = live?.ramUsedKb?.let { stringResource(R.string.home_memory, ResourceLimits.formatBytes(it * 1024)) }
    val uptime = live?.uptime?.split(' ')?.take(2)?.joinToString(" ")
    FlowRow(
        modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // A narrow screen wraps whole readings, never a lone unit on the next line.
        @Composable
        fun Entry(weight: Float, text: String?, glyph: @Composable () -> Unit) {
            Row(
                if (wide) Modifier.weight(weight) else Modifier,
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                glyph()
                Text(text ?: if (live == null) "…" else stringResource(R.string.not_available),
                    style = style, color = colors.onSurfaceVariant)
            }
        }
        Entry(1f, cpu) { UsageDial(live?.cpuUsage, colors.primary) }
        Entry(1.3f, ram) { UsageDial(live?.ramPercent, colors.tertiary) }
        Entry(0.9f, uptime) {
            Icon(Icons.Outlined.Schedule, stringResource(R.string.uptime), Modifier.size(16.dp), tint = colors.onSurfaceVariant)
        }
    }
}
