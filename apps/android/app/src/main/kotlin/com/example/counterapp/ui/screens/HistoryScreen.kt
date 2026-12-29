package com.example.counterapp.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.counterapp.data.CloudEventLog
import com.example.counterapp.ui.HistoryBucket
import com.example.counterapp.ui.HistoryRange
import com.example.counterapp.ui.HistoryViewModel
import com.example.counterapp.ui.components.ChartMode
import com.example.counterapp.ui.components.HistoryChart
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(
    viewModel: HistoryViewModel,
    onBack: () -> Unit
) {
    val counter by viewModel.counter.collectAsState()
    val logs by viewModel.logs.collectAsState()
    val isLoading by viewModel.isLoading.collectAsState()
    val errorMessage by viewModel.errorMessage.collectAsState()
    val windowAggregation by viewModel.windowAggregation.collectAsState()
    val selectedRange by viewModel.selectedRange.collectAsState()
    val chartMode by viewModel.chartMode.collectAsState()
    val chartPoints by viewModel.chartPoints.collectAsState()
    val goalLines by viewModel.goalLines.collectAsState()
    val canGoNext by viewModel.canGoNext.collectAsState()
    var editingLog by remember { mutableStateOf<CloudEventLog?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(counter?.name ?: "History") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.refresh() },
                        enabled = !isLoading
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (isLoading && logs.isNotEmpty()) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            if (!errorMessage.isNullOrBlank()) {
                ErrorBanner(
                    message = errorMessage!!,
                    onRetry = { viewModel.refresh() },
                    onDismiss = { viewModel.clearError() }
                )
            }

            // Fixed Top Panel: Range selector, Window nav, Mode toggle, and Graph
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                SingleChoiceSegmentedButtonRow(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    HistoryRange.entries.forEachIndexed { index, range ->
                        SegmentedButton(
                            selected = selectedRange == range,
                            onClick = { viewModel.setRange(range) },
                            shape = SegmentedButtonDefaults.itemShape(
                                index = index,
                                count = HistoryRange.entries.size
                            ),
                            icon = {}
                        ) {
                            Text(
                                text = range.label,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { viewModel.previousWindow() }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                            contentDescription = "Previous period"
                        )
                    }
                    Text(
                        text = windowAggregation.window.label,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = { viewModel.nextWindow() },
                        enabled = canGoNext
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = "Next period"
                        )
                    }
                }

                SingleChoiceSegmentedButtonRow(
                    modifier = Modifier
                        .width(200.dp)
                        .padding(top = 2.dp, bottom = 6.dp)
                ) {
                    ChartMode.entries.forEachIndexed { index, mode ->
                        SegmentedButton(
                            selected = chartMode == mode,
                            onClick = { viewModel.setChartMode(mode) },
                            shape = SegmentedButtonDefaults.itemShape(
                                index = index,
                                count = ChartMode.entries.size
                            ),
                            icon = {}
                        ) {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                val hasNoWindowData = chartPoints.isEmpty() ||
                    (windowAggregation.windowLogs.isEmpty() && windowAggregation.openingCount == 0)

                if (isLoading && logs.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                } else if (hasNoWindowData) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No data for this period",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    HistoryChart(
                        points = chartPoints,
                        mode = chartMode,
                        openingCount = windowAggregation.openingCount,
                        goalLines = goalLines,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp)
                    )
                }
            }

            HorizontalDivider()

            // Scrollable Bottom Panel: Event Logs (ungrouped for DAY, grouped read-only otherwise)
            if (isLoading && logs.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            } else if (selectedRange == HistoryRange.DAY) {
                val dayLogs = windowAggregation.windowLogs
                if (dayLogs.isEmpty()) {
                    EmptyHistoryPeriodMessage(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        items(dayLogs, key = { it.id }) { log ->
                            LogItem(
                                log = log,
                                onEdit = { editingLog = log },
                                onDelete = { viewModel.deleteLog(log.id) }
                            )
                        }
                    }
                }
            } else {
                val groupedRows = windowAggregation.groupedLogRows
                if (groupedRows.isEmpty()) {
                    EmptyHistoryPeriodMessage(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        items(
                            items = groupedRows,
                            key = { "${it.startDate}_${it.endDate}" }
                        ) { bucket ->
                            GroupedLogItem(bucket = bucket)
                        }
                    }
                }
            }
        }

        if (editingLog != null) {
            EditLogDialog(
                log = editingLog!!,
                onDismiss = { editingLog = null },
                onConfirm = { amount, timestamp ->
                    viewModel.updateLog(editingLog!!.id, amount, timestamp)
                    editingLog = null
                },
                onDelete = {
                    viewModel.deleteLog(editingLog!!.id)
                    editingLog = null
                }
            )
        }
    }
}

