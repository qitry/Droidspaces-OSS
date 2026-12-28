package com.droidspaces.app.ui.screen

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.res.Configuration
import android.os.IBinder
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardHide
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.droidspaces.app.ui.component.DsDialog
import com.droidspaces.app.service.TerminalSessionService
import com.droidspaces.app.ui.component.DialogFooterRow
import com.droidspaces.app.ui.terminal.TerminalBackEnd
import com.droidspaces.app.ui.terminal.TerminalScreenState
import com.droidspaces.app.ui.terminal.virtualkeys.VirtualKeysConstants
import com.droidspaces.app.ui.terminal.virtualkeys.VirtualKeysInfo
import com.droidspaces.app.ui.terminal.virtualkeys.VirtualKeysListener
import com.droidspaces.app.ui.terminal.virtualkeys.VirtualKeysView
import android.graphics.Typeface
import com.droidspaces.app.util.AnimationUtils
import com.droidspaces.app.util.ContainerOSInfoManager
import com.droidspaces.app.util.ContainerUsersManager
import com.droidspaces.app.util.FontInfo
import com.droidspaces.app.util.PreferencesManager
import java.io.File
import com.droidspaces.app.ui.util.FullScreenLoading
import com.droidspaces.app.ui.util.LoadingSize
import com.termux.terminal.TerminalSession
import com.termux.view.TerminalView
import java.lang.ref.WeakReference
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.platform.LocalDensity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.content.res.ResourcesCompat
import com.droidspaces.app.R
import com.droidspaces.app.ui.component.DsRadioRow

