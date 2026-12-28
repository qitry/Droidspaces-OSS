package com.droidspaces.app.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Colorize
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.droidspaces.app.R
import com.droidspaces.app.ui.theme.ThemePalette
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccentColorPicker(
    selectedPalette: ThemePalette,
    isDarkTheme: Boolean,
    customHue: Int?,
    onPaletteSelected: (ThemePalette) -> Unit,
    onHueSelected: (Int) -> Unit
) {
    val custom = stringResource(R.string.theme_custom)
    val hueLabel = stringResource(R.string.theme_hue)
    val colors = MaterialTheme.colorScheme
    val spectrum = remember { (0..360 step 30).map { Color.hsl(it.toFloat(), 0.72f, 0.55f) } }
    val swatches = rememberLazyListState()
    LaunchedEffect(selectedPalette, customHue != null) {
        val index = if (customHue == null) selectedPalette.ordinal + 1 else 0
        if (swatches.layoutInfo.visibleItemsInfo.none { it.index == index }) swatches.animateScrollToItem(index)
    }
    Column(Modifier.fillMaxWidth()) {
        LazyRow(
            state = swatches,
            modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            item("custom") {
                Box(
                    Modifier.size(48.dp).clip(CircleShape).border(4.dp, Brush.sweepGradient(spectrum), CircleShape)
                        .selectable(customHue != null, role = Role.RadioButton) {
                            if (customHue == null) onHueSelected(155)
                        },
                    contentAlignment = Alignment.Center
                ) { Icon(Icons.Outlined.Colorize, custom, tint = colors.primary) }
            }
            items(ThemePalette.entries, key = { it.name }) { palette ->
                ColorPaletteSwatch(
                    palette, customHue == null && palette == selectedPalette, isDarkTheme,
                    onClick = { onPaletteSelected(palette) }, swatchSize = 48f
                )
            }
        }
        Text(
            if (customHue == null) selectedPalette.displayName else custom,
            Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant
        )
        Reveal(customHue != null) {
            var hue by remember(customHue) { mutableFloatStateOf((customHue ?: 0).toFloat()) }
            // The spectrum shows the actual range of colors available along this track.
            Slider(
                value = hue, valueRange = 0f..359f,
                onValueChange = { hue = it },
                onValueChangeFinished = { onHueSelected(hue.roundToInt()) },
                modifier = Modifier.padding(horizontal = 16.dp).semantics { contentDescription = hueLabel },
                track = {
                    Box(Modifier.fillMaxWidth().height(12.dp).background(Brush.horizontalGradient(spectrum), CircleShape))
                },
                thumb = {
                    Box(Modifier.size(28.dp).background(Color.hsl(hue, 0.72f, 0.55f), CircleShape)
                        .border(3.dp, colors.surface, CircleShape))
                }
            )
        }
    }
}
