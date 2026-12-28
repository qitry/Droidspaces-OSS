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

@Composable
internal fun FactRow(label: Int, value: String?, modifier: Modifier = Modifier) {
    val style = MaterialTheme.typography.bodyMedium
    // Read-only facts need less space than a tappable settings row. Flow the whole value
    // to the next line when needed, where it can use the full width and still be copied.
    FlowRow(
        modifier.fillMaxWidth().padding(4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            stringResource(label), Modifier.padding(end = 8.dp),
            style = style, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        SelectionContainer {
            Text(value ?: stringResource(R.string.not_available), style = style, fontWeight = FontWeight.SemiBold)
        }
    }
}
