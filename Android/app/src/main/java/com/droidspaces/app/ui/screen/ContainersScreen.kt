package com.droidspaces.app.ui.screen

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import com.droidspaces.app.ui.util.showError
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.droidspaces.app.R
import com.droidspaces.app.ui.component.RootfsRepoSheet
import com.droidspaces.app.ui.component.isCompactWidth
import com.droidspaces.app.ui.util.showError
import com.droidspaces.app.ui.viewmodel.AppStateViewModel
import com.droidspaces.app.ui.viewmodel.ContainerViewModel
import com.droidspaces.app.ui.viewmodel.SystemStatsViewModel
import com.droidspaces.app.util.*
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.*
import ui.feice.mochi.effect.overscroll.ProvideMochiOverscroll
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.list.rows
import ui.feice.mochi.navigation.MochiLazyLargeTitleScaffold
import ui.feice.mochi.theme.MochiTheme

@Composable
fun ContainersScreen(
    appStateViewModel: AppStateViewModel,
    containerViewModel: ContainerViewModel,
    fromInstallation: Boolean,
    onNavigateToSettings: () -> Unit,
    onNavigateToInstallation: () -> Unit,
    onNavigateToContainerInstallation: (Uri) -> Unit,
    onNavigateToEditContainer: (String) -> Unit,
    onNavigateToContainerDetails: (String) -> Unit,
    onNavigateToTerminal: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val stats: SystemStatsViewModel = viewModel()
    val caps by HostCapabilities.state.collectAsState()
    val hasRoot = appStateViewModel.isRootAvailable
    val supported = caps?.requirementsMet != false
    val backend = appStateViewModel.backendStatus
    val ready = hasRoot && appStateViewModel.isBackendAvailable && supported
    val containers = containerViewModel.containerList
    val running = remember(containers) { containers.filter { it.isRunning } }
    var initialLoad by rememberSaveable { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        if (initialLoad) {
            initialLoad = false
            if (fromInstallation) appStateViewModel.resetForPostInstallation()
            appStateViewModel.checkBackendStatus(force = true)
            if (appStateViewModel.isBackendAvailable) containerViewModel.scan(showIndicator = true)
        }
    }
    LaunchedEffect(hasRoot, appStateViewModel.isBackendAvailable) {
        if (hasRoot && appStateViewModel.isBackendAvailable) {
            HostCapabilities.refreshIfStale(context)
            if (containerViewModel.containerList.isEmpty()) containerViewModel.refresh()
        }
    }
    LaunchedEffect(lifecycle, ready, running) {
        if (ready) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            stats.monitorContainers(running, onStopped = containerViewModel::refresh)
        }
    }
    suspend fun refresh() {
        appStateViewModel.checkRootStatus()
        appStateViewModel.checkBackendStatus(force = true)
        if (appStateViewModel.isBackendAvailable) {
            SystemInfoManager.getDroidspacesVersion(context, force = true)
            SystemInfoManager.getBackendMode(context, force = true)
            HostCapabilities.refresh(context)
            containerViewModel.scan(showIndicator = true)
        }
    }

    ContainerActionHost(containerViewModel, onNavigateToEditContainer) { controls ->
        var addMenu by remember { mutableStateOf(false) }
        var repository by rememberSaveable { mutableStateOf(false) }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) scope.launch {
                val (valid, name) = FilePickerUtils.isValidTarball(context, uri)
                if (valid && name != null) onNavigateToContainerInstallation(uri)
                else controls.snackbar.showError(
                    if (name != null) context.getString(R.string.file_picker_error, name)
                    else context.getString(R.string.file_picker_error_unknown)
                )
            }
        }
        val update = appStateViewModel.appUpdate
        ProvideMochiOverscroll {
            // One group keeps the name and its main action together, even on a small display.
            MochiLazyLargeTitleScaffold(
                title = stringResource(R.string.containers),
                onRefresh = { refresh() },
                actions = {
                    MochiBarGroup(navId = "containers.actions") {
                        if (ready) MochiBarGroupDropdownItem(
                            expanded = addMenu,
                            onExpandedChange = { addMenu = it },
                            items = persistentListOf(
                                MochiItem(stringResource(R.string.repo_fab_label), icon = { MochiLucideIcon("cloud-download", tint = it) }),
                                MochiItem(stringResource(R.string.install_from_file), icon = { MochiLucideIcon("folder-open", tint = it) })
                            ),
                            onItemClick = { if (it == 0) repository = true else picker.launch("*/*") },
                            navId = "containers.new", contentKey = "plus", width = 48.dp
                        ) { MochiLucideIcon("plus", contentDescription = stringResource(R.string.add_container)) }
                        MochiBarGroupItem(
                            onClick = onNavigateToSettings,
                            navId = "containers.settings", contentKey = "settings", width = 48.dp
                        ) { MochiLucideIcon("settings", contentDescription = stringResource(R.string.settings)) }
                    }
                }
            ) {
                mochiListSection("status") {
                    if (hasRoot && backend == DroidspacesBackendStatus.UpdateAvailable) row {
                        MochiListRow(stringResource(R.string.backend_update_available), onClick = onNavigateToInstallation, chevron = true)
                    }
                    if (update != null) row {
                        MochiListRow(
                            stringResource(R.string.app_update_message, update.version),
                            onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(update.releaseUrl))) },
                            trailing = { MochiLucideIcon("external-link") }
                        )
                    }
                }
                when {
                    !ready -> item("setup") {
                        when {
                            !hasRoot -> MochiEmptyState(
                                title = stringResource(R.string.root_unavailable),
                                message = stringResource(R.string.root_required_message),
                                action = {
                                    MochiButton(onClick = { scope.launch { refresh() } }) {
                                        Text(stringResource(R.string.check_root_access))
                                    }
                                }
                            )
                            backend == DroidspacesBackendStatus.Checking -> MochiEmptyState(
                                title = stringResource(R.string.backend_checking), icon = { MochiActivityIndicator() }
                            )
                            !appStateViewModel.isBackendAvailable -> MochiEmptyState(
                                title = stringResource(R.string.backend_not_available),
                                message = stringResource(R.string.backend_not_available_description),
                                action = {
                                    MochiButton(onClick = onNavigateToInstallation) { Text(stringResource(R.string.get_started)) }
                                }
                            )
                            else -> MochiEmptyState(
                                title = stringResource(R.string.kernel_unsupported),
                                message = stringResource(R.string.kernel_unsupported_description),
                                action = {
                                    MochiButton(onClick = {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Constants.KERNEL_CONFIG_DOC_URL)))
                                    }) { Text(stringResource(R.string.kernel_requirements)) }
                                }
                            )
                        }
                    }
                    containers.isEmpty() -> item("empty") {
                        if (containerViewModel.isRefreshing) {
                            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { MochiActivityIndicator() }
                        } else {
                            MochiEmptyState(
                                title = stringResource(R.string.no_containers_installed),
                                icon = { MochiLucideIcon("boxes", size = 40.dp) },
                                action = {
                                    MochiButton(onClick = { addMenu = true }) { Text(stringResource(R.string.add_container)) }
                                }
                            )
                        }
                    }
                    else -> mochiListSection("containers") {
                        rows(containers, key = { it.name }) { container ->
                            ContainerRow(
                                container, stats.containerUsageMap[container.name], controls,
                                onDetails = { onNavigateToContainerDetails(container.name) },
                                onTerminal = { onNavigateToTerminal(container.name) }
                            )
                        }
                    }
                }
            }
        }
        if (repository && ready) key(LocalConfiguration.current.orientation) {
            RootfsRepoSheet(onDismiss = { repository = false }, onInstall = onNavigateToContainerInstallation)
        }
    }
}

