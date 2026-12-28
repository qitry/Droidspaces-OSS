package com.droidspaces.app.ui.screen

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.droidspaces.app.R
import com.droidspaces.app.service.TerminalSessionService
import com.droidspaces.app.ui.component.DsBottomSheet
import com.droidspaces.app.ui.component.ListRule
import com.droidspaces.app.ui.component.StatusChange
import com.droidspaces.app.ui.component.pressFeedback
import com.droidspaces.app.ui.util.LoadingIndicator
import com.droidspaces.app.ui.util.LoadingSize
import com.droidspaces.app.ui.util.showError
import com.droidspaces.app.util.AnlandUtils
import com.droidspaces.app.util.ContainerInfo
import com.droidspaces.app.util.ContainerOSInfoManager.OSInfo
import com.droidspaces.app.util.TermuxX11Utils

@Composable
internal fun ContainerButton(container: ContainerInfo, controls: ContainerControls, onTerminal: () -> Unit) {
    val hasSession by remember(container.name) {
        derivedStateOf { TerminalSessionService.globalSessionList.values.any { it.containerName == container.name } }
    }
    val running = container.isRunning
    val busy = controls.busy == container.name
    val action = when {
        !running -> R.string.start
        hasSession -> R.string.restore
        else -> R.string.terminal
    }
    val label = stringResource(action)
    val config = LocalConfiguration.current
    val compact = config.screenWidthDp < 350 || config.fontScale > 1.15f || label.length > 9
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val ink by animateColorAsState(
        if (running) colors.onSecondaryContainer else colors.onSurfaceVariant,
        motion.fastEffectsSpec(), label = "actionInk"
    )
    // An idle container is neutral. Its action must still be visible on a pure black surface.
    val fill by animateColorAsState(
        if (running) colors.secondaryContainer else colors.onSurface.copy(alpha = 0.07f),
        motion.defaultEffectsSpec(), label = "actionFill"
    )
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier.heightIn(min = 48.dp).clip(CircleShape).clickable(
            interactionSource = interaction, indication = ripple(), enabled = !busy, role = Role.Button
        ) {
            if (running) onTerminal() else controls.perform(container, ContainerAction.Start)
        },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.pressFeedback(interaction, 0.92f)
                .widthIn(min = if (compact) 48.dp else 76.dp).heightIn(min = 40.dp)
                .background(fill, CircleShape).padding(horizontal = if (compact) 8.dp else 12.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            StatusChange(if (busy) null else action) { current ->
                if (current == null) LoadingIndicator(LoadingSize.Small, color = ink)
                else Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically
                ) {
                    val text = stringResource(current)
                    Icon(
                        when (current) {
                            R.string.start -> Icons.Outlined.PlayArrow
                            R.string.restore -> Icons.Outlined.Restore
                            else -> Icons.Outlined.Terminal
                        },
                        if (compact) text else null, Modifier.size(if (compact) 20.dp else 18.dp), tint = ink
                    )
                    if (!compact) Text(text, style = MaterialTheme.typography.labelLarge, color = ink,
                        fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
        }
    }
}

internal class SheetAction(
    val text: Int, val icon: ImageVector, val danger: Boolean, val perform: () -> Unit
)

internal class ActionList {
    internal val entries = mutableListOf<SheetAction>()
    fun action(text: Int, icon: ImageVector, danger: Boolean = false, perform: () -> Unit) {
        entries += SheetAction(text, icon, danger, perform)
    }
}

@Composable
internal fun ActionSheet(title: String, onDismiss: () -> Unit, actions: ActionList.() -> Unit) {
    val items = ActionList().apply(actions).entries
    DsBottomSheet(
        title = title, onDismiss = onDismiss,
        titleAction = {
            IconButton(onClick = { close(onDismiss) }) {
                Icon(Icons.Outlined.Close, stringResource(R.string.close))
            }
        }
    ) { sheet ->
        Column {
            items.forEachIndexed { index, item ->
                if (item.danger && index > 0 && !items[index - 1].danger) ListRule()
                val color = if (item.danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button) {
                            sheet.close {
                                onDismiss()
                                item.perform()
                            }
                        }
                        .heightIn(min = 48.dp).padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Icon(item.icon, null, Modifier.size(22.dp), tint = color)
                    Text(stringResource(item.text), style = MaterialTheme.typography.bodyLarge, color = color)
                }
            }
        }
    }
}

@Composable
internal fun ContainerMenu(
    container: ContainerInfo, live: OSInfo?, controls: ContainerControls, onDetails: (() -> Unit)? = null,
    visible: MutableState<Boolean> = remember(container.name, container.isRunning) { mutableStateOf(false) }
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var expanded by visible
    IconButton(onClick = { expanded = true }, enabled = controls.busy != container.name) {
        Icon(Icons.Outlined.MoreVert, stringResource(R.string.options))
    }
    if (expanded) ActionSheet(container.name, onDismiss = { expanded = false }) {
        fun run(action: ContainerAction) = controls.perform(container, action)
        if (onDetails != null) action(R.string.container_info, Icons.Outlined.Info, perform = onDetails)
        action(R.string.view_logs, Icons.Outlined.Article) { run(ContainerAction.Logs) }
        if (container.isRunning) {
            // Only offer a display if this boot actually has a socket.
            val socket = live?.anlandSocket
            if (socket != null) action(R.string.anland_option, Icons.Outlined.DesktopWindows) {
                if (!AnlandUtils.launchWindow(context, container.name, socket))
                    scope.showError(controls.snackbar, context.getString(R.string.anland_not_installed))
            } else if (live?.x11 == true) action(R.string.termux_x11_option, Icons.Outlined.DesktopWindows) {
                if (!TermuxX11Utils.launch(context))
                    scope.showError(controls.snackbar, context.getString(R.string.termux_x11_not_installed))
            }
            action(R.string.restart, Icons.Outlined.RestartAlt) { run(ContainerAction.Restart) }
        } else action(R.string.start, Icons.Outlined.PlayArrow) { run(ContainerAction.Start) }
        action(R.string.edit_container_configuration, Icons.Outlined.Tune) { run(ContainerAction.Edit) }
        if (container.useSparseImage) {
            action(R.string.resize_sparse_image, Icons.Outlined.Storage) { run(ContainerAction.Resize) }
        } else action(R.string.migrate_to_sparse_image, Icons.Outlined.Storage) { run(ContainerAction.Migrate) }
        action(R.string.export_container, Icons.Outlined.Archive) { run(ContainerAction.Export) }
        if (container.isRunning) action(R.string.stop, Icons.Outlined.Stop, danger = true) { run(ContainerAction.Stop) }
        action(R.string.uninstall_container_menu, Icons.Outlined.Delete, danger = true) { run(ContainerAction.Uninstall) }
    }
}
