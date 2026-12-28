package com.droidspaces.app.ui.component

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.droidspaces.app.R
import com.droidspaces.app.ui.util.showSuccess
import com.droidspaces.app.util.Constants
import com.droidspaces.app.util.ContainerCommandBuilder.quote
import com.droidspaces.app.util.PreferencesManager
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.MochiIconButton
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListPickerRow
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection

@Composable
fun ContainerUsersCard(
    containerName: String,
    users: List<String>?,
    onRefresh: suspend () -> Unit,
    snackbarHostState: SnackbarHostState
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val available = remember(users) { (listOf("root") + users.orEmpty()).distinct().toPersistentList() }
    var selected by rememberSaveable(containerName) {
        mutableStateOf(PreferencesManager.getInstance(context).getLastTerminalUser(containerName) ?: "root")
    }
    val index = available.indexOf(selected).coerceAtLeast(0)
    val user = available[index]
    var refreshing by remember { mutableStateOf(false) }
    MochiListSection {
        MochiListPickerRow(
            title = stringResource(R.string.select_user), options = available,
            selectedIndex = index, onSelect = { selected = available[it] },
            enabled = users != null && available.size > 1
        )
        MochiListRow(
            title = stringResource(R.string.copy_login),
            leading = { MochiLucideIcon("copy") },
            onClick = {
                scope.launch {
                    val command = withContext(Dispatchers.IO) { Constants.getDroidspacesCommand() }
                    val args = if (user == "root") "" else " ${quote(user)}"
                    val login = "$command --name=${quote(containerName)} enter$args"
                    val message = context.getString(R.string.login_command_copied, user)
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText(message, "su -c ${quote(login)}"))
                    snackbarHostState.showSuccess(message)
                }
            },
            loading = refreshing || users == null,
            trailing = {
                MochiIconButton(
                    enabled = !refreshing && users != null, style = MochiButtonStyle.Text, size = 48.dp,
                    onClick = {
                        scope.launch {
                            refreshing = true
                            try { onRefresh() } finally { refreshing = false }
                        }
                    }
                ) { MochiLucideIcon("refresh-cw", contentDescription = stringResource(R.string.refresh_users)) }
            }
        )
    }
}
