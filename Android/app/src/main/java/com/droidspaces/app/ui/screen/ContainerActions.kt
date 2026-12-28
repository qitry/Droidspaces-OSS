package com.droidspaces.app.ui.screen

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.droidspaces.app.R
import com.droidspaces.app.service.TerminalSessionService
import com.droidspaces.app.ui.util.showError
import com.droidspaces.app.util.AnlandUtils
import com.droidspaces.app.util.ContainerInfo
import com.droidspaces.app.util.ContainerOSInfoManager.OSInfo
import com.droidspaces.app.util.TermuxX11Utils
import kotlinx.collections.immutable.toPersistentList
import ui.feice.mochi.basic.*
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.theme.MochiTheme

@Composable
internal fun ContainerButton(container: ContainerInfo, controls: ContainerControls, onTerminal: () -> Unit) {
    val hasSession by remember(container.name) {
        derivedStateOf { TerminalSessionService.globalSessionList.values.any { it.containerName == container.name } }
    }
    val label = stringResource(when {
        !container.isRunning -> R.string.start
        hasSession -> R.string.restore
        else -> R.string.terminal
    })
    val configuration = LocalConfiguration.current
    val compact = configuration.screenWidthDp < 340 || configuration.fontScale > 1.2f || label.length > 9
    val open = if (container.isRunning) onTerminal else {
        { controls.perform(container, ContainerAction.Start) }
    }
    when {
        controls.busy == container.name -> Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { MochiActivityIndicator() }
        compact -> MochiIconButton(onClick = open, size = 48.dp) {
            MochiLucideIcon(when {
                !container.isRunning -> "play"
                hasSession -> "history"
                else -> "terminal"
            }, contentDescription = label)
        }
        else -> MochiButton(
            onClick = open, style = MochiButtonStyle.Tonal,
            minHeight = 48.dp, contentPadding = PaddingValues(horizontal = 14.dp)
        ) { Text(label, style = MochiTheme.textStyles.subhead) }
    }
}

@Composable
internal fun ContainerMenu(container: ContainerInfo, live: OSInfo?, controls: ContainerControls) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var expanded by remember(container.name, container.isRunning) { mutableStateOf(false) }
    fun item(label: Int, icon: String, action: ContainerAction, divider: Boolean = false) = MochiItem(
        label = context.getString(label),
        divider = divider,
        destructive = action == ContainerAction.Uninstall || action == ContainerAction.Stop,
        icon = { MochiLucideIcon(icon, size = 18.dp, tint = it) },
        onClick = { controls.perform(container, action) }
    )
    // A saved display preference only takes effect on reboot. The running
    // container reports which display can actually be opened now.
    val items = buildList {
        if (container.isRunning) {
            val socket = live?.anlandSocket
            if (socket != null || live?.x11 == true) add(MochiItem(
                label = stringResource(if (socket != null) R.string.anland_option else R.string.termux_x11_option),
                icon = { MochiLucideIcon("monitor", tint = it, size = 18.dp) },
                onClick = {
                    if (socket != null) {
                        if (!AnlandUtils.launchWindow(context, container.name, socket))
                            scope.showError(controls.snackbar, context.getString(R.string.anland_not_installed))
                    } else if (!TermuxX11Utils.launch(context)) {
                        scope.showError(controls.snackbar, context.getString(R.string.termux_x11_not_installed))
                    }
                }
            ))
            add(item(R.string.restart, "rotate-cw", ContainerAction.Restart))
            add(item(R.string.stop, "square", ContainerAction.Stop))
        }
        add(item(R.string.view_logs, "file-text", ContainerAction.Logs, divider = container.isRunning))
        add(item(R.string.edit_container_configuration, "settings-2", ContainerAction.Edit))
        if (container.useSparseImage) add(item(R.string.resize_sparse_image, "hard-drive", ContainerAction.Resize))
        else add(item(R.string.migrate_to_sparse_image, "hard-drive", ContainerAction.Migrate))
        add(item(R.string.export_container, "archive", ContainerAction.Export))
        add(item(R.string.uninstall_container_menu, "trash-2", ContainerAction.Uninstall, divider = true))
    }
    MochiIconDropdown(
        expanded = expanded, onExpandedChange = { expanded = it },
        enabled = controls.busy != container.name,
        items = items.toPersistentList(), onItemClick = {}, size = 48.dp,
        menuWidth = (LocalConfiguration.current.screenWidthDp - 32).coerceIn(160, 310).dp
    ) {
        MochiLucideIcon("ellipsis-vertical", size = 20.dp, contentDescription = stringResource(R.string.options))
    }
}
