package com.example.data.ai

import com.example.model.GroundingSource
import com.example.model.TokenUsage
import com.example.model.UserPreferences
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.FunctionCallPart
import com.google.firebase.ai.type.TextPart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * Direct Native Google Gemini REST Client (`v1beta/models/{model}:streamGenerateContent?alt=sse`).
 * Connects directly from Android to Google Gemini API with zero proxy, preserves
 * `thoughtSignature` and raw `model` parts natively across multi-turn tool calls,
 * and automatically falls back from deprecated/404 model IDs to active models.
 */
class NativeGeminiDirectClient(
    private val httpClient: OkHttpClient,
    private val jsonParser: Json,
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private class ModelUnavailableException(message: String) : IllegalStateException(message)

    suspend fun streamSingleCompletion(
        apiKey: String,
        modelName: String,
        systemPrompt: String,
        userPrompt: String,
        responseMimeType: String? = null,
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val payload = buildJsonObject {
                put(
                    "systemInstruction",
                    buildJsonObject {
                        put("parts", buildJsonArray {
                            add(buildJsonObject { put("text", systemPrompt) })
                        })
                    }
                )
                put(
                    "contents",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("role", "user")
                                put("parts", buildJsonArray {
                                    add(buildJsonObject { put("text", userPrompt) })
                                })
                            }
                        )
                    }
                )
                put(
                    "generationConfig",
                    buildJsonObject {
                        if (!responseMimeType.isNullOrBlank()) {
                            put("responseMimeType", responseMimeType)
                        }
                        put("maxOutputTokens", 8192)
                    }
                )
            }

            val candidates = buildCandidateModels(modelName, apiKey)
            var lastUnavailableErr: ModelUnavailableException? = null

            for (cleanModel in candidates) {
                currentCoroutineContext().ensureActive()
                val url = "https://generativelanguage.googleapis.com/v1beta/models/$cleanModel:generateContent"
                val req = Request.Builder()
                    .url(url)
                    .header("x-goog-api-key", apiKey.trim())
                    .post(payload.toString().toRequestBody(jsonMediaType))
                    .build()

                val outcome = httpClient.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val formatted = formatGeminiError(resp.code, raw, jsonParser)
                        if (isModelUnavailableError(resp.code, raw)) {
                            lastUnavailableErr = ModelUnavailableException(formatted)
                            return@use null
                        }
                        return@withContext Result.failure(IllegalStateException(formatted))
                    }
                    val root = runCatching { jsonParser.parseToJsonElement(raw).jsonObject }.getOrNull()
                    val parts = root?.get("candidates")
                        ?.let { it as? JsonArray }
                        ?.firstOrNull()
                        ?.let { it as? JsonObject }
                        ?.get("content")
                        ?.let { it as? JsonObject }
                        ?.get("parts")
                        ?.let { it as? JsonArray }

                    val text = buildString {
                        parts?.forEach { elem ->
                            val part = elem as? JsonObject ?: return@forEach
                            val isThought = part["thought"]?.jsonPrimitive?.booleanOrNull == true
                            if (!isThought) {
                                append(part["text"]?.jsonPrimitive?.contentOrNull.orEmpty())
                            }
                        }
                    }
                    Result.success(text)
                }
                if (outcome != null) return@withContext outcome
            }

            Result.failure(
                lastUnavailableErr ?: IllegalStateException("لم يتم العثور على نموذج Gemini فعّال لمفتاح API الحالي.")
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun runAgentLoop(
        apiKey: String,
        modelName: String,
        systemPrompt: String,
        history: List<Content>,
        userPrompt: String,
        functionDeclarationsJson: JSONArray,
        enableGoogleSearch: Boolean,
        callbacks: AgentTurnCallbacks,
        executeToolBatch: suspend (List<FunctionCallPart>) -> List<AgentToolResult>,
    ): Result<Unit> {
        return try {
            val contents = buildInitialContents(history, userPrompt).toMutableList()

            val declarationsElement: JsonArray? = if (functionDeclarationsJson.length() > 0) {
                runCatching {
                    jsonParser.parseToJsonElement(functionDeclarationsJson.toString()) as? JsonArray
                }.getOrNull()
            } else {
                null
            }

            val toolsArray = buildJsonArray {
                if (declarationsElement != null && declarationsElement.isNotEmpty()) {
                    add(buildJsonObject { put("functionDeclarations", declarationsElement) })
                } else if (enableGoogleSearch) {
                    add(buildJsonObject { put("googleSearch", buildJsonObject {}) })
                }
            }

            var activeModel = normalizeGeminiModelId(modelName)
            var fallbackQueue: MutableList<String>? = null

            val maxLoops = 16
            for (loop in 0 until maxLoops) {
                currentCoroutineContext().ensureActive()

                val payload = buildJsonObject {
                    put(
                        "systemInstruction",
                        buildJsonObject {
                            put("parts", buildJsonArray {
                                add(buildJsonObject { put("text", systemPrompt) })
                            })
                        }
                    )
                    put("contents", JsonArray(contents))
                    put(
                        "generationConfig",
                        buildJsonObject { put("maxOutputTokens", 8192) }
                    )
                    if (toolsArray.isNotEmpty()) {
                        put("tools", toolsArray)
                    }
                }

                val collectedModelParts = mutableListOf<JsonObject>()
                val collectedFunctionCalls = mutableListOf<FunctionCallPart>()
                val collectedSources = linkedMapOf<String, GroundingSource>()
                var entryPointHtml: String? = null

                withContext(Dispatchers.IO) {
                    var currentAttemptModel = activeModel
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val url =
                            "https://generativelanguage.googleapis.com/v1beta/models/$currentAttemptModel:streamGenerateContent?alt=sse"
                        val req = Request.Builder()
                            .url(url)
                            .header("x-goog-api-key", apiKey.trim())
                            .post(payload.toString().toRequestBody(jsonMediaType))
                            .build()

                        var shouldRetryWithNextModel = false
                        var unavailableEx: ModelUnavailableException? = null

                        httpClient.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) {
                                val rawErr = resp.body?.string().orEmpty()
                                val formatted = formatGeminiError(resp.code, rawErr, jsonParser)
                                if (loop == 0 && isModelUnavailableError(resp.code, rawErr)) {
                                    unavailableEx = ModelUnavailableException(formatted)
                                    shouldRetryWithNextModel = true
                                    return@use
                                }
                                throw IllegalStateException(formatted)
                            }
                            val source = resp.body?.byteStream()
                                ?: throw IllegalStateException("Empty Gemini Native SSE stream")
                            BufferedReader(InputStreamReader(source)).use { reader ->
                                var line: String?
                                while (reader.readLine().also { line = it } != null) {
                                    currentCoroutineContext().ensureActive()
                                    val trimmed = line.orEmpty().trim()
                                    if (!trimmed.startsWith("data:")) continue
                                    val data = trimmed.removePrefix("data:").trim()
                                    if (data.isBlank() || data == "[DONE]") continue

                                    val chunkJson = runCatching {
                                        jsonParser.parseToJsonElement(data) as? JsonObject
                                    }.getOrNull() ?: continue

                                    processNativeChunk(
                                        chunkJson = chunkJson,
                                        collectedModelParts = collectedModelParts,
                                        collectedFunctionCalls = collectedFunctionCalls,
                                        collectedSources = collectedSources,
                                        onSearchHtml = { html -> entryPointHtml = html },
                                        callbacks = callbacks,
                                    )
                                }
                            }
                        }

                        if (!shouldRetryWithNextModel) {
                            activeModel = currentAttemptModel
                            break
                        }

                        val queue = fallbackQueue ?: buildCandidateModels(currentAttemptModel, apiKey)
                            .filterNot { it.equals(currentAttemptModel, ignoreCase = true) }
                            .toMutableList()
                            .also { fallbackQueue = it }

                        if (queue.isEmpty()) {
                            throw (unavailableEx ?: IllegalStateException("لا توجد نماذج Gemini متاحة لهذا المفتاح."))
                        }
                        currentAttemptModel = queue.removeAt(0)
                    }
                }

                if (collectedSources.isNotEmpty() || entryPointHtml != null) {
                    callbacks.onGroundingReceived(collectedSources.values.toList(), entryPointHtml)
                }

                if (collectedFunctionCalls.isEmpty()) break

                // Preserve exact model parts (including thought + thoughtSignature + functionCall) natively!
                contents.add(
                    buildJsonObject {
                        put("role", "model")
                        put("parts", JsonArray(collectedModelParts))
                    }
                )

                val toolResults = executeToolBatch(collectedFunctionCalls)
                val responseParts = buildJsonArray {
                    collectedFunctionCalls.forEachIndexed { idx, call ->
                        val resultPayload = toolResults.getOrNull(idx)?.payload
                            ?: JsonObject(emptyMap())
                        add(
                            buildJsonObject {
                                put(
                                    "functionResponse",
                                    buildJsonObject {
                                        put("name", call.name)
                                        put("response", resultPayload)
                                    }
                                )
                            }
                        )
                    }
                }

                contents.add(
                    buildJsonObject {
                        put("role", "user")
                        put("parts", responseParts)
                    }
                )
            }

            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun buildCandidateModels(requested: String, apiKey: String): List<String> {
        val ordered = linkedSetOf<String>()
        val normalized = normalizeGeminiModelId(requested)
        ordered.add(normalized)
        ordered.add(UserPreferences.GEMINI_FALLBACK_MODEL)
        ordered.add(UserPreferences.GEMINI_38_FLASH_MODEL)
        ordered.add(UserPreferences.GEMINI_PRIMARY_MODEL)
        discoverGenerateContentModels(apiKey).forEach { ordered.add(it) }
        return ordered.toList()
    }

    private fun discoverGenerateContentModels(apiKey: String): List<String> {
        val cleanKey = apiKey.trim()
        if (cleanKey.isBlank()) return emptyList()
        return runCatching {
            val req = Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models")
                .header("x-goog-api-key", cleanKey)
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val raw = resp.body?.string().orEmpty()
                val root = jsonParser.parseToJsonElement(raw) as? JsonObject ?: return@use emptyList()
                val models = root["models"] as? JsonArray ?: return@use emptyList()
                val found = mutableListOf<String>()
                for (elem in models) {
                    val obj = elem as? JsonObject ?: continue
                    val methods = (obj["supportedGenerationMethods"] as? JsonArray)
                        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                        .orEmpty()
                    if ("generateContent" !in methods) continue
                    val id = (obj["name"] as? JsonPrimitive)?.contentOrNull
                        ?.removePrefix("models/")
                        ?.trim()
                        .orEmpty()
                    if (id.startsWith("gemini-", ignoreCase = true) && !id.contains("embedding", ignoreCase = true)) {
                        found.add(id)
                    }
                }
                found.sortedByDescending {
                    when {
                        "flash-lite" in it -> 3
                        "flash" in it -> 2
                        "pro" in it -> 1
                        else -> 0
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    companion object {
        const val DEFAULT_DIRECT_GEMINI_MODEL = UserPreferences.GEMINI_FALLBACK_MODEL

        fun normalizeGeminiModelId(raw: String): String {
            val cleaned = raw.trim().removePrefix("models/")
            return when {
                cleaned.isBlank() -> DEFAULT_DIRECT_GEMINI_MODEL
                cleaned.equals("gemini-2.5-flash", ignoreCase = true) -> DEFAULT_DIRECT_GEMINI_MODEL
                else -> cleaned
            }
        }

        fun isModelUnavailableError(code: Int, rawBody: String): Boolean {
            if (code == 404) return true
            val lower = rawBody.lowercase()
            return "no longer available" in lower ||
                "is not found" in lower ||
                "not supported for generatecontent" in lower
        }

        fun buildInitialContents(history: List<Content>, userPrompt: String): JsonArray {
            return buildJsonArray {
                history.forEach { item ->
                    val role = if (item.role == "model") "model" else "user"
                    val joinedText = item.parts.mapNotNull { (it as? TextPart)?.text }
                        .joinToString("\n")
                        .trim()
                    if (joinedText.isNotBlank()) {
                        add(
                            buildJsonObject {
                                put("role", role)
                                put("parts", buildJsonArray {
                                    add(buildJsonObject { put("text", joinedText) })
                                })
                            }
                        )
                    }
                }
                add(
                    buildJsonObject {
                        put("role", "user")
                        put("parts", buildJsonArray {
                            add(buildJsonObject { put("text", userPrompt) })
                        })
                    }
                )
            }
        }

        internal fun processNativeChunk(
            chunkJson: JsonObject,
            collectedModelParts: MutableList<JsonObject>,
            collectedFunctionCalls: MutableList<FunctionCallPart>,
            collectedSources: MutableMap<String, GroundingSource>,
            onSearchHtml: (String) -> Unit,
            callbacks: AgentTurnCallbacks,
        ) {
            val candidate = chunkJson["candidates"]
                ?.let { it as? JsonArray }
                ?.firstOrNull() as? JsonObject

            val parts = candidate?.get("content")
                ?.let { it as? JsonObject }
                ?.get("parts") as? JsonArray

            parts?.forEach { elem ->
                val part = elem as? JsonObject ?: return@forEach
                // Preserve exact JsonObject (immutable) so thoughtSignature / thought / functionCall survive verbatim
                collectedModelParts.add(part)

                val isThought = (part["thought"] as? JsonPrimitive)?.booleanOrNull == true
                val text = (part["text"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                if (text.isNotEmpty()) {
                    if (isThought) {
                        callbacks.onThinkingDelta(text)
                    } else {
                        callbacks.onTextDelta(text)
                    }
                }

                val fnCall = part["functionCall"] as? JsonObject
                if (fnCall != null) {
                    val fnName = (fnCall["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    val parsedArgs = (fnCall["args"] as? JsonObject) ?: JsonObject(emptyMap())
                    if (fnName.isNotBlank()) {
                        collectedFunctionCalls.add(FunctionCallPart(fnName, parsedArgs))
                    }
                }
            }

            val gm = candidate?.get("groundingMetadata") as? JsonObject
            if (gm != null) {
                val rendered = (gm["searchEntryPoint"] as? JsonObject)
                    ?.get("renderedContent")
                    ?.let { (it as? JsonPrimitive)?.contentOrNull }
                if (!rendered.isNullOrBlank()) {
                    onSearchHtml(rendered)
                }
                val chunks = gm["groundingChunks"] as? JsonArray
                chunks?.forEach { chunkElem ->
                    val web = (chunkElem as? JsonObject)?.get("web") as? JsonObject ?: return@forEach
                    val uri = (web["uri"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    val title = (web["title"] as? JsonPrimitive)?.contentOrNull.orEmpty().ifBlank { uri }
                    if (uri.isNotBlank()) {
                        collectedSources[uri] = GroundingSource(title = title, uri = uri)
                    }
                }
            }

            val usage = chunkJson["usageMetadata"] as? JsonObject
            if (usage != null) {
                callbacks.onTokensUpdated(
                    TokenUsage(
                        promptTokens = (usage["promptTokenCount"] as? JsonPrimitive)?.intOrNull ?: 0,
                        outputTokens = (usage["candidatesTokenCount"] as? JsonPrimitive)?.intOrNull ?: 0,
                        thoughtTokens = (usage["thoughtsTokenCount"] as? JsonPrimitive)?.intOrNull ?: 0,
                    )
                )
            }
        }

        fun formatGeminiError(
            code: Int,
            rawBody: String,
            jsonParser: Json = Json { ignoreUnknownKeys = true },
        ): String {
            val apiMsg = runCatching {
                val root = jsonParser.parseToJsonElement(rawBody) as? JsonObject
                ((root?.get("error") as? JsonObject)?.get("message") as? JsonPrimitive)?.contentOrNull.orEmpty()
            }.getOrDefault("")
            return "Gemini Direct HTTP $code: ${apiMsg.ifBlank { rawBody.take(220) }}"
        }
    }
}
