package com.example.counterapp.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.example.counterapp.data.migration.LegacyDataSnapshot

sealed class MigrationDialogUiState {
    object Ready : MigrationDialogUiState()
    object Migrating : MigrationDialogUiState()
    data class Error(val message: String) : MigrationDialogUiState()
    data class Success(
        val countersImported: Int,
        val eventsImported: Int,
        val replayed: Boolean
    ) : MigrationDialogUiState()
}

@Composable
fun MigrationDialog(
    snapshot: LegacyDataSnapshot,
    environmentLabel: String,
    userIdentity: String,
    uiState: MigrationDialogUiState,
    backupStatusMessage: String?,
    isGeneratingBackup: Boolean,
    onShareJsonBackup: () -> Unit,
    onCopyJsonBackup: () -> Unit,
    onMigrateNow: () -> Unit,
    onSkipForNow: () -> Unit,
    onDone: () -> Unit
) {
    val counterLabel = if (snapshot.counterCount == 1) "counter" else "counters"
    val eventLabel = if (snapshot.eventCount == 1) "historical event" else "historical events"

    AlertDialog(
        onDismissRequest = {
            when (uiState) {
                is MigrationDialogUiState.Migrating -> Unit
                is MigrationDialogUiState.Success -> onDone()
                else -> onSkipForNow()
            }
        },
        properties = DialogProperties(
            dismissOnBackPress = uiState !is MigrationDialogUiState.Migrating,
            dismissOnClickOutside = false
        ),
        icon = {
            Icon(
                imageVector = if (uiState is MigrationDialogUiState.Success) {
                    Icons.Default.CheckCircle
                } else {
                    Icons.Default.CloudUpload
                },
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(
                text = if (uiState is MigrationDialogUiState.Success) {
                    "Migration Complete"
                } else {
                    "Migrate Local Data to Cloud"
                }
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when (uiState) {
                    is MigrationDialogUiState.Success -> {
                        val importedCountersLabel =
                            if (uiState.countersImported == 1) "counter" else "counters"
                        val importedEventsLabel =
                            if (uiState.eventsImported == 1) "event" else "events"
                        Text(
                            text = "Migrated ${uiState.countersImported} $importedCountersLabel " +
                                "and ${uiState.eventsImported} $importedEventsLabel — local backup preserved.",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        if (uiState.replayed) {
                            Text(
                                text = "This device's migration was already recorded on the server, so no duplicates were created.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = "Target: $environmentLabel · $userIdentity",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    else -> {
                        Text(
                            text = "Found ${snapshot.counterCount} $counterLabel and " +
                                "${snapshot.eventCount} $eventLabel on this device.",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )

                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "Target environment: $environmentLabel",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "Account: $userIdentity",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Text(
                            text = "All millisecond timestamps and history are preserved. " +
                                "Your local on-device database remains untouched as a read-only backup.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        OutlinedButton(
                            onClick = onShareJsonBackup,
                            enabled = uiState !is MigrationDialogUiState.Migrating && !isGeneratingBackup,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = Icons.Default.SaveAlt,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (isGeneratingBackup) {
                                    "Preparing Backup..."
                                } else {
                                    "Save Lossless JSON Backup First"
                                }
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center
                        ) {
                            TextButton(
                                onClick = onCopyJsonBackup,
                                enabled = uiState !is MigrationDialogUiState.Migrating && !isGeneratingBackup
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ContentCopy,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Copy Backup JSON")
                            }
                        }

                        if (!backupStatusMessage.isNullOrBlank()) {
                            Text(
                                text = backupStatusMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        if (uiState is MigrationDialogUiState.Migrating) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp
                                )
                                Text(
                                    text = "Uploading counters and event history...",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }

                        if (uiState is MigrationDialogUiState.Error) {
                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = uiState.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            when (uiState) {
                is MigrationDialogUiState.Success -> {
                    Button(onClick = onDone) {
                        Text("Done")
                    }
                }

                is MigrationDialogUiState.Migrating -> {
                    Button(onClick = {}, enabled = false) {
                        Text("Migrating...")
                    }
                }

                is MigrationDialogUiState.Error -> {
                    Button(onClick = onMigrateNow) {
                        Text("Retry Migration")
                    }
                }

                is MigrationDialogUiState.Ready -> {
                    Button(onClick = onMigrateNow) {
                        Text("Migrate to Cloud Now")
                    }
                }
            }
        },
        dismissButton = {
            if (uiState is MigrationDialogUiState.Ready || uiState is MigrationDialogUiState.Error) {
                TextButton(onClick = onSkipForNow) {
                    Text("Skip for Now")
                }
            }
        }
    )
}