@Composable
private fun EmptyHistoryPeriodMessage(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "No entries in this period",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
fun EditLogDialog(
    log: CloudEventLog,
    onDismiss: () -> Unit,
    onConfirm: (Int, Long) -> Unit,
    onDelete: () -> Unit
) {
    var amountText by remember(log.id, log.amountChanged) { mutableStateOf(log.amountChanged.toString()) }
    val zoneId = remember { ZoneId.systemDefault() }
    val formatter = remember { DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.getDefault()) }
    val initialTimestampText = remember(log.timestamp, zoneId) {
        Instant.ofEpochMilli(log.timestamp).atZone(zoneId).format(formatter)
    }
    var timestampText by remember(log.id, log.timestamp) { mutableStateOf(initialTimestampText) }
    var amountError by remember { mutableStateOf<String?>(null) }
    var timestampError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit Entry") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextField(
                    value = amountText,
                    onValueChange = {
                        amountText = it
                        amountError = null
                    },
                    label = { Text("Amount Changed") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                    isError = amountError != null,
                    supportingText = amountError?.let { err -> { Text(err) } }
                )
                TextField(
                    value = timestampText,
                    onValueChange = {
                        timestampText = it
                        timestampError = null
                    },
                    label = { Text("Timestamp (yyyy-MM-dd HH:mm)") },
                    modifier = Modifier.fillMaxWidth(),
                    isError = timestampError != null,
                    supportingText = timestampError?.let { err -> { Text(err) } }
                )

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

                var showDeleteConfirm by remember { mutableStateOf(false) }

                if (!showDeleteConfirm) {
                    TextButton(
                        onClick = { showDeleteConfirm = true },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Delete this entry")
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Are you sure?", color = MaterialTheme.colorScheme.error)
                        Row {
                            TextButton(onClick = { showDeleteConfirm = false }) {
                                Text("No")
                            }
                            TextButton(
                                onClick = onDelete,
                                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                            ) {
                                Text("Yes, Delete")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val amount = amountText.trim().toIntOrNull()
                val trimmedTimestamp = timestampText.trim()
                val parsedMs = if (trimmedTimestamp == initialTimestampText) {
                    log.timestamp
                } else {
                    try {
                        LocalDateTime.parse(trimmedTimestamp, formatter)
                            .atZone(zoneId)
                            .toInstant()
                            .toEpochMilli()
                    } catch (_: Exception) {
                        null
                    }
                }

                amountError = if (amount == null) "Invalid amount" else null
                timestampError = if (parsedMs == null) "Invalid date format" else null
                if (amount != null && parsedMs != null) {
                    onConfirm(amount, parsedMs)
                }
            }) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun LogItem(log: CloudEventLog, onEdit: () -> Unit, onDelete: () -> Unit) {
    val zoneId = remember { ZoneId.systemDefault() }
    val timeFormatter = remember { DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault()) }
    val timeString = remember(log.timestamp) {
        Instant.ofEpochMilli(log.timestamp).atZone(zoneId).format(timeFormatter)
    }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete entry?") },
            text = { Text("Are you sure you want to delete this entry? The total count will be recalculated.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDelete()
                        showDeleteConfirm = false
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    ListItem(
        headlineContent = {
            Text("${if (log.amountChanged > 0) "+" else ""}${log.amountChanged} (${log.resultingCount})")
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(timeString, modifier = Modifier.padding(end = 8.dp))
                IconButton(onClick = onEdit) {
                    Icon(Icons.Default.Edit, contentDescription = "Edit Entry")
                }
                IconButton(onClick = { showDeleteConfirm = true }) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete Entry", tint = MaterialTheme.colorScheme.error)
                }
            }
        }
    )
}

@Composable
fun GroupedLogItem(bucket: HistoryBucket) {
    val sign = if (bucket.delta > 0) "+" else ""
    val entryLabel = if (bucket.entryCount == 1) "1 entry" else "${bucket.entryCount} entries"

    ListItem(
        headlineContent = {
            Text("$sign${bucket.delta} (${bucket.closingCount})")
        },
        supportingContent = {
            Text(entryLabel)
        },
        trailingContent = {
            Text(bucket.periodLabel)
        }
    )
}
