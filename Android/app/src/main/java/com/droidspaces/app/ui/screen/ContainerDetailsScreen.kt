package com.droidspaces.app.ui.screen

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.droidspaces.app.R
import com.droidspaces.app.ui.component.*
import com.droidspaces.app.ui.util.LoadingIndicator
import com.droidspaces.app.ui.util.LoadingSize
import com.droidspaces.app.ui.viewmodel.ContainerViewModel
import com.droidspaces.app.ui.viewmodel.SystemStatsViewModel
import com.droidspaces.app.util.*
import kotlinx.coroutines.delay

enum class InitSystem { SYSTEMD, PROCD, OPENRC, RUNIT }

@Composable
fun ContainerDetailsScreen(
    stats: SystemStatsViewModel,
    distroMotion: Modifier,
    container: ContainerInfo,
    containerViewModel: ContainerViewModel,
    onEdit: (String) -> Unit,
    onNavigateBack: () -> Unit,
    onNavigateToServices: (InitSystem) -> Unit,
    onNavigateToTerminal: () -> Unit
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val name = container.name
    val running = container.isRunning
    val info = stats.reading(container)
    val cached = remember(name, running) { ContainerOSInfoManager.getCachedOSInfo(name, context) }
    val distro = info?.prettyName ?: cached?.prettyName ?: cached?.name
    var users by remember(name, running) { mutableStateOf(ContainerUsersManager.getCachedUsers(name)) }
    var init by remember(name, container.pid) { mutableStateOf<InitSystem?>(null) }
    var checking by remember(name, container.pid) { mutableStateOf(true) }

    val containers = containerViewModel.containerList
    LaunchedEffect(lifecycle, containers, running) {
        if (running) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            stats.monitorContainers(containers, onStopped = containerViewModel::refresh)
        }
    }
    LaunchedEffect(name, running, container.pid) {
        if (!running) return@LaunchedEffect
        val probe = ContainerUsersManager.probe(name)
        users = probe?.second ?: users.orEmpty()
        init = InitSystem.entries.firstOrNull { it.name.equals(probe?.first, ignoreCase = true) }
        checking = false
    }
    val scroll = rememberScrollState()
    ContainerActionHost(containerViewModel, stats, onEdit) { controls ->
        ListPage(name, onNavigateBack, scroll.canScrollBackward, actions = { ContainerMenu(container, info, controls) }) {
            PullToRefreshWrapper(onRefresh = { containerViewModel.refresh() }) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(scroll)
                        .padding(horizontal = screenGutter()).padding(bottom = 24.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!isCompactWidth()) DistroMark(distro ?: name, running, distroMotion.size(48.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                stringResource(if (running) R.string.running else R.string.status_stopped),
                                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                                color = if (running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (!distro.isNullOrBlank() && distro != name) {
                                Text(distro, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        ContainerButton(container, controls, onNavigateToTerminal)
                    }
                    if (running) {
                        val colors = MaterialTheme.colorScheme
                        val missing = stringResource(R.string.not_available)
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 4.dp).padding(top = 8.dp, bottom = 20.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            UsageReading(
                                stringResource(R.string.cpu_usage_label),
                                info?.cpuUsage?.let { stringResource(R.string.cpu_percent_label, it) } ?: missing,
                                info?.cpuUsage?.toFloat()?.div(100f), colors.primary
                            )
                            UsageReading(
                                stringResource(R.string.ram_usage_label), info?.ramLabel(context) ?: missing,
                                info?.ramPercent?.toFloat()?.div(100f), colors.tertiary
                            )
                            if (container.useSparseImage) DiskUsageRow(container)
                        }
                    }
                    ListRule()
                    FactRow(R.string.hostname, info?.hostname ?: container.hostname.ifBlank { name })
                    if (running) {
                        info?.ipAddress?.takeIf { it.isNotBlank() }?.let {
                            ListRule()
                            FactRow(R.string.ip_address, it)
                        }
                        ListRule()
                        FactRow(R.string.uptime, info?.uptime)
                        ListRule()
                        val system = init
                        if (checking) {
                            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.Center) {
                                LoadingIndicator(LoadingSize.Medium)
                            }
                        } else if (system == null) {
                            FactRow(R.string.init_system, null)
                        } else {
                            NavRow(
                                title = stringResource(when (system) {
                                    InitSystem.SYSTEMD -> R.string.systemd
                                    InitSystem.PROCD -> R.string.openwrt
                                    InitSystem.OPENRC -> R.string.openrc
                                    InitSystem.RUNIT -> R.string.runit
                                }),
                                onClick = { onNavigateToServices(system) },
                                value = stringResource(R.string.manage)
                            )
                        }
                        ListRule()
                        ContainerUsersCard(
                            containerName = name, users = users,
                            onRefresh = { users = ContainerUsersManager.getUsers(name, useCache = false) },
                            snackbarHostState = controls.snackbar
                        )
                    }
                    ListRule()
                    ContainerConfiguration(container) { onEdit(name) }
                }
            }
        }
    }
}

