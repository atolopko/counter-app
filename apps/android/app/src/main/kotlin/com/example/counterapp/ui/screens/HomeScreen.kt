package com.example.counterapp.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.counterapp.auth.SignedInGoogleUser
import com.example.counterapp.data.CloudCounter
import com.example.counterapp.data.CloudEventLog
import com.example.counterapp.data.ServerConfig
import com.example.counterapp.data.sync.SyncStatus
import com.example.counterapp.ui.HomeViewModel
import com.example.counterapp.ui.adjustIncrementByStep
import com.example.counterapp.ui.components.AccountMenuButton
import com.example.counterapp.ui.components.NonProdEnvironmentBanner
import com.example.counterapp.ui.computeGoalProgressPercent
import com.example.counterapp.ui.parsePositiveStep
import com.example.counterapp.ui.theme.GoalColors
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
    onLongPressTitle: () -> Unit = {},
    onOpenDevMode: () -> Unit = {},
    onSwitchToProd: () -> Unit = {},
    onSignOut: () -> Unit = {}
) {
    val counters by viewModel.counters.collectAsState()
    val isLoading by viewModel.isLoading.collectAsState()
    val errorMessage by viewModel.errorMessage.collectAsState()
    val syncStatus by viewModel.syncStatus.collectAsState()
    val haptic = LocalHapticFeedback.current

    var showAddDialog by remember { mutableStateOf(false) }
    var editingCounter by remember { mutableStateOf<CloudCounter?>(null) }
    var showSyncStatusDialog by remember { mutableStateOf(false) }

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
                    SyncStatusIconButton(
                        syncStatus = syncStatus,
                        onClick = { showSyncStatusDialog = true }
                    )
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
            FloatingActionButton(onClick = { showAddDialog = true }) {
                Icon(Icons.Default.Add, contentDescription = "New Counter")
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
                                "Create your first counter to start tracking.",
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
                                addedThisWeek = model.addedThisWeek,
                                addedThisMonth = model.addedThisMonth,
                                addedThisYear = model.addedThisYear,
                                latestLog = model.latestLog,
                                onIncrement = { viewModel.incrementCounter(model.counter, it) },
                                onAdjustIncrement = { newAmount, newStep ->
                                    viewModel.updateCounter(
                                        model.counter.copy(
                                            lastIncrementAmount = newAmount,
                                            incrementStep = newStep
                                        )
                                    )
                                },
                                onUpdateIncrementStep = { newStep ->
                                    viewModel.updateCounter(model.counter.copy(incrementStep = newStep))
                                },
                                onUndo = { viewModel.undoLastIncrement(model.counter) },
                                onEdit = { editingCounter = model.counter },
                                onViewHistory = { onNavigateToHistory(model.counter.id) },
                                onToggleExpand = { isExpanded, step ->
                                    viewModel.updateCounter(
                                        model.counter.copy(
                                            isExpanded = isExpanded,
                                            incrementStep = step
                                        )
                                    )
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showSyncStatusDialog) {
        SyncStatusDialog(
            syncStatus = syncStatus,
            onRetryNow = {
                viewModel.retrySync()
                showSyncStatusDialog = false
            },
            onDismiss = { showSyncStatusDialog = false }
        )
    }

    if (showAddDialog) {
        AddEditCounterDialog(
            onDismiss = { showAddDialog = false },
            onConfirm = { name, amount, step, dailyGoal, weeklyGoal, monthlyGoal, yearlyGoal ->
                viewModel.addCounter(
                    name = name,
                    amount = amount,
                    incrementStep = step,
                    dailyGoal = dailyGoal,
                    weeklyGoal = weeklyGoal,
                    monthlyGoal = monthlyGoal,
                    yearlyGoal = yearlyGoal
                )
                showAddDialog = false
            }
        )
    }

    if (editingCounter != null) {
        AddEditCounterDialog(
            initialName = editingCounter!!.name,
            initialAmount = editingCounter!!.lastIncrementAmount,
            initialStep = editingCounter!!.incrementStep,
            initialDailyGoal = editingCounter!!.dailyGoal,
            initialWeeklyGoal = editingCounter!!.weeklyGoal,
            initialMonthlyGoal = editingCounter!!.monthlyGoal,
            initialYearlyGoal = editingCounter!!.yearlyGoal,
            title = "Edit Counter",
            onDismiss = { editingCounter = null },
            onConfirm = { name, amount, step, dailyGoal, weeklyGoal, monthlyGoal, yearlyGoal ->
                viewModel.updateCounter(
                    editingCounter!!.copy(
                        name = name,
                        lastIncrementAmount = amount,
                        incrementStep = step,
                        dailyGoal = dailyGoal,
                        weeklyGoal = weeklyGoal,
                        monthlyGoal = monthlyGoal,
                        yearlyGoal = yearlyGoal
                    ),
                    updateGoals = true
                )
                editingCounter = null
            },
            onDelete = {
                viewModel.deleteCounter(editingCounter!!)
                editingCounter = null
            }
        )
    }
}

@Composable
fun SyncStatusIconButton(
    syncStatus: SyncStatus,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val (icon, contentDescription, tint) = when (syncStatus) {
        SyncStatus.Saved -> Triple(
            Icons.Default.CloudDone,
            "All changes saved",
            MaterialTheme.colorScheme.onSurfaceVariant
        )

        is SyncStatus.Syncing -> Triple(
            Icons.Default.CloudUpload,
            "Saving changes",
            MaterialTheme.colorScheme.primary
        )

        is SyncStatus.PendingRetry -> Triple(
            Icons.Default.CloudOff,
            "Unsaved changes",
            MaterialTheme.colorScheme.error
        )
    }

    IconButton(
        onClick = onClick,
        modifier = modifier
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
    }
}

@Composable
fun SyncStatusDialog(
    syncStatus: SyncStatus,
    onRetryNow: () -> Unit,
    onDismiss: () -> Unit
) {
    val pendingCount = when (syncStatus) {
        SyncStatus.Saved -> 0
        is SyncStatus.Syncing -> syncStatus.pendingCount
        is SyncStatus.PendingRetry -> syncStatus.pendingCount
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sync Status") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (syncStatus) {
                    SyncStatus.Saved -> {
                        Text("All changes saved to cloud.")
                    }

                    is SyncStatus.Syncing -> {
                        val noun = if (syncStatus.pendingCount == 1) "update" else "updates"
                        Text("Saving ${syncStatus.pendingCount} $noun...")
                    }

                    is SyncStatus.PendingRetry -> {
                        val noun = if (syncStatus.pendingCount == 1) "update" else "updates"
                        Text("${syncStatus.pendingCount} $noun saved locally and waiting to sync.")
                        if (!syncStatus.lastError.isNullOrBlank()) {
                            Text(
                                text = "Last error: ${syncStatus.lastError}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (pendingCount > 0) {
                TextButton(onClick = onRetryNow) {
                    Text("Retry now")
                }
            } else {
                TextButton(onClick = onDismiss) {
                    Text("Close")
                }
            }
        },
        dismissButton = if (pendingCount > 0) {
            {
                TextButton(onClick = onDismiss) {
                    Text("Close")
                }
            }
        } else {
            null
        }
    )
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

private data class GoalProgressEntry(
    val label: String,
    val added: Int,
    val goal: Int,
    val color: Color
)

@Composable
private fun CounterGoalsProgressSection(
    entries: List<GoalProgressEntry>,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        entries.forEach { entry ->
            val percent = computeGoalProgressPercent(entry.added, entry.goal)
            val isGoalAccomplished = entry.added >= entry.goal
            val fraction = (entry.added.coerceAtLeast(0).toFloat() / entry.goal.toFloat())
                .coerceIn(0f, 1f)
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "${entry.label}: $percent%",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = entry.color
                        )
                        AnimatedVisibility(
                            visible = isGoalAccomplished,
                            enter = scaleIn(
                                initialScale = 0.2f,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessMediumLow
                                )
                            ) + fadeIn(),
                            exit = scaleOut() + fadeOut()
                        ) {
                            val checkScale by animateFloatAsState(
                                targetValue = if (isGoalAccomplished) 1f else 0f,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessMediumLow
                                ),
                                label = "goalCheckScale"
                            )
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = "${entry.label} goal accomplished",
                                tint = entry.color,
                                modifier = Modifier
                                    .size(16.dp)
                                    .graphicsLayer(scaleX = checkScale, scaleY = checkScale)
                            )
                        }
                    }
                    Text(
                        text = "${entry.added} / ${entry.goal}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = entry.color,
                    trackColor = entry.color.copy(alpha = 0.2f)
                )
            }
        }
    }
}

