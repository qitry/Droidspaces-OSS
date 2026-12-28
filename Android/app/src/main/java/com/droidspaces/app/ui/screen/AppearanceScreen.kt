package com.droidspaces.app.ui.screen

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.droidspaces.app.R
import com.droidspaces.app.ui.component.*
import com.droidspaces.app.ui.theme.LocalAppearance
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
    ListPage(stringResource(R.string.appearance_section), onBack) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            if (isCompactWidth() || LocalConfiguration.current.fontScale > 1.25f) {
                DsDropdown(
                    label = stringResource(R.string.theme_mode), selected = mode, options = choices.indices.toList(),
                    displayName = { choices[it] }, onSelect = { prefs.setAppearance(it == 0, it == 2) },
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            } else {
                SectionHeader(stringResource(R.string.theme_mode), Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    choices.forEachIndexed { index, label ->
                        SegmentedButton(
                            selected = index == mode,
                            onClick = { prefs.setAppearance(index == 0, index == 2) },
                            shape = SegmentedButtonDefaults.itemShape(index, choices.size),
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) { Text(label) }
                    }
                }
            }
            AnimatedVisibility(mode != 1) {
                SwitchItem(title = stringResource(R.string.theme_black), checked = theme.amoledMode) { prefs.amoledMode = it }
            }
            SwitchItem(title = stringResource(R.string.theme_contrast), checked = theme.highContrast) { prefs.highContrast = it }
            SettingsHeading(R.string.accent_color)
            if (Build.VERSION.SDK_INT >= 31) {
                SwitchItem(title = stringResource(R.string.theme_wallpaper), checked = theme.useDynamicColor) { prefs.useDynamicColor = it }
            }
            AnimatedVisibility(!theme.useDynamicColor) {
                AccentColorPicker(
                    selectedPalette = theme.themePalette, isDarkTheme = theme.darkTheme, customHue = theme.customHue,
                    onPaletteSelected = { prefs.selectPalette(it.name) }, onHueSelected = { prefs.customHue = it }
                )
            }
            SettingsHeading(R.string.home_list)
            SwitchItem(title = stringResource(R.string.home_ip), checked = theme.showAddresses) { prefs.showAddresses = it }
            SwitchItem(title = stringResource(R.string.home_details), checked = theme.showDetails) { prefs.showDetails = it }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                var spacing by remember(theme.rowSpacing) { mutableFloatStateOf(theme.rowSpacing.toFloat()) }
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
