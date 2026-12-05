package com.example.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class ExecutionMode(val labelAr: String, val descriptionAr: String) {
    AUTO("ابدأ تلقائياً", "يعرض خطة قصيرة ثم ينفذها خطوة بخطوة مباشرة"),
    PROPOSE("اقترح أولاً", "يعرض خطة بخيارات واضحة ولا ينفذ إلا بعد موافقتك"),
}

enum class ThemeMode(val labelAr: String) {
    DARK("داكن"),
    LIGHT("فاتح"),
    SYSTEM("حسب النظام"),
}

enum class AccentPalette(val labelAr: String) {
    SAPPHIRE("أزرق استوديو"),
    EMERALD("زمردي"),
    AMETHYST("بنفسجي"),
    AMBER("عنبري"),
}

enum class BackgroundStyle(val labelAr: String) {
    SOLID("داكن/فاتح نقي"),
    GRADIENT("تدرج استوديو ناعم"),
    CUSTOM_IMAGE("صورة مخصصة"),
}

enum class MessageRole {
    USER,
    ASSISTANT,
    SYSTEM_REPORT,
    TOOL,
}

enum class RepoFilter(val labelAr: String) {
    ALL("الكل"),
    PRIVATE("خاص"),
    PUBLIC("عام"),
}

@Keep
@IgnoreExtraProperties
data class UserPreferences(
    @DocumentId val id: String = "",
    val userId: String = "",
    val selectedModel: String = DEFAULT_MODEL_ID,
    val executionMode: String = ExecutionMode.PROPOSE.name,
    val directWriteEnabled: Boolean = false,
    val googleSearchEnabled: Boolean = true,
    val themeMode: String = ThemeMode.DARK.name,
    val accentPalette: String = AccentPalette.SAPPHIRE.name,
    val workerBaseUrl: String = "",
    val githubClientId: String = "",
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    fun resolvedExecutionMode(): ExecutionMode =
        enumValues<ExecutionMode>().firstOrNull { it.name == executionMode } ?: ExecutionMode.PROPOSE

    fun resolvedThemeMode(): ThemeMode =
        enumValues<ThemeMode>().firstOrNull { it.name == themeMode } ?: ThemeMode.DARK

    fun resolvedAccentPalette(): AccentPalette =
        enumValues<AccentPalette>().firstOrNull { it.name == accentPalette } ?: AccentPalette.SAPPHIRE

    companion object {
        const val GEMINI_PRIMARY_MODEL = "gemini-4-hydrogen"
        const val GEMINI_FALLBACK_MODEL = "gemini-3.5-flash-lite"
        const val GEMINI_38_FLASH_MODEL = "gemini-3.8-flash"
        const val GEMINI_DIRECT_DEFAULT_MODEL = GEMINI_FALLBACK_MODEL
        const val DEEPSEEK_CHAT_MODEL = "deepseek-chat"
        const val DEEPSEEK_REASONER_MODEL = "deepseek-reasoner"
        const val DEFAULT_MODEL_ID = GEMINI_PRIMARY_MODEL
    }
}