@Composable
private fun DiskUsageRow(container: ContainerInfo) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var usage by remember(container.rootfsPath) { mutableStateOf(ContainerDiskUsageManager.getCached(container.rootfsPath)) }
    var loading by remember(container.rootfsPath) { mutableStateOf(true) }
    LaunchedEffect(lifecycle, container.name, container.rootfsPath) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                usage = ContainerDiskUsageManager.getUsage(container)
                loading = false
                delay(2000)
            }
        }
    }
    val disk = usage
    UsageReading(
        stringResource(R.string.disk_usage),
        if (disk == null) stringResource(if (loading) R.string.disk_usage_calculating else R.string.not_available)
        else stringResource(
            R.string.disk_usage_used_of_total,
            ResourceLimits.formatUsage(context, disk.usedBytes / 1024),
            ResourceLimits.formatUsage(context, disk.totalBytes / 1024)
        ),
        if (disk != null && disk.totalBytes > 0) disk.usedBytes.toFloat() / disk.totalBytes else null,
        MaterialTheme.colorScheme.secondary
    )
}

@Composable
private fun ContainerConfiguration(container: ContainerInfo, onEdit: () -> Unit) {
    val context = LocalContext.current
    val netModeLabel = shortNetworkMode(container.netMode)
    val options = remember(container, context) {
        buildList {
            if (container.disableIPv6) add(context.getString(R.string.ipv6_option))
            if (container.enableAndroidStorage) add(context.getString(R.string.storage_option))
            if (container.enableHwAccess) add(context.getString(R.string.hw_option))
            if (container.enableGpuMode || container.enableHwAccess) add(context.getString(R.string.gpu_option))
            if (container.enableTermuxX11) add(context.getString(R.string.x11_option))
            if (container.enableAnland) add(context.getString(R.string.anland_option))
            if (container.enableVirgl) add(context.getString(R.string.virgl_option))
            if (container.enablePulseaudio) add(context.getString(R.string.pulseaudio_option))
            if (container.selinuxPermissive) add(context.getString(R.string.selinux_permissive_option))
            if (container.allowSandboxing) add(context.getString(R.string.userns_option))
            if (container.volatileMode) add(context.getString(R.string.volatile_option))
            if (container.forceCgroupv1) add(context.getString(R.string.cgroup_v1_option))
            if (container.privileged.isNotEmpty()) add(context.getString(R.string.privileged_option))
            if (container.customInit.isNotEmpty()) add(context.getString(R.string.custom_init_option))
            if (container.runAtBoot) add(context.getString(R.string.run_at_boot))
        }
    }
    Column {
        SectionHeader(stringResource(R.string.configuration_title), Modifier.padding(start = 4.dp, top = 20.dp, bottom = 4.dp))
        FactRow(R.string.network_mode, netModeLabel)
        if (container.useSparseImage) container.sparseImageSizeGB?.let { FactRow(R.string.image_size, stringResource(R.string.gb_size, it)) }
        ResourceLimits.memoryLabel(context, container)?.let { FactRow(R.string.limit_memory, it) }
        ResourceLimits.cpuLabel(context, container)?.let { FactRow(R.string.limit_cpu, it) }
        ResourceLimits.pinLabel(context, container.cpusetCpus)?.let { FactRow(R.string.limit_pin, it) }
        ResourceLimits.pidsLabel(context, container)?.let { FactRow(R.string.limit_pids, it) }
        if (options.isNotEmpty()) FactRow(R.string.options, options.joinToString(", "))
        ListRule()
        NavRow(stringResource(R.string.edit_container_configuration), onClick = onEdit)
    }
}
