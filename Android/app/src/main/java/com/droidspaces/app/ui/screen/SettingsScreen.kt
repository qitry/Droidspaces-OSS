package com.droidspaces.app.ui.screen

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.droidspaces.app.BuildConfig
import com.droidspaces.app.R
import com.droidspaces.app.ui.component.BugReportDialog
import com.droidspaces.app.ui.component.DeviceFacts
import com.droidspaces.app.ui.component.DialogCloseButton
import com.droidspaces.app.ui.component.DialogFooterRow
import com.droidspaces.app.ui.component.DsDialog
import com.droidspaces.app.ui.component.FactRow
import com.droidspaces.app.ui.component.GroupDivider
import com.droidspaces.app.ui.component.ListPage
import com.droidspaces.app.ui.component.NavRow
import com.droidspaces.app.ui.component.Reveal
import com.droidspaces.app.ui.component.SettingsGroup
import com.droidspaces.app.ui.component.screenGutter
import com.droidspaces.app.ui.component.SectionHeader
import com.droidspaces.app.ui.component.SwitchItem
import com.droidspaces.app.ui.theme.LocalAppearance
import com.droidspaces.app.ui.viewmodel.AppStateViewModel
import com.droidspaces.app.util.ContributorManager
import com.droidspaces.app.util.DeviceArch
import com.droidspaces.app.util.HostCapabilities
import com.droidspaces.app.util.LocaleHelper
import com.droidspaces.app.util.PreferencesManager
import com.droidspaces.app.util.SymlinkInstaller
import com.droidspaces.app.util.SystemInfoManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    appStateViewModel: AppStateViewModel,
    onBack: () -> Unit,
    onNavigateToInstallation: () -> Unit = {},
    onNavigateToRequirements: () -> Unit = {},
    onNavigateToAutoBootPriority: () -> Unit = {},
    onNavigateToAppearance: () -> Unit = {},
    onNavigateToTerminalAppearance: () -> Unit = {}
) {
    val context = LocalContext.current
    val prefsManager = remember { PreferencesManager.getInstance(context) }
    val isRootAvailable = appStateViewModel.isRootAvailable
    // Boot order is pointless when nothing can boot: no root, or a kernel that
    // failed a MUST HAVE probe. Same dimming as the reinstall row above.
    val caps by HostCapabilities.state.collectAsState()
    val autoBootUsable = isRootAvailable && caps?.requirementsMet != false
    val scope = rememberCoroutineScope()

    // About dialog state
    var showAboutDialog by remember { mutableStateOf(false) }

    // Bug Report dialog state
    var showBugReportDialog by remember { mutableStateOf(false) }

    // Language picker state
    var showLanguageDialog by remember { mutableStateOf(false) }
    var chosenLanguage by remember { mutableStateOf<String?>(null) }
    var currentAppLocale by remember { mutableStateOf(LocaleHelper.getCurrentAppLocale(context)) }

    // Daemon mode + symlink state, collected reactively from prefs
    // (replaces a hand-rolled SharedPreferences change listener).
    val isDaemonModeEnabled by prefsManager.daemonModeFlow
        .collectAsStateWithLifecycle(initialValue = prefsManager.isDaemonModeEnabled)
    val isSymlinkEnabled by prefsManager.symlinkEnabledFlow
        .collectAsStateWithLifecycle(initialValue = prefsManager.isSymlinkEnabled)
    val treatAs64Bit by prefsManager.treatAs64BitFlow
        .collectAsStateWithLifecycle(initialValue = prefsManager.treatAs64Bit)

    // Listen for locale changes and sync daemon mode from disk
    LaunchedEffect(Unit) {
        currentAppLocale = LocaleHelper.getCurrentAppLocale(context)
        withContext(Dispatchers.IO) {
            prefsManager.syncDaemonModeFromDisk()
            prefsManager.syncSymlinkFromDisk()
        }
    }

    val language = remember(currentAppLocale) {
        val code = LocaleHelper.getCurrentLanguageCode()
        LocaleHelper.getAvailableLanguages(context).find { it.code == code && code != "system" }?.nativeName
            ?: context.getString(R.string.system_default)
    }
    var checkUpdates by remember { mutableStateOf(prefsManager.checkAppUpdates) }
    val scroll = rememberScrollState()
    ListPage(stringResource(R.string.settings), onBack, scroll.canScrollBackward) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(bottom = 24.dp)) {
            PreferencesLinks(language, onNavigateToAppearance, onNavigateToTerminalAppearance) {
                showLanguageDialog = true
            }
            SettingsHeading(R.string.backend_section)
            Disclosure(R.string.device_info, Icons.Outlined.Smartphone) {
                val available = appStateViewModel.isBackendAvailable
                var version by remember { mutableStateOf(prefsManager.cachedDroidspacesVersion) }
                var mode by remember { mutableStateOf(prefsManager.cachedBackendMode) }
                LaunchedEffect(available) {
                    if (available) {
                        version = SystemInfoManager.getDroidspacesVersion(context)
                        mode = SystemInfoManager.getBackendMode(context)
                    }
                }
                Column(Modifier.padding(horizontal = 16.dp)) {
                    FactRow(R.string.backend_section, if (available) version else stringResource(R.string.backend_not_available))
                    if (available) FactRow(R.string.host_mode, mode)
                    DeviceFacts()
                }
            }
            NavRow(stringResource(R.string.requirements), onNavigateToRequirements, icon = Icons.Outlined.FactCheck)
            NavRow(stringResource(R.string.auto_boot_priority), onNavigateToAutoBootPriority,
                icon = Icons.Outlined.Reorder, enabled = autoBootUsable)
            SwitchItem(
                title = stringResource(R.string.daemon_mode), checked = isDaemonModeEnabled, enabled = isRootAvailable,
                icon = Icons.Outlined.Dns, summary = stringResource(R.string.daemon_mode_description)
            ) { checked -> scope.launch { prefsManager.setDaemonModeEnabled(checked) } }
            NavRow(stringResource(R.string.reinstall_backend), onNavigateToInstallation,
                icon = Icons.Outlined.SystemUpdate, enabled = isRootAvailable)
            Disclosure(R.string.symlink_integration, Icons.Outlined.Link) {
                Text(
                    stringResource(R.string.symlink_integration_description), Modifier.padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                SwitchItem(
                    title = stringResource(R.string.symlink_integration), checked = isSymlinkEnabled,
                    enabled = appStateViewModel.isBackendAvailable
                ) { checked ->
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            if (checked) SymlinkInstaller.enable() else SymlinkInstaller.disable()
                        }
                        if (ok) prefsManager.isSymlinkEnabled = checked
                    }
                }
            }
            if (DeviceArch.is32Bit()) {
                SettingsHeading(R.string.experimental_section)
                SwitchItem(
                    title = stringResource(R.string.treat_as_64bit), checked = treatAs64Bit, enabled = isRootAvailable,
                    summary = stringResource(R.string.treat_as_64bit_description)
                ) {
                    prefsManager.treatAs64Bit = it
                    appStateViewModel.checkBackendStatus(force = true)
                }
            }
            SettingsHeading(R.string.about_section)
            SwitchItem(
                title = stringResource(R.string.check_app_updates), checked = checkUpdates,
                icon = Icons.Outlined.Update, summary = stringResource(R.string.check_app_updates_description)
            ) {
                checkUpdates = it
                prefsManager.checkAppUpdates = it
                appStateViewModel.checkAppUpdate()
            }
            NavRow(stringResource(R.string.help_card_title), icon = Icons.Outlined.HelpOutline, onClick = {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(context.getString(R.string.help_card_url)))) }
            })
            NavRow(stringResource(R.string.generate_bug_report), onClick = { showBugReportDialog = true },
                icon = Icons.Outlined.BugReport, enabled = isRootAvailable, chevron = false)
            NavRow(stringResource(R.string.about_droidspaces), onClick = { showAboutDialog = true },
                icon = Icons.Outlined.Info, value = getAppVersion(context), chevron = false)
        }
    }

    // About Dialog
    if (showAboutDialog) {
        AboutDialog(onDismiss = { showAboutDialog = false })
    }

    // Bug Report Dialog
    if (showBugReportDialog) {
        BugReportDialog(onDismiss = { showBugReportDialog = false })
    }

    // Language Picker Dialog
    if (showLanguageDialog) {
        LanguagePickerDialog(
            onDismiss = { showLanguageDialog = false },
            onLanguageSelected = { chosenLanguage = it }
        )
    }
    // Not from the OK button: below Android 13 the change recreates the activity at once. On Android
    // 12 a dialog removed during that relaunch stays on screen for 2 s and keeps the window manager's
    // focus, so the next Back is an ANR. An effect runs after the frame that removed the dialog.
    LaunchedEffect(chosenLanguage) {
        chosenLanguage?.let { LocaleHelper.changeLanguage(it) }
    }
}

