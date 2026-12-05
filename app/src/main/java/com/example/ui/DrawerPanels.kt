package com.example.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.auth.DirectKeysState
import com.example.data.auth.GitHubSessionState
import com.example.data.auth.LocalAppearanceState
import com.example.model.AccentPalette
import com.example.model.BackgroundStyle
import com.example.model.Conversation
import com.example.model.ExecutionMode
import com.example.model.GitHubBranch
import com.example.model.GitHubRepo
import com.example.model.ModelInfo
import com.example.model.NewRepoRequest
import com.example.model.RepoAiProposal
import com.example.model.RepoFilter
import com.example.model.ThemeMode
import com.example.model.UserPreferences
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun StudioDrawerSheet(
    isFirebaseSignedIn: Boolean,
    googleUserName: String,
    googleUserEmail: String,
    googlePhotoUrl: String?,
    githubSession: GitHubSessionState,
    repos: List<GitHubRepo>,
    repoSearchQuery: String,
    repoFilter: RepoFilter,
    activeRepo: GitHubRepo?,
    branches: List<GitHubBranch>,
    activeBranch: String,
    preferences: UserPreferences,
    directKeys: DirectKeysState,
    appearance: LocalAppearanceState,
    availableModels: List<ModelInfo>,
    modelWarning: String?,
    repoProposal: RepoAiProposal?,
    conversations: List<Conversation>,
    activeConversationId: String,
    isBusy: Boolean,
    onConnectGitHubDeviceFlow: () -> Unit,
    onConnectGitHubOAuth: () -> Unit,
    onConnectGitHubPat: () -> Unit,
    onDisconnectGitHub: () -> Unit,
    onGoogleSignOut: () -> Unit,
    onRefreshRepos: () -> Unit,
    onRepoSearchChange: (String) -> Unit,
    onRepoFilterChange: (RepoFilter) -> Unit,
    onSelectRepo: (GitHubRepo) -> Unit,
    onSelectBranch: (String) -> Unit,
    onInspectRepo: () -> Unit,
    onSuggestRepoWithAi: (String) -> Unit,
    onClearRepoProposal: () -> Unit,
    onCreateNewRepo: (NewRepoRequest) -> Unit,
    onUpdatePreferences: ((UserPreferences) -> UserPreferences) -> Unit,
    onSaveDirectKeys: (String, String, String) -> Unit,
    onUpdateAppearance: (BackgroundStyle, String) -> Unit,
    onFetchModels: () -> Unit,
    onNewConversation: () -> Unit,
    onSelectConversation: (Conversation) -> Unit,
    onDeleteConversation: (String) -> Unit,
    onCloseDrawer: () -> Unit,
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf(
        "ربط GitHub" to Icons.Outlined.CloudDone,
        "مستودع جديد" to Icons.Outlined.AddCircleOutline,
        "مستودع موجود" to Icons.Outlined.FolderOpen,
        "الإعدادات" to Icons.Outlined.Settings,
    )

    ModalDrawerSheet(
        modifier = Modifier
            .fillMaxHeight()
            .width(340.dp),
        drawerContainerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(modifier = Modifier.fillMaxHeight()) {
            // Drawer Header
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            ) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "لوحة التحكم والمستودعات",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            ScrollableTabRow(
                selectedTabIndex = selectedTab,
                edgePadding = 12.dp,
                containerColor = MaterialTheme.colorScheme.surface,
            ) {
                tabs.forEachIndexed { idx, (label, icon) ->
                    Tab(
                        selected = selectedTab == idx,
                        onClick = { selectedTab = idx },
                        text = { Text(label, maxLines = 1) },
                        icon = { Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                when (selectedTab) {
                    0 -> GitHubConnectionTab(
                        githubSession = githubSession,
                        isFirebaseSignedIn = isFirebaseSignedIn,
                        googleUserName = googleUserName,
                        googleUserEmail = googleUserEmail,
                        googlePhotoUrl = googlePhotoUrl,
                        hasWorkerUrl = preferences.workerBaseUrl.isNotBlank(),
                        onConnectGitHubDeviceFlow = onConnectGitHubDeviceFlow,
                        onConnectGitHubOAuth = onConnectGitHubOAuth,
                        onConnectGitHubPat = onConnectGitHubPat,
                        onDisconnectGitHub = onDisconnectGitHub,
                        onGoogleSignOut = onGoogleSignOut,
                    )
                    1 -> NewRepoTab(
                        githubConnected = githubSession.connected,
                        isBusy = isBusy,
                        proposal = repoProposal,
                        onSuggestWithAi = onSuggestRepoWithAi,
                        onClearProposal = onClearRepoProposal,
                        onCreateRepo = onCreateNewRepo,
                    )
                    2 -> ExistingReposTab(
                        githubConnected = githubSession.connected,
                        repos = repos,
                        searchQuery = repoSearchQuery,
                        filter = repoFilter,
                        activeRepo = activeRepo,
                        branches = branches,
                        activeBranch = activeBranch,
                        onRefresh = onRefreshRepos,
                        onSearchChange = onRepoSearchChange,
                        onFilterChange = onRepoFilterChange,
                        onSelectRepo = {
                            onSelectRepo(it)
                            onCloseDrawer()
                        },
                        onSelectBranch = onSelectBranch,
                        onInspectRepo = {
                            onInspectRepo()
                            onCloseDrawer()
                        },
                    )
                    3 -> SettingsTab(
                        preferences = preferences,
                        directKeys = directKeys,
                        isFirebaseConfigured = isFirebaseSignedIn || runCatching { com.google.firebase.FirebaseApp.getInstance() }.isSuccess,
                        appearance = appearance,
                        availableModels = availableModels,
                        modelWarning = modelWarning,
                        conversations = conversations,
                        activeConversationId = activeConversationId,
                        onUpdatePreferences = onUpdatePreferences,
                        onSaveDirectKeys = onSaveDirectKeys,
                        onUpdateAppearance = onUpdateAppearance,
                        onFetchModels = onFetchModels,
                        onNewConversation = {
                            onNewConversation()
                            onCloseDrawer()
                        },
                        onSelectConversation = {
                            onSelectConversation(it)
                            onCloseDrawer()
                        },
                        onDeleteConversation = onDeleteConversation,
                    )
                }
            }
        }
    }
}

@Composable
private fun GitHubConnectionTab(
    githubSession: GitHubSessionState,
    isFirebaseSignedIn: Boolean,
    googleUserName: String,
    googleUserEmail: String,
    googlePhotoUrl: String?,
    hasWorkerUrl: Boolean,
    onConnectGitHubDeviceFlow: () -> Unit,
    onConnectGitHubOAuth: () -> Unit,
    onConnectGitHubPat: () -> Unit,
    onDisconnectGitHub: () -> Unit,
    onGoogleSignOut: () -> Unit,
) {
    Text(
        text = "حساب GitHub",
        style = MaterialTheme.typography.titleMedium,
    )

    if (githubSession.connected && githubSession.user != null) {
        val u = githubSession.user
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AsyncImage(
                        model = u.avatarUrl,
                        contentDescription = "صورة حساب GitHub",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = u.name.ifBlank { u.login },
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "@${u.login}",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = MaterialTheme.colorScheme.primary,
                        )
                        if (u.email.isNotBlank()) {
                            Text(
                                text = u.email,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                OutlinedButton(
                    onClick = onDisconnectGitHub,
                    modifier = Modifier.fillMaxWidth().height(48.dp).testTag("disconnect_github_button"),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Icon(Icons.Outlined.LinkOff, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.disconnect_github))
                }
            }
        }
    } else {
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "اربط حساب GitHub مباشرةً بدون وسيط عبر Device Flow الرسمي أو برمز مطوّر (PAT) بصلاحيتي repo و user:email.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = onConnectGitHubDeviceFlow,
                    modifier = Modifier.fillMaxWidth().height(48.dp).testTag("connect_github_button"),
                ) {
                    Icon(Icons.Outlined.CloudDone, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("ربط مباشر (Device Flow)")
                }
                OutlinedButton(
                    onClick = onConnectGitHubPat,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    Icon(Icons.Outlined.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("ربط سريع برمز مطوّر (PAT)")
                }
                if (hasWorkerUrl) {
                    TextButton(
                        onClick = onConnectGitHubOAuth,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("أو الربط عبر وسيط Worker الاختياري")
                    }
                }
            }
        }
    }

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

    Text(
        text = "هوية Google (للمزامنة فقط)",
        style = MaterialTheme.typography.titleMedium,
    )
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!googlePhotoUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = googlePhotoUrl,
                        contentDescription = "صورة حساب Google",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(40.dp).clip(CircleShape),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isFirebaseSignedIn) {
                            googleUserName.ifBlank { "مستخدم Google" }
                        } else {
                            "الوضع المحلي (بدون تسجيل Google)"
                        },
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (isFirebaseSignedIn && googleUserEmail.isNotBlank()) {
                        Text(
                            text = googleUserEmail,
                            style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Text(
                text = if (isFirebaseSignedIn) {
                    stringResource(R.string.google_identity_note)
                } else {
                    "المزامنة السحابية معطّلة في الوضع المحلي. أضف GOOGLE_SERVICES_JSON في GitHub Secrets لتفعيل تسجيل Google."
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(
                onClick = onGoogleSignOut,
                modifier = Modifier.align(Alignment.End),
            ) {
                Icon(Icons.AutoMirrored.Outlined.Logout, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (isFirebaseSignedIn) "تسجيل الخروج من Google" else "العودة لشاشة البداية")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NewRepoTab(
    githubConnected: Boolean,
    isBusy: Boolean,
    proposal: RepoAiProposal?,
    onSuggestWithAi: (String) -> Unit,
    onClearProposal: () -> Unit,
    onCreateRepo: (NewRepoRequest) -> Unit,
) {
    var ideaText by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var privateRepo by remember { mutableStateOf(false) }
    var includeReadme by remember { mutableStateOf(true) }
    var gitignoreTemplate by remember { mutableStateOf("Kotlin") }
    var licenseTemplate by remember { mutableStateOf("MIT") }
    var topicsText by remember { mutableStateOf("") }
    var includeIssueTemplates by remember { mutableStateOf(true) }
    var includeActionsCi by remember { mutableStateOf(true) }
    var enablePages by remember { mutableStateOf(false) }

    // "Let AI Suggest" Card
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Outlined.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                Text("دعه يقترح", style = MaterialTheme.typography.titleMedium)
            }
            OutlinedTextField(
                value = ideaText,
                onValueChange = { ideaText = it },
                label = { Text("صف فكرة المشروع...") },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = { onSuggestWithAi(ideaText) },
                enabled = !isBusy && ideaText.isNotBlank(),
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) {
                Text("اقتراح الاسم والهيكل بالذكاء الاصطناعي")
            }

            if (proposal != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("الاقتراح: ${proposal.suggestedName}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        Text(proposal.description, style = MaterialTheme.typography.bodySmall)
                        Text(proposal.architectureSummary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("ملفات البداية: ${proposal.starterFiles.joinToString { it.first }}", style = MaterialTheme.typography.labelSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = onClearProposal, modifier = Modifier.weight(1f)) {
                                Text("رفض")
                            }
                            Button(
                                onClick = {
                                    onCreateRepo(
                                        NewRepoRequest(
                                            name = proposal.suggestedName,
                                            description = proposal.description,
                                            privateRepo = proposal.privateRepo,
                                            includeReadme = true,
                                            gitignoreTemplate = proposal.gitignoreTemplate,
                                            licenseTemplate = proposal.licenseTemplate,
                                            topics = proposal.topics,
                                            includeIssueTemplates = includeIssueTemplates,
                                            includeActionsCi = includeActionsCi,
                                            enablePages = enablePages,
                                            starterFiles = proposal.starterFiles,
                                        )
                                    )
                                },
                                enabled = githubConnected && !isBusy,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("موافقة وإنشاء")
                            }
                        }
                    }
                }
            }
        }
    }

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Text("إنشاء مستودع مخصص", style = MaterialTheme.typography.titleMedium)

    OutlinedTextField(
        value = name,
        onValueChange = { name = it },
        label = { Text("اسم المستودع (بالإنجليزية)") },
        textStyle = LocalTextStyle.current.copy(
            textDirection = TextDirection.Ltr,
            fontFamily = JetBrainsMonoFontFamily,
        ),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = description,
        onValueChange = { description = it },
        label = { Text("الوصف") },
        maxLines = 3,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = topicsText,
        onValueChange = { topicsText = it },
        label = { Text("الموضوعات Topics (مفصولة بفاصلة)") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )

    Text("ملف .gitignore", style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("Kotlin", "Android", "Node", "Python", "Go", "None").forEach { tpl ->
            FilterChip(
                selected = gitignoreTemplate == tpl,
                onClick = { gitignoreTemplate = tpl },
                label = { Text(tpl) },
            )
        }
    }

    Text("الرخصة", style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("MIT", "Apache-2.0", "GPL-3.0", "None").forEach { lic ->
            FilterChip(
                selected = licenseTemplate == lic,
                onClick = { licenseTemplate = lic },
                label = { Text(lic) },
            )
        }
    }

    SwitchRow("مستودع خاص (Private)", privateRepo) { privateRepo = it }
    SwitchRow("إضافة README.md", includeReadme) { includeReadme = it }
    SwitchRow("قوالب Issues (Bug / Feature)", includeIssueTemplates) { includeIssueTemplates = it }
    SwitchRow("إعداد CI عبر GitHub Actions", includeActionsCi) { includeActionsCi = it }
    SwitchRow("تفعيل GitHub Pages", enablePages) { enablePages = it }

    Button(
        onClick = {
            onCreateRepo(
                NewRepoRequest(
                    name = name,
                    description = description,
                    privateRepo = privateRepo,
                    includeReadme = includeReadme,
                    gitignoreTemplate = gitignoreTemplate,
                    licenseTemplate = licenseTemplate,
                    topics = topicsText.split(",").map { it.trim() }.filter { it.isNotBlank() },
                    includeIssueTemplates = includeIssueTemplates,
                    includeActionsCi = includeActionsCi,
                    enablePages = enablePages,
                )
            )
        },
        enabled = githubConnected && !isBusy && name.isNotBlank(),
        modifier = Modifier.fillMaxWidth().height(50.dp),
    ) {
        Text(if (githubConnected) "إنشاء المستودع الآن" else "اربط GitHub أولاً")
    }
}

@Composable
private fun ExistingReposTab(
    githubConnected: Boolean,
    repos: List<GitHubRepo>,
    searchQuery: String,
    filter: RepoFilter,
    activeRepo: GitHubRepo?,
    branches: List<GitHubBranch>,
    activeBranch: String,
    onRefresh: () -> Unit,
    onSearchChange: (String) -> Unit,
    onFilterChange: (RepoFilter) -> Unit,
    onSelectRepo: (GitHubRepo) -> Unit,
    onSelectBranch: (String) -> Unit,
    onInspectRepo: () -> Unit,
) {
    if (!githubConnected) {
        Text(
            text = "اربط حساب GitHub من التبويب الأول لعرض مستودعاتك وفحصها.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text("المستودعات (${repos.size})", style = MaterialTheme.typography.titleMedium)
        IconButton(onClick = onRefresh) {
            Icon(Icons.Outlined.Refresh, contentDescription = "تحديث المستودعات")
        }
    }

    if (activeRepo != null) {
        var branchMenuExpanded by remember { mutableStateOf(false) }
        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("المستودع النشط: ${activeRepo.fullName}", style = MaterialTheme.typography.labelLarge)
                Box {
                    OutlinedButton(onClick = { branchMenuExpanded = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("الفرع: ${activeBranch.ifBlank { activeRepo.defaultBranch }}")
                    }
                    DropdownMenu(
                        expanded = branchMenuExpanded,
                        onDismissRequest = { branchMenuExpanded = false },
                    ) {
                        branches.forEach { br ->
                            DropdownMenuItem(
                                text = { Text(br.name) },
                                onClick = {
                                    onSelectBranch(br.name)
                                    branchMenuExpanded = false
                                },
                            )
                        }
                    }
                }
                Button(onClick = onInspectRepo, modifier = Modifier.fillMaxWidth()) {
                    Text("إعادة فحص المستودع وتقرير الحالة")
                }
            }
        }
    }

    OutlinedTextField(
        value = searchQuery,
        onValueChange = onSearchChange,
        label = { Text("بحث في المستودعات...") },
        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )

    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        RepoFilter.entries.forEach { f ->
            FilterChip(
                selected = filter == f,
                onClick = { onFilterChange(f) },
                label = { Text(f.labelAr) },
            )
        }
    }

    repos.forEach { repo ->
        val isSelected = activeRepo?.id == repo.id
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
            else MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(
                1.dp,
                if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
            ),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .clickable { onSelectRepo(repo) },
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = repo.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Text(
                            text = if (repo.privateRepo) "خاص" else "عام",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
                if (repo.description.isNotBlank()) {
                    Text(
                        text = repo.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = "${repo.primaryLanguage.ifBlank { "—" }} • آخر نشاط: ${repo.updatedAtIso.take(10)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsTab(
    preferences: UserPreferences,
    directKeys: DirectKeysState,
    isFirebaseConfigured: Boolean,
    appearance: LocalAppearanceState,
    availableModels: List<ModelInfo>,
    modelWarning: String?,
    conversations: List<Conversation>,
    activeConversationId: String,
    onUpdatePreferences: ((UserPreferences) -> UserPreferences) -> Unit,
    onSaveDirectKeys: (String, String, String) -> Unit,
    onUpdateAppearance: (BackgroundStyle, String) -> Unit,
    onFetchModels: () -> Unit,
    onNewConversation: () -> Unit,
    onSelectConversation: (Conversation) -> Unit,
    onDeleteConversation: (String) -> Unit,
) {
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
        onResult = { uri ->
            if (uri != null) {
                onUpdateAppearance(BackgroundStyle.CUSTOM_IMAGE, uri.toString())
            }
        }
    )

    var modelInput by remember(preferences.selectedModel) { mutableStateOf(preferences.selectedModel) }
    var workerUrlInput by remember(preferences.workerBaseUrl) { mutableStateOf(preferences.workerBaseUrl) }
    var geminiKeyInput by remember(directKeys.geminiApiKey) { mutableStateOf(directKeys.geminiApiKey) }
    var llmKeyInput by remember(directKeys.llmApiKey) { mutableStateOf(directKeys.llmApiKey) }
    var llmBaseUrlInput by remember(directKeys.llmBaseUrl) { mutableStateOf(directKeys.llmBaseUrl) }
    var showOptionalWorker by remember { mutableStateOf(preferences.workerBaseUrl.isNotBlank()) }

    Text("النموذج والاتصال المباشر", style = MaterialTheme.typography.titleMedium)

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "حالة المسارات المباشرة (بدون وسيط):",
                style = MaterialTheme.typography.labelLarge,
            )
            Text(
                text = buildString {
                    append(if (isFirebaseConfigured) "• Firebase AI Logic: مفعّل\n" else "• Firebase AI Logic: غير مدمج\n")
                    append(if (directKeys.hasGeminiKey) "• Gemini Native Direct: مفتاح مشفّر محفوظ\n" else "• Gemini Native Direct: بدون مفتاح شخصي\n")
                    append(if (directKeys.hasLlmKey) "• DeepSeek / OpenAI Direct: مفتاح مشفّر محفوظ" else "• DeepSeek / OpenAI Direct: بدون مفتاح")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    OutlinedTextField(
        value = modelInput,
        onValueChange = {
            modelInput = it
            onUpdatePreferences { p -> p.copy(selectedModel = it) }
        },
        label = { Text("معرّف النموذج (قابل للتعديل)") },
        textStyle = LocalTextStyle.current.copy(
            textDirection = TextDirection.Ltr,
            fontFamily = JetBrainsMonoFontFamily,
        ),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(
            UserPreferences.GEMINI_PRIMARY_MODEL,
            UserPreferences.GEMINI_FALLBACK_MODEL,
            UserPreferences.GEMINI_38_FLASH_MODEL,
            UserPreferences.DEEPSEEK_CHAT_MODEL,
            UserPreferences.DEEPSEEK_REASONER_MODEL,
        ).forEach { preset ->
            FilterChip(
                selected = preferences.selectedModel == preset,
                onClick = {
                    modelInput = preset
                    onUpdatePreferences { p -> p.copy(selectedModel = preset) }
                },
                label = {
                    Text(
                        text = preset,
                        maxLines = 1,
                        style = MaterialTheme.typography.labelMedium.copy(
                            textDirection = TextDirection.Ltr,
                            fontFamily = JetBrainsMonoFontFamily,
                        ),
                    )
                },
            )
        }
    }
    OutlinedButton(
        onClick = onFetchModels,
        modifier = Modifier.fillMaxWidth().height(48.dp),
    ) {
        Icon(Icons.Outlined.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("تحديث النماذج المباشرة (/models)")
    }
    if (availableModels.isNotEmpty()) {
        Text(
            text = "النماذج المتوفرة:",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = availableModels.joinToString(", ") { it.id },
            style = MaterialTheme.typography.labelSmall.copy(
                textDirection = TextDirection.Ltr,
                fontFamily = JetBrainsMonoFontFamily,
            ),
            color = MaterialTheme.colorScheme.primary,
        )
    }
    if (!modelWarning.isNullOrBlank()) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
        ) {
            Row(
                modifier = Modifier.padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                Text(modelWarning, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }

    SwitchRow(
        label = "تفعيل بحث Google الفوري (Search Grounding)",
        checked = preferences.googleSearchEnabled,
    ) { enabled ->
        onUpdatePreferences { p -> p.copy(googleSearchEnabled = enabled) }
    }

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Text("مفاتيح الاتصال المباشر المشفّرة (BYOK)", style = MaterialTheme.typography.titleMedium)
    Text(
        text = "تُحفظ مفاتيحك مشفّرةً داخل Android Keystore وتُرسل مباشرةً إلى Google Gemini أو DeepSeek دون المرور بأي وسيط.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    OutlinedTextField(
        value = geminiKeyInput,
        onValueChange = { geminiKeyInput = it },
        label = { Text("مفتاح Google Gemini المباشر (اختياري)") },
        placeholder = { Text("AIza...") },
        visualTransformation = PasswordVisualTransformation(),
        textStyle = LocalTextStyle.current.copy(
            textDirection = TextDirection.Ltr,
            fontFamily = JetBrainsMonoFontFamily,
        ),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = llmKeyInput,
        onValueChange = { llmKeyInput = it },
        label = { Text("مفتاح DeepSeek / OpenAI المباشر (اختياري)") },
        placeholder = { Text("sk-...") },
        visualTransformation = PasswordVisualTransformation(),
        textStyle = LocalTextStyle.current.copy(
            textDirection = TextDirection.Ltr,
            fontFamily = JetBrainsMonoFontFamily,
        ),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = llmBaseUrlInput,
        onValueChange = { llmBaseUrlInput = it },
        label = { Text("عنوان API للاتصال المباشر") },
        placeholder = {
            Text(
                DirectKeysState.DEFAULT_LLM_BASE_URL,
                style = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr),
            )
        },
        textStyle = LocalTextStyle.current.copy(
            textDirection = TextDirection.Ltr,
            fontFamily = JetBrainsMonoFontFamily,
        ),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    Button(
        onClick = { onSaveDirectKeys(geminiKeyInput, llmKeyInput, llmBaseUrlInput) },
        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("save_direct_keys_button"),
    ) {
        Icon(Icons.Outlined.Key, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("حفظ المفاتيح مشفّرةً محلياً")
    }

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Text("وضع التنفيذ والكتابة", style = MaterialTheme.typography.titleMedium)

    ExecutionMode.entries.forEach { mode ->
        FilterChip(
            selected = preferences.resolvedExecutionMode() == mode,
            onClick = { onUpdatePreferences { p -> p.copy(executionMode = mode.name) } },
            label = { Text("${mode.labelAr}: ${mode.descriptionAr}") },
            modifier = Modifier.fillMaxWidth(),
        )
    }

    SwitchRow(
        label = "الكتابة المباشرة على الفرع الحالي (بدلاً من فرع + PR)",
        checked = preferences.directWriteEnabled,
    ) { enabled ->
        onUpdatePreferences { p -> p.copy(directWriteEnabled = enabled) }
    }

    TextButton(
        onClick = { showOptionalWorker = !showOptionalWorker },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            if (showOptionalWorker) "إخفاء إعداد الوسيط الاختياري"
            else "وسيط Cloudflare Worker (اختياري للطوارئ)"
        )
    }

    if (showOptionalWorker) {
        OutlinedTextField(
            value = workerUrlInput,
            onValueChange = {
                workerUrlInput = it
                onUpdatePreferences { p -> p.copy(workerBaseUrl = it) }
            },
            label = { Text("رابط وسيط Cloudflare Worker (اختياري)") },
            placeholder = {
                Text(
                    "https://smart-code-studio-proxy.yourname.workers.dev",
                    style = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr),
                )
            },
            textStyle = LocalTextStyle.current.copy(
                textDirection = TextDirection.Ltr,
                fontFamily = JetBrainsMonoFontFamily,
            ),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Text("المظهر والألوان والخلفية", style = MaterialTheme.typography.titleMedium)

    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ThemeMode.entries.forEach { mode ->
            FilterChip(
                selected = preferences.resolvedThemeMode() == mode,
                onClick = { onUpdatePreferences { p -> p.copy(themeMode = mode.name) } },
                label = { Text(mode.labelAr) },
            )
        }
    }

    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        AccentPalette.entries.forEach { palette ->
            FilterChip(
                selected = preferences.resolvedAccentPalette() == palette,
                onClick = { onUpdatePreferences { p -> p.copy(accentPalette = palette.name) } },
                label = { Text(palette.labelAr) },
            )
        }
    }

    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        BackgroundStyle.entries.forEach { bg ->
            FilterChip(
                selected = appearance.backgroundStyle == bg,
                onClick = {
                    if (bg == BackgroundStyle.CUSTOM_IMAGE) {
                        photoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    } else {
                        onUpdateAppearance(bg, "")
                    }
                },
                leadingIcon = if (bg == BackgroundStyle.CUSTOM_IMAGE) {
                    { Icon(Icons.Outlined.Image, contentDescription = null, modifier = Modifier.size(16.dp)) }
                } else null,
                label = { Text(bg.labelAr) },
            )
        }
    }

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("المحادثات المحفوظة (${conversations.size})", style = MaterialTheme.typography.titleMedium)
        TextButton(onClick = onNewConversation) {
            Text("محادثة جديدة")
        }
    }

    conversations.forEach { conv ->
        val isActive = conv.id == activeConversationId
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = if (isActive) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
            else MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(
                1.dp,
                if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
            ),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable { onSelectConversation(conv) },
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Outlined.ChatBubbleOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = conv.title,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (conv.repoFullName.isNotBlank()) {
                        Text(
                            text = "${conv.repoFullName} • ${conv.totalTokens} توكن",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
                IconButton(onClick = { onDeleteConversation(conv.id) }) {
                    Icon(
                        Icons.Outlined.DeleteOutline,
                        contentDescription = "حذف المحادثة",
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

@Composable
private fun SwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f).padding(end = 10.dp),
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