private data class TerminalTab(
    val id: String,
    val user: String,
    val label: String,
) {
    fun sessionLabel(): String = TerminalSessionService.globalSessionList[id]?.let { "${it.number}.  $label" } ?: label
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ContainerTerminalScreen(
    containerName: String,
    onNavigateBack: () -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val terminalDarkTheme = remember { PreferencesManager.getInstance(context).terminalDarkTheme }
    // Read once at entry like the theme above; re-enter to apply
    val confirmTabClose = remember { PreferencesManager.getInstance(context).terminalConfirmClose }

    // The TerminalView raises the IME itself, so Compose's keyboard controller has no
    // session to hide and leaves it up over the screen we return to. Ask the window.
    val hideKeyboard = {
        activity?.window?.let {
            WindowCompat.getInsetsController(it, it.decorView).hide(WindowInsetsCompat.Type.ime())
        }
    }
    val showKeyboard = {
        TerminalScreenState.terminalView.get()?.let { terminalView ->
            terminalView.requestFocus()
            val imm = context.getSystemService(InputMethodManager::class.java)
            imm?.showSoftInput(terminalView, InputMethodManager.SHOW_IMPLICIT)
        }
    }
    var binder by remember { mutableStateOf<TerminalSessionService.SessionBinder?>(null) }

    DisposableEffect(Unit) {
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                binder = service as? TerminalSessionService.SessionBinder
            }
            override fun onServiceDisconnected(name: ComponentName?) { binder = null }
        }
        context.bindService(Intent(context, TerminalSessionService::class.java), conn, Context.BIND_AUTO_CREATE)
        onDispose {
            // Detach the UI client from any backgrounded sessions before unbinding so
            // the service doesn't retain this Activity/TerminalView. The
            // screen re-attaches its own client on re-entry.
            binder?.detachAllClients()
            context.unbindService(conn)
        }
    }

    val scope = rememberCoroutineScope()
    var availableUsers by remember { mutableStateOf(listOf("root")) }
    var pickJob by remember { mutableStateOf<Job?>(null) }
    // Read inside snapshotFlow only, so the IME animation does not recompose the screen
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    val tabs = remember { mutableStateListOf<TerminalTab>() }
    var activeTabId by remember { mutableStateOf("") }
    var showUserPicker by remember { mutableStateOf(false) }
    var showSessions by remember { mutableStateOf(false) }
    var tabPendingClose by remember { mutableStateOf<TerminalTab?>(null) }

    // Resolve hostname reactively; picker is shown only after binder+hostname are both ready
    var hostname by remember(containerName) {
        mutableStateOf(
            ContainerOSInfoManager.getCachedOSInfo(containerName, context)?.hostname
                ?: containerName.take(12)
        )
    }
    var hostnameReady by remember { mutableStateOf(hostname != containerName.take(12)) }
    LaunchedEffect(containerName) {
        val resolved = ContainerOSInfoManager.getCachedOSInfo(containerName, context)?.hostname
            ?: ContainerOSInfoManager.fetchAll(context)?.get(containerName)?.hostname
        if (resolved != null) hostname = resolved
        hostnameReady = true
    }

    // Sync UI tabs with background service reality.
    // If sessions are killed externally (e.g. Notification Exit), remove them here.
    LaunchedEffect(TerminalSessionService.globalSessionList.size) {
        val currentGlobalIds = TerminalSessionService.globalSessionList.keys
        val toRemove = tabs.filter { it.id !in currentGlobalIds }
        if (toRemove.isNotEmpty()) {
            val wasActiveRemoved = activeTabId in toRemove.map { it.id }
            tabs.removeAll(toRemove)
            tabPendingClose?.let { if (it in toRemove) tabPendingClose = null }
            if (tabs.isEmpty()) {
                hideKeyboard()
                onNavigateBack()
            } else if (wasActiveRemoved) {
                activeTabId = tabs.last().id
            }
        }
    }

    fun addTab(user: String) {
        TerminalSessionService.start(context)
        val id = UUID.randomUUID().toString()
        val newTab = TerminalTab(id = id, user = user, label = "$user@$hostname")
        tabs.add(newTab)
        activeTabId = id
    }

    // A dialog opened while the IME is closing jumps between two window sizes.
    suspend fun hideKeyboardForDialog() {
        if (ime.getBottom(density) > 0) {
            hideKeyboard()
            withTimeoutOrNull(1000) { snapshotFlow { ime.getBottom(density) }.first { it == 0 } }
        }
    }

    // Users change from inside the container (adduser in another tab), so ask every time
    // instead of trusting the cache. A picker with root as its only row is skipped.
    // The fetch belongs to the screen, not the effect, so an effect restart neither cancels
    // it nor starts a second one.
    fun pickUserOrOpenRoot() {
        if (pickJob?.isActive == true) return
        pickJob = scope.launch {
            val users = ContainerUsersManager.getUsers(containerName, useCache = false)
            availableUsers = listOf("root") + users
            if (users.isEmpty()) {
                addTab("root")
                return@launch
            }
            hideKeyboardForDialog()
            showUserPicker = true
        }
    }

    LaunchedEffect(binder, hostnameReady) {
        binder ?: return@LaunchedEffect
        if (!hostnameReady) return@LaunchedEffect
        if (tabs.isNotEmpty()) return@LaunchedEffect
        val existing = TerminalSessionService.globalSessionList
            .entries.filter { it.value.containerName == containerName }
            .sortedBy { it.value.number }
        if (existing.isNotEmpty()) {
            existing.forEach { (id, info) ->
                tabs.add(TerminalTab(id = id, user = info.user, label = "${info.user}@$hostname"))
            }
            activeTabId = existing.last().key
        } else {
            pickUserOrOpenRoot()
        }
    }

    fun closeTab(tab: TerminalTab) {
        val index = tabs.indexOf(tab)
        if (index < 0) return
        binder?.terminateSession(tab.id)
        tabs.removeAt(index)
        if (tabs.isEmpty()) {
            showSessions = false
            hideKeyboard()
            onNavigateBack()
        } else if (activeTabId == tab.id) {
            activeTabId = tabs[index.coerceAtMost(tabs.lastIndex)].id
        }
    }

    val exitScreen = {
        hideKeyboard()
        onNavigateBack()
    }

    // Physical back leaves sessions alive in the service.
    BackHandler { exitScreen() }

    if (showSessions && tabs.isNotEmpty() && binder != null) {
        SessionListDialog(
            tabs = tabs,
            activeTabId = activeTabId,
            onSelect = { tab ->
                activeTabId = tab.id
                showSessions = false
            },
            onNew = {
                showSessions = false
                pickUserOrOpenRoot()
            },
            onClose = { tab ->
                if (confirmTabClose) tabPendingClose = tab else closeTab(tab)
            },
            onDismiss = { showSessions = false },
        )
    }

    tabPendingClose?.let { tab ->
        DsDialog(
            onDismiss = { tabPendingClose = null },
            footer = {
                DialogFooterRow(
                    dismissLabel = context.getString(R.string.cancel),
                    confirmLabel = context.getString(R.string.close),
                    destructive = true,
                    onDismiss = { tabPendingClose = null },
                    onConfirm = {
                        closeTab(tab)
                        tabPendingClose = null
                    },
                )
            }
        ) {
            Text(
                text = context.getString(R.string.terminal_close_tab_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = context.getString(R.string.terminal_close_tab_message, tab.sessionLabel()),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    if (showUserPicker) {
        UserPickerDialog(
            users = availableUsers,
            // A user deleted since it was last opened falls back to root
            initialUser = PreferencesManager.getInstance(context).getLastTerminalUser(containerName)
                ?.takeIf { it in availableUsers } ?: "root",
            onConfirm = { user ->
                showUserPicker = false
                PreferencesManager.getInstance(context).setLastTerminalUser(containerName, user)
                addTab(user)
            },
            onDismiss = {
                showUserPicker = false
                if (tabs.isEmpty()) exitScreen()
            }
        )
    }

    Scaffold(
        topBar = {
            val imeVisible = WindowInsets.isImeVisible
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 0.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(
                            WindowInsets.safeDrawing.only(
                                WindowInsetsSides.Top + WindowInsetsSides.Horizontal
                            )
                        )
                        .height(40.dp)
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CompactHeaderButton(onClick = { exitScreen() }) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = context.getString(R.string.back),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Text(
                        containerName,
                        modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    CompactHeaderButton(
                        onClick = { if (imeVisible) hideKeyboard() else showKeyboard() },
                        enabled = binder != null && tabs.isNotEmpty()
                    ) {
                        Icon(
                            imageVector = if (imeVisible) Icons.Default.KeyboardHide
                                          else Icons.Default.Keyboard,
                            contentDescription = context.getString(R.string.terminal_toggle_keyboard),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    CompactHeaderButton(
                        onClick = {
                            if (pickJob?.isActive != true) pickJob = scope.launch {
                                hideKeyboardForDialog()
                                showSessions = true
                            }
                        },
                        enabled = binder != null && tabs.isNotEmpty()
                    ) {
                        Icon(
                            Icons.Default.Menu,
                            contentDescription = context.getString(R.string.terminal_sessions),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = paddingValues.calculateTopPadding())
                .background(if (terminalDarkTheme) Color.Black else MaterialTheme.colorScheme.surface)
        ) {
            if (binder == null || tabs.isEmpty()) {
                FullScreenLoading(size = LoadingSize.Medium)
            } else {
                tabs.forEach { tab ->
                    key(tab.id) {
                        TerminalTabView(
                            tab = tab,
                            binder = binder!!,
                            containerName = containerName,
                            isVisible = tab.id == activeTabId,
                            activity = activity,
                            onSessionFinished = { closeTab(tab) },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionListDialog(
    tabs: List<TerminalTab>,
    activeTabId: String,
    onSelect: (TerminalTab) -> Unit,
    onNew: () -> Unit,
    onClose: (TerminalTab) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var managing by remember { mutableStateOf(false) }
    val list = rememberLazyListState(tabs.indexOfFirst { it.id == activeTabId }.coerceAtLeast(0))
    DsDialog(
        onDismiss = onDismiss,
        scrollableContent = false,
        footer = {
            DialogFooterRow(
                dismissLabel = context.getString(if (managing) R.string.done else R.string.manage),
                confirmLabel = context.getString(R.string.terminal_new_session),
                onDismiss = { managing = !managing },
                onConfirm = onNew,
            )
        }
    ) {
        Text(
            text = context.getString(R.string.terminal_sessions),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false).selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(tabs, key = { it.id }) { tab ->
                val label = tab.sessionLabel()
                DsRadioRow(
                    label = label,
                    selected = tab.id == activeTabId,
                    onClick = { onSelect(tab) },
                    delete = if (managing) {
                        context.getString(R.string.terminal_close_session, label) to { onClose(tab) }
                    } else null,
                )
            }
        }
    }
}

@Composable
private fun TerminalTabView(
    tab: TerminalTab,
    binder: TerminalSessionService.SessionBinder,
    containerName: String,
    isVisible: Boolean,
    activity: Activity?,
    onSessionFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefsManager = remember { PreferencesManager.getInstance(context) }
    val fontSizePx = TerminalSessionService.globalSessionList[tab.id]?.fontSizePx ?: prefsManager.terminalFontSizePx
    // Read once at entry, re-enter to apply, same contract as terminalDarkTheme below.
    // A missing or corrupt custom font falls back to bundled JetBrains Mono, and a
    // null bundled font falls back to the system default.
    val terminalTypeface = remember {
        prefsManager.terminalFontFile
            .takeIf { it.isNotEmpty() }
            ?.let { File(FontInfo.fontsDir(context), it) }
            ?.takeIf { it.isFile }
            ?.let { runCatching { Typeface.createFromFile(it) }.getOrNull() }
            ?: ResourcesCompat.getFont(context, R.font.jetbrains_mono)
    }

    // Terminal-only dark mode: renders the terminal page dark even when the rest
    // of the app follows the light theme. Read once at entry; re-enter to apply.
    val terminalDarkTheme = remember { prefsManager.terminalDarkTheme }
    val extraKeysHeight =
        if (LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE) 56.dp
        else 64.dp
    // Termux TerminalColors indices: 256 = default foreground, 257 = background,
    // 258 = cursor. Dark mode uses the classic termux white-on-black scheme:
    // pure white foreground on pure black background.
    val terminalForeground = if (terminalDarkTheme) Color.White.toArgb() else MaterialTheme.colorScheme.onSurface.toArgb()
    val terminalBackground = if (terminalDarkTheme) Color.Black.toArgb() else MaterialTheme.colorScheme.surface.toArgb()
    // Stays a literal: the keys sit against the terminal's own black, so they have to
    // read dark even when the app itself is in the light theme.
    val virtualKeysBackground = if (terminalDarkTheme) Color(0xFF1A1A1E) else MaterialTheme.colorScheme.surfaceContainerHighest

    AnimatedVisibility(
        visible = isVisible,
        enter = fadeIn(animationSpec = AnimationUtils.fastSpec()),
        exit = fadeOut(animationSpec = AnimationUtils.fastSpec()),
        modifier = modifier
    ) {
        Column(modifier = Modifier.fillMaxSize()) {

            // The button rides inside the terminal's own Box, which is what keeps
            // it clear of the virtual keys row without hardcoding its height.
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                AndroidView(
                    factory = { ctx ->
                        TerminalView(ctx, null).apply {
                            TerminalScreenState.terminalView = WeakReference(this)
                            setFont(fontSizePx, terminalTypeface)
                            keepScreenOn = true
                            isFocusableInTouchMode = true

                            if (activity != null) {
                                val client = TerminalBackEnd(
                                    terminal = this,
                                    activity = activity,
                                    sessionId = tab.id,
                                    initialFontSizePx = fontSizePx,
                                    onSessionFinished = onSessionFinished,
                                    onFontSizeChanged = { newSize ->
                                        TerminalSessionService.globalSessionList[tab.id]?.let { info ->
                                            TerminalSessionService.globalSessionList[tab.id] = info.copy(fontSizePx = newSize)
                                        }
                                    },
                                )
                                val session: TerminalSession =
                                    binder.getSession(tab.id) ?: binder.createSession(
                                        containerName = containerName,
                                        client = client,
                                        containerUser = tab.user,
                                        sessionId = tab.id,
                                    )
                                session.updateTerminalSessionClient(client)
                                setTerminalViewClient(client)
                                attachSession(session)
                            }

                            post {
                                requestFocus()
                                (mClient as? TerminalBackEnd)?.activate12KeyInputMethodIfNeeded()
                                mEmulator?.mColors?.mCurrentColors?.apply {
                                    set(256, terminalForeground)
                                    set(258, terminalForeground)
                                    set(257, terminalBackground)
                                }
                                invalidate()
                            }
                        }
                    },
                    update = { tv ->
                        if (isVisible) {
                            tv.setFont(fontSizePx, terminalTypeface)
                            TerminalScreenState.terminalView = WeakReference(tv)
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }

            AndroidView(
                factory = { ctx ->
                    VirtualKeysView(ctx, null).apply {
                        TerminalScreenState.virtualKeysView = WeakReference(this)
                        binder.getSession(tab.id)?.let { virtualKeysViewClient = VirtualKeysListener(it) }
                        buttonTextColor = terminalForeground
                        try {
                            val aliases = VirtualKeysConstants.CONTROL_CHARS_ALIASES
                            val display = VirtualKeysConstants.EXTRA_KEY_DISPLAY_MAPS.DEFAULT_CHAR_DISPLAY
                            reload(VirtualKeysInfo(VIRTUAL_KEYS_LAYOUT, display, aliases))
                            setAlternateKeysInfo(
                                VirtualKeysInfo(VIRTUAL_KEYS_LAYOUT_SECONDARY, display, aliases)
                            )
                        } catch (e: Exception) {
                            e.printStackTrace()
                        }
                    }
                },
                update = { vkv ->
                    if (isVisible) {
                        TerminalScreenState.virtualKeysView = WeakReference(vkv)
                        vkv.buttonTextColor = terminalForeground
                        binder.getSession(tab.id)?.let { vkv.virtualKeysViewClient = VirtualKeysListener(it) }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .background(virtualKeysBackground)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                    .height(extraKeysHeight)
            )
        }
    }
}

@Composable
private fun CompactHeaderButton(
    onClick: () -> Unit,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

@Composable
private fun UserPickerDialog(
    users: List<String>,
    initialUser: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var selected by remember { mutableStateOf(initialUser) }

    DsDialog(
        onDismiss = onDismiss,
        modifier = Modifier.heightIn(max = 460.dp),
        footer = {
            DialogFooterRow(
                dismissLabel = context.getString(android.R.string.cancel),
                confirmLabel = context.getString(R.string.open),
                onDismiss = onDismiss,
                onConfirm = { onConfirm(selected) }
            )
        }
    ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp)
                )
                Text(
                    text = context.getString(R.string.open_terminal),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            }

            Text(
                text = context.getString(R.string.select_user_to_enter),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
            )

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                users.forEach { user ->
                    DsRadioRow(label = user, selected = user == selected, onClick = { selected = user })
                }
            }
    }
    }


private val VIRTUAL_KEYS_LAYOUT = """
[
  [
    "ESC",
    "SPACE",
    "ALT",
    "SHIFT",
    {"key": "UP", "popup": "PGUP"},
    "CTRL",
    "BKSP"
  ],
  [
    "TAB",
    {"key": "PASTE", "display": "PASTE"},
    {"key": "MORE", "display": "MORE"},
    {"key": "LEFT", "popup": "HOME"},
    {"key": "DOWN", "popup": "PGDN"},
    {"key": "RIGHT", "popup": "END"},
    "ENTER"
  ]
]
""".trimIndent()

private val VIRTUAL_KEYS_LAYOUT_SECONDARY = """
[
  ["F1", "F2", "F3", "F4", "F5", "F6", "F7"],
  ["F8", "F9", "F10", "F11", "F12", "INS", {"key": "BACK", "display": "BACK"}]
]
""".trimIndent()
