package com.droidspaces.app.ui.screen

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.droidspaces.app.R
import com.droidspaces.app.ui.component.ContainerUsersCard
import com.droidspaces.app.ui.viewmodel.ContainerViewModel
import com.droidspaces.app.ui.viewmodel.SystemStatsViewModel
import com.droidspaces.app.util.*
import kotlinx.coroutines.delay
import ui.feice.mochi.basic.MochiProgressBar
import ui.feice.mochi.basic.Text
import ui.feice.mochi.effect.overscroll.ProvideMochiOverscroll
import ui.feice.mochi.list.*
import ui.feice.mochi.navigation.MochiBackButton
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import ui.feice.mochi.theme.MochiTheme

enum class InitSystem { SYSTEMD, PROCD, OPENRC, RUNIT }

@Composable
fun ContainerDetailsScreen(
    container: ContainerInfo,
    containerViewModel: ContainerViewModel,
    onEdit: (String) -> Unit,
    onNavigateBack: () -> Unit,
    onNavigateToServices: (InitSystem) -> Unit,
    onNavigateToTerminal: () -> Unit
) {
    val context = LocalContext.current
    val stats: SystemStatsViewModel = viewModel()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val name = container.name
    val running = container.isRunning
    val info = if (running) stats.containerUsageMap[name] else null
    val cached = remember(name, running) { ContainerOSInfoManager.getCachedOSInfo(name, context) }
    val distro = info?.prettyName ?: cached?.prettyName ?: cached?.name
    var users by remember(name, running) { mutableStateOf(ContainerUsersManager.getCachedUsers(name)) }
    var init by remember(name, container.pid) { mutableStateOf<InitSystem?>(null) }
    var checking by remember(name, container.pid) { mutableStateOf(true) }

    LaunchedEffect(lifecycle, container) {
        if (running) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            stats.monitorContainers(listOf(container), onStopped = containerViewModel::refresh)
        }
    }
    LaunchedEffect(name, running, container.pid) {
        if (!running) return@LaunchedEffect
        val probe = ContainerUsersManager.probe(name)
        users = probe?.second ?: users.orEmpty()
        init = InitSystem.entries.firstOrNull { it.name.equals(probe?.first, ignoreCase = true) }
        checking = false
    }
    ContainerActionHost(containerViewModel, onEdit) { controls ->
        ProvideMochiOverscroll {
            MochiLazyCompactTitleScaffold(
                title = name,
                navigationIcon = { MochiBackButton(onClick = onNavigateBack) },
                actions = { ContainerMenu(container, info, controls) },
                onRefresh = { containerViewModel.refresh() }
            ) {
                mochiListSection("identity") {
                    row {
                        MochiListRow(
                            title = stringResource(if (running) R.string.running else R.string.status_stopped),
                            subtitle = distro,
                            trailing = { ContainerButton(container, controls, onNavigateToTerminal) }
                        )
                    }
                    row {
                        DetailValue(R.string.hostname, info?.hostname ?: container.hostname.ifBlank { name })
                    }
                    if (running) {
                        info?.ipAddress?.takeIf { it.isNotBlank() }?.let { ip -> row { DetailValue(R.string.ip_address, ip) } }
                        info?.uptime?.let { uptime -> row { DetailValue(R.string.uptime, uptime) } }
                    }
                }
                if (running) {
                    mochiListSection("resources") {
                        row {
                            DetailValue(R.string.cpu_usage_label, info?.cpuUsage?.let { stringResource(R.string.cpu_percent_label, it) })
                        }
                        row { DetailValue(R.string.ram_usage_label, info?.ramLabel(context)) }
                        if (container.useSparseImage) row { DiskUsageRow(container) }
                    }
                    val system = init
                    mochiListSection("services") {
                        row {
                            MochiListRow(
                                title = stringResource(when (system) {
                                    InitSystem.SYSTEMD -> R.string.systemd
                                    InitSystem.PROCD -> R.string.openwrt
                                    InitSystem.OPENRC -> R.string.openrc
                                    InitSystem.RUNIT -> R.string.runit
                                    null -> R.string.init_system
                                }),
                                value = when {
                                    checking -> null
                                    system != null -> stringResource(R.string.manage)
                                    else -> stringResource(R.string.not_available)
                                },
                                loading = checking,
                                enabled = system != null,
                                chevron = system != null,
                                onClick = { if (system != null) onNavigateToServices(system) }
                            )
                        }
                    }
                    item("users") {
                        ContainerUsersCard(
                            containerName = name, users = users,
                            onRefresh = { users = ContainerUsersManager.getUsers(name, useCache = false) },
                            snackbarHostState = controls.snackbar
                        )
                    }
                }
                item("configuration") { ContainerConfiguration(container) { onEdit(name) } }
            }
        }
    }
}

@Composable
private fun DetailValue(label: Int, value: String?) {
    // Mochi's inline value is single-line. A long address must remain readable and selectable.
    val display = value ?: stringResource(R.string.not_available)
    if (display.length > 18 || com.droidspaces.app.ui.component.isCompactWidth()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(stringResource(label), style = MochiTheme.textStyles.subhead, color = MochiTheme.colorScheme.onSurfaceVariant)
            androidx.compose.foundation.text.selection.SelectionContainer { Text(display) }
        }
    } else {
        MochiListRow(stringResource(label), value = display)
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
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.disk_usage))
        Text(
            if (disk == null) stringResource(if (loading) R.string.disk_usage_calculating else R.string.not_available)
            else stringResource(
                R.string.disk_usage_used_of_total,
                ResourceLimits.formatUsage(context, disk.usedBytes / 1024),
                ResourceLimits.formatUsage(context, disk.totalBytes / 1024)
            ),
            style = MochiTheme.textStyles.subhead, color = MochiTheme.colorScheme.onSurfaceVariant
        )
        if (disk != null && disk.totalBytes > 0) {
            MochiProgressBar(progress = (disk.usedBytes.toFloat() / disk.totalBytes).coerceIn(0f, 1f), modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun ContainerConfiguration(container: ContainerInfo, onEdit: () -> Unit) {
    val context = LocalContext.current
    val netModeLabel = stringResource(when (container.netMode) {
        "nat" -> R.string.network_mode_nat_short
        "none" -> R.string.network_mode_none_short
        "gateway" -> R.string.network_mode_gateway_short
        "macvlan" -> R.string.network_mode_macvlan_short
        else -> R.string.network_mode_host_short
    })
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
    MochiListSection(header = stringResource(R.string.configuration_title)) {
        DetailValue(R.string.network_mode, netModeLabel)
        if (container.useSparseImage) container.sparseImageSizeGB?.let { DetailValue(R.string.image_size, stringResource(R.string.gb_size, it)) }
        ResourceLimits.memoryLabel(context, container)?.let { DetailValue(R.string.limit_memory, it) }
        ResourceLimits.cpuLabel(context, container)?.let { DetailValue(R.string.limit_cpu, it) }
        ResourceLimits.pinLabel(context, container.cpusetCpus)?.let { DetailValue(R.string.limit_pin, it) }
        ResourceLimits.pidsLabel(context, container)?.let { DetailValue(R.string.limit_pids, it) }
        if (options.isNotEmpty()) DetailValue(R.string.options, options.joinToString(", "))
        MochiListRow(stringResource(R.string.edit_container_configuration), onClick = onEdit, chevron = true)
    }
}