@Composable
private fun PreferencesLinks(language: String, appearance: () -> Unit, terminal: () -> Unit, languages: () -> Unit) {
    val theme = LocalAppearance.current
    SettingsGroup(Modifier.padding(vertical = 8.dp)) {
        NavRow(
            stringResource(R.string.appearance_section), appearance, icon = Icons.Outlined.Palette,
            value = when {
                theme.useDynamicColor -> stringResource(R.string.theme_wallpaper)
                theme.customHue != null -> stringResource(R.string.theme_custom)
                else -> theme.themePalette.displayName
            }
        )
        GroupDivider()
        NavRow(stringResource(R.string.terminal), terminal, icon = Icons.Outlined.Terminal)
        GroupDivider()
        NavRow(stringResource(R.string.language), languages, icon = Icons.Outlined.Language, value = language, chevron = false)
    }
}

@Composable
internal fun SettingsHeading(label: Int) {
    SectionHeader(stringResource(label), Modifier.padding(start = screenGutter(), top = 20.dp, bottom = 4.dp))
}

@Composable
private fun Disclosure(label: Int, icon: ImageVector, content: @Composable ColumnScope.() -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val angle by animateFloatAsState(if (expanded) 180f else 0f, MaterialTheme.motionScheme.defaultSpatialSpec(), label = "disclosure")
    val state = stringResource(if (expanded) R.string.fab_menu_expanded else R.string.fab_menu_collapsed)
    Row(
        Modifier.fillMaxWidth().semantics { stateDescription = state }.clickable(role = Role.Button) { expanded = !expanded }
            .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, Modifier.padding(end = 16.dp))
        Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Icon(Icons.Default.ExpandMore, null, Modifier.rotate(angle))
    }
    Reveal(expanded) {
        // AnimatedVisibility stacks its children. Measure the full warning before placing the switch.
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
private fun AboutDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current

    // Deviates from the full-width dismiss rule: About is an info page, not a
    // decision, so it closes from the header like the terminal log viewer,
    // pinned above the scrolling body. scrollableContent = false because the
    // header must not scroll away with it.
    DsDialog(
        onDismiss = onDismiss,
        modifier = Modifier.fillMaxHeight(0.85f),
        scrollableContent = false
    ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = context.getString(R.string.app_name),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                DialogCloseButton(onClick = onDismiss)
            }

            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
            Text(
                text = context.getString(R.string.about_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            SectionHeader(text = context.getString(R.string.developers))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
            ) {
                Column {
                    LinkRow("https://github.com/ravindu644", context.getString(R.string.developer_ravindu644), context.getString(R.string.developer_ravindu644_role)) {
                        Icon(Icons.Default.Person, contentDescription = null, modifier = Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    GroupDivider()
                    LinkRow("https://t.me/Droidspaces", context.getString(R.string.telegram_channel)) {
                        Icon(painterResource(R.drawable.ic_telegram), contentDescription = null, modifier = Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                    GroupDivider()
                    LinkRow("https://github.com/ravindu644/Droidspaces-OSS", context.getString(R.string.source_code)) {
                        Icon(Icons.Default.Code, contentDescription = null, modifier = Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }

            SectionHeader(text = context.getString(R.string.contributors))
            val contributors = remember { ContributorManager.load(context) }
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
            ) {
                Column {
                    contributors.forEachIndexed { index, contributor ->
                        if (index > 0) GroupDivider()
                        val avatar = remember(contributor.avatarB64) {
                            if (contributor.avatarB64.isNotEmpty()) runCatching {
                                val bytes = Base64.decode(contributor.avatarB64, Base64.DEFAULT)
                                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                            }.getOrNull() else null
                        }
                        LinkRow(
                            contributor.githubUrl,
                            contributor.login,
                            context.resources.getQuantityString(R.plurals.commit_count, contributor.commits, contributor.commits)
                        ) {
                            if (avatar != null) Image(avatar, contentDescription = null, modifier = Modifier.size(28.dp).clip(CircleShape))
                            else Icon(Icons.Default.Person, contentDescription = null, modifier = Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

/** A row that opens [url]: a leading icon or avatar, a title, an optional second line, the open-in-new mark. */
@Composable
private fun LinkRow(url: String, title: String, subtitle: String? = null, leading: @Composable () -> Unit) {
    val context = LocalContext.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            // No browser at all on a locked-down profile: the tap does nothing rather than crash.
            .clickable { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        leading()
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(
            Icons.AutoMirrored.Filled.OpenInNew,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
        )
    }
}

private fun getAppVersion(context: Context): String {
    return try {
        val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
        context.getString(
            R.string.version_with_rev,
            packageInfo.versionName ?: context.getString(R.string.unknown),
            BuildConfig.GIT_REV
        )
    } catch (e: PackageManager.NameNotFoundException) {
        context.getString(R.string.unknown)
    }
}

/**
 * Language Picker Dialog - Modern implementation using AppCompatDelegate.setApplicationLocales()
 * Works on ALL Android versions (API 24+) and ALL devices including Samsung One UI 8+
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LanguagePickerDialog(
    onDismiss: () -> Unit,
    onLanguageSelected: (String) -> Unit
) {
    val context = LocalContext.current
    val availableLanguages = remember { LocaleHelper.getAvailableLanguages(context) }
    val allOptions = remember(availableLanguages) {
        buildList {
            add("system" to context.getString(R.string.system_default))
            availableLanguages.forEach { language -> add(language.code to language.nativeName) }
        }
    }
    val currentLanguage = remember { LocaleHelper.getCurrentLanguageCode() }
    var selectedIndex by remember {
        mutableIntStateOf(allOptions.indexOfFirst { (code, _) -> code == currentLanguage }.takeIf { it >= 0 } ?: 0)
    }

    DsDialog(
        onDismiss = onDismiss,
        modifier = Modifier.heightIn(max = 560.dp),
        footer = {
            DialogFooterRow(
                dismissLabel = context.getString(R.string.cancel),
                confirmLabel = context.getString(R.string.ok),
                onDismiss = onDismiss,
                onConfirm = {
                    if (selectedIndex >= 0 && selectedIndex < allOptions.size) {
                        onLanguageSelected(allOptions[selectedIndex].first)
                    }
                    onDismiss()
                }
            )
        }
    ) {
        Text(
            text = context.getString(R.string.language),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            allOptions.forEachIndexed { index, (_, displayName) ->
                val isSelected = selectedIndex == index
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { selectedIndex = index },
                    color = if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.08f) else Color.Transparent,
                    shape = RoundedCornerShape(16.dp),
                    tonalElevation = 0.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = isSelected,
                            onClick = { selectedIndex = index },
                            colors = RadioButtonDefaults.colors(
                                selectedColor = MaterialTheme.colorScheme.primary,
                                unselectedColor = MaterialTheme.colorScheme.outline
                            )
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = displayName,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    
    }
    }
