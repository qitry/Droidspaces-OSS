package com.droidspaces.app.ui.screen

import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import com.droidspaces.app.R
import com.droidspaces.app.ui.component.*
import com.droidspaces.app.ui.theme.LocalAppearance
import com.droidspaces.app.util.ContainerInfo
import com.droidspaces.app.util.ContainerOSInfoManager.OSInfo
import com.droidspaces.app.util.ContainerStatus
import com.droidspaces.app.util.PreferencesManager
import kotlin.math.roundToInt

@Composable
internal fun AppearanceScreen(onBack: () -> Unit) {
    val prefs = PreferencesManager.getInstance(LocalContext.current)
    val theme = LocalAppearance.current
    val mode = when {
        theme.followSystemTheme -> 0
        theme.darkTheme -> 2
        else -> 1
    }
    val choices = listOf(R.string.theme_auto, R.string.theme_light, R.string.theme_dark).map { stringResource(it) }
    val scroll = rememberScrollState()
    ListPage(stringResource(R.string.appearance_section), onBack, scroll.canScrollBackward) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(bottom = 24.dp)) {
            if (isCompactWidth() || LocalConfiguration.current.fontScale > 1.25f) {
                DsDropdown(
                    label = stringResource(R.string.theme_mode), selected = mode, options = choices.indices.toList(),
                    displayName = { choices[it] }, onSelect = { prefs.setAppearance(it == 0, it == 2) },
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            } else {
                SectionHeader(stringResource(R.string.theme_mode), Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                ModeSelector(mode, choices) { prefs.setAppearance(it == 0, it == 2) }
            }
            Reveal(mode != 1) {
                SwitchItem(title = stringResource(R.string.theme_black), checked = theme.amoledMode) { prefs.amoledMode = it }
            }
            SwitchItem(title = stringResource(R.string.theme_contrast), checked = theme.highContrast) { prefs.highContrast = it }
            SettingsHeading(R.string.accent_color)
            if (Build.VERSION.SDK_INT >= 31) {
                SwitchItem(title = stringResource(R.string.theme_wallpaper), checked = theme.useDynamicColor) { prefs.useDynamicColor = it }
            }
            Reveal(!theme.useDynamicColor) {
                AccentColorPicker(
                    selectedPalette = theme.themePalette, isDarkTheme = theme.darkTheme, customHue = theme.customHue,
                    onPaletteSelected = { prefs.selectPalette(it.name) }, onHueSelected = { prefs.customHue = it }
                )
            }
            SettingsHeading(R.string.home_list)
            var spacing by remember(theme.rowSpacing) { mutableFloatStateOf(theme.rowSpacing.toFloat()) }
            ListPreview(spacing.roundToInt())
            SwitchItem(title = stringResource(R.string.home_ip), checked = theme.showAddresses) { prefs.showAddresses = it }
            SwitchItem(title = stringResource(R.string.home_details), checked = theme.showDetails) { prefs.showDetails = it }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.home_spacing), Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold
                    )
                    Text("${spacing.roundToInt()} dp", color = MaterialTheme.colorScheme.primary)
                }
                DsSlider(
                    value = spacing, onValueChange = { spacing = it }, valueRange = 6f..20f,
                    onValueChangeFinished = { prefs.rowSpacing = spacing.roundToInt() }
                )
            }
            TextButton(
                onClick = prefs::resetAppearance,
                modifier = Modifier.align(Alignment.CenterHorizontally).heightIn(min = 48.dp)
            ) { Text(stringResource(R.string.theme_reset)) }
        }
    }
}

@Composable
private fun ListPreview(spacing: Int) {
    val container = remember { ContainerInfo("Ubuntu", "ubuntu", "", status = ContainerStatus.RUNNING) }
    val info = remember {
        OSInfo(
            prettyName = "Ubuntu", name = "Ubuntu", version = null, versionId = null, id = "ubuntu",
            hostname = "ubuntu", ipAddress = "192.0.2.8", uptime = "2h 18m", cpuUsage = 12.6,
            ramUsedKb = 244736, ramPercent = 23.3
        )
    }
    Column(Modifier.padding(horizontal = screenGutter(), vertical = 8.dp)) {
        ListRule()
        ContainerLine(container, info, container.name, pending = false, spacing = spacing) {
            Text(stringResource(R.string.home_preview), Modifier.padding(end = 8.dp),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        ListRule()
    }
}

@Composable
private fun ModeSelector(mode: Int, labels: List<String>, select: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val index = animateFloatAsState(mode.toFloat(), MaterialTheme.motionScheme.defaultSpatialSpec(), label = "themeMode")
    BoxWithConstraints(
        Modifier.padding(horizontal = screenGutter()).fillMaxWidth()
            .background(colors.onSurface.copy(alpha = 0.06f), CircleShape).padding(4.dp)
    ) {
        val step = maxWidth / labels.size
        Box(Modifier.matchParentSize().wrapContentWidth(Alignment.Start)
            .offset { IntOffset((step.toPx() * index.value).roundToInt(), 0) }
            .width(step).background(colors.secondaryContainer, CircleShape))
        Row(Modifier.fillMaxWidth().selectableGroup()) {
            labels.forEachIndexed { i, label ->
                Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(CircleShape)
                    .selectable(mode == i, role = Role.RadioButton) { select(i) }, contentAlignment = Alignment.Center) {
                    Text(label, style = MaterialTheme.typography.labelLarge,
                        color = if (mode == i) colors.onSecondaryContainer else colors.onSurfaceVariant)
                }
            }
        }
    }
}
