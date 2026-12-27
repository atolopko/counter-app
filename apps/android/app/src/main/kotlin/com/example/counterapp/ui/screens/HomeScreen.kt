package com.example.counterapp.ui.screens

import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.counterapp.auth.SignedInGoogleUser
import com.example.counterapp.data.CloudCounter
import com.example.counterapp.data.CloudEventLog
import com.example.counterapp.data.ServerConfig
import com.example.counterapp.ui.DataTransferFormat
import com.example.counterapp.ui.HomeViewModel
import com.example.counterapp.ui.ImportStatus
import com.example.counterapp.ui.components.AccountMenuButton
import com.example.counterapp.ui.components.NonProdEnvironmentBanner
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onNavigateToHistory: (String) -> Unit,
    serverConfig: ServerConfig = ServerConfig(),
    signedInUser: SignedInGoogleUser? = null,
    hasPendingLocalMigration: Boolean = false,
    onOpenMigrationDialog: () -> Unit = {},
    onLongPressTitle: () -> Unit = {},
    onOpenDevMode: () -> Unit = {},
    onSwitchToProd: () -> Unit = {},
    onSignOut: () -> Unit = {}
) {
    val counters by viewModel.counters.collectAsState()
    val isLoading by viewModel.isLoading.collectAsState()
    val errorMessage by viewModel.errorMessage.collectAsState()
    val importStatus by viewModel.importStatus.collectAsState()
    val exportPayload by viewModel.exportPayload.collectAsState()
    val isExporting by viewModel.isExporting.collectAsState()
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current

    var showAddDialog by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    var editingCounter by remember { mutableStateOf<CloudCounter?>(null) }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        text = "Count It!",
                        modifier = Modifier.combinedClickable(
                            onClick = {},
                            onLongClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onLongPressTitle()
                            }
                        )
                    )
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.refresh() },
                        enabled = !isLoading
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Refresh"
                        )
                    }
                    AccountMenuButton(
                        serverConfig = serverConfig,
                        signedInUser = signedInUser,
                        onSignOut = onSignOut
                    )
                }
            )
        },
        floatingActionButton = {
            var showFabMenu by remember { mutableStateOf(false) }
            Box {
                FloatingActionButton(onClick = { showFabMenu = true }) {
                    Icon(if (showFabMenu) Icons.Default.Close else Icons.Default.Add, contentDescription = "Add")
                }
                DropdownMenu(
                    expanded = showFabMenu,
                    onDismissRequest = { showFabMenu = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("New Counter") },
                        onClick = {
                            showFabMenu = false
                            showAddDialog = true
                        },
                        leadingIcon = { Icon(Icons.Default.Add, contentDescription = null) }
                    )
                    DropdownMenuItem(
                        text = { Text("Import Data") },
                        onClick = {
                            showFabMenu = false
                            showImportDialog = true
                        },
                        leadingIcon = { Icon(Icons.Default.FileOpen, contentDescription = null) }
                    )
                    DropdownMenuItem(
                        text = { Text("Export Data") },
                        onClick = {
                            showFabMenu = false
                            showExportDialog = true
                            viewModel.exportData(DataTransferFormat.JSON)
                        },
                        leadingIcon = { Icon(Icons.Default.SaveAlt, contentDescription = null) }
                    )
                    if (hasPendingLocalMigration) {
                        DropdownMenuItem(
                            text = { Text("Migrate Local Data") },
                            onClick = {
                                showFabMenu = false
                                onOpenMigrationDialog()
                            },
                            leadingIcon = { Icon(Icons.Default.CloudUpload, contentDescription = null) }
                        )
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (serverConfig.isNonProd) {
                NonProdEnvironmentBanner(
                    serverConfig = serverConfig,
                    onOpenDevMode = onOpenDevMode,
                    onSwitchToProd = onSwitchToProd
                )
            }

            if (isLoading && counters.isNotEmpty()) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            if (!errorMessage.isNullOrBlank()) {
                ErrorBanner(
                    message = errorMessage!!,
                    onRetry = { viewModel.refresh() },
                    onDismiss = { viewModel.clearError() }
                )
            }

            when {
                isLoading && counters.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator()
                            Text(
                                text = "Loading counters...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                counters.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(32.dp)
                        ) {
                            Icon(
                                Icons.Default.Analytics,
                                contentDescription = null,
                                modifier = Modifier.size(64.dp),
                                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                            )
                            Spacer(Modifier.height(16.dp))
                            Text(
                                "Ready to count?",
                                style = MaterialTheme.typography.headlineMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                "Start fresh or bring in your history.",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(32.dp))
                            Button(
                                onClick = { showAddDialog = true },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Create First Counter")
                            }
                            OutlinedButton(
                                onClick = { showImportDialog = true },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 8.dp)
                            ) {
                                Icon(Icons.Default.FileOpen, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Import Historical Data")
                            }
                        }
                    }
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(counters, key = { it.counter.id }) { model ->
                            CounterItem(
                                counter = model.counter,
                                addedToday = model.addedToday,
                                latestLog = model.latestLog,
                                onIncrement = { viewModel.incrementCounter(model.counter, it) },
                                onUpdateIncrementAmount = { newAmount ->
                                    viewModel.updateCounter(model.counter.copy(lastIncrementAmount = newAmount))
                                },
                                onUndo = { viewModel.undoLastIncrement(model.counter) },
                                onEdit = { editingCounter = model.counter },
                                onViewHistory = { onNavigateToHistory(model.counter.id) },
                                onToggleExpand = { viewModel.updateCounter(model.counter.copy(isExpanded = it)) }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        AddEditCounterDialog(
            onDismiss = { showAddDialog = false },
            onConfirm = { name, amount ->
                viewModel.addCounter(name, amount)
                showAddDialog = false
            }
        )
    }

    if (editingCounter != null) {
        AddEditCounterDialog(
            initialName = editingCounter!!.name,
            initialAmount = editingCounter!!.lastIncrementAmount,
            title = "Edit Counter",
            onDismiss = { editingCounter = null },
            onConfirm = { name, amount ->
                viewModel.updateCounter(editingCounter!!.copy(name = name, lastIncrementAmount = amount))
                editingCounter = null
            },
            onDelete = {
                viewModel.deleteCounter(editingCounter!!)
                editingCounter = null
            }
        )
    }

    if (showImportDialog) {
        ImportDialog(
            onDismiss = { showImportDialog = false },
            onConfirm = { text, format ->
                viewModel.importData(text, format)
                showImportDialog = false
            }
        )
    }

    when (val status = importStatus) {
        is ImportStatus.Success -> {
            AlertDialog(
                onDismissRequest = { viewModel.clearImportStatus() },
                title = { Text("Import Successful") },
                text = {
                    Column {
                        status.results.forEach { (name, count) ->
                            Text("$name: $count values added")
                        }
                    }
                },
                confirmButton = {
                    Button(onClick = { viewModel.clearImportStatus() }) {
                        Text("OK")
                    }
                }
            )
        }
        is ImportStatus.Error -> {
            AlertDialog(
                onDismissRequest = { viewModel.clearImportStatus() },
                title = { Text("Import Failed") },
                text = { Text(status.message) },
                confirmButton = {
                    Button(onClick = { viewModel.clearImportStatus() }) {
                        Text("OK")
                    }
                }
            )
        }
        else -> {}
    }

    if (showExportDialog) {
        val currentFormat = exportPayload?.format ?: DataTransferFormat.JSON
        val content = exportPayload?.content.orEmpty()
        ExportDialog(
            selectedFormat = currentFormat,
            text = content,
            isLoading = isExporting,
            onSelectFormat = { format ->
                viewModel.exportData(format)
            },
            onDismiss = {
                showExportDialog = false
                viewModel.clearExportPayload()
            },
            onCopy = {
                clipboardManager.setText(AnnotatedString(content))
                showExportDialog = false
                viewModel.clearExportPayload()
            },
            onShare = {
                val mimeType = if (currentFormat == DataTransferFormat.JSON) {
                    "application/json"
                } else {
                    "text/plain"
                }
                val sendIntent = Intent().apply {
                    action = Intent.ACTION_SEND
                    putExtra(Intent.EXTRA_TEXT, content)
                    type = mimeType
                }
                val shareIntent = Intent.createChooser(sendIntent, "Export Counter Data")
                context.startActivity(shareIntent)
                showExportDialog = false
                viewModel.clearExportPayload()
            }
        )
    }
}

@Composable
fun ErrorBanner(
    message: String,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer
        ),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onRetry) {
                Text("Retry", color = MaterialTheme.colorScheme.onErrorContainer)
            }
            IconButton(onClick = onDismiss) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Dismiss error",
                    tint = MaterialTheme.colorScheme.onErrorContainer
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportDialog(
    selectedFormat: DataTransferFormat,
    text: String,
    isLoading: Boolean,
    onSelectFormat: (DataTransferFormat) -> Unit,
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Export Data") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    DataTransferFormat.entries.forEachIndexed { index, format ->
                        SegmentedButton(
                            selected = selectedFormat == format,
                            onClick = { if (selectedFormat != format) onSelectFormat(format) },
                            shape = SegmentedButtonDefaults.itemShape(
                                index = index,
                                count = DataTransferFormat.entries.size
                            )
                        ) {
                            Text(
                                text = if (format == DataTransferFormat.JSON) "JSON (Lossless)" else "Text",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
                Text(
                    text = if (selectedFormat == DataTransferFormat.JSON) {
                        "Lossless JSON preserves exact millisecond timestamps and counter metadata."
                    } else {
                        "Legacy text format groups increments by date (MM/DD/YY)."
                    },
                    style = MaterialTheme.typography.bodySmall
                )
                if (isLoading) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                } else {
                    TextField(
                        value = text,
                        onValueChange = {},
                        readOnly = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp)
                    )
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onCopy,
                    enabled = !isLoading && text.isNotEmpty()
                ) {
                    Text("Copy")
                }
                Button(
                    onClick = onShare,
                    enabled = !isLoading && text.isNotEmpty()
                ) {
                    Text("Share / Save to...")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportDialog(
    onDismiss: () -> Unit,
    onConfirm: (String, DataTransferFormat) -> Unit
) {
    var selectedFormat by remember { mutableStateOf(DataTransferFormat.JSON) }
    var text by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Import Data") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    DataTransferFormat.entries.forEachIndexed { index, format ->
                        SegmentedButton(
                            selected = selectedFormat == format,
                            onClick = { selectedFormat = format },
                            shape = SegmentedButtonDefaults.itemShape(
                                index = index,
                                count = DataTransferFormat.entries.size
                            )
                        ) {
                            Text(
                                text = if (format == DataTransferFormat.JSON) "JSON (Lossless)" else "Text",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
                Text(
                    text = if (selectedFormat == DataTransferFormat.JSON) {
                        "Paste a lossless JSON backup exported from Count It!"
                    } else {
                        "Format:\nCounter Name\nMM/DD/YY [val1 val2 ...]"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary
                )
                TextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp),
                    placeholder = {
                        Text(
                            if (selectedFormat == DataTransferFormat.JSON) {
                                "Paste JSON backup here..."
                            } else {
                                "Paste text data here..."
                            }
                        )
                    }
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(text, selectedFormat) },
                enabled = text.isNotBlank()
            ) {
                Text("Import")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun AnimatedCounterText(
    count: Int,
    style: TextStyle,
    color: Color = Color.Unspecified,
    modifier: Modifier = Modifier,
    prefix: String = ""
) {
    var previousCount by remember { mutableStateOf(count) }

    // Scale animation triggered on change
    var scale by remember { mutableFloatStateOf(1f) }
    val animatedScale by animateFloatAsState(
        targetValue = scale,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "scale"
    )

    LaunchedEffect(count) {
        if (count != previousCount) {
            scale = 1.2f
            delay(100)
            scale = 1f
            previousCount = count
        }
    }

    AnimatedContent(
        targetState = count,
        transitionSpec = {
            if (targetState > initialState) {
                slideInVertically { height -> height } + fadeIn() togetherWith
                    slideOutVertically { height -> -height } + fadeOut()
            } else {
                slideInVertically { height -> -height } + fadeIn() togetherWith
                    slideOutVertically { height -> height } + fadeOut()
            }.using(SizeTransform(clip = false))
        },
        label = "counter",
        modifier = modifier.graphicsLayer(scaleX = animatedScale, scaleY = animatedScale)
    ) { targetCount ->
        Text(
            text = "$prefix$targetCount",
            style = style,
            color = color
        )
    }
}

@Composable
fun CounterItem(
    counter: CloudCounter,
    addedToday: Int,
    latestLog: CloudEventLog?,
    onIncrement: (Int) -> Unit,
    onUpdateIncrementAmount: (Int) -> Unit,
    onUndo: () -> Unit,
    onEdit: () -> Unit,
    onViewHistory: () -> Unit,
    onToggleExpand: (Boolean) -> Unit
) {
    var showUndoConfirmation by remember { mutableStateOf(false) }

    if (showUndoConfirmation) {
        val detailText = if (latestLog != null) {
            val sdf = SimpleDateFormat("MMM dd, HH:mm", Locale.getDefault())
            val dateStr = sdf.format(Date(latestLog.timestamp))
            "This will revert the last entry of ${if (latestLog.amountChanged > 0) "+" else ""}${latestLog.amountChanged} from $dateStr."
        } else {
            "This will revert the last count update for \"${counter.name}\"."
        }

        AlertDialog(
            onDismissRequest = { showUndoConfirmation = false },
            title = { Text("Undo last entry?") },
            text = { Text(detailText) },
            confirmButton = {
                TextButton(onClick = {
                    onUndo()
                    showUndoConfirmation = false
                }) {
                    Text("Undo")
                }
            },
            dismissButton = {
                TextButton(onClick = { showUndoConfirmation = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleExpand(!counter.isExpanded) },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        if (counter.isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (counter.isExpanded) "Collapse" else "Expand",
                        modifier = Modifier.padding(end = 8.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Column {
                        Text(
                            text = counter.name,
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                        )
                        if (!counter.isExpanded) {
                            AnimatedCounterText(
                                count = counter.currentCount,
                                prefix = "Count: ",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!counter.isExpanded) {
                        Button(
                            onClick = { onIncrement(counter.lastIncrementAmount) },
                            contentPadding = PaddingValues(horizontal = 12.dp),
                            modifier = Modifier
                                .height(36.dp)
                                .padding(end = 4.dp),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("+${counter.lastIncrementAmount}", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    IconButton(onClick = { showUndoConfirmation = true }) {
                        Icon(Icons.Default.Undo, contentDescription = "Undo")
                    }
                    IconButton(onClick = onViewHistory) {
                        Icon(Icons.Default.History, contentDescription = "History")
                    }
                    IconButton(onClick = onEdit) {
                        Icon(Icons.Default.Edit, contentDescription = "Edit")
                    }
                }
            }

            AnimatedVisibility(
                visible = counter.isExpanded,
                enter = expandVertically(),
                exit = shrinkVertically()
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(top = 8.dp, bottom = 12.dp)
                ) {
                    AnimatedCounterText(
                        count = counter.currentCount,
                        style = MaterialTheme.typography.displayLarge.copy(
                            fontWeight = FontWeight.Bold
                        ),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 12.dp)
                    )

                    AnimatedCounterText(
                        count = addedToday,
                        prefix = "Today: ",
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontWeight = FontWeight.Bold
                        ),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(bottom = 12.dp)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Step Control on the Left
                        Box(
                            modifier = Modifier.weight(0.4f),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = "Step",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = { onUpdateIncrementAmount((counter.lastIncrementAmount - 1).coerceAtLeast(1)) },
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Icon(Icons.Default.Remove, contentDescription = "Decrease Step", modifier = Modifier.size(20.dp))
                                    }

                                    var editAmountText by remember(counter.lastIncrementAmount) {
                                        mutableStateOf(counter.lastIncrementAmount.toString())
                                    }

                                    BasicTextField(
                                        value = editAmountText,
                                        onValueChange = { newValue ->
                                            val filtered = newValue.filter { it.isDigit() }
                                            editAmountText = filtered
                                            filtered.toIntOrNull()?.let { amount ->
                                                if (amount > 0) onUpdateIncrementAmount(amount)
                                            }
                                        },
                                        modifier = Modifier.width(60.dp),
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        singleLine = true,
                                        textStyle = MaterialTheme.typography.headlineLarge.copy(
                                            textAlign = TextAlign.Center,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            fontWeight = FontWeight.Bold
                                        )
                                    )

                                    IconButton(
                                        onClick = { onUpdateIncrementAmount(counter.lastIncrementAmount + 1) },
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Icon(Icons.Default.Add, contentDescription = "Increase Step", modifier = Modifier.size(20.dp))
                                    }
                                }
                            }
                        }

                        // Main Increment Button on the Right
                        Button(
                            modifier = Modifier
                                .weight(0.6f)
                                .height(64.dp),
                            onClick = { onIncrement(counter.lastIncrementAmount) },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(
                                text = "+",
                                style = MaterialTheme.typography.headlineLarge
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AddEditCounterDialog(
    initialName: String = "",
    initialAmount: Int = 10,
    title: String = "New Counter",
    onDismiss: () -> Unit,
    onConfirm: (String, Int) -> Unit,
    onDelete: (() -> Unit)? = null
) {
    var name by remember { mutableStateOf(initialName) }
    var amountText by remember { mutableStateOf(initialAmount.toString()) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var deleteConfirmName by remember { mutableStateOf("") }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = {
                showDeleteConfirm = false
                deleteConfirmName = ""
            },
            title = { Text("Delete Counter?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("This will permanently delete \"$initialName\" and all its historical data. This action cannot be undone.")
                    Text("Please type \"$initialName\" to confirm:", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                    TextField(
                        value = deleteConfirmName,
                        onValueChange = { deleteConfirmName = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text(initialName) },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDelete?.invoke()
                        showDeleteConfirm = false
                        deleteConfirmName = ""
                    },
                    enabled = deleteConfirmName.trim() == initialName.trim(),
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Delete Permanently")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showDeleteConfirm = false
                    deleteConfirmName = ""
                }) {
                    Text("Cancel")
                }
            }
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") }
                )
                TextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("Default Increment") }
                )

                if (onDelete != null) {
                    TextButton(
                        onClick = { showDeleteConfirm = true },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.padding(top = 16.dp)
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Delete Counter")
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val amount = amountText.toIntOrNull()?.coerceAtLeast(1) ?: 10
                onConfirm(name, amount)
            }) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
