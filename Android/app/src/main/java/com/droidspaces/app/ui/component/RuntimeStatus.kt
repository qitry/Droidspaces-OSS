package com.droidspaces.app.ui.component

import android.os.Build
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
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
    val motion = MaterialTheme.motionScheme
    // A single tinted surface identifies the host above the unboxed guest list.
    val fill by animateColorAsState(when {
        checking -> colors.surfaceContainer
        ready -> colors.secondaryContainer
        else -> colors.errorContainer
    }, motion.defaultEffectsSpec(), label = "hostStatus")
    val ink = when {
        checking -> colors.onSurface
        ready -> colors.onSecondaryContainer
        else -> colors.onErrorContainer
    }
    val rotation by animateFloatAsState(
        if (expanded) 180f else 0f, motion.defaultSpatialSpec(), label = "deviceDetails"
    )
    val state = stringResource(if (expanded) R.string.fab_menu_expanded else R.string.fab_menu_collapsed)
    val config = LocalConfiguration.current
    val compact = isCompactWidth() || isShortHeight() || config.fontScale > 1.3f
    val interaction = remember { MutableInteractionSource() }
    val padding = if (compact) 12.dp else 20.dp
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
            interactionSource = interaction,
            enabled = !checking,
            modifier = Modifier.fillMaxWidth().pressFeedback(interaction).semantics {
                if (ready) stateDescription = state
            },
            shape = RoundedCornerShape(20.dp), color = fill, contentColor = ink
        ) {
            Row(
                Modifier.padding(start = padding, end = 12.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(Modifier.weight(1f).padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        StatusChange(title, Modifier.weight(1f, fill = false)) {
                            Text(it, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        }
                        if (ready) Icon(Icons.Outlined.ExpandMore, stringResource(R.string.device_info), Modifier.rotate(rotation))
                        else if (!checking) Icon(Icons.Outlined.ChevronRight, null)
                    }
                    if (ready) StatusChange(stringResource(R.string.host_counts, running, total)) {
                        Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    }
                    if (!summary.isNullOrBlank()) Text(
                        summary, style = if (ready) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                        color = if (ready) ink.copy(alpha = 0.82f) else ink
                    )
                }
                if (checking) LoadingIndicator(LoadingSize.Medium)
                else if (!compact) HostMark(
                    expanded, ready, fill, Modifier.width(if (config.screenWidthDp < 360) 76.dp else 104.dp)
                )
            }
        }
        Reveal(ready && expanded) {
            Column(Modifier.padding(horizontal = 4.dp)) {
                DeviceFacts()
                ListRule()
            }
        }
    }
}

@Composable
internal fun DeviceFacts(modifier: Modifier = Modifier, backend: String? = null, mode: String? = null) {
    var selinux by remember { mutableStateOf(SystemInfoManager.cachedSelinuxStatus) }
    LaunchedEffect(Unit) { selinux = SystemInfoManager.refreshSELinuxStatus() }
    val labelStyle = SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val valueStyle = SpanStyle(fontWeight = FontWeight.Medium)
    val unavailable = stringResource(R.string.not_available)
    // One text block lets a long kernel or ABI list use the rest of the label's line.
    val facts = buildAnnotatedString {
        fun line(label: String, value: String?) {
            if (length > 0) append('\n')
            withStyle(labelStyle) { append(label) }
            append('\u2002')
            withStyle(valueStyle) { append(value ?: unavailable) }
        }
        if (backend != null) line(stringResource(R.string.backend_section), backend)
        if (mode != null) line(stringResource(R.string.host_mode), mode)
        line(stringResource(R.string.kernel), SystemInfoManager.kernelVersion)
        line(stringResource(R.string.selinux_status), selinux)
        line(stringResource(R.string.android_version), SystemInfoManager.androidVersion)
        line(stringResource(R.string.architecture), SystemInfoManager.architecture)
        line(stringResource(R.string.supported_abis), Build.SUPPORTED_ABIS.joinToString(", "))
    }
    SelectionContainer(modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(facts, style = MaterialTheme.typography.bodyMedium)
    }
}