@Composable
private fun ContainerRow(
    container: ContainerInfo,
    live: ContainerOSInfoManager.OSInfo?,
    controls: ContainerControls,
    onDetails: () -> Unit,
    onTerminal: () -> Unit
) {
    val context = LocalContext.current
    val version by ContainerOSInfoManager.iconCacheVersion
    val cached = remember(container.name, version) { ContainerOSInfoManager.getCachedOSInfo(container.name, context) }
    val distro = live?.prettyName ?: cached?.prettyName ?: cached?.name ?: container.name
    val address = live?.ipAddress?.substringBefore(',')?.takeIf { it.isNotBlank() && it != "127.0.0.1" }
    val narrow = isCompactWidth()
    val busy = controls.busy == container.name
    MochiListRow(
        title = container.name,
        subtitle = when {
            !container.isRunning -> stringResource(R.string.status_stopped)
            narrow || address == null -> stringResource(R.string.running)
            else -> stringResource(R.string.ip_address_label, stringResource(R.string.running), address)
        },
        leading = if (narrow) null else {
            {
                Icon(
                    painter = IconUtils.getDistroIcon(distro), contentDescription = null,
                    tint = if (container.isRunning) MochiTheme.colorScheme.primary else MochiTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp)
                )
            }
        },
        onClick = onDetails,
        enabled = !busy,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ContainerButton(container, controls, onTerminal)
                ContainerMenu(container, live, controls)
            }
        }
    )
}