@Keep
@IgnoreExtraProperties
data class Conversation(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "محادثة جديدة",
    val repoFullName: String = "",
    val branchName: String = "",
    val totalTokens: Long = 0L,
    val lastMessagePreview: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class ChatMessageRecord(
    @DocumentId val id: String = "",
    val userId: String = "",
    val role: String = MessageRole.USER.name,
    val content: String = "",
    val thoughtSummary: String? = null,
    val toolName: String? = null,
    val statusNote: String? = null,
    val tokensUsed: Long? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
) {
    fun resolvedRole(): MessageRole =
        enumValues<MessageRole>().firstOrNull { it.name == role } ?: MessageRole.USER
}

// GitHub domain models
data class GitHubUser(
    val id: Long = 0L,
    val login: String = "",
    val name: String = "",
    val avatarUrl: String = "",
    val email: String = "",
)

data class GitHubRepo(
    val id: Long = 0L,
    val name: String = "",
    val fullName: String = "",
    val ownerLogin: String = "",
    val description: String = "",
    val privateRepo: Boolean = false,
    val defaultBranch: String = "main",
    val primaryLanguage: String = "",
    val updatedAtIso: String = "",
    val htmlUrl: String = "",
)

data class GitHubBranch(
    val name: String = "",
    val sha: String = "",
    val protectedBranch: Boolean = false,
)

data class GitHubTreeItem(
    val path: String = "",
    val type: String = "blob", // "blob" or "tree"
    val sha: String = "",
    val size: Long = 0L,
)

data class GitHubCommit(
    val sha: String = "",
    val message: String = "",
    val authorName: String = "",
    val dateIso: String = "",
)

data class GitHubFileContent(
    val path: String = "",
    val sha: String = "",
    val content: String = "",
    val htmlUrl: String = "",
)

data class NewRepoRequest(
    val name: String,
    val description: String,
    val privateRepo: Boolean,
    val includeReadme: Boolean,
    val gitignoreTemplate: String,
    val licenseTemplate: String,
    val topics: List<String>,
    val includeIssueTemplates: Boolean,
    val includeActionsCi: Boolean,
    val enablePages: Boolean,
    val starterFiles: List<Pair<String, String>> = emptyList(),
)

data class RepoAiProposal(
    val suggestedName: String,
    val description: String,
    val privateRepo: Boolean,
    val gitignoreTemplate: String,
    val licenseTemplate: String,
    val topics: List<String>,
    val architectureSummary: String,
    val starterFiles: List<Pair<String, String>>,
)

enum class DiffLineType {
    CONTEXT,
    ADDED,
    REMOVED,
}

data class DiffLine(
    val type: DiffLineType,
    val lineNumber: Int,
    val text: String,
)

data class FileChangeRecord(
    val id: String,
    val repoFullName: String,
    val branch: String,
    val path: String,
    val actionLabel: String,
    val beforeContent: String?,
    val previousSha: String?,
    val afterContent: String?,
    val commitSha: String,
    val diffLines: List<DiffLine>,
    val reverted: Boolean = false,
)

data class GroundingSource(
    val title: String,
    val uri: String,
)

data class PlanOption(
    val id: String,
    val title: String,
    val description: String,
)

data class PendingPlan(
    val id: String,
    val userPrompt: String,
    val summary: String,
    val options: List<PlanOption>,
    val selectedOptionId: String,
)

sealed interface PendingConfirmation {
    val title: String
    val message: String

    data class BulkDelete(
        override val title: String,
        override val message: String,
        val paths: List<String>,
        val onProceed: suspend () -> Unit,
    ) : PendingConfirmation

    data class FullRewrite(
        override val title: String,
        override val message: String,
        val path: String,
        val beforeContent: String,
        val afterContent: String,
        val onProceed: suspend () -> Unit,
    ) : PendingConfirmation
}

data class TokenUsage(
    val promptTokens: Int = 0,
    val outputTokens: Int = 0,
    val thoughtTokens: Int = 0,
) {
    val totalTokens: Int get() = promptTokens + outputTokens + thoughtTokens
}

data class ModelInfo(
    val id: String,
    val ownedBy: String = "",
)

sealed interface GitHubDeviceFlowState {
    data object Idle : GitHubDeviceFlowState
    data object RequestingCode : GitHubDeviceFlowState
    data class WaitingApproval(
        val userCode: String,
        val verificationUri: String,
        val intervalSeconds: Int,
        val statusText: String = "انسخ الرمز ثم أكّد الربط في متصفح GitHub",
    ) : GitHubDeviceFlowState
    data class Error(val message: String, val hint: String = "") : GitHubDeviceFlowState
}

data class BatchFileWrite(
    val path: String,
    val content: String,
)

sealed interface AgentStatus {
    data object Idle : AgentStatus
    data object Thinking : AgentStatus
    data class ReadingFile(val path: String) : AgentStatus
    data class SearchingFiles(val query: String) : AgentStatus
    data class EditingFile(val path: String) : AgentStatus
    data class RunningParallelTools(val count: Int) : AgentStatus
    data class CommittingBatch(val fileCount: Int) : AgentStatus
    data class CreatingBranch(val branch: String) : AgentStatus
    data class OpeningPullRequest(val title: String) : AgentStatus
    data object SearchingWeb : AgentStatus
    data object InspectingRepo : AgentStatus
    data object AwaitingApproval : AgentStatus
}

data class ChatUiMessage(
    val id: String,
    val role: MessageRole,
    val content: String,
    val thoughtSummary: String? = null,
    val toolName: String? = null,
    val statusNote: String? = null,
    val diffChange: FileChangeRecord? = null,
    val groundingSources: List<GroundingSource> = emptyList(),
    val searchEntryPointHtml: String? = null,
    val tokensUsed: Int = 0,
    val streamingActive: Boolean = false,
    val pullRequestUrl: String? = null,
)
