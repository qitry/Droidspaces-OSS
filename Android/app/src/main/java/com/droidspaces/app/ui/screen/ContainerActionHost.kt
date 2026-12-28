package com.droidspaces.app.ui.screen

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.droidspaces.app.R
import com.droidspaces.app.ui.component.*
import com.droidspaces.app.ui.util.ErrorLogsDialog
import com.droidspaces.app.ui.util.ProgressDialog
import com.droidspaces.app.ui.util.showError
import com.droidspaces.app.ui.util.showSuccess
import com.droidspaces.app.ui.viewmodel.*
import com.droidspaces.app.util.ContainerInfo
import com.droidspaces.app.util.PreferencesManager
import com.droidspaces.app.util.ValidationUtils
import kotlinx.coroutines.launch

internal enum class ContainerAction { Logs, Start, Stop, Restart, Edit, Resize, Migrate, Export, Uninstall }

internal class ContainerControls(
    val busy: String?,
    val snackbar: SnackbarHostState,
    val perform: (ContainerInfo, ContainerAction) -> Unit
)

/** The list and details use the same operations, log viewer and confirmations. */
@Composable
internal fun ContainerActionHost(
    containerViewModel: ContainerViewModel,
    onEdit: (String) -> Unit,
    content: @Composable (ContainerControls) -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val systemStatsViewModel: SystemStatsViewModel = viewModel()
    val prefsManager = PreferencesManager.getInstance(context)

    val snackbarHostState = remember { SnackbarHostState() }

    // Container lifecycle/maintenance operations + their state live in the ViewModel.
    val opsViewModel: ContainerOperationsViewModel = viewModel()

    // UI-only state (dialog triggers / pending pickers).
    var showUninstallConfirmation by remember { mutableStateOf<ContainerInfo?>(null) }
    var pendingSparseOperation by remember { mutableStateOf<Pair<ContainerInfo, SparseOp>?>(null) }
    var pendingExportContainer by remember { mutableStateOf<ContainerInfo?>(null) }
    var pendingExportEnv by remember { mutableStateOf(false) }
    var askExportEnv by remember { mutableStateOf<ContainerInfo?>(null) }
    // File picker launcher - CreateDocument for saving the export archive
    val exportFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/gzip")
    ) { uri ->
        val container = pendingExportContainer
        val includeEnv = pendingExportEnv
        pendingExportContainer = null
        if (uri != null && container != null) {
            scope.launch {
                opsViewModel.executeExport(container, uri, includeEnv, onError = { msg -> scope.showError(snackbarHostState, msg) })
            }
        }
    }

    val controls = ContainerControls(opsViewModel.runningOperationContainer, snackbarHostState) { container, action ->
        fun run(operation: String) = scope.launch {
            opsViewModel.executeOperation(
                container, operation,
                onRefresh = containerViewModel::refresh,
                onClearUsage = systemStatsViewModel::clearContainerUsage,
                onFailureSnackbar = { scope.showError(snackbarHostState, it) }
            )
        }
        when (action) {
            ContainerAction.Logs -> opsViewModel.showLogViewerFor = container.name
            ContainerAction.Start -> run("start")
            ContainerAction.Stop -> run("stop")
            ContainerAction.Restart -> run("restart")
            ContainerAction.Edit -> onEdit(container.name)
            ContainerAction.Uninstall -> showUninstallConfirmation = container
            ContainerAction.Migrate -> pendingSparseOperation = container to SparseOp.MIGRATE
            ContainerAction.Resize -> pendingSparseOperation = container to SparseOp.RESIZE
            ContainerAction.Export -> {
                if (ValidationUtils.countEnvVars(container.envFileContent) > 0) {
                    askExportEnv = container
                } else {
                    pendingExportEnv = false
                    pendingExportContainer = container
                    exportFileLauncher.launch(exportFileName(container))
                }
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        content(controls)
        DsSnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 16.dp)
        )

        // Log viewer dialog - console stays open, user must close manually
        opsViewModel.showLogViewerFor?.let { containerName ->
            // Load logs from memory first, fallback to cache if empty
            val memoryLogs = opsViewModel.containerLogs[containerName]?.toList() ?: emptyList()
            val cachedLogs = if (memoryLogs.isEmpty()) {
                prefsManager.loadContainerLogs(containerName)
            } else {
                emptyList()
            }
            val logs = memoryLogs.ifEmpty { cachedLogs }
            val isBlocking = opsViewModel.runningOperationContainer == containerName // Blocking when operation is running
            TerminalDialog(
                title = context.getString(R.string.logs_title, containerName),
                logs = logs,
                onDismiss = {
                    opsViewModel.showLogViewerFor = null
                    // Refresh container status when console is closed (KernelSU pattern)
                    containerViewModel.refresh()
                },
                onClear = {
                    opsViewModel.clearLogsBuffer(containerName)
                },
                isBlocking = isBlocking // Block dismissal when operation is running
            )
        }

        askExportEnv?.let { container ->
            ExportContainerDialog(
                containerName = container.name,
                envCount = ValidationUtils.countEnvVars(container.envFileContent),
                onConfirm = { includeEnv ->
                    askExportEnv = null
                    pendingExportEnv = includeEnv
                    pendingExportContainer = container
                    exportFileLauncher.launch(exportFileName(container))
                },
                onDismiss = { askExportEnv = null }
            )
        }

        // Uninstall confirmation dialog
        showUninstallConfirmation?.let { container ->
            UninstallConfirmationDialog(
                containerName = container.name,
                onConfirm = {
                    showUninstallConfirmation = null
                    scope.launch {
                        opsViewModel.executeUninstall(
                            container,
                            onError = { msg -> scope.showError(snackbarHostState, msg) },
                            onSuccess = { msg -> scope.showSuccess(snackbarHostState, msg) },
                            onRefresh = { containerViewModel.refresh() }
                        )
                    }
                },
                onDismiss = {
                    showUninstallConfirmation = null
                }
            )
        }

        // Uninstall progress dialog
        (opsViewModel.uninstallState as? UninstallState.InProgress)?.let { state ->
            ProgressDialog(
                message = state.message
            )
        }

        // Uninstall logs dialog (only on failure)
        opsViewModel.uninstallLogsDialog?.let { logs ->
            ErrorLogsDialog(
                logs = logs,
                onDismiss = { opsViewModel.dismissUninstallLogs() }
            )
        }

        // Sparse operation size dialog
        pendingSparseOperation?.let { (container, op) ->
            SparseSizeDialog(
                title = context.getString(
                    if (op == SparseOp.MIGRATE) R.string.migrate_dialog_title
                    else R.string.resize_dialog_title
                ),
                message = context.getString(
                    if (op == SparseOp.MIGRATE) R.string.migrate_dialog_message
                    else R.string.resize_dialog_message,
                    container.name
                ),
                initialSize = container.sparseImageSizeGB ?: 8,
                // Only a resize can be a no-op: a migrate has no image yet, so
                // picking the default size there is a legitimate choice.
                currentSize = if (op == SparseOp.RESIZE) container.sparseImageSizeGB else null,
                onConfirm = { size ->
                    pendingSparseOperation = null
                    scope.launch {
                        opsViewModel.executeSparseOperation(container, op, size, onRefresh = { containerViewModel.refresh() })
                    }
                },
                onDismiss = { pendingSparseOperation = null }
            )
        }
    }
}

