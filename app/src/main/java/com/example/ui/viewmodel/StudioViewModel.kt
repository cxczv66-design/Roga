package com.example.ui.viewmodel

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.DiffUtils
import com.example.core.SecretGuard
import com.example.data.ai.AgentAiEngine
import com.example.data.ai.AgentToolResult
import com.example.data.ai.AgentTurnCallbacks
import com.example.data.auth.DirectKeysState
import com.example.data.auth.GitHubAuthStorage
import com.example.data.auth.GitHubSessionState
import com.example.data.auth.LocalAppearanceState
import com.example.data.auth.SecureKeyStorage
import com.example.data.firestore.StudioFirestoreRepository
import com.example.data.github.DevicePollResult
import com.example.data.github.GitHubApiClient
import com.example.data.github.GitHubApiException
import com.example.model.AccentPalette
import com.example.model.AgentStatus
import com.example.model.BackgroundStyle
import com.example.model.BatchFileWrite
import com.example.model.ChatMessageRecord
import com.example.model.ChatUiMessage
import com.example.model.Conversation
import com.example.model.ExecutionMode
import com.example.model.FileChangeRecord
import com.example.model.GitHubBranch
import com.example.model.GitHubDeviceFlowState
import com.example.model.GitHubFileContent
import com.example.model.GitHubRepo
import com.example.model.GitHubTreeItem
import com.example.model.GroundingSource
import com.example.model.MessageRole
import com.example.model.ModelInfo
import com.example.model.NewRepoRequest
import com.example.model.PendingConfirmation
import com.example.model.PendingPlan
import com.example.model.PlanOption
import com.example.model.RepoAiProposal
import com.example.model.RepoFilter
import com.example.model.ThemeMode
import com.example.model.TokenUsage
import com.example.model.UserPreferences
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.FunctionCallPart
import com.google.firebase.ai.type.content
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "StudioViewModel"

sealed interface StudioBanner {
    data class Info(val message: String) : StudioBanner
    data class Error(val message: String, val hint: String = "") : StudioBanner
}

