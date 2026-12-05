package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.R
import com.example.data.auth.signOutGoogle
import com.example.model.AgentStatus
import com.example.model.BackgroundStyle
import com.example.ui.viewmodel.StudioBanner
import com.example.ui.viewmodel.StudioViewModel
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.auth
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudioHomeScreen(
    viewModel: StudioViewModel,
    onExitLocalMode: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val directKeys by viewModel.directKeys.collectAsStateWithLifecycle()
    val deviceFlowState by viewModel.deviceFlowState.collectAsStateWithLifecycle()
    val githubSession by viewModel.githubSession.collectAsStateWithLifecycle()
    val appearance by viewModel.appearance.collectAsStateWithLifecycle()
    val repos by viewModel.filteredRepos.collectAsStateWithLifecycle()
    val repoSearch by viewModel.repoSearchQuery.collectAsStateWithLifecycle()
    val repoFilter by viewModel.repoFilter.collectAsStateWithLifecycle()
    val activeRepo by viewModel.activeRepo.collectAsStateWithLifecycle()
    val branches by viewModel.branches.collectAsStateWithLifecycle()
    val activeBranch by viewModel.activeBranch.collectAsStateWithLifecycle()
    val agentStatus by viewModel.agentStatus.collectAsStateWithLifecycle()
    val tokenUsage by viewModel.tokenUsage.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val pendingPlan by viewModel.pendingPlan.collectAsStateWithLifecycle()
    val pendingConfirmation by viewModel.pendingConfirmation.collectAsStateWithLifecycle()
    val banner by viewModel.banner.collectAsStateWithLifecycle()
    val availableModels by viewModel.availableModels.collectAsStateWithLifecycle()
    val modelWarning by viewModel.modelWarning.collectAsStateWithLifecycle()
    val repoProposal by viewModel.repoProposal.collectAsStateWithLifecycle()
    val conversations by viewModel.conversations.collectAsStateWithLifecycle()
    val activeConvId by viewModel.activeConversationId.collectAsStateWithLifecycle()
    val isBusyLoading by viewModel.isBusyLoading.collectAsStateWithLifecycle()

    var showPatDialog by remember { mutableStateOf(false) }
    var showDeviceFlowDialog by remember { mutableStateOf(false) }
    var inputText by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(githubSession.connected) {
        if (githubSession.connected) {
            showDeviceFlowDialog = false
        }
    }

    val firebaseUser = remember(context) {
        runCatching {
            if (FirebaseApp.getApps(context).isNotEmpty()) Firebase.auth.currentUser else null
        }.getOrNull()
    }
    val isAgentBusy = agentStatus != AgentStatus.Idle && agentStatus != AgentStatus.AwaitingApproval

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    pendingConfirmation?.let { conf ->
        DestructiveConfirmationDialog(
            confirmation = conf,
            onResolve = { approved -> viewModel.resolveConfirmation(approved) },
        )
    }

    if (showPatDialog) {
        GitHubPatFallbackDialog(
            onDismiss = { showPatDialog = false },
            onSubmitToken = { token -> viewModel.connectGitHubWithToken(token) },
        )
    }

    if (showDeviceFlowDialog) {
        GitHubDeviceFlowDialog(
            savedClientId = preferences.githubClientId,
            state = deviceFlowState,
            onStartFlow = { clientId -> viewModel.startGitHubDeviceFlow(clientId) },
            onCancelFlow = { viewModel.cancelGitHubDeviceFlow() },
            onDismiss = { showDeviceFlowDialog = false },
        )
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            StudioDrawerSheet(
                isFirebaseSignedIn = firebaseUser != null,
                googleUserName = firebaseUser?.displayName.orEmpty(),
                googleUserEmail = firebaseUser?.email.orEmpty(),
                googlePhotoUrl = firebaseUser?.photoUrl?.toString(),
                githubSession = githubSession,
                repos = repos,
                repoSearchQuery = repoSearch,
                repoFilter = repoFilter,
                activeRepo = activeRepo,
                branches = branches,
                activeBranch = activeBranch,
                preferences = preferences,
                directKeys = directKeys,
                appearance = appearance,
                availableModels = availableModels,
                modelWarning = modelWarning,
                repoProposal = repoProposal,
                conversations = conversations,
                activeConversationId = activeConvId,
                isBusy = isBusyLoading || isAgentBusy,
                onConnectGitHubDeviceFlow = { showDeviceFlowDialog = true },
                onConnectGitHubOAuth = { viewModel.startGitHubOAuth(context) },
                onConnectGitHubPat = { showPatDialog = true },
                onDisconnectGitHub = { viewModel.disconnectGitHub() },
                onGoogleSignOut = {
                    if (firebaseUser != null) {
                        signOutGoogle(credentialManager, scope)
                    } else {
                        onExitLocalMode()
                    }
                },
                onRefreshRepos = { viewModel.refreshRepos() },
                onRepoSearchChange = { viewModel.updateRepoSearch(it) },
                onRepoFilterChange = { viewModel.updateRepoFilter(it) },
                onSelectRepo = { viewModel.selectRepository(it) },
                onSelectBranch = { viewModel.selectBranch(it) },
                onInspectRepo = { viewModel.inspectActiveRepository() },
                onSuggestRepoWithAi = { viewModel.suggestNewRepoWithAi(it) },
                onClearRepoProposal = { viewModel.clearRepoProposal() },
                onCreateNewRepo = { req ->
                    viewModel.createNewRepository(req) {
                        scope.launch { drawerState.close() }
                    }
                },
                onUpdatePreferences = { viewModel.updatePreferences(it) },
                onSaveDirectKeys = { gKey, lKey, lBase -> viewModel.saveDirectKeys(gKey, lKey, lBase) },
                onUpdateAppearance = { style, uri -> viewModel.updateAppearance(style, uri) },
                onFetchModels = { viewModel.fetchModelsAndValidate() },
                onNewConversation = { viewModel.startNewConversation() },
                onSelectConversation = { viewModel.selectConversation(it) },
                onDeleteConversation = { viewModel.deleteConversation(it) },
                onCloseDrawer = { scope.launch { drawerState.close() } },
            )
        },
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Optional gradient or custom photo picker background
            when (appearance.backgroundStyle) {
                BackgroundStyle.SOLID -> {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
                }
                BackgroundStyle.GRADIENT -> {
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    MaterialTheme.colorScheme.background,
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                    MaterialTheme.colorScheme.background,
                                )
                            )
                        )
                    )
                }
                BackgroundStyle.CUSTOM_IMAGE -> {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
                    if (appearance.customBackgroundUri.isNotBlank()) {
                        AsyncImage(
                            model = appearance.customBackgroundUri,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize().alpha(0.18f),
                        )
                    }
                }
            }

            Scaffold(
                containerColor = androidx.compose.ui.graphics.Color.Transparent,
                contentWindowInsets = WindowInsets.safeDrawing,
                topBar = {
                    Column {
                        TopAppBar(
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                            ),
                            navigationIcon = {
                                IconButton(
                                    onClick = { scope.launch { drawerState.open() } },
                                    modifier = Modifier.testTag("menu_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Menu,
                                        contentDescription = "فتح القائمة الجانبية",
                                    )
                                }
                            },
                            title = {
                                Column {
                                    Text(
                                        text = stringResource(R.string.app_name),
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val sub = if (activeRepo != null) {
                                        "${activeRepo?.fullName} • ${activeBranch.ifBlank { activeRepo?.defaultBranch.orEmpty() }}"
                                    } else {
                                        "النموذج: ${preferences.selectedModel}"
                                    }
                                    Text(
                                        text = sub,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            },
                            actions = {
                                IconButton(
                                    onClick = { viewModel.startNewConversation() },
                                    modifier = Modifier.testTag("new_chat_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.AddComment,
                                        contentDescription = "محادثة جديدة",
                                    )
                                }
                            },
                        )
                        LiveStatusBar(
                            status = agentStatus,
                            tokenUsage = tokenUsage,
                            onStopClick = { viewModel.stopGeneration() },
                        )
                    }
                },
                bottomBar = {
                    ChatComposerBar(
                        text = inputText,
                        onTextChange = { inputText = it },
                        enabled = !isAgentBusy && pendingPlan == null,
                        executionModeLabel = preferences.resolvedExecutionMode().labelAr,
                        googleSearchEnabled = preferences.googleSearchEnabled,
                        onToggleSearch = {
                            viewModel.updatePreferences { it.copy(googleSearchEnabled = !it.googleSearchEnabled) }
                        },
                        onSend = {
                            val toSend = inputText
                            inputText = ""
                            viewModel.sendUserMessage(toSend)
                        },
                    )
                },
            ) { innerPadding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    banner?.let { activeBanner ->
                        BannerCard(
                            banner = activeBanner,
                            onDismiss = { viewModel.clearBanner() },
                        )
                    }

                    if (messages.isEmpty() && pendingPlan == null) {
                        WelcomeEmptyState(
                            githubConnected = githubSession.connected,
                            activeRepoName = activeRepo?.fullName,
                            onOpenDrawer = { scope.launch { drawerState.open() } },
                            onQuickPrompt = { prompt -> viewModel.sendUserMessage(prompt) },
                            modifier = Modifier
                                .weight(1f)
                                .widthIn(max = 680.dp),
                        )
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .weight(1f)
                                .widthIn(max = 720.dp)
                                .fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            items(messages, key = { it.id }) { msg ->
                                ChatMessageCard(
                                    message = msg,
                                    themeMode = preferences.resolvedThemeMode(),
                                    onUndoChange = { msgId, change -> viewModel.undoFileChange(msgId, change) },
                                )
                            }
                            pendingPlan?.let { plan ->
                                item(key = "pending_plan_${plan.id}") {
                                    PlanApprovalCard(
                                        plan = plan,
                                        onSelectOption = { viewModel.selectPlanOption(it) },
                                        onApprove = { viewModel.approvePendingPlan() },
                                        onReject = { viewModel.rejectPendingPlan() },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WelcomeEmptyState(
    githubConnected: Boolean,
    activeRepoName: String?,
    onOpenDrawer: () -> Unit,
    onQuickPrompt: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Image(
            painter = painterResource(id = R.drawable.img_studio_hero_1796384554015),
            contentDescription = "استوديو الكود الذكي",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxWidth()
                .height(150.dp)
                .clip(RoundedCornerShape(20.dp)),
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = if (activeRepoName != null) {
                "المستودع $activeRepoName جاهز"
            } else {
                "أهلاً بك في استوديو الكود الذكي"
            },
            style = MaterialTheme.typography.titleLarge,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (!githubConnected) {
                "افتح القائمة العلوية لربط حساب GitHub أو ابدأ مباشرة بسؤال تقني مدعوم ببحث Google الفوري."
            } else if (activeRepoName == null) {
                "اختر مستودعاً من القائمة العلوية لفحصه تلقائياً، أو أنشئ مستودعاً جديداً عبر «دعه يقترح»."
            } else {
                "اكتب ما تريد بناءه أو تعديله وسأشرح لك الخطة أو أنفذها حسب إعدادك."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AssistChip(
                onClick = onOpenDrawer,
                leadingIcon = { Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp)) },
                label = { Text("فتح القائمة والمستودعات") },
            )
            AssistChip(
                onClick = { onQuickPrompt("ما أحدث إصدارات Jetpack Compose وKotlin المستقرة حالياً؟") },
                leadingIcon = { Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp)) },
                label = { Text("بحث تقني حي") },
            )
        }
    }
}

@Composable
private fun BannerCard(
    banner: StudioBanner,
    onDismiss: () -> Unit,
) {
    val isError = banner is StudioBanner.Error
    val containerColor = if (isError) {
        MaterialTheme.colorScheme.error.copy(alpha = 0.14f)
    } else {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
    }
    val borderColor = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor.copy(alpha = 0.55f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                val msg = when (banner) {
                    is StudioBanner.Error -> banner.message
                    is StudioBanner.Info -> banner.message
                }
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
                if (banner is StudioBanner.Error && banner.hint.isNotBlank()) {
                    Text(
                        text = "الحل المقترح: ${banner.hint}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Outlined.Close, contentDescription = "إغلاق التنبيه", modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun ChatComposerBar(
    text: String,
    onTextChange: (String) -> Unit,
    enabled: Boolean,
    executionModeLabel: String,
    googleSearchEnabled: Boolean,
    onToggleSearch: () -> Unit,
    onSend: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        tonalElevation = 4.dp,
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Text(
                        text = "الوضع: $executionModeLabel",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                AssistChip(
                    onClick = onToggleSearch,
                    label = {
                        Text(
                            if (googleSearchEnabled) "بحث Google: مفعّل" else "بحث Google: معطّل",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    },
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = text,
                    onValueChange = onTextChange,
                    placeholder = { Text(stringResource(R.string.send_message_hint)) },
                    maxLines = 5,
                    shape = RoundedCornerShape(18.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("chat_input_field"),
                )
                FilledIconButton(
                    onClick = onSend,
                    enabled = enabled && text.isNotBlank(),
                    shape = CircleShape,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    modifier = Modifier
                        .size(50.dp)
                        .testTag("send_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = "إرسال",
                    )
                }
            }
        }
    }
}
