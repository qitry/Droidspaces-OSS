package com.droidspaces.app.ui.screen

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.droidspaces.app.R
import com.droidspaces.app.ui.component.*
import com.droidspaces.app.ui.theme.DsIcons
import com.droidspaces.app.ui.theme.LocalAppearance
import com.droidspaces.app.ui.util.LoadingIndicator
import com.droidspaces.app.ui.util.LoadingSize
import com.droidspaces.app.ui.util.showError
import com.droidspaces.app.ui.viewmodel.AppStateViewModel
import com.droidspaces.app.ui.viewmodel.ContainerViewModel
import com.droidspaces.app.ui.viewmodel.SystemStatsViewModel
import com.droidspaces.app.util.*
import kotlinx.coroutines.launch

@Composable
fun ContainersScreen(
    stats: SystemStatsViewModel,
    distroMotion: @Composable (String) -> Modifier,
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
    val caps by HostCapabilities.state.collectAsState()
    val hasRoot = appStateViewModel.isRootAvailable
    val supported = caps?.requirementsMet != false
    val backend = appStateViewModel.backendStatus
    val ready = hasRoot && appStateViewModel.isBackendAvailable && supported
    val containers = containerViewModel.containerList
    val running = remember(containers) { containers.filter { it.isRunning } }
    var refreshVersion by remember { mutableIntStateOf(0) }
    var initialLoad by rememberSaveable { mutableStateOf(true) }
    var resumed by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (initialLoad) {
            initialLoad = false
            if (fromInstallation) appStateViewModel.resetForPostInstallation()
            appStateViewModel.checkBackendStatus(force = true)
        }
    }
    // The root shell or backend can become available after the first frame.
    LaunchedEffect(lifecycle, hasRoot, appStateViewModel.isBackendAvailable) {
        if (hasRoot && appStateViewModel.isBackendAvailable) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                HostCapabilities.refreshIfStale(context)
                if (!resumed) {
                    resumed = true
                    containerViewModel.scan(showIndicator = true)
                } else if (!containerViewModel.isRefreshing) {
                    // The CLI may have started a container while the app was away.
                    containerViewModel.refresh()
                }
            }
        }
    }
    LaunchedEffect(lifecycle, ready, running) {
        if (ready) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            stats.monitorContainers(running, onStopped = containerViewModel::refresh)
        }
    }
    suspend fun refresh() {
        appStateViewModel.refreshHost()
        if (appStateViewModel.isRootAvailable && appStateViewModel.isBackendAvailable) {
            SystemInfoManager.getDroidspacesVersion(context, force = true)
            SystemInfoManager.getBackendMode(context, force = true)
            refreshVersion++
            HostCapabilities.refresh(context)
            containerViewModel.scan(showIndicator = true)
        }
    }

    ContainerActionHost(containerViewModel, stats, onNavigateToEditContainer) { controls ->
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
        val listState = rememberLazyListState()
        ListPage(
            title = stringResource(R.string.containers),
            scrolled = listState.canScrollBackward,
            actions = {
                if (ready) FilledTonalIconButton(onClick = { addMenu = true }) {
                    val angle by animateFloatAsState(
                        if (addMenu) 45f else 0f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "addMenu"
                    )
                    Icon(Icons.Outlined.Add, stringResource(R.string.add_container), Modifier.rotate(angle))
                }
                IconButton(onClick = onNavigateToSettings) {
                    Icon(Icons.Outlined.Settings, stringResource(R.string.settings))
                }
            }
        ) {
            val gutter = screenGutter()
            PullToRefreshWrapper(onRefresh = { refresh() }) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = gutter, end = gutter, bottom = 24.dp)
                ) {
                    item("host") {
                        RuntimeStatus(
                            backend, appStateViewModel.rootStatus, supported,
                            running = containerViewModel.runningCount, total = containerViewModel.containerCount,
                            refresh = refreshVersion,
                            onCheckRoot = { scope.launch { refresh() } },
                            onInstall = onNavigateToInstallation,
                            onKernelHelp = {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Constants.KERNEL_CONFIG_DOC_URL)))
                            }
                        )
                    }
                    if (hasRoot && backend == DroidspacesBackendStatus.UpdateAvailable) item("backend-update") {
                        NavRow(stringResource(R.string.backend_update_available), onNavigateToInstallation, icon = Icons.Outlined.SystemUpdate)
                    }
                    if (update != null) item("app-update") {
                        NavRow(
                            stringResource(R.string.app_update_message, update.version),
                            onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(update.releaseUrl))) },
                            icon = Icons.AutoMirrored.Outlined.OpenInNew, chevron = false
                        )
                    }
                    if (ready && containers.isEmpty()) item("empty") {
                        Column(
                            Modifier.fillMaxWidth().padding(vertical = 32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            if (containerViewModel.isRefreshing) LoadingIndicator(LoadingSize.Medium)
                            else {
                                Icon(DsIcons.Logo, null, Modifier.size(64.dp),
                                    tint = MaterialTheme.colorScheme.outline)
                                Text(stringResource(R.string.no_containers_installed), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                FilledTonalButton(onClick = { addMenu = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                                    Text(stringResource(R.string.add_container))
                                }
                            }
                        }
                    }
                    if (ready) itemsIndexed(containers, key = { _, c -> "container:${c.name}" }) { index, container ->
                        Column(Modifier.animateItem(
                            fadeInSpec = AnimationUtils.mediumSpec(), placementSpec = AnimationUtils.slowSpec(),
                            fadeOutSpec = AnimationUtils.fastSpec()
                        )) {
                            if (index > 0) ListRule()
                            ContainerRow(
                                container, stats.reading(container),
                                controls, pending = !containerViewModel.loaded, distroMotion = distroMotion(container.name),
                                onDetails = { onNavigateToContainerDetails(container.name) },
                                onTerminal = { onNavigateToTerminal(container.name) }
                            )
                        }
                    }
                }
            }
        }
        if (addMenu && ready) ActionSheet(stringResource(R.string.add_container), onDismiss = { addMenu = false }) {
            action(R.string.repo_fab_label, Icons.Outlined.CloudDownload) { repository = true }
            action(R.string.install_from_file, Icons.Outlined.FolderOpen) { picker.launch("*/*") }
        }
        if (repository && ready) key(LocalConfiguration.current.orientation) {
            RootfsRepoSheet(onDismiss = { repository = false }, onInstall = onNavigateToContainerInstallation)
        }
    }
}

