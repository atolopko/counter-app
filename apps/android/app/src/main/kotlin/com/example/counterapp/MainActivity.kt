package com.example.counterapp

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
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
import com.example.counterapp.ui.HistoryViewModel
import com.example.counterapp.ui.HomeViewModel
import com.example.counterapp.ui.components.DevModeSettingsDialog
import com.example.counterapp.ui.components.GoogleSignInGate
import com.example.counterapp.ui.screens.HistoryScreen
import com.example.counterapp.ui.screens.HomeScreen
import com.example.counterapp.ui.theme.CounterAppTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Best-effort cleanup of legacy v1.0 Room DB and v2.0.0 migration prefs
        runCatching { applicationContext.deleteDatabase("counter_database") }
        runCatching { applicationContext.deleteSharedPreferences("counterapp_migration_prefs") }

        val serverConfigStore = SharedPrefsServerConfigStore(applicationContext)
        val authSessionManager = FirebaseAuthSessionManager()
        val apiClient = CounterApiClient(
            configProvider = { serverConfigStore.load() },
            idTokenProvider = { forceRefresh -> authSessionManager.getValidIdToken(forceRefresh) }
        )
        val cloudRepository = CloudCounterRepository(apiClient)

        setContent {
            CounterAppTheme {
                CounterAppRoot(
                    cloudRepository = cloudRepository,
                    serverConfigStore = serverConfigStore,
                    authSessionManager = authSessionManager
                )
            }
        }
    }
}

@Composable
fun CounterAppRoot(
    cloudRepository: CloudCounterRepository,
    serverConfigStore: ServerConfigStore,
    authSessionManager: AuthSessionManager
) {
    val context = LocalContext.current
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
                        return HomeViewModel(cloudRepository) as T
                    }
                }
            )
            var hasObservedInitialConfig by remember { mutableStateOf(false) }
            LaunchedEffect(serverConfig, signedInUser?.uid) {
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
