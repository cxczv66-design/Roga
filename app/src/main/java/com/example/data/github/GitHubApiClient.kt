package com.example.data.github

import android.util.Base64
import com.example.core.SecretGuard
import com.example.model.GitHubBranch
import com.example.model.GitHubCommit
import com.example.model.GitHubFileContent
import com.example.model.GitHubRepo
import com.example.model.GitHubTreeItem
import com.example.model.GitHubUser
import com.example.model.ModelInfo
import com.example.model.NewRepoRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class GitHubApiException(
    val statusCode: Int,
    override val message: String,
    val resolutionHint: String,
) : Exception(message)

class GitHubApiClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .writeTimeout(35, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun exchangeOAuthCode(workerBaseUrl: String, code: String): Result<Pair<String, GitHubUser>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val base = workerBaseUrl.trim().trimEnd('/')
                require(base.startsWith("https://") || base.startsWith("http://")) {
                    "رابط وسيط Cloudflare Worker غير صالح. اضبطه في الإعدادات أولاً."
                }
                val body = JSONObject().put("code", code).toString().toRequestBody(jsonMediaType)
                val req = Request.Builder()
                    .url("$base/auth/github/exchange")
                    .post(body)
                    .build()

                val raw = executeJson(req, isGitHub = false)
                val obj = JSONObject(raw)
                val accessToken = obj.optString("access_token")
                if (accessToken.isBlank()) {
                    throw GitHubApiException(401, "لم يُرجع الوسيط رمز وصول صالحاً.", "تحقق من أسرار GITHUB_CLIENT_ID و GITHUB_CLIENT_SECRET في Cloudflare Worker.")
                }
                val userObj = obj.getJSONObject("user")
                val user = GitHubUser(
                    id = userObj.optLong("id"),
                    login = userObj.optString("login"),
                    name = userObj.optString("name").ifBlank { userObj.optString("login") },
                    avatarUrl = userObj.optString("avatar_url"),
                    email = userObj.optString("email"),
                )
                accessToken to user
            }
        }

    suspend fun fetchWorkerModels(workerBaseUrl: String): Result<List<ModelInfo>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val base = workerBaseUrl.trim().trimEnd('/')
                require(base.startsWith("https://") || base.startsWith("http://")) {
                    "أدخل رابط Cloudflare Worker أولاً لجلب قائمة /models."
                }
                val req = Request.Builder()
                    .url("$base/models")
                    .get()
                    .build()
                val raw = executeJson(req, isGitHub = false)
                val obj = JSONObject(raw)
                val arr = obj.optJSONArray("data") ?: JSONArray()
                buildList {
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        val id = item.optString("id")
                        if (id.isNotBlank()) {
                            add(ModelInfo(id = id, ownedBy = item.optString("owned_by")))
                        }
                    }
                }
            }
        }

    suspend fun verifyUser(token: String): Result<GitHubUser> = withContext(Dispatchers.IO) {
        runCatching {
            val req = githubRequest("https://api.github.com/user", token).get().build()
            val userObj = JSONObject(executeJson(req))
            var primaryEmail = userObj.optString("email")
            if (primaryEmail.isBlank() || primaryEmail == "null") {
                primaryEmail = fetchPrimaryEmail(token)
            }
            GitHubUser(
                id = userObj.optLong("id"),
                login = userObj.optString("login"),
                name = userObj.optString("name").takeIf { it.isNotBlank() && it != "null" }
                    ?: userObj.optString("login"),
                avatarUrl = userObj.optString("avatar_url"),
                email = primaryEmail,
            )
        }
    }

    private fun fetchPrimaryEmail(token: String): String {
        return try {
            val req = githubRequest("https://api.github.com/user/emails", token).get().build()
            val arr = JSONArray(executeJson(req))
            var fallback = ""
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val email = obj.optString("email")
                if (obj.optBoolean("primary") && email.isNotBlank()) return email
                if (fallback.isBlank() && email.isNotBlank()) fallback = email
            }
            fallback
        } catch (_: Exception) {
            ""
        }
    }

    suspend fun listRepos(token: String): Result<List<GitHubRepo>> = withContext(Dispatchers.IO) {
        runCatching {
            val req = githubRequest(
                "https://api.github.com/user/repos?per_page=100&sort=updated&affiliation=owner,collaborator,organization_member",
                token
            ).get().build()
            val arr = JSONArray(executeJson(req))
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    add(parseRepo(obj))
                }
            }
        }
    }

    suspend fun listBranches(token: String, owner: String, repo: String): Result<List<GitHubBranch>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = githubRequest(
                    "https://api.github.com/repos/$owner/$repo/branches?per_page=100",
                    token
                ).get().build()
                val arr = JSONArray(executeJson(req))
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val commitObj = obj.optJSONObject("commit")
                        add(
                            GitHubBranch(
                                name = obj.optString("name"),
                                sha = commitObj?.optString("sha").orEmpty(),
                                protectedBranch = obj.optBoolean("protected", false),
                            )
                        )
                    }
                }
            }
        }

    suspend fun getRepoTree(
        token: String,
        owner: String,
        repo: String,
        branch: String,
    ): Result<List<GitHubTreeItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val encodedBranch = URLEncoder.encode(branch, "UTF-8")
            val req = githubRequest(
                "https://api.github.com/repos/$owner/$repo/git/trees/$encodedBranch?recursive=1",
                token
            ).get().build()
            val obj = JSONObject(executeJson(req))
            val arr = obj.optJSONArray("tree") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    add(
                        GitHubTreeItem(
                            path = item.optString("path"),
                            type = item.optString("type"),
                            sha = item.optString("sha"),
                            size = item.optLong("size", 0L),
                        )
                    )
                }
            }
        }
    }

    suspend fun getLanguages(token: String, owner: String, repo: String): Result<Map<String, Long>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = githubRequest("https://api.github.com/repos/$owner/$repo/languages", token)
                    .get().build()
                val obj = JSONObject(executeJson(req))
                buildMap {
                    obj.keys().forEach { key ->
                        put(key, obj.optLong(key, 0L))
                    }
                }
            }
        }

    suspend fun listCommits(
        token: String,
        owner: String,
        repo: String,
        branch: String,
        perPage: Int = 8,
    ): Result<List<GitHubCommit>> = withContext(Dispatchers.IO) {
        runCatching {
            val encodedBranch = URLEncoder.encode(branch, "UTF-8")
            val req = githubRequest(
                "https://api.github.com/repos/$owner/$repo/commits?sha=$encodedBranch&per_page=$perPage",
                token
            ).get().build()
            val arr = JSONArray(executeJson(req))
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val commit = obj.optJSONObject("commit")
                    val author = commit?.optJSONObject("author")
                    add(
                        GitHubCommit(
                            sha = obj.optString("sha").take(7),
                            message = commit?.optString("message").orEmpty().lineSequence().firstOrNull().orEmpty(),
                            authorName = author?.optString("name").orEmpty(),
                            dateIso = author?.optString("date").orEmpty(),
                        )
                    )
                }
            }
        }
    }

    suspend fun readFile(
        token: String,
        owner: String,
        repo: String,
        path: String,
        ref: String,
    ): Result<GitHubFileContent> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanPath = path.trimStart('/')
            val encodedRef = URLEncoder.encode(ref, "UTF-8")
            val req = githubRequest(
                "https://api.github.com/repos/$owner/$repo/contents/$cleanPath?ref=$encodedRef",
                token
            ).get().build()
            val obj = JSONObject(executeJson(req))
            val encodedContent = obj.optString("content").replace("\n", "")
            val decoded = if (encodedContent.isNotBlank()) {
                String(Base64.decode(encodedContent, Base64.DEFAULT), Charsets.UTF_8)
            } else {
                ""
            }
            GitHubFileContent(
                path = obj.optString("path"),
                sha = obj.optString("sha"),
                content = decoded,
                htmlUrl = obj.optString("html_url"),
            )
        }
    }

    suspend fun searchFiles(
        token: String,
        owner: String,
        repo: String,
        query: String,
        branch: String,
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            // Try GitHub Code Search first, and augment with tree path match
            val matches = linkedSetOf<String>()
            try {
                val q = URLEncoder.encode("$query repo:$owner/$repo", "UTF-8")
                val req = githubRequest("https://api.github.com/search/code?q=$q&per_page=15", token)
                    .get().build()
                val obj = JSONObject(executeJson(req))
                val items = obj.optJSONArray("items") ?: JSONArray()
                for (i in 0 until items.length()) {
                    val path = items.optJSONObject(i)?.optString("path").orEmpty()
                    if (path.isNotBlank()) matches.add(path)
                }
            } catch (_: Exception) {
                // Code search may be unavailable on empty/new/private repos; fall back to tree scan
            }

            val tree = getRepoTree(token, owner, repo, branch).getOrDefault(emptyList())
            val lower = query.lowercase()
            tree.filter { it.type == "blob" && it.path.lowercase().contains(lower) }
                .take(20)
                .forEach { matches.add(it.path) }

            matches.toList()
        }
    }

    suspend fun createBranch(
        token: String,
        owner: String,
        repo: String,
        baseBranch: String,
        newBranchName: String,
    ): Result<GitHubBranch> = withContext(Dispatchers.IO) {
        runCatching {
            val encodedBase = URLEncoder.encode(baseBranch, "UTF-8")
            val refReq = githubRequest(
                "https://api.github.com/repos/$owner/$repo/git/ref/heads/$encodedBase",
                token
            ).get().build()
            val refObj = JSONObject(executeJson(refReq))
            val baseSha = refObj.getJSONObject("object").getString("sha")

            val payload = JSONObject()
                .put("ref", "refs/heads/$newBranchName")
                .put("sha", baseSha)
                .toString()
                .toRequestBody(jsonMediaType)

            val createReq = githubRequest(
                "https://api.github.com/repos/$owner/$repo/git/refs",
                token
            ).post(payload).build()
            executeJson(createReq)
            GitHubBranch(name = newBranchName, sha = baseSha, protectedBranch = false)
        }
    }

    suspend fun writeOrUpdateFile(
        token: String,
        owner: String,
        repo: String,
        path: String,
        content: String,
        commitMessage: String,
        branch: String,
        existingSha: String?,
    ): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        runCatching {
            if (SecretGuard.isSensitiveEnvFile(path)) {
                throw GitHubApiException(
                    400,
                    "تم حظر الكتابة في الملف الحساس '$path'.",
                    "استخدم ملف .env.example بقيم افتراضية فقط ولا ترفع أسراراً إلى المستودع."
                )
            }
            val foundSecrets = SecretGuard.detectSecrets(content)
            if (foundSecrets.isNotEmpty()) {
                throw GitHubApiException(
                    400,
                    "تم اكتشاف بيانات سرية محتملة (${foundSecrets.joinToString("، ")})؛ تم منع كتابتها لحماية المستودع.",
                    "أزل المفاتيح السرية واستبدلها بمتغيرات بيئية."
                )
            }

            val cleanPath = path.trimStart('/')
            val encodedContent = Base64.encodeToString(content.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            val json = JSONObject()
                .put("message", commitMessage)
                .put("content", encodedContent)
                .put("branch", branch)
            if (!existingSha.isNullOrBlank()) {
                json.put("sha", existingSha)
            }

            val req = githubRequest(
                "https://api.github.com/repos/$owner/$repo/contents/$cleanPath",
                token
            ).put(json.toString().toRequestBody(jsonMediaType)).build()

            val resp = JSONObject(executeJson(req))
            val newFileSha = resp.optJSONObject("content")?.optString("sha").orEmpty()
            val commitSha = resp.optJSONObject("commit")?.optString("sha").orEmpty()
            commitSha to newFileSha
        }
    }

    suspend fun deleteFile(
        token: String,
        owner: String,
        repo: String,
        path: String,
        commitMessage: String,
        branch: String,
        sha: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanPath = path.trimStart('/')
            val json = JSONObject()
                .put("message", commitMessage)
                .put("sha", sha)
                .put("branch", branch)
            val req = githubRequest(
                "https://api.github.com/repos/$owner/$repo/contents/$cleanPath",
                token
            ).delete(json.toString().toRequestBody(jsonMediaType)).build()
            val resp = JSONObject(executeJson(req))
            resp.optJSONObject("commit")?.optString("sha").orEmpty()
        }
    }

    suspend fun openPullRequest(
        token: String,
        owner: String,
        repo: String,
        title: String,
        body: String,
        headBranch: String,
        baseBranch: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject()
                .put("title", title)
                .put("body", body)
                .put("head", headBranch)
                .put("base", baseBranch)
                .toString()
                .toRequestBody(jsonMediaType)
            val req = githubRequest(
                "https://api.github.com/repos/$owner/$repo/pulls",
                token
            ).post(payload).build()
            val resp = JSONObject(executeJson(req))
            resp.optString("html_url")
        }
    }

    suspend fun createRepository(token: String, request: NewRepoRequest): Result<GitHubRepo> =
        withContext(Dispatchers.IO) {
            runCatching {
                val payload = JSONObject()
                    .put("name", request.name.trim())
                    .put("description", request.description.trim())
                    .put("private", request.privateRepo)
                    .put("auto_init", request.includeReadme || request.gitignoreTemplate != "None" || request.licenseTemplate != "None")
                if (request.gitignoreTemplate != "None" && request.gitignoreTemplate.isNotBlank()) {
                    payload.put("gitignore_template", request.gitignoreTemplate)
                }
                if (request.licenseTemplate != "None" && request.licenseTemplate.isNotBlank()) {
                    payload.put("license_template", request.licenseTemplate.lowercase())
                }

                val createReq = githubRequest("https://api.github.com/user/repos", token)
                    .post(payload.toString().toRequestBody(jsonMediaType))
                    .build()
                val createdRepo = parseRepo(JSONObject(executeJson(createReq)))
                val owner = createdRepo.ownerLogin
                val repoName = createdRepo.name
                val branch = createdRepo.defaultBranch.ifBlank { "main" }

                if (request.topics.isNotEmpty()) {
                    val topicsBody = JSONObject()
                        .put("names", JSONArray(request.topics.map { it.lowercase().trim() }.filter { it.isNotBlank() }))
                        .toString()
                        .toRequestBody(jsonMediaType)
                    val topicsReq = githubRequest(
                        "https://api.github.com/repos/$owner/$repoName/topics",
                        token
                    ).put(topicsBody).build()
                    runCatching { executeJson(topicsReq) }
                }

                val filesToCommit = mutableListOf<Pair<String, String>>()
                if (request.includeReadme && request.starterFiles.none { it.first.equals("README.md", ignoreCase = true) }) {
                    filesToCommit.add(
                        "README.md" to "# $repoName\n\n${request.description}\n\nتم إنشاء هذا المستودع وتهيئته عبر **استوديو الكود الذكي**.\n"
                    )
                }
                if (request.includeIssueTemplates) {
                    filesToCommit.add(
                        ".github/ISSUE_TEMPLATE/bug_report.md" to "---\nname: بلاغ خطأ\nabout: الإبلاغ عن مشكلة برمجية\n---\n\n**وصف المشكلة:**\n\n**خطوات التكرار:**\n1. \n"
                    )
                    filesToCommit.add(
                        ".github/ISSUE_TEMPLATE/feature_request.md" to "---\nname: اقتراح ميزة\nabout: اقتراح تحسين أو ميزة جديدة\n---\n\n**الفكرة:**\n"
                    )
                }
                if (request.includeActionsCi) {
                    filesToCommit.add(
                        ".github/workflows/ci.yml" to """
                            name: CI
                            on:
                              push:
                                branches: [ "$branch" ]
                              pull_request:
                                branches: [ "$branch" ]
                            jobs:
                              verify:
                                runs-on: ubuntu-latest
                                steps:
                                  - uses: actions/checkout@v4
                                  - name: Repository sanity check
                                    run: echo "CI ready on $branch"
                        """.trimIndent()
                    )
                }
                filesToCommit.addAll(request.starterFiles)

                for ((path, content) in filesToCommit) {
                    val existingSha = readFile(token, owner, repoName, path, branch).getOrNull()?.sha
                    writeOrUpdateFile(
                        token = token,
                        owner = owner,
                        repo = repoName,
                        path = path,
                        content = content,
                        commitMessage = "chore: initialize $path",
                        branch = branch,
                        existingSha = existingSha,
                    )
                }

                if (request.enablePages) {
                    val pagesBody = JSONObject()
                        .put("source", JSONObject().put("branch", branch).put("path", "/"))
                        .toString()
                        .toRequestBody(jsonMediaType)
                    val pagesReq = githubRequest(
                        "https://api.github.com/repos/$owner/$repoName/pages",
                        token
                    ).post(pagesBody).build()
                    runCatching { executeJson(pagesReq) }
                }

                createdRepo
            }
        }

    private fun githubRequest(url: String, token: String): Request.Builder {
        return Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "SmartCodeStudio-Android/1.0")
    }

    private fun executeJson(request: Request, isGitHub: Boolean = true): String {
        val response = try {
            client.newCall(request).execute()
        } catch (e: IOException) {
            throw GitHubApiException(
                -1,
                "انقطع الاتصال بالشبكة أثناء التواصل مع ${if (isGitHub) "GitHub" else "الوسيط"}.",
                "تأكد من اتصالك بالإنترنت ثم أعد المحاولة."
            )
        }

        response.use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (resp.isSuccessful) {
                return bodyStr
            }

            val apiMessage = try {
                JSONObject(bodyStr).optString("message").ifBlank { JSONObject(bodyStr).optString("error") }
            } catch (_: Exception) {
                bodyStr.take(200)
            }

            when (resp.code) {
                401 -> throw GitHubApiException(
                    401,
                    "انتهت صلاحية جلسة GitHub أو رمز الوصول غير صالح.",
                    "افتح القائمة الجانبية ← اضغط قطع الاتصال ثم أعد ربط GitHub بزر واحد."
                )
                403, 429 -> {
                    val remaining = resp.header("X-RateLimit-Remaining")
                    val retryAfter = resp.header("Retry-After")
                    if (remaining == "0" || resp.code == 429 || apiMessage.contains("rate limit", ignoreCase = true)) {
                        throw GitHubApiException(
                            resp.code,
                            "تم تجاوز حد معدل طلبات GitHub (Rate Limit).",
                            if (!retryAfter.isNullOrBlank()) "انتظر $retryAfter ثانية ثم أعد المحاولة." else "انتظر قليلاً قبل إعادة المحاولة أو خفف الطلبات المتتالية."
                        )
                    }
                    throw GitHubApiException(
                        resp.code,
                        "صلاحيات GitHub غير كافية: $apiMessage",
                        "تحقق من أن لديك صلاحية الكتابة على المستودع وأن صلاحيات OAuth تشمل repo."
                    )
                }
                404 -> throw GitHubApiException(
                    404,
                    "العنصر المطلوب غير موجود ($apiMessage).",
                    "تأكد من صحة اسم الملف أو الفرع والمستودع."
                )
                409, 422 -> throw GitHubApiException(
                    resp.code,
                    "تعارض في نسخة الملف (SHA Conflict) أو بيانات غير مقبولة: $apiMessage",
                    "أعد قراءة الملف للحصول على أحدث SHA قبل تطبيق التعديل."
                )
                else -> throw GitHubApiException(
                    resp.code,
                    "خطأ (${resp.code}): ${apiMessage.ifBlank { "استجابة غير متوقعة" }}",
                    "راجع تفاصيل الخطأ وأعد المحاولة."
                )
            }
        }
    }

    private fun parseRepo(obj: JSONObject): GitHubRepo {
        val owner = obj.optJSONObject("owner")?.optString("login").orEmpty()
        return GitHubRepo(
            id = obj.optLong("id"),
            name = obj.optString("name"),
            fullName = obj.optString("full_name"),
            ownerLogin = owner,
            description = obj.optString("description").takeIf { it != "null" }.orEmpty(),
            privateRepo = obj.optBoolean("private", false),
            defaultBranch = obj.optString("default_branch").ifBlank { "main" },
            primaryLanguage = obj.optString("language").takeIf { it != "null" }.orEmpty(),
            updatedAtIso = obj.optString("updated_at"),
            htmlUrl = obj.optString("html_url"),
        )
    }
}