class StudioViewModel(
    private val currentUserId: String,
    private val firestoreRepo: StudioFirestoreRepository?,
    private val githubStorage: GitHubAuthStorage,
    private val secureKeys: SecureKeyStorage,
    private val githubApi: GitHubApiClient,
    private val aiEngine: AgentAiEngine,
) : ViewModel() {

    private val _preferences = MutableStateFlow(UserPreferences(userId = currentUserId))
    val preferences: StateFlow<UserPreferences> = _preferences.asStateFlow()

    val directKeys: StateFlow<DirectKeysState> = secureKeys.directKeysFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), DirectKeysState())

    val githubSession: StateFlow<GitHubSessionState> = githubStorage.githubSessionFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), GitHubSessionState())

    val appearance: StateFlow<LocalAppearanceState> = githubStorage.appearanceFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), LocalAppearanceState())

    private val _localConversations = MutableStateFlow<List<Conversation>>(emptyList())

    val conversations: StateFlow<List<Conversation>> = if (firestoreRepo != null) {
        firestoreRepo.observeConversations(currentUserId)
            .catch { error ->
                val fsErr = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (fsErr == null && error is CancellationException) throw error
                Log.w(TAG, "Failed observing conversations", fsErr ?: error)
                emit(emptyList())
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())
    } else {
        _localConversations.asStateFlow()
    }

    private val _activeConversationId = MutableStateFlow("")
    val activeConversationId: StateFlow<String> = _activeConversationId.asStateFlow()

    private val _messages = MutableStateFlow<List<ChatUiMessage>>(emptyList())
    val messages: StateFlow<List<ChatUiMessage>> = _messages.asStateFlow()

    private val _repos = MutableStateFlow<List<GitHubRepo>>(emptyList())
    val repos: StateFlow<List<GitHubRepo>> = _repos.asStateFlow()

    private val _repoSearchQuery = MutableStateFlow("")
    val repoSearchQuery: StateFlow<String> = _repoSearchQuery.asStateFlow()

    private val _repoFilter = MutableStateFlow(RepoFilter.ALL)
    val repoFilter: StateFlow<RepoFilter> = _repoFilter.asStateFlow()

    val filteredRepos: StateFlow<List<GitHubRepo>> = combine(
        _repos, _repoSearchQuery, _repoFilter
    ) { list, query, filter ->
        val q = query.trim().lowercase()
        list.filter { repo ->
            val matchesFilter = when (filter) {
                RepoFilter.ALL -> true
                RepoFilter.PRIVATE -> repo.privateRepo
                RepoFilter.PUBLIC -> !repo.privateRepo
            }
            val matchesQuery = q.isBlank() ||
                repo.fullName.lowercase().contains(q) ||
                repo.description.lowercase().contains(q) ||
                repo.primaryLanguage.lowercase().contains(q)
            matchesFilter && matchesQuery
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val _activeRepo = MutableStateFlow<GitHubRepo?>(null)
    val activeRepo: StateFlow<GitHubRepo?> = _activeRepo.asStateFlow()

    private val _branches = MutableStateFlow<List<GitHubBranch>>(emptyList())
    val branches: StateFlow<List<GitHubBranch>> = _branches.asStateFlow()

    private val _activeBranch = MutableStateFlow("")
    val activeBranch: StateFlow<String> = _activeBranch.asStateFlow()

    private val _agentStatus = MutableStateFlow<AgentStatus>(AgentStatus.Idle)
    val agentStatus: StateFlow<AgentStatus> = _agentStatus.asStateFlow()

    private val _tokenUsage = MutableStateFlow(TokenUsage())
    val tokenUsage: StateFlow<TokenUsage> = _tokenUsage.asStateFlow()

    private val _pendingPlan = MutableStateFlow<PendingPlan?>(null)
    val pendingPlan: StateFlow<PendingPlan?> = _pendingPlan.asStateFlow()

    private val _pendingConfirmation = MutableStateFlow<PendingConfirmation?>(null)
    val pendingConfirmation: StateFlow<PendingConfirmation?> = _pendingConfirmation.asStateFlow()

    private var confirmationDeferred: CompletableDeferred<Boolean>? = null

    private val _banner = MutableStateFlow<StudioBanner?>(null)
    val banner: StateFlow<StudioBanner?> = _banner.asStateFlow()

    private val _availableModels = MutableStateFlow<List<ModelInfo>>(emptyList())
    val availableModels: StateFlow<List<ModelInfo>> = _availableModels.asStateFlow()

    private val _modelWarning = MutableStateFlow<String?>(null)
    val modelWarning: StateFlow<String?> = _modelWarning.asStateFlow()

    private val _repoProposal = MutableStateFlow<RepoAiProposal?>(null)
    val repoProposal: StateFlow<RepoAiProposal?> = _repoProposal.asStateFlow()

    private val _isBusyLoading = MutableStateFlow(false)
    val isBusyLoading: StateFlow<Boolean> = _isBusyLoading.asStateFlow()

    private val _deviceFlowState = MutableStateFlow<GitHubDeviceFlowState>(GitHubDeviceFlowState.Idle)
    val deviceFlowState: StateFlow<GitHubDeviceFlowState> = _deviceFlowState.asStateFlow()

    private var deviceFlowJob: Job? = null
    private var activeAgentJob: Job? = null
    private val localMessagesByConvId = mutableMapOf<String, List<ChatUiMessage>>()
    private val diffHistoryByMessageId = mutableMapOf<String, FileChangeRecord>()
    private val groundingByMessageId = mutableMapOf<String, Pair<List<GroundingSource>, String?>>()
    private val prUrlByMessageId = mutableMapOf<String, String>()
    private val repoTreeCache = ConcurrentHashMap<String, List<GitHubTreeItem>>()
    private val repoFileCache = ConcurrentHashMap<String, GitHubFileContent>()

    init {
        observeUserPreferences()
        observeActiveConversationMessages()
        autoRefreshGitHubIfConnected()
    }

    private fun observeUserPreferences() {
        val repo = firestoreRepo
        if (repo == null) {
            viewModelScope.launch {
                githubStorage.preferencesFlow.collect { prefs ->
                    _preferences.value = prefs.copy(userId = currentUserId)
                    evaluateModelWarning(prefs.selectedModel, _availableModels.value)
                }
            }
            return
        }
        viewModelScope.launch {
            repo.observePreferences(currentUserId)
                .catch { error ->
                    val fsErr = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsErr == null && error is CancellationException) throw error
                    Log.w(TAG, "Preferences observation error", fsErr ?: error)
                }
                .collect { prefs ->
                    _preferences.value = prefs
                    evaluateModelWarning(prefs.selectedModel, _availableModels.value)
                }
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun observeActiveConversationMessages() {
        viewModelScope.launch {
            conversations.collect { list ->
                if (_activeConversationId.value.isBlank()) {
                    if (list.isNotEmpty()) {
                        _activeConversationId.value = list.first().id
                    } else {
                        startNewConversation()
                    }
                }
            }
        }

        val repo = firestoreRepo ?: return
        viewModelScope.launch {
            _activeConversationId
                .flatMapLatest { convId ->
                    if (convId.isBlank()) flowOf(emptyList())
                    else repo.observeMessages(currentUserId, convId)
                }
                .catch { error ->
                    val fsErr = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsErr == null && error is CancellationException) throw error
                    Log.w(TAG, "Messages observation error", fsErr ?: error)
                    emit(emptyList())
                }
                .collect { records ->
                    if (activeAgentJob?.isActive == true) return@collect
                    _messages.value = records.map { rec ->
                        val diff = diffHistoryByMessageId[rec.id]
                        val grounding = groundingByMessageId[rec.id]
                        ChatUiMessage(
                            id = rec.id,
                            role = rec.resolvedRole(),
                            content = rec.content,
                            thoughtSummary = rec.thoughtSummary,
                            toolName = rec.toolName,
                            statusNote = rec.statusNote,
                            diffChange = diff,
                            groundingSources = grounding?.first.orEmpty(),
                            searchEntryPointHtml = grounding?.second,
                            tokensUsed = (rec.tokensUsed ?: 0L).toInt(),
                            streamingActive = false,
                            pullRequestUrl = prUrlByMessageId[rec.id],
                        )
                    }
                }
        }
    }

    private fun autoRefreshGitHubIfConnected() {
        viewModelScope.launch {
            val session = githubSession.first { true }
            if (session.connected) {
                refreshRepos()
            }
        }
    }

    fun clearBanner() {
        _banner.value = null
    }

    fun startNewConversation() {
        val newId = "conv_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val repoName = _activeRepo.value?.fullName.orEmpty()
        val branch = _activeBranch.value
        val title = if (repoName.isNotBlank()) repoName.substringAfter('/') else "محادثة جديدة"
        _activeConversationId.value = newId
        _messages.value = emptyList()
        _pendingPlan.value = null
        _tokenUsage.value = TokenUsage()
        if (firestoreRepo == null) {
            _localConversations.update {
                listOf(
                    Conversation(
                        id = newId,
                        userId = currentUserId,
                        title = title,
                        repoFullName = repoName,
                        branchName = branch,
                    )
                ) + it
            }
            return
        }
        viewModelScope.launch {
            firestoreRepo.createConversation(
                userId = currentUserId,
                conversationId = newId,
                title = title,
                repoFullName = repoName,
                branchName = branch,
            )
        }
    }

    fun selectConversation(conv: Conversation) {
        stopGeneration()
        _activeConversationId.value = conv.id
        if (firestoreRepo == null) {
            _messages.value = localMessagesByConvId[conv.id].orEmpty()
        }
        _pendingPlan.value = null
    }

    fun deleteConversation(convId: String) {
        if (firestoreRepo == null) {
            localMessagesByConvId.remove(convId)
            _localConversations.update { list -> list.filterNot { it.id == convId } }
            if (_activeConversationId.value == convId) {
                _activeConversationId.value = ""
                _messages.value = emptyList()
            }
            return
        }
        viewModelScope.launch {
            firestoreRepo.deleteConversation(currentUserId, convId)
            if (_activeConversationId.value == convId) {
                _activeConversationId.value = ""
            }
        }
    }

    // --- GitHub OAuth & Session ---

    fun startGitHubOAuth(context: Context) {
        val workerBase = _preferences.value.workerBaseUrl.trim().trimEnd('/')
        if (workerBase.isBlank()) {
            _banner.value = StudioBanner.Error(
                "رابط وسيط Cloudflare Worker غير مضبوط بعد.",
                "افتح تبويب الإعدادات وأدخل رابط الـ Worker المنشور، أو استخدم خيار الربط المباشر للمطورين."
            )
            return
        }
        viewModelScope.launch {
            val state = UUID.randomUUID().toString()
            githubStorage.savePendingOAuthState(state)
            val authUri = Uri.parse("$workerBase/auth/github/start")
                .buildUpon()
                .appendQueryParameter("state", state)
                .appendQueryParameter("redirect_uri", "$workerBase/auth/github/callback")
                .build()
            val intent = Intent(Intent.ACTION_VIEW, authUri)
            context.startActivity(intent)
        }
    }

    fun handleOAuthCallbackUri(uri: Uri) {
        if (uri.scheme != "smartcodestudio" || uri.host != "oauth") return
        val error = uri.getQueryParameter("error")
        if (!error.isNullOrBlank()) {
            _banner.value = StudioBanner.Error("تم إلغاء أو رفض تفويض GitHub ($error).", "أعد الضغط على ربط GitHub للمحاولة مرة أخرى.")
            return
        }
        val code = uri.getQueryParameter("code").orEmpty()
        val state = uri.getQueryParameter("state").orEmpty()
        if (code.isBlank()) return

        viewModelScope.launch {
            val expectedState = githubStorage.getPendingOAuthState()
            if (expectedState.isNotBlank() && state != expectedState) {
                _banner.value = StudioBanner.Error("فشل التحقق الأمني من حالة OAuth (State mismatch).", "أعد بدء عملية الربط من التطبيق.")
                return@launch
            }
            val workerBase = _preferences.value.workerBaseUrl.trim()
            _isBusyLoading.value = true
            githubApi.exchangeOAuthCode(workerBase, code)
                .onSuccess { (token, user) ->
                    githubStorage.saveGitHubSession(token, user)
                    _banner.value = StudioBanner.Info("تم ربط حساب GitHub (@${user.login}) بنجاح.")
                    refreshRepos()
                }
                .onFailure { err ->
                    val hint = (err as? GitHubApiException)?.resolutionHint ?: "تأكد من صحة رابط وإعدادات Cloudflare Worker."
                    _banner.value = StudioBanner.Error(err.message ?: "فشل إكمال ربط GitHub.", hint)
                }
            _isBusyLoading.value = false
        }
    }

    fun connectGitHubWithToken(tokenInput: String) {
        val cleanToken = tokenInput.trim()
        if (cleanToken.isBlank()) return
        viewModelScope.launch {
            _isBusyLoading.value = true
            githubApi.verifyUser(cleanToken)
                .onSuccess { user ->
                    githubStorage.saveGitHubSession(cleanToken, user)
                    _banner.value = StudioBanner.Info("تم التحقق من حساب GitHub (@${user.login}) بنجاح.")
                    refreshRepos()
                }
                .onFailure { err ->
                    val hint = (err as? GitHubApiException)?.resolutionHint ?: "تحقق من صلاحية الرمز (repo, user:email)."
                    _banner.value = StudioBanner.Error(err.message ?: "تعذّر التحقق من حساب GitHub.", hint)
                }
            _isBusyLoading.value = false
        }
    }

    fun startGitHubDeviceFlow(clientIdInput: String) {
        val cleanClientId = clientIdInput.trim()
        if (cleanClientId.isBlank()) {
            _deviceFlowState.value = GitHubDeviceFlowState.Error(
                "أدخل GitHub OAuth Client ID أولاً.",
                "أنشئ OAuth App في GitHub ← فعّل خيار Enable Device Flow ← انسخ Client ID فقط (لا يتطلب Client Secret)."
            )
            return
        }
        if (cleanClientId != _preferences.value.githubClientId) {
            updatePreferences { it.copy(githubClientId = cleanClientId) }
        }
        deviceFlowJob?.cancel()
        deviceFlowJob = viewModelScope.launch {
            _deviceFlowState.value = GitHubDeviceFlowState.RequestingCode
            val codeInfo = githubApi.requestDeviceCode(cleanClientId).getOrElse { err ->
                val hint = (err as? GitHubApiException)?.resolutionHint.orEmpty()
                _deviceFlowState.value = GitHubDeviceFlowState.Error(err.message ?: "تعذّر بدء Device Flow.", hint)
                return@launch
            }

            var intervalSec = codeInfo.intervalSec
            _deviceFlowState.value = GitHubDeviceFlowState.WaitingApproval(
                userCode = codeInfo.userCode,
                verificationUri = codeInfo.verificationUri,
                intervalSeconds = intervalSec,
            )

            val deadlineMs = System.currentTimeMillis() + codeInfo.expiresInSec * 1000L
            while (isActive && System.currentTimeMillis() < deadlineMs) {
                delay(intervalSec * 1000L)
                val pollRes = githubApi.pollDeviceAccessToken(cleanClientId, codeInfo.deviceCode, intervalSec)
                if (pollRes.isFailure) {
                    val err = pollRes.exceptionOrNull()
                    val hint = (err as? GitHubApiException)?.resolutionHint.orEmpty()
                    _deviceFlowState.value = GitHubDeviceFlowState.Error(err?.message ?: "فشل التحقق من التفويض.", hint)
                    return@launch
                }
                when (val state = pollRes.getOrThrow()) {
                    DevicePollResult.Pending -> Unit
                    is DevicePollResult.SlowDown -> {
                        intervalSec = state.newIntervalSec
                        _deviceFlowState.value = GitHubDeviceFlowState.WaitingApproval(
                            userCode = codeInfo.userCode,
                            verificationUri = codeInfo.verificationUri,
                            intervalSeconds = intervalSec,
                            statusText = "في انتظار تأكيدك على GitHub (تحديث كل ${intervalSec}ث)...",
                        )
                    }
                    is DevicePollResult.Authorized -> {
                        githubStorage.saveGitHubSession(state.accessToken, state.user)
                        _deviceFlowState.value = GitHubDeviceFlowState.Idle
                        _banner.value = StudioBanner.Info("تم ربط GitHub مباشرة (@${state.user.login}) بنجاح دون أي وسيط.")
                        refreshRepos()
                        return@launch
                    }
                }
            }
            _deviceFlowState.value = GitHubDeviceFlowState.Error("انتهت مهلة انتظار التفويض. أعد طلب الرمز من جديد.")
        }
    }

    fun cancelGitHubDeviceFlow() {
        deviceFlowJob?.cancel()
        deviceFlowJob = null
        _deviceFlowState.value = GitHubDeviceFlowState.Idle
    }

    fun disconnectGitHub() {
        viewModelScope.launch {
            githubStorage.clearGitHubSession()
            repoTreeCache.clear()
            repoFileCache.clear()
            _repos.value = emptyList()
            _activeRepo.value = null
            _branches.value = emptyList()
            _activeBranch.value = ""
            _banner.value = StudioBanner.Info("تم قطع الاتصال بحساب GitHub.")
        }
    }

    fun refreshRepos() {
        val token = githubSession.value.accessToken
        if (token.isBlank()) return
        viewModelScope.launch {
            _isBusyLoading.value = true
            githubApi.listRepos(token)
                .onSuccess { _repos.value = it }
                .onFailure { err ->
                    val hint = (err as? GitHubApiException)?.resolutionHint.orEmpty()
                    _banner.value = StudioBanner.Error(err.message ?: "تعذّر جلب المستودعات.", hint)
                }
            _isBusyLoading.value = false
        }
    }

    fun updateRepoSearch(query: String) {
        _repoSearchQuery.value = query
    }

    fun updateRepoFilter(filter: RepoFilter) {
        _repoFilter.value = filter
    }

    fun selectRepository(repo: GitHubRepo) {
        val token = githubSession.value.accessToken
        if (token.isBlank()) return
        _activeRepo.value = repo
        _activeBranch.value = repo.defaultBranch

        viewModelScope.launch {
            val convId = _activeConversationId.value
            if (convId.isNotBlank()) {
                if (firestoreRepo == null) {
                    _localConversations.update { list ->
                        list.map {
                            if (it.id == convId) it.copy(
                                title = repo.name,
                                repoFullName = repo.fullName,
                                branchName = repo.defaultBranch,
                            ) else it
                        }
                    }
                } else {
                    firestoreRepo.updateConversationMeta(
                        userId = currentUserId,
                        conversationId = convId,
                        title = repo.name,
                        repoFullName = repo.fullName,
                        branchName = repo.defaultBranch,
                    )
                }
            }
            githubApi.listBranches(token, repo.ownerLogin, repo.name)
                .onSuccess { _branches.value = it }
            inspectActiveRepository()
        }
    }

    fun selectBranch(branchName: String) {
        _activeBranch.value = branchName
        val convId = _activeConversationId.value
        val repoName = _activeRepo.value?.fullName.orEmpty()
        if (convId.isNotBlank() && repoName.isNotBlank()) {
            viewModelScope.launch {
                if (firestoreRepo == null) {
                    _localConversations.update { list ->
                        list.map {
                            if (it.id == convId) it.copy(branchName = branchName) else it
                        }
                    }
                } else {
                    firestoreRepo.updateConversationMeta(
                        userId = currentUserId,
                        conversationId = convId,
                        branchName = branchName,
                    )
                }
            }
        }
    }

    fun inspectActiveRepository() {
        val repo = _activeRepo.value ?: return
        val token = githubSession.value.accessToken
        if (token.isBlank()) return
        val branch = _activeBranch.value.ifBlank { repo.defaultBranch }

        activeAgentJob?.cancel()
        activeAgentJob = viewModelScope.launch {
            _agentStatus.value = AgentStatus.InspectingRepo
            try {
                invalidateBranchCache(repo.ownerLogin, repo.name, branch)
                val tree = cachedGetRepoTree(token, repo.ownerLogin, repo.name, branch)
                    .getOrElse { throw it }
                val filePaths = tree.filter { it.type == "blob" }.map { it.path }
                val languages = githubApi.getLanguages(token, repo.ownerLogin, repo.name)
                    .getOrDefault(emptyMap())
                val commits = githubApi.listCommits(token, repo.ownerLogin, repo.name, branch)
                    .getOrDefault(emptyList())
                    .map { "${it.sha} (${it.authorName}): ${it.message}" }

                val readmePath = filePaths.firstOrNull { it.equals("README.md", ignoreCase = true) }
                val readmeContent = if (readmePath != null) {
                    cachedReadFile(token, repo.ownerLogin, repo.name, readmePath, branch)
                        .getOrNull()?.content.orEmpty()
                } else ""

                val configCandidates = listOf(
                    "package.json", "build.gradle.kts", "build.gradle",
                    "pyproject.toml", "Cargo.toml", "pubspec.yaml", "tsconfig.json", "wrangler.toml"
                )
                val configSnippets = linkedMapOf<String, String>()
                filePaths.filter { p -> configCandidates.any { p.endsWith(it, ignoreCase = true) } }
                    .take(4)
                    .forEach { path ->
                        cachedReadFile(token, repo.ownerLogin, repo.name, path, branch)
                            .getOrNull()?.let { configSnippets[path] = it.content }
                    }

                val prefs = _preferences.value
                val report = aiEngine.generateRepoStatusReport(
                    repoFullName = repo.fullName,
                    branch = branch,
                    filePaths = filePaths,
                    languages = languages,
                    recentCommits = commits,
                    readmeSnippet = readmeContent,
                    configSnippets = configSnippets,
                    preferredModelName = prefs.selectedModel,
                    workerBaseUrl = prefs.workerBaseUrl,
                    directKeys = directKeys.value,
                ).getOrElse { throw it }

                appendAndPersistMessage(
                    ChatUiMessage(
                        id = newMsgId(),
                        role = MessageRole.SYSTEM_REPORT,
                        content = report,
                        statusNote = "تقرير حالة تلقائي للمستودع ${repo.fullName} ($branch)",
                    )
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val hint = (e as? GitHubApiException)?.resolutionHint.orEmpty()
                _banner.value = StudioBanner.Error(e.message ?: "تعذّر فحص المستودع.", hint)
            } finally {
                _agentStatus.value = AgentStatus.Idle
            }
        }
    }

    // --- New Repo Creation & "Let It Suggest" ---

    fun suggestNewRepoWithAi(idea: String) {
        if (idea.isBlank()) {
            _banner.value = StudioBanner.Error("اكتب وصفاً مختصراً لفكرة المشروع أولاً.")
            return
        }
        viewModelScope.launch {
            _isBusyLoading.value = true
            _agentStatus.value = AgentStatus.Thinking
            val prefs = _preferences.value
            aiEngine.generateNewRepoProposal(
                idea = idea,
                preferredModelName = prefs.selectedModel,
                workerBaseUrl = prefs.workerBaseUrl,
                directKeys = directKeys.value,
            )
                .onSuccess { _repoProposal.value = it }
                .onFailure { err ->
                    _banner.value = StudioBanner.Error(err.message ?: "تعذّر توليد اقتراح المستودع.")
                }
            _agentStatus.value = AgentStatus.Idle
            _isBusyLoading.value = false
        }
    }

    fun clearRepoProposal() {
        _repoProposal.value = null
    }

    fun createNewRepository(request: NewRepoRequest, onCreated: () -> Unit) {
        val token = githubSession.value.accessToken
        if (token.isBlank()) {
            _banner.value = StudioBanner.Error("اربط حساب GitHub أولاً لإنشاء مستودع جديد.")
            return
        }
        viewModelScope.launch {
            _isBusyLoading.value = true
            githubApi.createRepository(token, request)
                .onSuccess { created ->
                    _repoProposal.value = null
                    _repos.update { listOf(created) + it }
                    _banner.value = StudioBanner.Info("تم إنشاء المستودع ${created.fullName} وتهيئته بنجاح.")
                    onCreated()
                    selectRepository(created)
                }
                .onFailure { err ->
                    val hint = (err as? GitHubApiException)?.resolutionHint.orEmpty()
                    _banner.value = StudioBanner.Error(err.message ?: "فشل إنشاء المستودع.", hint)
                }
            _isBusyLoading.value = false
        }
    }

    // --- Settings & Models ---

    fun updatePreferences(transform: (UserPreferences) -> UserPreferences) {
        val updated = transform(_preferences.value).copy(userId = currentUserId)
        _preferences.value = updated
        evaluateModelWarning(updated.selectedModel, _availableModels.value)
        viewModelScope.launch {
            githubStorage.savePreferences(updated)
            firestoreRepo?.savePreferences(currentUserId, updated)
                ?.onFailure { err ->
                    _banner.value = StudioBanner.Error("تعذّر حفظ الإعدادات في Firestore: ${err.localizedMessage}")
                }
        }
    }

    fun saveDirectKeys(geminiApiKey: String, llmApiKey: String, llmBaseUrl: String) {
        viewModelScope.launch {
            secureKeys.saveDirectKeys(geminiApiKey, llmApiKey, llmBaseUrl)
            _banner.value = StudioBanner.Info("تم حفظ مفاتيح الاتصال المباشر وتشفيرها محلياً داخل Android Keystore.")
        }
    }

    fun updateAppearance(style: BackgroundStyle, customUri: String) {
        viewModelScope.launch {
            githubStorage.saveAppearance(style, customUri)
        }
    }

    fun fetchModelsAndValidate() {
        val keys = directKeys.value
        val workerBase = _preferences.value.workerBaseUrl.trim()

        viewModelScope.launch {
            _isBusyLoading.value = true
            val merged = linkedMapOf<String, ModelInfo>()

            if (runCatching { com.google.firebase.FirebaseApp.getInstance() }.isSuccess) {
                listOf(
                    ModelInfo(UserPreferences.GEMINI_PRIMARY_MODEL, "firebase-ai-logic"),
                    ModelInfo(UserPreferences.GEMINI_FALLBACK_MODEL, "firebase-ai-logic"),
                    ModelInfo(UserPreferences.GEMINI_38_FLASH_MODEL, "firebase-ai-logic"),
                ).forEach { merged[it.id] = it }
            }

            if (keys.hasGeminiKey || keys.hasLlmKey) {
                githubApi.fetchDirectProviderModels(keys.geminiApiKey, keys.llmApiKey, keys.llmBaseUrl)
                    .onSuccess { directList ->
                        directList.forEach { merged[it.id] = it }
                    }
            }

            if (merged.isEmpty() && workerBase.isNotBlank()) {
                githubApi.fetchWorkerModels(workerBase)
                    .onSuccess { workerList ->
                        workerList.forEach { merged[it.id] = it }
                    }
                    .onFailure { err ->
                        _banner.value = StudioBanner.Error(err.message ?: "تعذّر جلب القائمة من /models.")
                    }
            }

            if (merged.isEmpty()) {
                merged[UserPreferences.GEMINI_PRIMARY_MODEL] = ModelInfo(UserPreferences.GEMINI_PRIMARY_MODEL, "firebase-ai-logic")
                merged[UserPreferences.GEMINI_FALLBACK_MODEL] = ModelInfo(UserPreferences.GEMINI_FALLBACK_MODEL, "firebase-ai-logic")
                merged[UserPreferences.GEMINI_38_FLASH_MODEL] = ModelInfo(UserPreferences.GEMINI_38_FLASH_MODEL, "gemini-direct")
                merged[UserPreferences.DEEPSEEK_CHAT_MODEL] = ModelInfo(UserPreferences.DEEPSEEK_CHAT_MODEL, "deepseek-direct")
                merged[UserPreferences.DEEPSEEK_REASONER_MODEL] = ModelInfo(UserPreferences.DEEPSEEK_REASONER_MODEL, "deepseek-direct")
            }

            val finalList = merged.values.toList()
            _availableModels.value = finalList
            evaluateModelWarning(_preferences.value.selectedModel, finalList)
            _banner.value = StudioBanner.Info("تم تحديث قائمة النماذج المتاحة (${finalList.size} نموذج).")
            _isBusyLoading.value = false
        }
    }

    private fun evaluateModelWarning(selected: String, models: List<ModelInfo>) {
        if (models.isEmpty()) {
            _modelWarning.value = null
            return
        }
        val exists = models.any { it.id.equals(selected.trim(), ignoreCase = true) }
        _modelWarning.value = if (!exists) {
            "تحذير: النموذج '$selected' غير موجود في قائمة /models المسترجعة. تأكد من مفتاح المزوّد أو اختر نموذجاً من القائمة (مثل ${UserPreferences.GEMINI_FALLBACK_MODEL})."
        } else {
            null
        }
    }

    // --- Chat & Agent Execution ---

    fun sendUserMessage(rawText: String) {
        val text = rawText.trim()
        if (text.isBlank() || activeAgentJob?.isActive == true) return

        val prefs = _preferences.value
        val repo = _activeRepo.value

        // In PROPOSE mode when a repository is active and user asks to build/modify/add/fix, show a Plan with options first
        val looksLikeChangeTask = repo != null && listOf(
            "ابنِ", "أنشئ", "أضف", "عدّل", "صلّح", "أصلح", "احذف", "طوّر", "حسّن", "build", "fix", "add", "refactor", "create", "update"
        ).any { text.contains(it, ignoreCase = true) }

        if (prefs.resolvedExecutionMode() == ExecutionMode.PROPOSE && looksLikeChangeTask) {
            viewModelScope.launch {
                appendAndPersistMessage(
                    ChatUiMessage(id = newMsgId(), role = MessageRole.USER, content = text)
                )
                val branchSuggestion = "agent/${UUID.randomUUID().toString().take(6)}"
                _pendingPlan.value = PendingPlan(
                    id = UUID.randomUUID().toString(),
                    userPrompt = text,
                    summary = "وضع «اقترح أولاً» مفعّل. اختر مسار التنفيذ المناسب قبل أن يبدأ الوكيل بتعديل مستودع ${repo?.fullName}:",
                    options = listOf(
                        PlanOption(
                            id = "branch_pr",
                            title = "إنشاء فرع ($branchSuggestion) + تعديل + Pull Request",
                            description = "المسار الآمن الموصى به: فحص الملفات ذات الصلة، تطبيق تعديلات جزئية نظيفة، ثم فتح PR."
                        ),
                        PlanOption(
                            id = "analyze_only",
                            title = "تحليل وقراءة الملفات واقتراح الكود فقط دون كتابة",
                            description = "يفحص الوكيل المستودع ويقترح التعديلات نصياً دون عمل أي commit."
                        ),
                        PlanOption(
                            id = "direct_current",
                            title = "تطبيق مباشر على الفرع الحالي (${_activeBranch.value})",
                            description = "تنفيذ التعديل مباشرة على الفرع النشط (تأكد من رغبتك بذلك)."
                        ),
                    ),
                    selectedOptionId = "branch_pr",
                )
                _agentStatus.value = AgentStatus.AwaitingApproval
            }
            return
        }

        executeAgentPrompt(userText = text, alreadyPersistedUserMsg = false, planDirective = null)
    }

    fun selectPlanOption(optionId: String) {
        _pendingPlan.update { it?.copy(selectedOptionId = optionId) }
    }

    fun approvePendingPlan() {
        val plan = _pendingPlan.value ?: return
        _pendingPlan.value = null
        val directive = when (plan.selectedOptionId) {
            "branch_pr" -> "وافق المستخدم على الخطة: أنشئ فرع عمل جديد أولاً عبر create_branch ثم نفّذ المطلوب على الفرع الجديد وافتح Pull Request."
            "analyze_only" -> "وافق المستخدم على التحليل فقط: اقرأ الملفات اللازمة واشرح التعديلات المقترحة دون استدعاء أدوات الكتابة أو الحذف."
            "direct_current" -> "وافق المستخدم على التنفيذ مباشرة على الفرع الحالي (${_activeBranch.value})."
            else -> null
        }
        executeAgentPrompt(
            userText = plan.userPrompt,
            alreadyPersistedUserMsg = true,
            planDirective = directive,
        )
    }

    fun rejectPendingPlan() {
        _pendingPlan.value = null
        _agentStatus.value = AgentStatus.Idle
    }

    fun resolveConfirmation(approved: Boolean) {
        val deferred = confirmationDeferred
        confirmationDeferred = null
        _pendingConfirmation.value = null
        deferred?.complete(approved)
    }

    fun stopGeneration() {
        activeAgentJob?.cancel()
        activeAgentJob = null
        confirmationDeferred?.complete(false)
        confirmationDeferred = null
        _pendingConfirmation.value = null
        _agentStatus.value = AgentStatus.Idle
        _messages.update { list ->
            list.map { if (it.streamingActive) it.copy(streamingActive = false) else it }
        }
    }

    private fun executeAgentPrompt(
        userText: String,
        alreadyPersistedUserMsg: Boolean,
        planDirective: String?,
    ) {
        activeAgentJob?.cancel()
        activeAgentJob = viewModelScope.launch {
            val prefs = _preferences.value
            val repo = _activeRepo.value
            val branch = _activeBranch.value.ifBlank { repo?.defaultBranch.orEmpty() }

            if (!alreadyPersistedUserMsg) {
                appendAndPersistMessage(
                    ChatUiMessage(id = newMsgId(), role = MessageRole.USER, content = userText)
                )
            }

            val assistantMsgId = newMsgId()
            val streamingMsg = ChatUiMessage(
                id = assistantMsgId,
                role = MessageRole.ASSISTANT,
                content = "",
                thoughtSummary = "",
                streamingActive = true,
            )
            _messages.update { it + streamingMsg }
            _agentStatus.value = AgentStatus.Thinking

            val historyContent: List<Content> = _messages.value
                .dropLast(1)
                .takeLast(14)
                .filter { it.role == MessageRole.USER || it.role == MessageRole.ASSISTANT }
                .map { msg ->
                    val roleName = if (msg.role == MessageRole.USER) "user" else "model"
                    content(roleName) { text(msg.content) }
                }

            val effectivePrompt = if (planDirective != null) {
                "$userText\n\n[توجيه الخطة الموافق عليها]: $planDirective"
            } else {
                userText
            }

            val thoughtBuffer = StringBuilder()
            val textBuffer = StringBuilder()
            var lastTurnTokens = 0
            var collectedSources: List<GroundingSource> = emptyList()
            var collectedSearchHtml: String? = null

            val callbacks = AgentTurnCallbacks(
                onThinkingDelta = { delta ->
                    thoughtBuffer.append(delta)
                    _messages.update { list ->
                        list.map {
                            if (it.id == assistantMsgId) it.copy(thoughtSummary = thoughtBuffer.toString())
                            else it
                        }
                    }
                },
                onTextDelta = { delta ->
                    textBuffer.append(delta)
                    _messages.update { list ->
                        list.map {
                            if (it.id == assistantMsgId) it.copy(content = textBuffer.toString())
                            else it
                        }
                    }
                },
                onTokensUpdated = { usage ->
                    lastTurnTokens = usage.totalTokens
                    _tokenUsage.value = usage
                },
                onGroundingReceived = { sources, html ->
                    collectedSources = sources
                    collectedSearchHtml = html
                    groundingByMessageId[assistantMsgId] = sources to html
                    _messages.update { list ->
                        list.map {
                            if (it.id == assistantMsgId) {
                                it.copy(groundingSources = sources, searchEntryPointHtml = html)
                            } else it
                        }
                    }
                },
                onToolInvocation = { call ->
                    handleAgentToolCall(call)
                },
                onParallelToolsStart = { count ->
                    _agentStatus.value = AgentStatus.RunningParallelTools(count)
                },
            )

            try {
                val keysSnapshot = directKeys.value
                // If no repo is selected and Google Search Grounding is enabled, use Search Grounding directly
                // so user questions benefit from live Google Search data!
                if (repo == null && prefs.googleSearchEnabled) {
                    _agentStatus.value = AgentStatus.SearchingWeb
                    aiEngine.runSearchGroundedQuery(
                        query = effectivePrompt,
                        history = historyContent,
                        preferredModelName = prefs.selectedModel,
                        workerBaseUrl = prefs.workerBaseUrl,
                        directKeys = keysSnapshot,
                        callbacks = callbacks,
                    )
                } else {
                    aiEngine.runAgentTurn(
                        userPrompt = effectivePrompt,
                        history = historyContent,
                        repoFullName = repo?.fullName.orEmpty(),
                        branchName = branch,
                        executionMode = prefs.resolvedExecutionMode(),
                        directWriteEnabled = prefs.directWriteEnabled,
                        preferredModelName = prefs.selectedModel,
                        workerBaseUrl = prefs.workerBaseUrl,
                        directKeys = keysSnapshot,
                        callbacks = callbacks,
                    )
                }

                val finalText = textBuffer.toString().ifBlank { "تم تنفيذ الخطوات المطلوبة." }
                val finalThought = thoughtBuffer.toString().takeIf { it.isNotBlank() }

                _messages.update { list ->
                    list.map {
                        if (it.id == assistantMsgId) {
                            it.copy(
                                content = finalText,
                                thoughtSummary = finalThought,
                                tokensUsed = lastTurnTokens,
                                streamingActive = false,
                                groundingSources = collectedSources,
                                searchEntryPointHtml = collectedSearchHtml,
                            )
                        } else it
                    }
                }

                persistMessageOnly(
                    ChatUiMessage(
                        id = assistantMsgId,
                        role = MessageRole.ASSISTANT,
                        content = finalText,
                        thoughtSummary = finalThought,
                        tokensUsed = lastTurnTokens,
                    )
                )
            } catch (e: CancellationException) {
                _messages.update { list ->
                    list.map {
                        if (it.id == assistantMsgId) {
                            it.copy(
                                content = textBuffer.toString().ifBlank { "تم إيقاف التنفيذ بناءً على طلبك." },
                                streamingActive = false,
                            )
                        } else it
                    }
                }
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Agent turn failed", e)
                val friendlyErr = e.localizedMessage ?: "حدث خطأ غير متوقع أثناء استجابة النموذج."
                _messages.update { list ->
                    list.map {
                        if (it.id == assistantMsgId) {
                            it.copy(
                                content = "تعذّر إكمال الطلب: $friendlyErr",
                                streamingActive = false,
                            )
                        } else it
                    }
                }
                _banner.value = StudioBanner.Error(
                    friendlyErr,
                    "تأكد من اتصال الإنترنت أو إعدادات النموذج في القائمة الجانبية ثم أعد المحاولة."
                )
            } finally {
                _agentStatus.value = AgentStatus.Idle
            }
        }
    }

    private suspend fun handleAgentToolCall(call: FunctionCallPart): AgentToolResult {
        val repo = _activeRepo.value
            ?: return AgentToolResult(JsonObject(mapOf("error" to JsonPrimitive("لا يوجد مستودع محدد. اطلب من المستخدم اختيار مستودع من القائمة الجانبية."))))
        val token = githubSession.value.accessToken
        if (token.isBlank()) {
            return AgentToolResult(JsonObject(mapOf("error" to JsonPrimitive("حساب GitHub غير متصل."))))
        }
        val owner = repo.ownerLogin
        val repoName = repo.name
        val currentBranch = _activeBranch.value.ifBlank { repo.defaultBranch }

        return when (call.name) {
            "list_files" -> {
                val prefix = call.args["path_prefix"]?.jsonPrimitive?.content.orEmpty().trimStart('/')
                _agentStatus.value = AgentStatus.SearchingFiles(prefix.ifBlank { "/" })
                val tree = cachedGetRepoTree(token, owner, repoName, currentBranch)
                    .getOrElse { err ->
                        return AgentToolResult(JsonObject(mapOf("error" to JsonPrimitive(err.message ?: "فشل قراءة الشجرة"))))
                    }
                val filtered = tree.filter {
                    it.type == "blob" && (prefix.isBlank() || it.path.startsWith(prefix))
                }.take(160).map { JsonPrimitive(it.path) }

                recordToolLogMessage("list_files", "استعراض شجرة الملفات (${filtered.size} ملف)")
                AgentToolResult(JsonObject(mapOf("branch" to JsonPrimitive(currentBranch), "files" to JsonArray(filtered))))
            }

            "read_file" -> {
                val path = call.args["path"]?.jsonPrimitive?.content.orEmpty()
                _agentStatus.value = AgentStatus.ReadingFile(path)
                val file = cachedReadFile(token, owner, repoName, path, currentBranch)
                    .getOrElse { err ->
                        return AgentToolResult(JsonObject(mapOf("error" to JsonPrimitive(err.message ?: "فشل قراءة الملف"))))
                    }
                recordToolLogMessage("read_file", "قراءة الملف `$path`")
                val wrapped = SecretGuard.wrapUntrustedRepoData(file.path, file.content.take(16000))
                AgentToolResult(
                    JsonObject(
                        mapOf(
                            "path" to JsonPrimitive(file.path),
                            "sha" to JsonPrimitive(file.sha),
                            "content" to JsonPrimitive(wrapped),
                        )
                    )
                )
            }

            "search_files" -> {
                val query = call.args["query"]?.jsonPrimitive?.content.orEmpty()
                _agentStatus.value = AgentStatus.SearchingFiles(query)
                val hits = githubApi.searchFiles(token, owner, repoName, query, currentBranch)
                    .getOrElse { err ->
                        return AgentToolResult(JsonObject(mapOf("error" to JsonPrimitive(err.message ?: "فشل البحث"))))
                    }
                recordToolLogMessage("search_files", "البحث عن '$query' (${hits.size} نتيجة)")
                AgentToolResult(JsonObject(mapOf("matches" to JsonArray(hits.map { JsonPrimitive(it) }))))
            }

            "get_recent_commits" -> {
                val limit = call.args["limit"]?.jsonPrimitive?.intOrNull?.coerceIn(1, 25) ?: 10
                val commits = githubApi.listCommits(token, owner, repoName, currentBranch, perPage = limit)
                    .getOrElse { err ->
                        return AgentToolResult(JsonObject(mapOf("error" to JsonPrimitive(err.message ?: "تعذّر جلب السجل"))))
                    }
                recordToolLogMessage("get_recent_commits", "جلب آخر ${commits.size} commits على `$currentBranch`")
                val arr = JsonArray(
                    commits.map { c ->
                        JsonObject(
                            mapOf(
                                "sha" to JsonPrimitive(c.sha),
                                "author" to JsonPrimitive(c.authorName),
                                "message" to JsonPrimitive(c.message),
                                "date" to JsonPrimitive(c.dateIso),
                            )
                        )
                    }
                )
                AgentToolResult(JsonObject(mapOf("branch" to JsonPrimitive(currentBranch), "commits" to arr)))
            }

            "create_branch" -> {
                val newBranch = call.args["branch_name"]?.jsonPrimitive?.content.orEmpty().trim()
                val reason = call.args["reason"]?.jsonPrimitive?.content.orEmpty()
                _agentStatus.value = AgentStatus.CreatingBranch(newBranch)
                val created = githubApi.createBranch(token, owner, repoName, currentBranch, newBranch)
                    .getOrElse { err ->
                        return AgentToolResult(JsonObject(mapOf("error" to JsonPrimitive(err.message ?: "فشل إنشاء الفرع"))))
                    }
                _branches.update { (listOf(created) + it).distinctBy { b -> b.name } }
                _activeBranch.value = created.name
                recordToolLogMessage("create_branch", reason.ifBlank { "إنشاء فرع العمل `${created.name}`" })
                AgentToolResult(JsonObject(mapOf("created_branch" to JsonPrimitive(created.name), "base_branch" to JsonPrimitive(currentBranch))))
            }

            "write_file" -> {
                val path = call.args["path"]?.jsonPrimitive?.content.orEmpty()
                val newContent = call.args["content"]?.jsonPrimitive?.content.orEmpty()
                val commitMsg = call.args["commit_message"]?.jsonPrimitive?.content.orEmpty().ifBlank { "chore: update $path" }
                val reason = call.args["reason"]?.jsonPrimitive?.content.orEmpty()

                val targetBranch = ensureSafeWorkingBranch(token, repo, currentBranch)
                val existing = cachedReadFile(token, owner, repoName, path, targetBranch).getOrNull()

                // Confirm before full rewrite of an existing non-trivial file
                if (existing != null && existing.content.lines().size > 5) {
                    val approved = requestUserConfirmation(
                        PendingConfirmation.FullRewrite(
                            title = "تأكيد إعادة كتابة الملف بالكامل",
                            message = "الملف `$path` موجود مسبقاً (${existing.content.lines().size} سطراً). هل توافق على استبدال محتواه بالكامل؟",
                            path = path,
                            beforeContent = existing.content,
                            afterContent = newContent,
                            onProceed = {},
                        )
                    )
                    if (!approved) {
                        return AgentToolResult(JsonObject(mapOf("cancelled" to JsonPrimitive("رفض المستخدم إعادة كتابة الملف بالكامل. استخدم edit_file للتعديل الجزئي."))))
                    }
                }

                _agentStatus.value = AgentStatus.EditingFile(path)
                val (commitSha, newSha) = githubApi.writeOrUpdateFile(
                    token = token,
                    owner = owner,
                    repo = repoName,
                    path = path,
                    content = newContent,
                    commitMessage = commitMsg,
                    branch = targetBranch,
                    existingSha = existing?.sha,
                ).getOrElse { err ->
                    return AgentToolResult(JsonObject(mapOf("error" to JsonPrimitive(err.message ?: "فشل كتابة الملف"))))
                }
                invalidateBranchCache(owner, repoName, targetBranch)

                val diff = DiffUtils.computeUnifiedDiff(existing?.content.orEmpty(), newContent)
                val change = FileChangeRecord(
                    id = UUID.randomUUID().toString(),
                    repoFullName = repo.fullName,
                    branch = targetBranch,
                    path = path,
                    actionLabel = if (existing == null) "إنشاء ملف جديد" else "تعديل ملف",
                    beforeContent = existing?.content,
                    previousSha = existing?.sha,
                    afterContent = newContent,
                    commitSha = commitSha,
                    diffLines = diff,
                )
                recordToolLogMessage("write_file", reason.ifBlank { "${change.actionLabel}: `$path`" }, diffChange = change)
                AgentToolResult(JsonObject(mapOf("status" to JsonPrimitive("ok"), "branch" to JsonPrimitive(targetBranch), "commit_sha" to JsonPrimitive(commitSha), "file_sha" to JsonPrimitive(newSha))))
            }

            "edit_file" -> {
                val path = call.args["path"]?.jsonPrimitive?.content.orEmpty()
                val searchText = call.args["search_text"]?.jsonPrimitive?.content.orEmpty()
                val replaceText = call.args["replace_text"]?.jsonPrimitive?.content.orEmpty()
                val commitMsg = call.args["commit_message"]?.jsonPrimitive?.content.orEmpty().ifBlank { "refactor: edit $path" }
                val reason = call.args["reason"]?.jsonPrimitive?.content.orEmpty()

                val targetBranch = ensureSafeWorkingBranch(token, repo, currentBranch)
                _agentStatus.value = AgentStatus.EditingFile(path)
                val existing = githubApi.readFile(token, owner, repoName, path, targetBranch)
                    .getOrElse { err ->
                        return AgentToolResult(JsonObject(mapOf("error" to JsonPrimitive(err.message ?: "تعذّر قراءة الملف قبل التعديل"))))
                    }

                val updatedContent = DiffUtils.applyPartialEdit(existing.content, searchText, replaceText)
                    .getOrElse { err ->
                        return AgentToolResult(JsonObject(mapOf("error" to JsonPrimitive(err.message ?: "فشل التعديل الجزئي"))))
                    }

                val (commitSha, newSha) = githubApi.writeOrUpdateFile(
                    token = token,
                    owner = owner,
                    repo = repoName,
                    path = path,
                    content = updatedContent,
                    commitMessage = commitMsg,
                    branch = targetBranch,
                    existingSha = existing.sha,
                ).getOrElse { err ->
                    return AgentToolResult(JsonObject(mapOf("error" to JsonPrimitive(err.message ?: "فشل حفظ التعديل"))))
                }
                invalidateBranchCache(owner, repoName, targetBranch)

                val diff = DiffUtils.computeUnifiedDiff(existing.content, updatedContent)
                val change = FileChangeRecord(
                    id = UUID.randomUUID().toString(),
                    repoFullName = repo.fullName,
                    branch = targetBranch,
                    path = path,
                    actionLabel = "تعديل جزئي",
                    beforeContent = existing.content,
                    previousSha = existing.sha,
                    afterContent = updatedContent,
                    commitSha = commitSha,
                    diffLines = diff,
                )
                recordToolLogMessage("edit_file", reason.ifBlank { "تعديل جزئي في `$path`" }, diffChange = change)
                AgentToolResult(JsonObject(mapOf("status" to JsonPrimitive("ok"), "branch" to JsonPrimitive(targetBranch), "commit_sha" to JsonPrimitive(commitSha), "file_sha" to JsonPrimitive(newSha))))
            }

            "batch_write_files" -> {
                val filesJson = call.args["files"]?.jsonArray.orEmpty()
                val batchFiles = filesJson.mapNotNull { elem ->
                    val obj = runCatching { elem.jsonObject }.getOrNull() ?: return@mapNotNull null
                    val path = obj["path"]?.jsonPrimitive?.content.orEmpty().trim()
                    val content = obj["content"]?.jsonPrimitive?.content.orEmpty()
                    if (path.isNotBlank()) BatchFileWrite(path, content) else null
                }
                if (batchFiles.isEmpty()) {
                    return AgentToolResult(JsonObject(mapOf("error" to JsonPrimitive("لم تُمرّر ملفات صالحة في batch_write_files."))))
                }
                val commitMsg = call.args["commit_message"]?.jsonPrimitive?.content.orEmpty()
                    .ifBlank { "feat: update ${batchFiles.size} files atomically" }
                val reason = call.args["reason"]?.jsonPrimitive?.content.orEmpty()

                val targetBranch = ensureSafeWorkingBranch(token, repo, currentBranch)
                _agentStatus.value = AgentStatus.CommittingBatch(batchFiles.size)

                val beforeSnapshots = batchFiles.associate { f ->
                    f.path to cachedReadFile(token, owner, repoName, f.path, targetBranch).getOrNull()
                }
                val commitSha = githubApi.commitMultipleFiles(
                    token = token,
                    owner = owner,
                    repo = repoName,
                    branch = targetBranch,
                    files = batchFiles,
                    commitMessage = commitMsg,
                ).getOrElse { err ->
                    return AgentToolResult(JsonObject(mapOf("error" to JsonPrimitive(err.message ?: "فشل الدمج الذري للملفات"))))
                }
                invalidateBranchCache(owner, repoName, targetBranch)

                batchFiles.forEach { f ->
                    val prev = beforeSnapshots[f.path]
                    val diff = DiffUtils.computeUnifiedDiff(prev?.content.orEmpty(), f.content)
                    val change = FileChangeRecord(
                        id = UUID.randomUUID().toString(),
                        repoFullName = repo.fullName,
                        branch = targetBranch,
                        path = f.path,
                        actionLabel = if (prev == null) "إنشاء (دمج ذري)" else "تحديث (دمج ذري)",
                        beforeContent = prev?.content,
                        previousSha = prev?.sha,
                        afterContent = f.content,
                        commitSha = commitSha,
                        diffLines = diff,
                    )
                    recordToolLogMessage("batch_write_files", reason.ifBlank { "${change.actionLabel}: `${f.path}`" }, diffChange = change)
                }

                AgentToolResult(
                    JsonObject(
                        mapOf(
                            "status" to JsonPrimitive("ok"),
                            "branch" to JsonPrimitive(targetBranch),
                            "commit_sha" to JsonPrimitive(commitSha),
                            "files_count" to JsonPrimitive(batchFiles.size),
                        )
                    )
                )
            }

            "delete_file" -> {
                val paths = call.args["paths"]?.jsonArray?.mapNotNull { it.jsonPrimitive.content }
                    ?.filter { it.isNotBlank() }.orEmpty()
                val commitMsg = call.args["commit_message"]?.jsonPrimitive?.content.orEmpty().ifBlank { "chore: remove files" }
                val reason = call.args["reason"]?.jsonPrimitive?.content.orEmpty()

                if (paths.isEmpty()) {
                    return AgentToolResult(JsonObject(mapOf("error" to JsonPrimitive("لم تُحدّد مسارات للحذف."))))
                }

                if (paths.size > 1 || paths.any { !it.contains("/") }) {
                    val approved = requestUserConfirmation(
                        PendingConfirmation.BulkDelete(
                            title = "تأكيد حذف ملفات من المستودع",
                            message = "هل تؤكد حذف (${paths.size}) ملفاً: ${paths.joinToString("، ")}؟",
                            paths = paths,
                            onProceed = {},
                        )
                    )
                    if (!approved) {
                        return AgentToolResult(JsonObject(mapOf("cancelled" to JsonPrimitive("ألغى المستخدم عملية الحذف."))))
                    }
                }

                val targetBranch = ensureSafeWorkingBranch(token, repo, currentBranch)
                var deletedCount = 0
                for (p in paths) {
                    _agentStatus.value = AgentStatus.EditingFile(p)
                    val file = githubApi.readFile(token, owner, repoName, p, targetBranch).getOrNull() ?: continue
                    githubApi.deleteFile(token, owner, repoName, p, commitMsg, targetBranch, file.sha)
                        .onSuccess { deletedCount++ }
                }
                invalidateBranchCache(owner, repoName, targetBranch)
                recordToolLogMessage("delete_file", reason.ifBlank { "حذف $deletedCount ملفاً" })
                AgentToolResult(JsonObject(mapOf("deleted_count" to JsonPrimitive(deletedCount), "branch" to JsonPrimitive(targetBranch))))
            }

            "open_pull_request" -> {
                val title = call.args["title"]?.jsonPrimitive?.content.orEmpty().ifBlank { "تحديثات من استوديو الكود الذكي" }
                val body = call.args["body"]?.jsonPrimitive?.content.orEmpty()
                val baseBranch = call.args["base_branch"]?.jsonPrimitive?.content.orEmpty().ifBlank { repo.defaultBranch }
                if (currentBranch == baseBranch) {
                    return AgentToolResult(JsonObject(mapOf("error" to JsonPrimitive("الفرع الحالي يطابق الفرع الأساسي ($baseBranch)؛ أنشئ فرع عمل أولاً."))))
                }
                _agentStatus.value = AgentStatus.OpeningPullRequest(title)
                val prUrl = githubApi.openPullRequest(token, owner, repoName, title, body, currentBranch, baseBranch)
                    .getOrElse { err ->
                        return AgentToolResult(JsonObject(mapOf("error" to JsonPrimitive(err.message ?: "تعذّر فتح Pull Request"))))
                    }
                recordToolLogMessage("open_pull_request", "تم فتح Pull Request: $title", prUrl = prUrl)
                AgentToolResult(JsonObject(mapOf("pull_request_url" to JsonPrimitive(prUrl))))
            }

            else -> AgentToolResult(JsonObject(mapOf("error" to JsonPrimitive("أداة غير معروفة: ${call.name}"))))
        }
    }

    private suspend fun cachedGetRepoTree(
        token: String,
        owner: String,
        repo: String,
        branch: String,
    ): Result<List<GitHubTreeItem>> {
        val key = "$owner/$repo@$branch"
        repoTreeCache[key]?.let { return Result.success(it) }
        return githubApi.getRepoTree(token, owner, repo, branch).onSuccess { items ->
            repoTreeCache[key] = items
        }
    }

    private suspend fun cachedReadFile(
        token: String,
        owner: String,
        repo: String,
        path: String,
        branch: String,
    ): Result<GitHubFileContent> {
        val cleanPath = path.trimStart('/')
        val key = "$owner/$repo@$branch:$cleanPath"
        repoFileCache[key]?.let { return Result.success(it) }
        return githubApi.readFile(token, owner, repo, cleanPath, branch).onSuccess { file ->
            repoFileCache[key] = file
        }
    }

    private fun invalidateBranchCache(owner: String, repo: String, branch: String) {
        val prefix = "$owner/$repo@$branch"
        repoTreeCache.remove(prefix)
        repoFileCache.keys.filter { it.startsWith("$prefix:") }.forEach { repoFileCache.remove(it) }
    }

    private suspend fun ensureSafeWorkingBranch(
        token: String,
        repo: GitHubRepo,
        currentBranch: String,
    ): String {
        if (_preferences.value.directWriteEnabled) return currentBranch
        if (currentBranch != repo.defaultBranch) return currentBranch
        val autoBranch = "agent/work-${UUID.randomUUID().toString().take(6)}"
        _agentStatus.value = AgentStatus.CreatingBranch(autoBranch)
        val created = githubApi.createBranch(token, repo.ownerLogin, repo.name, currentBranch, autoBranch)
            .getOrNull() ?: return currentBranch
        _branches.update { (listOf(created) + it).distinctBy { b -> b.name } }
        _activeBranch.value = created.name
        recordToolLogMessage("create_branch", "حماية الفرع الأساسي: إنشاء فرع عمل تلقائي `${created.name}`")
        return created.name
    }

    private suspend fun requestUserConfirmation(confirmation: PendingConfirmation): Boolean {
        _agentStatus.value = AgentStatus.AwaitingApproval
        val deferred = CompletableDeferred<Boolean>()
        confirmationDeferred = deferred
        _pendingConfirmation.value = confirmation
        return deferred.await()
    }

    fun undoFileChange(messageId: String, change: FileChangeRecord) {
        if (change.reverted) return
        val token = githubSession.value.accessToken
        if (token.isBlank()) return
        val parts = change.repoFullName.split("/")
        if (parts.size != 2) return
        val owner = parts[0]
        val repoName = parts[1]

        viewModelScope.launch {
            _isBusyLoading.value = true
            val currentFile = githubApi.readFile(token, owner, repoName, change.path, change.branch).getOrNull()
            val result: Result<String> = if (change.beforeContent == null) {
                // File was newly created -> delete to revert
                if (currentFile != null) {
                    githubApi.deleteFile(
                        token = token,
                        owner = owner,
                        repo = repoName,
                        path = change.path,
                        commitMessage = "revert: remove ${change.path}",
                        branch = change.branch,
                        sha = currentFile.sha,
                    )
                } else {
                    Result.failure(IllegalStateException("الملف غير موجود حالياً للتراجع."))
                }
            } else {
                githubApi.writeOrUpdateFile(
                    token = token,
                    owner = owner,
                    repo = repoName,
                    path = change.path,
                    content = change.beforeContent,
                    commitMessage = "revert: restore ${change.path}",
                    branch = change.branch,
                    existingSha = currentFile?.sha,
                ).map { it.first }
            }

            result.onSuccess {
                val updatedChange = change.copy(reverted = true)
                diffHistoryByMessageId[messageId] = updatedChange
                _messages.update { list ->
                    list.map { if (it.id == messageId) it.copy(diffChange = updatedChange) else it }
                }
                _banner.value = StudioBanner.Info("تم التراجع عن التعديل في `${change.path}` بنجاح.")
            }.onFailure { err ->
                val hint = (err as? GitHubApiException)?.resolutionHint.orEmpty()
                _banner.value = StudioBanner.Error(err.message ?: "تعذّر التراجع عن التعديل.", hint)
            }
            _isBusyLoading.value = false
        }
    }

    private suspend fun recordToolLogMessage(
        toolName: String,
        summary: String,
        diffChange: FileChangeRecord? = null,
        prUrl: String? = null,
    ) {
        val msgId = newMsgId()
        if (diffChange != null) diffHistoryByMessageId[msgId] = diffChange
        if (prUrl != null) prUrlByMessageId[msgId] = prUrl
        val uiMsg = ChatUiMessage(
            id = msgId,
            role = MessageRole.TOOL,
            content = summary,
            toolName = toolName,
            diffChange = diffChange,
            pullRequestUrl = prUrl,
        )
        appendAndPersistMessage(uiMsg)
    }

    private suspend fun appendAndPersistMessage(msg: ChatUiMessage) {
        _messages.update { it + msg }
        persistMessageOnly(msg)
    }

    private suspend fun persistMessageOnly(msg: ChatUiMessage) {
        val convId = _activeConversationId.value
        if (convId.isBlank()) return
        val record = ChatMessageRecord(
            userId = currentUserId,
            role = msg.role.name,
            content = msg.content,
            thoughtSummary = msg.thoughtSummary,
            toolName = msg.toolName,
            statusNote = msg.statusNote,
            tokensUsed = msg.tokensUsed.toLong().takeIf { it > 0L },
        )
        val repo = firestoreRepo
        if (repo == null) {
            localMessagesByConvId[convId] = _messages.value
            _localConversations.update { list ->
                list.map {
                    if (it.id == convId) it.copy(
                        totalTokens = _tokenUsage.value.totalTokens.toLong(),
                        lastMessagePreview = msg.content.take(120),
                    ) else it
                }
            }
            return
        }
        repo.addMessage(currentUserId, convId, msg.id, record)
        repo.updateConversationMeta(
            userId = currentUserId,
            conversationId = convId,
            totalTokens = _tokenUsage.value.totalTokens.toLong(),
            lastMessagePreview = msg.content.take(120),
        )
    }

    private fun newMsgId(): String = "msg_${UUID.randomUUID().toString().replace("-", "").take(16)}"

    override fun onCleared() {
        super.onCleared()
        activeAgentJob?.cancel()
    }
}