@Composable
fun CounterItem(
    counter: CloudCounter,
    addedToday: Int,
    addedThisWeek: Int = 0,
    addedThisMonth: Int = 0,
    addedThisYear: Int = 0,
    latestLog: CloudEventLog?,
    onIncrement: (Int) -> Unit,
    onAdjustIncrement: (newIncrementAmount: Int, newIncrementStep: Int) -> Unit,
    onUpdateIncrementStep: (Int) -> Unit,
    onUndo: () -> Unit,
    onEdit: () -> Unit,
    onViewHistory: () -> Unit,
    onToggleExpand: (isExpanded: Boolean, incrementStep: Int) -> Unit
) {
    var showUndoConfirmation by remember { mutableStateOf(false) }
    var editStepText by remember(counter.id) {
        mutableStateOf(counter.incrementStep.toString())
    }
    var isStepFocused by remember(counter.id) { mutableStateOf(false) }

    LaunchedEffect(counter.incrementStep, isStepFocused) {
        if (!isStepFocused) {
            editStepText = counter.incrementStep.toString()
        }
    }

    val focusManager = LocalFocusManager.current
    val parsedStep = parsePositiveStep(editStepText)
    val resolveStepForCommit: () -> Int = {
        val parsed = parsePositiveStep(editStepText)
        if (parsed != null) {
            editStepText = parsed.toString()
            parsed
        } else {
            editStepText = counter.incrementStep.toString()
            counter.incrementStep
        }
    }
    val commitStepEdit: () -> Unit = {
        val resolved = resolveStepForCommit()
        if (resolved != counter.incrementStep) {
            onUpdateIncrementStep(resolved)
        }
    }
    val latestCommitStepEdit by rememberUpdatedState(commitStepEdit)

    DisposableEffect(counter.id) {
        onDispose {
            latestCommitStepEdit()
        }
    }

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
                    .clickable {
                        val stepToPersist = if (counter.isExpanded) {
                            val resolved = resolveStepForCommit()
                            isStepFocused = false
                            focusManager.clearFocus()
                            resolved
                        } else {
                            counter.incrementStep
                        }
                        onToggleExpand(!counter.isExpanded, stepToPersist)
                    },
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
                        Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo")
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
                        modifier = Modifier.padding(top = 12.dp, bottom = 12.dp)
                    )

                    val goalEntries = remember(
                        counter.dailyGoal,
                        counter.weeklyGoal,
                        counter.monthlyGoal,
                        counter.yearlyGoal,
                        addedToday,
                        addedThisWeek,
                        addedThisMonth,
                        addedThisYear
                    ) {
                        buildList {
                            counter.dailyGoal?.takeIf { it > 0 }?.let {
                                add(GoalProgressEntry("Daily", addedToday, it, GoalColors.Daily))
                            }
                            counter.weeklyGoal?.takeIf { it > 0 }?.let {
                                add(GoalProgressEntry("Weekly", addedThisWeek, it, GoalColors.Weekly))
                            }
                            counter.monthlyGoal?.takeIf { it > 0 }?.let {
                                add(GoalProgressEntry("Monthly", addedThisMonth, it, GoalColors.Monthly))
                            }
                            counter.yearlyGoal?.takeIf { it > 0 }?.let {
                                add(GoalProgressEntry("Yearly", addedThisYear, it, GoalColors.Yearly))
                            }
                        }
                    }

                    if (goalEntries.isNotEmpty()) {
                        CounterGoalsProgressSection(
                            entries = goalEntries,
                            modifier = Modifier.padding(bottom = 12.dp)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Step Control on the Left
                        Box(
                            modifier = Modifier.weight(0.45f),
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
                                        onClick = {
                                            val step = parsedStep ?: return@IconButton
                                            val nextAmount = adjustIncrementByStep(
                                                currentAmount = counter.lastIncrementAmount,
                                                step = step,
                                                deltaSign = -1
                                            )
                                            editStepText = step.toString()
                                            if (nextAmount != counter.lastIncrementAmount || step != counter.incrementStep) {
                                                onAdjustIncrement(nextAmount, step)
                                            }
                                        },
                                        enabled = parsedStep != null &&
                                            !(counter.lastIncrementAmount <= 1 && parsedStep == counter.incrementStep),
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Remove,
                                            contentDescription = "Decrease increment by step",
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }

                                    BasicTextField(
                                        value = editStepText,
                                        onValueChange = { newValue ->
                                            editStepText = newValue.filter { it.isDigit() }
                                        },
                                        modifier = Modifier
                                            .width(60.dp)
                                            .onFocusChanged { focusState ->
                                                val wasFocused = isStepFocused
                                                isStepFocused = focusState.isFocused
                                                if (wasFocused && !focusState.isFocused) {
                                                    commitStepEdit()
                                                }
                                            },
                                        keyboardOptions = KeyboardOptions(
                                            keyboardType = KeyboardType.Number,
                                            imeAction = ImeAction.Done
                                        ),
                                        keyboardActions = KeyboardActions(
                                            onDone = {
                                                commitStepEdit()
                                                isStepFocused = false
                                                focusManager.clearFocus()
                                            }
                                        ),
                                        singleLine = true,
                                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                        textStyle = MaterialTheme.typography.headlineLarge.copy(
                                            textAlign = TextAlign.Center,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            fontWeight = FontWeight.Bold
                                        )
                                    )

                                    IconButton(
                                        onClick = {
                                            val step = parsedStep ?: return@IconButton
                                            val nextAmount = adjustIncrementByStep(
                                                currentAmount = counter.lastIncrementAmount,
                                                step = step,
                                                deltaSign = +1
                                            )
                                            editStepText = step.toString()
                                            if (nextAmount != counter.lastIncrementAmount || step != counter.incrementStep) {
                                                onAdjustIncrement(nextAmount, step)
                                            }
                                        },
                                        enabled = parsedStep != null,
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Add,
                                            contentDescription = "Increase increment by step",
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }

                        // Main Increment Button on the Right
                        Button(
                            modifier = Modifier
                                .weight(0.55f)
                                .height(64.dp),
                            onClick = {
                                commitStepEdit()
                                isStepFocused = false
                                focusManager.clearFocus()
                                onIncrement(counter.lastIncrementAmount)
                            },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(
                                text = "+ ${counter.lastIncrementAmount}",
                                style = MaterialTheme.typography.headlineLarge,
                                maxLines = 1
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
    initialStep: Int = 1,
    initialDailyGoal: Int? = null,
    initialWeeklyGoal: Int? = null,
    initialMonthlyGoal: Int? = null,
    initialYearlyGoal: Int? = null,
    title: String = "New Counter",
    onDismiss: () -> Unit,
    onConfirm: (
        name: String,
        amount: Int,
        step: Int,
        dailyGoal: Int?,
        weeklyGoal: Int?,
        monthlyGoal: Int?,
        yearlyGoal: Int?
    ) -> Unit,
    onDelete: (() -> Unit)? = null
) {
    var name by remember { mutableStateOf(initialName) }
    var nameEdited by remember { mutableStateOf(initialName.isNotEmpty()) }
    var amountText by remember { mutableStateOf(initialAmount.toString()) }
    var stepText by remember { mutableStateOf(initialStep.toString()) }
    var dailyGoalText by remember { mutableStateOf(initialDailyGoal?.toString().orEmpty()) }
    var weeklyGoalText by remember { mutableStateOf(initialWeeklyGoal?.toString().orEmpty()) }
    var monthlyGoalText by remember { mutableStateOf(initialMonthlyGoal?.toString().orEmpty()) }
    var yearlyGoalText by remember { mutableStateOf(initialYearlyGoal?.toString().orEmpty()) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var deleteConfirmName by remember { mutableStateOf("") }

    val nameInvalid = name.trim().isEmpty()
    val showNameError = nameEdited && nameInvalid
    val amountInvalid = parsePositiveStep(amountText) == null
    val stepInvalid = parsePositiveStep(stepText) == null
    val dailyGoalInvalid = dailyGoalText.isNotBlank() && parsePositiveStep(dailyGoalText) == null
    val weeklyGoalInvalid = weeklyGoalText.isNotBlank() && parsePositiveStep(weeklyGoalText) == null
    val monthlyGoalInvalid = monthlyGoalText.isNotBlank() && parsePositiveStep(monthlyGoalText) == null
    val yearlyGoalInvalid = yearlyGoalText.isNotBlank() && parsePositiveStep(yearlyGoalText) == null
    val hasInvalidGoal = dailyGoalInvalid || weeklyGoalInvalid || monthlyGoalInvalid || yearlyGoalInvalid
    val isFormValid = !nameInvalid && !amountInvalid && !stepInvalid && !hasInvalidGoal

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
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TextField(
                    value = name,
                    onValueChange = {
                        name = it
                        nameEdited = true
                    },
                    label = { Text("Name") },
                    isError = showNameError,
                    supportingText = if (showNameError) {
                        { Text("Name is required") }
                    } else null,
                    singleLine = true
                )
                TextField(
                    value = amountText,
                    onValueChange = { amountText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Default Increment") },
                    isError = amountInvalid,
                    supportingText = if (amountInvalid) {
                        { Text("Must be greater than 0") }
                    } else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true
                )
                TextField(
                    value = stepText,
                    onValueChange = { stepText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Step") },
                    isError = stepInvalid,
                    supportingText = if (stepInvalid) {
                        { Text("Must be greater than 0") }
                    } else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true
                )

                Text(
                    text = "Goals",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp)
                )

                TextField(
                    value = dailyGoalText,
                    onValueChange = { dailyGoalText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Daily Goal") },
                    placeholder = { Text("Optional") },
                    isError = dailyGoalInvalid,
                    supportingText = if (dailyGoalInvalid) {
                        { Text("Must be greater than 0") }
                    } else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true
                )
                TextField(
                    value = weeklyGoalText,
                    onValueChange = { weeklyGoalText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Weekly Goal") },
                    placeholder = { Text("Optional") },
                    isError = weeklyGoalInvalid,
                    supportingText = if (weeklyGoalInvalid) {
                        { Text("Must be greater than 0") }
                    } else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true
                )
                TextField(
                    value = monthlyGoalText,
                    onValueChange = { monthlyGoalText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Monthly Goal") },
                    placeholder = { Text("Optional") },
                    isError = monthlyGoalInvalid,
                    supportingText = if (monthlyGoalInvalid) {
                        { Text("Must be greater than 0") }
                    } else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true
                )
                TextField(
                    value = yearlyGoalText,
                    onValueChange = { yearlyGoalText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Yearly Goal") },
                    placeholder = { Text("Optional") },
                    isError = yearlyGoalInvalid,
                    supportingText = if (yearlyGoalInvalid) {
                        { Text("Must be greater than 0") }
                    } else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true
                )

                if (onDelete != null) {
                    TextButton(
                        onClick = { showDeleteConfirm = true },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.padding(top = 12.dp)
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Delete Counter")
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = isFormValid,
                onClick = {
                    val trimmedName = name.trim()
                    if (trimmedName.isEmpty()) return@Button
                    val amount = parsePositiveStep(amountText) ?: return@Button
                    val step = parsePositiveStep(stepText) ?: return@Button
                    val dailyGoal = if (dailyGoalText.isBlank()) null else parsePositiveStep(dailyGoalText)
                    val weeklyGoal = if (weeklyGoalText.isBlank()) null else parsePositiveStep(weeklyGoalText)
                    val monthlyGoal = if (monthlyGoalText.isBlank()) null else parsePositiveStep(monthlyGoalText)
                    val yearlyGoal = if (yearlyGoalText.isBlank()) null else parsePositiveStep(yearlyGoalText)
                    onConfirm(trimmedName, amount, step, dailyGoal, weeklyGoal, monthlyGoal, yearlyGoal)
                }
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
