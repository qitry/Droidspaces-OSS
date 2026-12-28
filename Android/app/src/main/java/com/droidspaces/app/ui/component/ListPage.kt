package com.droidspaces.app.ui.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.droidspaces.app.R

/** Keep the title and the list in the same column, even on a tablet. */
@Composable
internal fun ListPage(
    title: String,
    onBack: (() -> Unit)? = null,
    scrolled: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable () -> Unit
) {
    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 720.dp).fillMaxSize()) {
            val colors = MaterialTheme.colorScheme
            val bar by animateColorAsState(
                if (scrolled) colors.surfaceContainer else colors.background,
                MaterialTheme.motionScheme.fastEffectsSpec(), label = "toolbar"
            )
            Row(
                Modifier.fillMaxWidth().background(bar).heightIn(min = if (isShortHeight()) 48.dp else 64.dp)
                    .padding(start = if (onBack == null) screenGutter() + 4.dp else 4.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (onBack != null) IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                }
                Text(
                    title, Modifier.weight(1f).semantics { heading() },
                    style = if (onBack == null && !isCompactWidth()) MaterialTheme.typography.headlineSmall
                        else MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                actions()
            }
            content()
        }
    }
}

@Composable
internal fun ListRule() {
    HorizontalDivider(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.16f))
}

/** Wide values get their own line so an address or kernel release can be copied in full. */
@Composable
internal fun FactRow(label: Int, value: String?, modifier: Modifier = Modifier) {
    val text = value ?: stringResource(R.string.not_available)
    val field = modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 4.dp, vertical = 12.dp)
    val style = MaterialTheme.typography.bodyMedium
    val key = stringResource(label)
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    if (isCompactWidth() || text.length > 22) {
        Column(field, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(key, style = style, color = color)
            SelectionContainer { Text(text, style = style, fontWeight = FontWeight.SemiBold) }
        }
    } else {
        Row(field, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(key, Modifier.weight(1f), style = style, color = color)
            SelectionContainer(Modifier.weight(1.4f)) {
                Text(text, Modifier.fillMaxWidth(), style = style, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End)
            }
        }
    }
}
