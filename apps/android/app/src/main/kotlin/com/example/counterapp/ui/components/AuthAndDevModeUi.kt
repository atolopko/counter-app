package com.example.counterapp.ui.components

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Build
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.counterapp.auth.SignedInGoogleUser
import com.example.counterapp.data.AndroidAuthMode
import com.example.counterapp.data.ServerConfig
import com.example.counterapp.data.migration.PendingMigrationInfo
import com.example.counterapp.util.AppVersion

private enum class ServerPreset(val label: String) {
    CLOUD_PROD("PROD"),
    CLOUD_DEV("DEV"),
    LOCAL("Local")
}

private fun ServerConfig.toPreset(): ServerPreset = when {
    authMode == AndroidAuthMode.DEV -> ServerPreset.LOCAL
    normalizedBaseUrl == ServerConfig.CLOUD_PROD_URL -> ServerPreset.CLOUD_PROD
    normalizedBaseUrl == ServerConfig.CLOUD_DEV_URL -> ServerPreset.CLOUD_DEV
    else -> ServerPreset.LOCAL
}

@Composable
fun NonProdEnvironmentBanner(
    serverConfig: ServerConfig,
    onOpenDevMode: () -> Unit,
    onSwitchToProd: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (!serverConfig.isNonProd) return

    val bannerBg = Color(0xFFFFB300)
    val bannerFg = Color(0xFF1F1600)

    Surface(
        color = bannerBg,
        contentColor = bannerFg,
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenDevMode)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Default.Build,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(
                        text = "DEV MODE \u00B7 ${serverConfig.environmentLabel}",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (serverConfig.authMode == AndroidAuthMode.DEV) {
                        Text(
                            text = "${serverConfig.normalizedBaseUrl} (${serverConfig.devEmail})",
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            TextButton(
                onClick = onSwitchToProd,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "PROD",
                    color = bannerFg,
                    fontWeight = FontWeight.ExtraBold,
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GoogleSignInGate(
    serverConfig: ServerConfig,
    isSigningIn: Boolean,
    errorMessage: String?,
    onSignIn: () -> Unit,
    onLongPressTitle: () -> Unit,
    onOpenDevMode: () -> Unit,
    onSwitchToProd: () -> Unit
) {
    val haptic = LocalHapticFeedback.current

    Scaffold { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (serverConfig.isNonProd) {
                NonProdEnvironmentBanner(
                    serverConfig = serverConfig,
                    onOpenDevMode = onOpenDevMode,
                    onSwitchToProd = onSwitchToProd
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 32.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Analytics,
                        contentDescription = null,
                        modifier = Modifier.size(72.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )

                    Text(
                        text = "Count It!",
                        style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold),
                        modifier = Modifier.combinedClickable(
                            onClick = {},
                            onLongClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onLongPressTitle()
                            }
                        )
                    )

                    Text(
                        text = "Sign in with your Google account to sync your counters across devices.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )

                    if (!errorMessage.isNullOrBlank()) {
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = errorMessage,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }

                    Spacer(Modifier.height(8.dp))

                    Button(
                        onClick = onSignIn,
                        enabled = !isSigningIn,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                    ) {
                        if (isSigningIn) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(Modifier.width(12.dp))
                            Text("Signing in...")
                        } else {
                            Text("Sign in with Google")
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AccountMenuButton(
    serverConfig: ServerConfig,
    signedInUser: SignedInGoogleUser?,
    onSignOut: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(
                imageVector = Icons.Default.AccountCircle,
                contentDescription = "Account"
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            val identityLabel = when (serverConfig.authMode) {
                AndroidAuthMode.FIREBASE -> signedInUser?.email ?: signedInUser?.displayName ?: "Signed in"
                AndroidAuthMode.DEV -> "Dev: ${serverConfig.devEmail}"
            }
            DropdownMenuItem(
                text = {
                    Column {
                        Text(
                            text = identityLabel,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                        )
                        Text(
                            text = serverConfig.environmentLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                onClick = { expanded = false },
                enabled = false
            )
            if (serverConfig.authMode == AndroidAuthMode.FIREBASE && signedInUser != null) {
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text("Sign Out") },
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null) },
                    onClick = {
                        expanded = false
                        onSignOut()
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DevModeSettingsDialog(
    currentConfig: ServerConfig,
    migrationInfo: PendingMigrationInfo? = null,
    canOpenMigrationDialog: Boolean = false,
    onExportLocalRoomBackup: () -> Unit = {},
    onOpenMigrationDialog: () -> Unit = {},
    onDismiss: () -> Unit,
    onSave: (ServerConfig) -> Unit
) {
    var selectedPreset by remember(currentConfig) { mutableStateOf(currentConfig.toPreset()) }
    var localBaseUrl by remember(currentConfig) {
        mutableStateOf(
            if (currentConfig.toPreset() == ServerPreset.LOCAL) {
                currentConfig.baseUrl
            } else {
                ServerConfig.DEFAULT_LOCAL_URL
            }
        )
    }
    var devEmail by remember(currentConfig) {
        mutableStateOf(currentConfig.devEmail.ifBlank { ServerConfig.DEFAULT_DEV_EMAIL })
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Developer Mode") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Backend Environment",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )

                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    ServerPreset.entries.forEachIndexed { index, preset ->
                        SegmentedButton(
                            selected = selectedPreset == preset,
                            onClick = { selectedPreset = preset },
                            shape = SegmentedButtonDefaults.itemShape(
                                index = index,
                                count = ServerPreset.entries.size
                            )
                        ) {
                            Text(
                                text = preset.label,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                when (selectedPreset) {
                    ServerPreset.CLOUD_PROD -> {
                        Text(
                            text = "Auth: Firebase Google Sign-In",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = ServerConfig.CLOUD_PROD_URL,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                        )
                    }

                    ServerPreset.CLOUD_DEV -> {
                        Text(
                            text = "Auth: Firebase Google Sign-In",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = ServerConfig.CLOUD_DEV_URL,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                        )
                    }

                    ServerPreset.LOCAL -> {
                        OutlinedTextField(
                            value = localBaseUrl,
                            onValueChange = { localBaseUrl = it },
                            label = { Text("Base URL") },
                            supportingText = {
                                Text("Emulator: http://10.0.2.2:8080 · USB adb reverse: http://127.0.0.1:8080")
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = devEmail,
                            onValueChange = { devEmail = it },
                            label = { Text("X-Dev-User-Email") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                HorizontalDivider()

                Text(
                    text = "Local Room Archive & Migration",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )

                val snapshot = migrationInfo?.snapshot
                val receipt = migrationInfo?.alreadyMigratedReceipt
                val migrationStatusText = when {
                    snapshot == null -> "Checking local Room database..."
                    !snapshot.hasData -> "No legacy local Room data found on this device."
                    receipt != null ->
                        "Migrated to ${currentConfig.environmentLabel}: " +
                            "${receipt.countersImported} counters, ${receipt.eventsImported} events " +
                            "(local Room archive preserved)."
                    else ->
                        "Pending for ${currentConfig.environmentLabel}: " +
                            "${snapshot.counterCount} counters, ${snapshot.eventCount} events."
                }

                Text(
                    text = migrationStatusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (snapshot?.hasData == true) {
                    OutlinedButton(
                        onClick = onExportLocalRoomBackup,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Export Local Room Backup")
                    }
                    if (canOpenMigrationDialog) {
                        OutlinedButton(
                            onClick = onOpenMigrationDialog,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Open Migration Dialog")
                        }
                    }
                }

                HorizontalDivider()

                Text(
                    text = "Build: ${AppVersion.fullDisplay}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val nextConfig = when (selectedPreset) {
                        ServerPreset.CLOUD_PROD -> ServerConfig(
                            baseUrl = ServerConfig.CLOUD_PROD_URL,
                            authMode = AndroidAuthMode.FIREBASE,
                            devEmail = devEmail.trim().ifBlank { ServerConfig.DEFAULT_DEV_EMAIL }
                        )

                        ServerPreset.CLOUD_DEV -> ServerConfig(
                            baseUrl = ServerConfig.CLOUD_DEV_URL,
                            authMode = AndroidAuthMode.FIREBASE,
                            devEmail = devEmail.trim().ifBlank { ServerConfig.DEFAULT_DEV_EMAIL }
                        )

                        ServerPreset.LOCAL -> ServerConfig(
                            baseUrl = localBaseUrl.trim().ifBlank { ServerConfig.DEFAULT_LOCAL_URL },
                            authMode = AndroidAuthMode.DEV,
                            devEmail = devEmail.trim().ifBlank { ServerConfig.DEFAULT_DEV_EMAIL }
                        )
                    }
                    onSave(nextConfig)
                }
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
