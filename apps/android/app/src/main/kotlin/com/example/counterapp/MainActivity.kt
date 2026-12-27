package com.example.counterapp

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.counterapp.auth.AuthCancelledException
import com.example.counterapp.auth.AuthSessionManager
import com.example.counterapp.auth.FirebaseAuthSessionManager
import com.example.counterapp.auth.SignedInGoogleUser
import com.example.counterapp.data.AndroidAuthMode
import com.example.counterapp.data.CloudCounterRepository
import com.example.counterapp.data.CounterApiClient
import com.example.counterapp.data.ServerConfig
import com.example.counterapp.data.ServerConfigStore
import com.example.counterapp.data.SharedPrefsServerConfigStore
import com.example.counterapp.data.migration.LocalMigrationCoordinator
import com.example.counterapp.data.migration.PendingMigrationInfo
import com.example.counterapp.data.migration.RoomLegacyDataSource
import com.example.counterapp.data.migration.SharedPrefsMigrationStateStore
import com.example.counterapp.ui.HistoryViewModel
import com.example.counterapp.ui.HomeViewModel
import com.example.counterapp.ui.components.DevModeSettingsDialog
import com.example.counterapp.ui.components.GoogleSignInGate
import com.example.counterapp.ui.components.MigrationDialog
import com.example.counterapp.ui.components.MigrationDialogUiState
import com.example.counterapp.ui.screens.HistoryScreen
import com.example.counterapp.ui.screens.HomeScreen
import com.example.counterapp.ui.theme.CounterAppTheme
import com.example.counterapp.util.AppVersion
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val serverConfigStore = SharedPrefsServerConfigStore(applicationContext)
        val authSessionManager = FirebaseAuthSessionManager()
        val apiClient = CounterApiClient(
            configProvider = { serverConfigStore.load() },
            idTokenProvider = { forceRefresh -> authSessionManager.getValidIdToken(forceRefresh) }
        )
        val cloudRepository = CloudCounterRepository(apiClient)
        val migrationCoordinator = LocalMigrationCoordinator(
            legacyDataSource = RoomLegacyDataSource(applicationContext),
            stateStore = SharedPrefsMigrationStateStore(applicationContext),
            apiClient = apiClient
        )

        setContent {
            CounterAppTheme {
                CounterAppRoot(
                    cloudRepository = cloudRepository,
                    serverConfigStore = serverConfigStore,
                    authSessionManager = authSessionManager,
                    migrationCoordinator = migrationCoordinator
                )
            }
        }
    }
}