/** <name>_yyyyMMdd_HHmmss.tar.gz, the name the save dialog suggests. */
private fun exportFileName(container: ContainerInfo): String {
    val timestamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())
    return "${container.name}_${timestamp}.tar.gz"
}

@Composable
private fun SparseSizeDialog(
    title: String,
    message: String,
    initialSize: Int,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit,
    currentSize: Int? = null
) {
    val context = LocalContext.current
    var sizeText by remember { mutableStateOf(initialSize.toString()) }
    val size = sizeText.toIntOrNull()
    val isOutOfRange = size == null || size !in 4..512
    // The field opens pre-filled with the image's existing size, so confirming
    // straight away would run a resize that resizes nothing.
    val isSameSize = currentSize != null && size == currentSize
    val isValid = !isOutOfRange && !isSameSize

    DsDialog(
        onDismiss = onDismiss,
        footer = {
            DialogFooterRow(
                dismissLabel = context.getString(R.string.cancel),
                confirmLabel = context.getString(R.string.continue_button),
                onDismiss = onDismiss,
                onConfirm = { size?.let { onConfirm(it) } },
                confirmEnabled = isValid
            )
        }
    ) {
            Text(title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
            Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

            OutlinedTextField(
                value = sizeText,
                onValueChange = { if (it.isEmpty() || it.all { c -> c.isDigit() }) sizeText = it },
                label = { Text(context.getString(R.string.size_gb)) },
                placeholder = { Text(context.getString(R.string.size_range_4_512_hint)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = DsTextFieldDefaults.colors(),
                isError = !isValid && sizeText.isNotEmpty(),
                supportingText = {
                    if (sizeText.isNotEmpty()) {
                        if (isOutOfRange) {
                            Text(context.getString(R.string.enter_size_between_4_512_gb))
                        } else if (isSameSize) {
                            Text(context.getString(R.string.resize_same_as_current, currentSize))
                        }
                    }
                },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Number
                )
            )
    }
    }


@Composable
private fun UninstallConfirmationDialog(
    containerName: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var confirmText by remember { mutableStateOf("") }
    val isConfirmed = confirmText == containerName

    DsDialog(
        onDismiss = onDismiss,
        borderColor = MaterialTheme.colorScheme.error.copy(alpha = 0.3f),
        footer = {
            DialogFooterRow(
                dismissLabel = context.getString(R.string.cancel),
                confirmLabel = context.getString(R.string.uninstall),
                onDismiss = onDismiss,
                onConfirm = onConfirm,
                confirmEnabled = isConfirmed,
                destructive = true
            )
        }
    ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    Icons.Default.Warning, contentDescription = null,
                    tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(24.dp)
                )
                Text(
                    text = context.getString(R.string.uninstall_container_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                text = buildAnnotatedString {
                    val template = context.getString(R.string.uninstall_container_message)
                    val parts = template.split("%1\$s")
                    append(parts.getOrElse(0) { "" })
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(containerName) }
                    append(parts.getOrElse(1) { "" })
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            ConfirmPhraseField(
                value = confirmText,
                onValueChange = { confirmText = it },
                isError = confirmText.isNotEmpty() && !isConfirmed,
                instruction = context.getString(R.string.type_container_name_to_confirm),
                phrase = containerName,
                // A container name is case-sensitive; the keyboard must not upper-case it.
                capitalization = KeyboardCapitalization.None
            )
    }
    }

