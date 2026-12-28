package com.example.counterapp

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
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
import com.example.counterapp.data.sync.FilePendingIncrementStore
import com.example.counterapp.data.sync.IncrementSyncCoordinator
import com.example.counterapp.data.sync.SyncStatus
import com.example.counterapp.data.sync.resolveActiveSyncScopeKey
import com.example.counterapp.ui.HistoryViewModel
import com.example.counterapp.ui.HomeViewModel
import com.example.counterapp.ui.components.DevModeSettingsDialog
import com.example.counterapp.ui.components.GoogleSignInGate
import com.example.counterapp.ui.screens.HistoryScreen
import com.example.counterapp.ui.screens.HomeScreen
import com.example.counterapp.ui.theme.CounterAppTheme
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val HISTORY_FLUSH_TIMEOUT_MS = 2_000L

private class AppContainer(appContext: Context) {
    val serverConfigStore: ServerConfigStore = SharedPrefsServerConfigStore(appContext)
    val authSessionManager: AuthSessionManager = FirebaseAuthSessionManager()
    val apiClient = CounterApiClient(
        configProvider = { serverConfigStore.load() },
        idTokenProvider = { forceRefresh -> authSessionManager.getValidIdToken(forceRefresh) }
    )
    val cloudRepository = CloudCounterRepository(apiClient)
    val activeScopeProvider: () -> String? = {
        resolveActiveSyncScopeKey(
            serverConfig = serverConfigStore.load(),
            signedInUser = authSessionManager.currentUser.value
        )
    }
    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pendingStoreWriteExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "pending-increment-store-io").apply { isDaemon = true }
    }
    private val pendingIncrementStore = FilePendingIncrementStore(
        file = File(appContext.filesDir, "pending_increments.json"),
        writeExecutor = pendingStoreWriteExecutor
    )
    val syncCoordinator = IncrementSyncCoordinator(
        repository = cloudRepository,
        store = pendingIncrementStore,
        scope = syncScope,
        activeScopeProvider = activeScopeProvider
    )
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Best-effort cleanup of legacy v1.0 Room DB and v2.0.0 migration prefs
        runCatching { applicationContext.deleteDatabase("counter_database") }
        runCatching { applicationContext.deleteSharedPreferences("counterapp_migration_prefs") }

        val container = getOrCreateContainer(applicationContext)

        setContent {
            CounterAppTheme {
                CounterAppRoot(
                    cloudRepository = container.cloudRepository,
                    serverConfigStore = container.serverConfigStore,
                    authSessionManager = container.authSessionManager,
                    syncCoordinator = container.syncCoordinator,
                    activeScopeKeyProvider = { container.activeScopeProvider().orEmpty() }
                )
            }
        }
    }

    companion object {
        @Volatile
        private var appContainer: AppContainer? = null

        private fun getOrCreateContainer(appContext: Context): AppContainer {
            return appContainer ?: synchronized(this) {
                appContainer ?: AppContainer(appContext.applicationContext).also {
                    appContainer = it
                }
            }
        }
    }
}

@Composable
fun CounterAppRoot(
    cloudRepository: CloudCounterRepository,
    serverConfigStore: ServerConfigStore,
    authSessionManager: AuthSessionManager,
    syncCoordinator: IncrementSyncCoordinator,
    activeScopeKeyProvider: () -> String = {
        resolveActiveSyncScopeKey(
            serverConfig = serverConfigStore.load(),
            signedInUser = authSessionManager.currentUser.value
        ).orEmpty()
    }
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()
    val signedInUser by authSessionManager.currentUser.collectAsStateWithLifecycle()

    var serverConfig by remember { mutableStateOf(serverConfigStore.load()) }
    var showDevModeDialog by remember { mutableStateOf(false) }
    var isSigningIn by remember { mutableStateOf(false) }
    var authErrorMessage by remember { mutableStateOf<String?>(null) }

    val updateServerConfig: (ServerConfig) -> Unit = { next ->
        serverConfigStore.save(next)
        serverConfig = next
        authErrorMessage = null
    }

    val activeScopeKey = resolveActiveSyncScopeKey(serverConfig, signedInUser)

    LaunchedEffect(activeScopeKey) {
        syncCoordinator.cancelRetriesExcept(activeScopeKey)
        if (activeScopeKey != null) {
            syncCoordinator.flush(activeScopeKey)
        }
    }

    DisposableEffect(lifecycleOwner, activeScopeKey) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && activeScopeKey != null) {
                syncCoordinator.flush(activeScopeKey)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val requiresGoogleSignIn =
        serverConfig.authMode == AndroidAuthMode.FIREBASE && signedInUser == null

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
            syncCoordinator = syncCoordinator,
            activeScopeKey = activeScopeKey.orEmpty(),
            activeScopeKeyProvider = activeScopeKeyProvider,
            serverConfig = serverConfig,
            signedInUser = signedInUser,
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

    if (showDevModeDialog) {
        DevModeSettingsDialog(
            currentConfig = serverConfig,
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
    syncCoordinator: IncrementSyncCoordinator,
    activeScopeKey: String,
    activeScopeKeyProvider: () -> String = { activeScopeKey },
    serverConfig: ServerConfig = ServerConfig(),
    signedInUser: SignedInGoogleUser? = null,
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
                        return HomeViewModel(
                            repository = cloudRepository,
                            syncCoordinator = syncCoordinator,
                            activeScopeKeyProvider = activeScopeKeyProvider
                        ) as T
                    }
                }
            )
            var hasObservedInitialConfig by remember { mutableStateOf(false) }
            LaunchedEffect(activeScopeKey) {
                viewModel.onScopeChanged(activeScopeKey)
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
                        return HistoryViewModel(
                            repository = cloudRepository,
                            counterId = counterId,
                            beforeLoadFlush = {
                                val scopeKey = activeScopeKeyProvider()
                                if (scopeKey.isNotEmpty() &&
                                    syncCoordinator.getPendingForCounter(scopeKey, counterId).isNotEmpty() &&
                                    syncCoordinator.getSyncStatus(scopeKey) !is SyncStatus.PendingRetry
                                ) {
                                    withTimeoutOrNull(HISTORY_FLUSH_TIMEOUT_MS) {
                                        syncCoordinator.flushAndAwait(scopeKey)
                                    }
                                }
                            }
                        ) as T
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