@Composable
fun CounterAppRoot(
    cloudRepository: CloudCounterRepository,
    serverConfigStore: ServerConfigStore,
    authSessionManager: AuthSessionManager,
    migrationCoordinator: LocalMigrationCoordinator? = null
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val coroutineScope = rememberCoroutineScope()
    val signedInUser by authSessionManager.currentUser.collectAsStateWithLifecycle()

    var serverConfig by remember { mutableStateOf(serverConfigStore.load()) }
    var showDevModeDialog by remember { mutableStateOf(false) }
    var isSigningIn by remember { mutableStateOf(false) }
    var authErrorMessage by remember { mutableStateOf<String?>(null) }

    var migrationInfo by remember { mutableStateOf<PendingMigrationInfo?>(null) }
    var showMigrationDialog by remember { mutableStateOf(false) }
    var migrationUiState by remember { mutableStateOf<MigrationDialogUiState>(MigrationDialogUiState.Ready) }
    var backupStatusMessage by remember { mutableStateOf<String?>(null) }
    var isGeneratingBackup by remember { mutableStateOf(false) }
    var dismissedMigrationScopes by remember { mutableStateOf(setOf<String>()) }
    var migrationRefreshSignal by remember { mutableIntStateOf(0) }

    val updateServerConfig: (ServerConfig) -> Unit = { next ->
        serverConfigStore.save(next)
        serverConfig = next
        authErrorMessage = null
    }

    val requiresGoogleSignIn =
        serverConfig.authMode == AndroidAuthMode.FIREBASE && signedInUser == null

    val activeUserIdentity: String? = when (serverConfig.authMode) {
        AndroidAuthMode.FIREBASE ->
            signedInUser?.email?.takeIf { it.isNotBlank() } ?: signedInUser?.uid
        AndroidAuthMode.DEV ->
            serverConfig.devEmail.trim().ifBlank { ServerConfig.DEFAULT_DEV_EMAIL }
    }

    val activeScopeKey = activeUserIdentity?.let { "${serverConfig.normalizedBaseUrl}|$it" }

    LaunchedEffect(migrationCoordinator, requiresGoogleSignIn, serverConfig.normalizedBaseUrl, activeUserIdentity) {
        if (migrationCoordinator == null || requiresGoogleSignIn || activeUserIdentity == null) {
            showMigrationDialog = false
            return@LaunchedEffect
        }

        val info = runCatching {
            migrationCoordinator.inspectPendingMigration(
                envUrl = serverConfig.normalizedBaseUrl,
                userIdentity = activeUserIdentity
            )
        }.getOrNull()
        migrationInfo = info

        if (info?.isPending == true && activeScopeKey != null && activeScopeKey !in dismissedMigrationScopes) {
            migrationUiState = MigrationDialogUiState.Ready
            backupStatusMessage = null
            showMigrationDialog = true
        }
    }

    val shareLocalRoomBackup: () -> Unit = {
        if (migrationCoordinator != null && !isGeneratingBackup) {
            isGeneratingBackup = true
            coroutineScope.launch {
                val result = runCatching { migrationCoordinator.generateLosslessJsonBackup() }
                isGeneratingBackup = false
                result.onSuccess { jsonPayload ->
                    val sendIntent = Intent().apply {
                        action = Intent.ACTION_SEND
                        putExtra(Intent.EXTRA_TEXT, jsonPayload)
                        putExtra(Intent.EXTRA_SUBJECT, "Count It! Local Backup (JSON)")
                        type = "application/json"
                    }
                    val launched = runCatching {
                        context.startActivity(
                            Intent.createChooser(sendIntent, "Save Lossless JSON Backup")
                        )
                    }.isSuccess
                    if (launched) {
                        backupStatusMessage = "Backup share sheet opened. You can safely migrate now."
                    } else {
                        clipboardManager.setText(AnnotatedString(jsonPayload))
                        backupStatusMessage = "Backup JSON copied to clipboard."
                    }
                }.onFailure { err ->
                    backupStatusMessage = "Backup failed: ${err.message ?: "Unknown error"}"
                }
            }
        }
    }

    val copyLocalRoomBackup: () -> Unit = {
        if (migrationCoordinator != null && !isGeneratingBackup) {
            isGeneratingBackup = true
            coroutineScope.launch {
                val result = runCatching { migrationCoordinator.generateLosslessJsonBackup() }
                isGeneratingBackup = false
                result.onSuccess { jsonPayload ->
                    clipboardManager.setText(AnnotatedString(jsonPayload))
                    backupStatusMessage = "Lossless backup JSON copied to clipboard."
                }.onFailure { err ->
                    backupStatusMessage = "Backup failed: ${err.message ?: "Unknown error"}"
                }
            }
        }
    }

    if (requiresGoogleSignIn) {
        GoogleSignInGate(
            serverConfig = serverConfig,
            isSigningIn = isSigningIn,
            errorMessage = authErrorMessage,
            onSignIn = {
                if (!isSigningIn) {
                    isSigningIn = true
                    authErrorMessage = null
                    coroutineScope.launch {
                        val result = authSessionManager.signInWithGoogle(context)
                        isSigningIn = false
                        result.onFailure { err ->
                            if (err !is AuthCancelledException) {
                                authErrorMessage = err.message ?: "Google Sign-In failed"
                            }
                        }
                    }
                }
            },
            onLongPressTitle = { showDevModeDialog = true },
            onOpenDevMode = { showDevModeDialog = true },
            onSwitchToProd = { updateServerConfig(ServerConfig()) }
        )
    } else {
        AppNavigation(
            cloudRepository = cloudRepository,
            serverConfig = serverConfig,
            signedInUser = signedInUser,
            hasPendingLocalMigration = migrationInfo?.isPending == true,
            migrationRefreshSignal = migrationRefreshSignal,
            onOpenMigrationDialog = {
                migrationUiState = MigrationDialogUiState.Ready
                backupStatusMessage = null
                showMigrationDialog = true
            },
            onLongPressTitle = { showDevModeDialog = true },
            onOpenDevMode = { showDevModeDialog = true },
            onSwitchToProd = { updateServerConfig(ServerConfig()) },
            onSignOut = {
                coroutineScope.launch {
                    authSessionManager.signOut(context)
                }
            }
        )
    }

    if (showMigrationDialog && migrationInfo != null && activeUserIdentity != null && migrationCoordinator != null) {
        MigrationDialog(
            snapshot = migrationInfo!!.snapshot,
            environmentLabel = serverConfig.environmentLabel,
            userIdentity = activeUserIdentity,
            uiState = migrationUiState,
            backupStatusMessage = backupStatusMessage,
            isGeneratingBackup = isGeneratingBackup,
            onShareJsonBackup = shareLocalRoomBackup,
            onCopyJsonBackup = copyLocalRoomBackup,
            onMigrateNow = {
                if (migrationUiState !is MigrationDialogUiState.Migrating) {
                    migrationUiState = MigrationDialogUiState.Migrating
                    coroutineScope.launch {
                        val result = runCatching {
                            migrationCoordinator.executeMigration(
                                envUrl = serverConfig.normalizedBaseUrl,
                                userIdentity = activeUserIdentity,
                                sourceAppVersion = AppVersion.versionName
                            )
                        }
                        result.onSuccess { execResult ->
                            migrationUiState = MigrationDialogUiState.Success(
                                countersImported = execResult.countersImported,
                                eventsImported = execResult.eventsImported,
                                replayed = execResult.replayed
                            )
                            migrationInfo = runCatching {
                                migrationCoordinator.inspectPendingMigration(
                                    envUrl = serverConfig.normalizedBaseUrl,
                                    userIdentity = activeUserIdentity
                                )
                            }.getOrElse { migrationInfo }
                            migrationRefreshSignal += 1
                        }.onFailure { err ->
                            migrationUiState = MigrationDialogUiState.Error(
                                err.message ?: "Migration failed. Please check your connection and retry."
                            )
                        }
                    }
                }
            },
            onSkipForNow = {
                if (activeScopeKey != null) {
                    dismissedMigrationScopes = dismissedMigrationScopes + activeScopeKey
                }
                showMigrationDialog = false
            },
            onDone = {
                showMigrationDialog = false
            }
        )
    }

    if (showDevModeDialog) {
        DevModeSettingsDialog(
            currentConfig = serverConfig,
            migrationInfo = migrationInfo,
            canOpenMigrationDialog = !requiresGoogleSignIn && activeUserIdentity != null && migrationCoordinator != null,
            onExportLocalRoomBackup = shareLocalRoomBackup,
            onOpenMigrationDialog = {
                showDevModeDialog = false
                migrationUiState = MigrationDialogUiState.Ready
                backupStatusMessage = null
                showMigrationDialog = true
            },
            onDismiss = { showDevModeDialog = false },
            onSave = { nextConfig ->
                updateServerConfig(nextConfig)
                showDevModeDialog = false
            }
        )
    }
}

