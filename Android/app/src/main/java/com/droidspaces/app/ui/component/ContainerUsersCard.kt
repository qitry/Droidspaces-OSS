package com.droidspaces.app.ui.component

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.droidspaces.app.R
import com.droidspaces.app.ui.util.LoadingIndicator
import com.droidspaces.app.ui.util.LoadingSize
import com.droidspaces.app.ui.util.showSuccess
import com.droidspaces.app.util.Constants
import com.droidspaces.app.util.ContainerCommandBuilder.quote
import com.droidspaces.app.util.PreferencesManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ContainerUsersCard(
    containerName: String,
    users: List<String>?,
    onRefresh: suspend () -> Unit,
    snackbarHostState: SnackbarHostState
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val available = remember(users) { (listOf("root") + users.orEmpty()).distinct() }
    var selected by rememberSaveable(containerName) {
        mutableStateOf(PreferencesManager.getInstance(context).getLastTerminalUser(containerName) ?: "root")
    }
    val user = selected.takeIf { it in available } ?: "root"
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.weight(1f)) {
            DsDropdown(
                label = stringResource(R.string.select_user), options = available,
                selected = user, displayName = { it }, onSelect = { selected = it },
                enabled = users != null && available.size > 1
            )
        }
        if (users == null) LoadingIndicator(LoadingSize.Medium)
        else DsRefreshButton(stringResource(R.string.refresh_users), onRefresh)
    }
    TextButton(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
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
        }
    ) {
        Icon(Icons.Outlined.ContentCopy, null, Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.copy_login))
    }
}
