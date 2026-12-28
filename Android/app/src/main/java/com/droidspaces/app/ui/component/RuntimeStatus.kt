package com.droidspaces.app.ui.component

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.droidspaces.app.R
import com.droidspaces.app.ui.util.LoadingIndicator
import com.droidspaces.app.ui.util.LoadingSize
import com.droidspaces.app.util.DroidspacesBackendStatus
import com.droidspaces.app.util.PreferencesManager
import com.droidspaces.app.util.RootStatus
import com.droidspaces.app.util.SystemInfoManager

@Composable
internal fun RuntimeStatus(
    backend: DroidspacesBackendStatus,
    root: RootStatus,
    supported: Boolean,
    running: Int,
    total: Int,
    refresh: Int,
    onCheckRoot: () -> Unit,
    onInstall: () -> Unit,
    onKernelHelp: () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember(context) { PreferencesManager.getInstance(context) }
    val hasRoot = root == RootStatus.Granted
    val installed = backend == DroidspacesBackendStatus.Available || backend == DroidspacesBackendStatus.UpdateAvailable
    val checking = root == RootStatus.Checking || (hasRoot && backend == DroidspacesBackendStatus.Checking)
    val ready = hasRoot && installed && supported
    var expanded by rememberSaveable { mutableStateOf(false) }
    var version by remember { mutableStateOf(prefs.cachedDroidspacesVersion) }
    var mode by remember { mutableStateOf(prefs.cachedBackendMode) }
    LaunchedEffect(backend, hasRoot, refresh) {
        if (hasRoot && installed) {
            version = SystemInfoManager.getDroidspacesVersion(context)
            mode = SystemInfoManager.getBackendMode(context)
        }
    }
    val modeName = when (mode) {
        "DAEMON" -> stringResource(R.string.host_daemon)
        "DIRECT" -> stringResource(R.string.host_direct)
        else -> mode
    }
    val title = stringResource(when {
        root == RootStatus.Checking -> R.string.checking_root
        !hasRoot -> R.string.root_unavailable
        checking -> R.string.backend_checking
        !installed -> R.string.backend_not_available
        !supported -> R.string.kernel_unsupported
        else -> R.string.host_ready
    })
    val summary = when {
        checking -> null
        !hasRoot -> stringResource(R.string.check_root_access)
        !installed -> stringResource(R.string.get_started)
        !supported -> stringResource(R.string.kernel_requirements)
        else -> listOfNotNull(version?.let { stringResource(R.string.host_version, it) }, modeName).joinToString(" · ")
    }
    val colors = MaterialTheme.colorScheme
    // A single tinted surface identifies the host above the unboxed guest list.
    val fill by animateColorAsState(when {
        checking -> colors.surfaceContainer
        ready -> colors.secondaryContainer
        else -> colors.errorContainer
    }, label = "hostStatus")
    val ink = when {
        checking -> colors.onSurface
        ready -> colors.onSecondaryContainer
        else -> colors.onErrorContainer
    }
    val accent = if (ready) colors.primary else colors.onErrorContainer
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, label = "deviceDetails")
    val deviceInfo = stringResource(R.string.device_info)
    val count = stringResource(R.string.host_counts, running, total)
    val config = LocalConfiguration.current
    val inlineCount = config.screenWidthDp >= 360 && config.fontScale <= 1.1f
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Surface(
            onClick = {
                when {
                    !hasRoot -> onCheckRoot()
                    !installed -> onInstall()
                    !supported -> onKernelHelp()
                    else -> expanded = !expanded
                }
            },
            enabled = !checking,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp), color = fill, contentColor = ink
        ) {
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (checking) LoadingIndicator(LoadingSize.Medium)
                else if (!isCompactWidth()) Icon(
                    if (ready) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
                    null, Modifier.size(32.dp), tint = accent
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        if (ready && inlineCount) Text(count, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (!summary.isNullOrBlank()) Text(summary, style = MaterialTheme.typography.bodyMedium)
                    if (ready && !inlineCount) Text(count, style = MaterialTheme.typography.bodyMedium)
                }
                if (ready) Icon(Icons.Outlined.ExpandMore, deviceInfo, Modifier.rotate(rotation))
                else if (!checking) Icon(Icons.Outlined.ChevronRight, null)
            }
        }
        AnimatedVisibility(ready && expanded) {
            Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                DeviceFacts()
                ListRule()
            }
        }
    }
}

@Composable
internal fun DeviceFacts() {
    var selinux by remember { mutableStateOf(SystemInfoManager.cachedSelinuxStatus) }
    LaunchedEffect(Unit) { selinux = SystemInfoManager.refreshSELinuxStatus() }
    FactRow(R.string.kernel, SystemInfoManager.kernelVersion)
    FactRow(R.string.selinux_status, selinux)
    FactRow(R.string.android_version, SystemInfoManager.androidVersion)
    FactRow(R.string.architecture, SystemInfoManager.architecture)
    FactRow(R.string.supported_abis, Build.SUPPORTED_ABIS.joinToString(", "))
}