@Composable
fun AppNavigation(
    cloudRepository: CloudCounterRepository,
    serverConfig: ServerConfig = ServerConfig(),
    signedInUser: SignedInGoogleUser? = null,
    hasPendingLocalMigration: Boolean = false,
    migrationRefreshSignal: Int = 0,
    onOpenMigrationDialog: () -> Unit = {},
    onLongPressTitle: () -> Unit = {},
    onOpenDevMode: () -> Unit = {},
    onSwitchToProd: () -> Unit = {},
    onSignOut: () -> Unit = {}
) {
    val navController = rememberNavController()

    NavHost(navController = navController, startDestination = "home") {
        composable("home") {
            val viewModel: HomeViewModel = viewModel(
                factory = object : ViewModelProvider.Factory {
                    override fun <T : ViewModel> create(modelClass: Class<T>): T {
                        @Suppress("UNCHECKED_CAST")
                        return HomeViewModel(cloudRepository) as T
                    }
                }
            )
            var hasObservedInitialConfig by remember { mutableStateOf(false) }
            LaunchedEffect(serverConfig, signedInUser?.uid, migrationRefreshSignal) {
                if (hasObservedInitialConfig) {
                    viewModel.refresh()
                } else {
                    hasObservedInitialConfig = true
                }
            }
            HomeScreen(
                viewModel = viewModel,
                onNavigateToHistory = { id -> navController.navigate("history/$id") },
                serverConfig = serverConfig,
                signedInUser = signedInUser,
                hasPendingLocalMigration = hasPendingLocalMigration,
                onOpenMigrationDialog = onOpenMigrationDialog,
                onLongPressTitle = onLongPressTitle,
                onOpenDevMode = onOpenDevMode,
                onSwitchToProd = onSwitchToProd,
                onSignOut = onSignOut
            )
        }
        composable(
            "history/{counterId}",
            arguments = listOf(navArgument("counterId") { type = NavType.StringType })
        ) { backStackEntry ->
            val counterId = backStackEntry.arguments?.getString("counterId").orEmpty()
            val viewModel: HistoryViewModel = viewModel(
                factory = object : ViewModelProvider.Factory {
                    override fun <T : ViewModel> create(modelClass: Class<T>): T {
                        @Suppress("UNCHECKED_CAST")
                        return HistoryViewModel(cloudRepository, counterId) as T
                    }
                }
            )
            HistoryScreen(
                viewModel = viewModel,
                onBack = { navController.popBackStack() }
            )
        }
    }
}