@Composable
internal fun shortNetworkMode(mode: String) = stringResource(when (mode) {
    "nat" -> R.string.network_mode_nat_short
    "none" -> R.string.network_mode_none_short
    "gateway" -> R.string.network_mode_gateway_short
    "macvlan" -> R.string.network_mode_macvlan_short
    else -> R.string.network_mode_host_short
})

@Composable
private fun ContainerRow(
    container: ContainerInfo,
    live: ContainerOSInfoManager.OSInfo?,
    controls: ContainerControls,
    pending: Boolean,
    distroMotion: Modifier,
    onDetails: () -> Unit,
    onTerminal: () -> Unit
) {
    val context = LocalContext.current
    val version by ContainerOSInfoManager.iconCacheVersion
    val cached = remember(container.name, version) { ContainerOSInfoManager.getCachedOSInfo(container.name, context) }
    val distro = live?.prettyName ?: cached?.prettyName ?: cached?.name ?: container.name
    val interaction = remember { MutableInteractionSource() }
    val menu = remember(container.name, container.isRunning) { mutableStateOf(false) }
    ContainerLine(
        container, live, distro, pending, LocalAppearance.current.rowSpacing,
        Modifier.pressFeedback(interaction).clip(RoundedCornerShape(12.dp))
            .combinedClickable(
                interactionSource = interaction, indication = ripple(),
                enabled = !pending && controls.busy != container.name, role = Role.Button,
                onLongClickLabel = stringResource(R.string.options), onLongClick = { menu.value = true },
                onClick = onDetails
            ),
        distroMotion = distroMotion
    ) {
        if (pending) LoadingIndicator(LoadingSize.Medium, Modifier.padding(12.dp))
        else {
            ContainerButton(container, controls, onTerminal)
            ContainerMenu(container, live, controls, onDetails, menu)
        }
    }
}

@Composable
internal fun ContainerLine(
    container: ContainerInfo,
    live: ContainerOSInfoManager.OSInfo?,
    distro: String,
    pending: Boolean,
    spacing: Int,
    modifier: Modifier = Modifier,
    distroMotion: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit
) {
    val theme = LocalAppearance.current
    val config = LocalConfiguration.current
    val small = config.screenWidthDp < 365
    val icon = !isCompactWidth()
    val iconSize = if (small) 36.dp else 40.dp
    val gap = if (small) 8.dp else 12.dp
    val colors = MaterialTheme.colorScheme
    val running = container.isRunning
    val accent = if (running && !pending) colors.primary else colors.onSurfaceVariant
    val address = if (theme.showAddresses) live?.ipAddress?.split(',')?.map { it.trim() }
        ?.firstOrNull { it.isNotEmpty() && it != "127.0.0.1" && it != "::1" } else null
    val status = stringResource(when {
        pending -> R.string.status_pending
        running -> R.string.running
        else -> R.string.status_stopped
    })
    val subhead = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum")
    // The text and the two actions have separate touch targets. Let the metrics
    // use the full row so the action labels never squeeze the memory reading.
    Column(
        modifier.fillMaxWidth()
            .animateContentSize(MaterialTheme.motionScheme.fastEffectsSpec())
            .padding(start = 4.dp, top = spacing.dp, bottom = spacing.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon) {
                DistroMark(distro, running && !pending, distroMotion.size(iconSize))
                Spacer(Modifier.width(gap))
            }
            Column(Modifier.weight(1f).padding(end = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    container.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusChange(status) {
                        Text(it, style = subhead, color = accent, fontWeight = FontWeight.Medium)
                    }
                    if (address != null) Text(address, style = subhead, color = colors.onSurfaceVariant)
                }
            }
            actions()
        }
        val inset = Modifier.padding(start = if (icon) iconSize + gap else 0.dp, end = 4.dp)
        if (theme.showDetails && !pending) {
            if (running) {
                HomeReadings(live, Modifier.padding(start = 4.dp, end = 8.dp, top = 8.dp))
            } else {
                val details = listOfNotNull(
                    stringResource(R.string.home_network, shortNetworkMode(container.netMode)),
                    if (container.useSparseImage) container.sparseImageSizeGB?.let { stringResource(R.string.home_image, it) }
                    else stringResource(R.string.directory_label),
                    if (container.runAtBoot) stringResource(R.string.run_at_boot) else null
                )
                Text(details.joinToString("  ·  "), inset, style = subhead, color = colors.onSurfaceVariant)
            }
        }
    }
}
