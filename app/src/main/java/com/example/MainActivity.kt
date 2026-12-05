package com.example

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.core.configureAppCheck
import com.example.data.ai.AgentAiEngine
import com.example.data.auth.GitHubAuthStorage
import com.example.data.auth.SecureKeyStorage
import com.example.data.auth.attemptAutoSignIn
import com.example.data.firestore.StudioFirestoreRepository
import com.example.data.github.GitHubApiClient
import com.example.ui.AuthScreen
import com.example.ui.StudioHomeScreen
import com.example.ui.theme.SmartCodeStudioTheme
import com.example.ui.viewmodel.StudioViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class MainActivity : ComponentActivity() {
    private val pendingOAuthUri = MutableStateFlow<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure App Check with launch intent before any UI or Firebase operations
        configureAppCheck(this, intent)

        handleIncomingIntent(intent)
        enableEdgeToEdge()

        setContent {
            val oauthUri by pendingOAuthUri.asStateFlow().collectAsStateWithLifecycle()
            AppContent(
                pendingOAuthUri = oauthUri,
                onOAuthUriConsumed = { pendingOAuthUri.value = null },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme == "smartcodestudio" && data.host == "oauth") {
            pendingOAuthUri.value = data
        }
    }
}

@Composable
fun AppContent(
    pendingOAuthUri: Uri?,
    onOAuthUriConsumed: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val firebaseReady = remember(context) {
        runCatching {
            com.google.firebase.FirebaseApp.getApps(context).isNotEmpty() ||
                com.google.firebase.FirebaseApp.initializeApp(context) != null
        }.getOrDefault(false)
    }

    var currentUser by remember {
        mutableStateOf(
            if (firebaseReady) runCatching { Firebase.auth.currentUser }.getOrNull() else null
        )
    }
    var localGuestMode by remember { mutableStateOf(false) }

    if (firebaseReady) {
        DisposableEffect(Unit) {
            val auth = Firebase.auth
            val listener = FirebaseAuth.AuthStateListener { state ->
                currentUser = state.currentUser
            }
            auth.addAuthStateListener(listener)
            onDispose {
                auth.removeAuthStateListener(listener)
            }
        }

        LaunchedEffect(Unit) {
            if (runCatching { Firebase.auth.currentUser }.getOrNull() == null) {
                attemptAutoSignIn(
                    context = context,
                    credentialManager = credentialManager,
                    onAuthSuccess = { currentUser = Firebase.auth.currentUser },
                    onUnauthenticated = {},
                    scope = scope,
                )
            }
        }
    }

    val user = currentUser
    if (user == null && !localGuestMode) {
        SmartCodeStudioTheme {
            AuthScreen(
                onAuthSuccess = {
                    if (firebaseReady) {
                        currentUser = runCatching { Firebase.auth.currentUser }.getOrNull()
                    }
                },
                firebaseConfigured = firebaseReady,
                onContinueLocalOnly = { localGuestMode = true },
            )
        }
    } else {
        val uid = user?.uid ?: "local-studio-user"
        key(uid, firebaseReady) {
            val viewModel: StudioViewModel = viewModel(
                key = "$uid-$firebaseReady",
                factory = viewModelFactory {
                    initializer {
                        val app = checkNotNull(this[APPLICATION_KEY]) {
                            "APPLICATION_KEY missing from CreationExtras"
                        }
                        val repo = if (firebaseReady && user != null) {
                            val dbId = app.getString(R.string.firestore_database_id)
                            StudioFirestoreRepository(FirebaseFirestore.getInstance(dbId))
                        } else {
                            null
                        }
                        StudioViewModel(
                            currentUserId = uid,
                            firestoreRepo = repo,
                            githubStorage = GitHubAuthStorage(app),
                            secureKeys = SecureKeyStorage(app),
                            githubApi = GitHubApiClient(),
                            aiEngine = AgentAiEngine(),
                        )
                    }
                },
            )

            LaunchedEffect(pendingOAuthUri) {
                if (pendingOAuthUri != null) {
                    viewModel.handleOAuthCallbackUri(pendingOAuthUri)
                    onOAuthUriConsumed()
                }
            }

            val prefs by viewModel.preferences.collectAsStateWithLifecycle()
            SmartCodeStudioTheme(
                themeMode = prefs.resolvedThemeMode(),
                accentPalette = prefs.resolvedAccentPalette(),
            ) {
                StudioHomeScreen(
                    viewModel = viewModel,
                    onExitLocalMode = { localGuestMode = false },
                )
            }
        }
    }
}
