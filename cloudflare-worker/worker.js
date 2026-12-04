/**
 * Cloudflare Worker Proxy for «استوديو الكود الذكي» (Smart Code Studio)
 * Ready to copy & paste directly into Cloudflare Dashboard (Workers & Pages -> Edit code).
 *
 * Includes full support for Google Gemini Tool Calling `thought_signature` preservation:
 * 1. Captures `extra_content.google.thought_signature` (or `thought_signature`) from both
 *    streaming SSE chunks and non-streaming JSON responses.
 * 2. Stores signatures in Edge Cache (`caches.default`), isolate memory, and an encoded
 *    `gsig.<origId>.<sig>` tool_call ID wrapper (so even clients that drop `extra_content`
 *    round-trip the signature reliably).
 * 3. Unwraps `tool_call.id` / `tool_call_id` and re-attaches `extra_content.google.thought_signature`
 *    on subsequent tool-result turns before forwarding to Google Gemini.
 *
 * Configure Secrets in Cloudflare Dashboard -> Settings -> Variables and Secrets:
 * - GEMINI_API_KEY       : Google AI Studio / Gemini API key (for gemini-* models)
 * - LLM_API_KEY          : DeepSeek / OpenAI-compatible API key (for deepseek-* models, optional)
 * - GITHUB_CLIENT_ID     : GitHub OAuth App Client ID (for 1-tap GitHub login)
 * - GITHUB_CLIENT_SECRET : GitHub OAuth App Client Secret
 */

const DEFAULT_ALLOWED_ORIGINS =
  "smartcodestudio://oauth,capacitor://localhost,http://localhost,https://localhost";
const DEFAULT_GEMINI_OPENAI_BASE =
  "https://generativelanguage.googleapis.com/v1beta/openai";
const DEFAULT_GEMINI_NATIVE_BASE =
  "https://generativelanguage.googleapis.com/v1beta";
const DEFAULT_LLM_BASE = "https://api.deepseek.com/v1";

const GSIG_PREFIX = "gsig.";
const MAX_WRAPPED_ID_LEN = 4096;
const THOUGHT_SIG_MEMORY = new Map();

export default {
  async fetch(request, env = {}, ctx) {
    const url = new URL(request.url);
    const path = normalizePath(url.pathname);
    const origin = request.headers.get("Origin") || "";
    const allowedOrigins = (env.ALLOWED_ORIGINS || DEFAULT_ALLOWED_ORIGINS)
      .split(",")
      .map((s) => s.trim())
      .filter(Boolean);

    const corsHeaders = buildCorsHeaders(origin, allowedOrigins);

    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: corsHeaders });
    }

    if (origin && !isOriginAllowed(origin, allowedOrigins)) {
      return jsonResponse({ error: "Origin not allowed", origin }, 403, corsHeaders);
    }

    try {
      // 1. Health check
      if ((path === "/" || path === "/health") && request.method === "GET") {
        return jsonResponse(
          {
            ok: true,
            service: "smart-code-studio-proxy",
            providers: {
              gemini: Boolean(env.GEMINI_API_KEY),
              deepseek_llm: Boolean(env.LLM_API_KEY),
              github_oauth: Boolean(env.GITHUB_CLIENT_ID && env.GITHUB_CLIENT_SECRET),
            },
          },
          200,
          corsHeaders
        );
      }

      // 2. GitHub OAuth Step A: Redirect to GitHub OAuth App authorize screen
      if (path === "/auth/github/start" && request.method === "GET") {
        const clientId = env.GITHUB_CLIENT_ID;
        if (!clientId) {
          return jsonResponse(
            { error: "GITHUB_CLIENT_ID secret not configured on Worker" },
            500,
            corsHeaders
          );
        }
        const state = url.searchParams.get("state") || crypto.randomUUID();
        const redirectUri =
          url.searchParams.get("redirect_uri") || `${url.origin}/auth/github/callback`;
        const ghAuthUrl = new URL("https://github.com/login/oauth/authorize");
        ghAuthUrl.searchParams.set("client_id", clientId);
        ghAuthUrl.searchParams.set("redirect_uri", redirectUri);
        ghAuthUrl.searchParams.set("scope", "repo user:email");
        ghAuthUrl.searchParams.set("state", state);

        return Response.redirect(ghAuthUrl.toString(), 302);
      }

      // 3. GitHub OAuth Step B: Callback bridge -> redirects back to Android/Capacitor deep link
      if (path === "/auth/github/callback" && request.method === "GET") {
        const code = url.searchParams.get("code") || "";
        const state = url.searchParams.get("state") || "";
        const error = url.searchParams.get("error") || "";
        const target = new URL(env.APP_REDIRECT_URI || "smartcodestudio://oauth/callback");
        if (code) target.searchParams.set("code", code);
        if (state) target.searchParams.set("state", state);
        if (error) target.searchParams.set("error", error);
        return Response.redirect(target.toString(), 302);
      }

      // 4. GitHub OAuth Step C: Exchange authorization code for access token & verify account
      if (path === "/auth/github/exchange" && request.method === "POST") {
        const body = await safeReadJson(request);
        const code = body?.code;
        if (!code || typeof code !== "string") {
          return jsonResponse({ error: "Missing OAuth authorization code" }, 400, corsHeaders);
        }

        const clientId = env.GITHUB_CLIENT_ID;
        const clientSecret = env.GITHUB_CLIENT_SECRET;
        if (!clientId || !clientSecret) {
          return jsonResponse(
            { error: "GitHub OAuth secrets are missing on Worker" },
            500,
            corsHeaders
          );
        }

        const tokenResp = await fetch("https://github.com/login/oauth/access_token", {
          method: "POST",
          headers: {
            Accept: "application/json",
            "Content-Type": "application/json",
            "User-Agent": "SmartCodeStudio-Worker/1.0",
          },
          body: JSON.stringify({
            client_id: clientId,
            client_secret: clientSecret,
            code,
          }),
        });

        const tokenData = await tokenResp.json();
        if (!tokenResp.ok || !tokenData.access_token) {
          return jsonResponse(
            {
              error:
                tokenData.error_description ||
                tokenData.error ||
                "Failed to exchange OAuth code",
            },
            401,
            corsHeaders
          );
        }

        const accessToken = tokenData.access_token;
        const userResp = await fetch("https://api.github.com/user", {
          headers: {
            Authorization: `Bearer ${accessToken}`,
            Accept: "application/vnd.github+json",
            "User-Agent": "SmartCodeStudio-Worker/1.0",
          },
        });

        if (!userResp.ok) {
          return jsonResponse(
            { error: "Failed to verify GitHub user account" },
            401,
            corsHeaders
          );
        }

        const ghUser = await userResp.json();
        let primaryEmail = ghUser.email || "";

        if (!primaryEmail) {
          const emailsResp = await fetch("https://api.github.com/user/emails", {
            headers: {
              Authorization: `Bearer ${accessToken}`,
              Accept: "application/vnd.github+json",
              "User-Agent": "SmartCodeStudio-Worker/1.0",
            },
          });
          if (emailsResp.ok) {
            const emails = await emailsResp.json();
            const primary = Array.isArray(emails)
              ? emails.find((e) => e.primary) || emails[0]
              : null;
            primaryEmail = primary?.email || "";
          }
        }

        return jsonResponse(
          {
            access_token: accessToken,
            token_type: tokenData.token_type || "bearer",
            scope: tokenData.scope || "repo user:email",
            user: {
              id: ghUser.id,
              login: ghUser.login,
              name: ghUser.name || ghUser.login,
              avatar_url: ghUser.avatar_url,
              email: primaryEmail,
            },
          },
          200,
          corsHeaders
        );
      }

      // 5. Fetch available models (/models or /v1/models) from Gemini and/or DeepSeek
      if ((path === "/models" || path === "/v1/models") && request.method === "GET") {
        return handleModelsRequest(env, corsHeaders);
      }

      // 6. OpenAI-compatible Chat Completions with SSE streaming & Gemini thought_signature handling
      if (
        (path === "/chat/completions" || path === "/v1/chat/completions") &&
        request.method === "POST"
      ) {
        return handleChatCompletions(request, env, ctx, corsHeaders);
      }

      // 7. Native Google Gemini REST pass-through (/gemini/models/<model>:streamGenerateContent or :generateContent)
      if (path.startsWith("/gemini/") && request.method === "POST") {
        return handleNativeGeminiProxy(request, url, path, env, corsHeaders);
      }

      return jsonResponse({ error: "Not found", path }, 404, corsHeaders);
    } catch (err) {
      return jsonResponse(
        { error: err?.message || "Internal proxy error" },
        500,
        corsHeaders
      );
    }
  },
};

async function handleModelsRequest(env, corsHeaders) {
  const models = [];

  if (env.LLM_API_KEY) {
    const llmBase = (env.LLM_BASE_URL || DEFAULT_LLM_BASE).replace(/\/$/, "");
    try {
      const resp = await fetch(`${llmBase}/models`, {
        headers: {
          Authorization: `Bearer ${env.LLM_API_KEY}`,
          Accept: "application/json",
        },
      });
      if (resp.ok) {
        const json = await resp.json();
        if (Array.isArray(json?.data)) {
          models.push(...json.data);
        }
      }
    } catch {
      // Keep collecting from other providers
    }
  }

  if (env.GEMINI_API_KEY) {
    const geminiBase = (env.GEMINI_BASE_URL || DEFAULT_GEMINI_OPENAI_BASE).replace(/\/$/, "");
    try {
      const resp = await fetch(`${geminiBase}/models`, {
        headers: {
          Authorization: `Bearer ${env.GEMINI_API_KEY}`,
          Accept: "application/json",
        },
      });
      if (resp.ok) {
        const json = await resp.json();
        if (Array.isArray(json?.data)) {
          for (const m of json.data) {
            const cleanId = String(m?.id || "").replace(/^models\//, "");
            if (cleanId && !models.some((x) => x.id === cleanId)) {
              models.push({ ...m, id: cleanId, owned_by: m?.owned_by || "google-gemini" });
            }
          }
        }
      }
    } catch {
      // Fallback below if upstream fetch fails
    }
  }

  if (models.length === 0) {
    return jsonResponse(
      {
        data: [
          { id: "deepseek-v4-1-flash-1017-", owned_by: "deepseek" },
          { id: "gemini-2.5-flash", owned_by: "google-gemini" },
          { id: "gemini-1.5-flash", owned_by: "google-gemini" },
          { id: "gemini-4-hydrogen", owned_by: "firebase-ai-logic" },
        ],
        source: env.LLM_API_KEY || env.GEMINI_API_KEY ? "fallback_default" : "no_api_key_configured",
      },
      200,
      corsHeaders
    );
  }

  return jsonResponse({ object: "list", data: models }, 200, corsHeaders);
}

async function handleChatCompletions(request, env, ctx, corsHeaders) {
  const payload = await safeReadJson(request);
  if (!payload || typeof payload !== "object") {
    return jsonResponse({ error: "Invalid JSON request body" }, 400, corsHeaders);
  }

  const requestedModel = String(payload.model || "gemini-2.5-flash").trim();
  const isGeminiModel = requestedModel.toLowerCase().startsWith("gemini-");
  const hasGeminiKey = Boolean(env.GEMINI_API_KEY);
  const hasLlmKey = Boolean(env.LLM_API_KEY);

  let targetUrl;
  let apiKey;
  let effectiveModel = requestedModel;
  let targetingGemini = false;

  if (isGeminiModel) {
    if (!hasGeminiKey) {
      return jsonResponse(
        {
          error:
            "GEMINI_API_KEY secret is not configured on Cloudflare Worker. Add it under Settings -> Variables and Secrets.",
        },
        500,
        corsHeaders
      );
    }
    const geminiBase = (env.GEMINI_BASE_URL || DEFAULT_GEMINI_OPENAI_BASE).replace(/\/$/, "");
    targetUrl = `${geminiBase}/chat/completions`;
    apiKey = env.GEMINI_API_KEY;
    targetingGemini = true;
  } else if (hasLlmKey) {
    const llmBase = (env.LLM_BASE_URL || DEFAULT_LLM_BASE).replace(/\/$/, "");
    targetUrl = `${llmBase}/chat/completions`;
    apiKey = env.LLM_API_KEY;
  } else if (hasGeminiKey) {
    const geminiBase = (env.GEMINI_BASE_URL || DEFAULT_GEMINI_OPENAI_BASE).replace(/\/$/, "");
    targetUrl = `${geminiBase}/chat/completions`;
    apiKey = env.GEMINI_API_KEY;
    effectiveModel = env.DEFAULT_GEMINI_MODEL || "gemini-2.5-flash";
    targetingGemini = true;
  } else {
    return jsonResponse(
      {
        error:
          "Neither LLM_API_KEY nor GEMINI_API_KEY is configured on Cloudflare Worker. Add at least one secret in Cloudflare Settings.",
      },
      500,
      corsHeaders
    );
  }

  // Re-attach thought_signature & unwrap tool_call IDs in outgoing history before calling Gemini
  const preparedMessages = await prepareOutgoingMessages(payload.messages, targetingGemini);
  const forwardPayload = {
    ...payload,
    model: effectiveModel,
    messages: preparedMessages,
  };

  const upstream = await fetch(targetUrl, {
    method: "POST",
    headers: {
      Authorization: `Bearer ${apiKey}`,
      "Content-Type": "application/json",
    },
    body: JSON.stringify(forwardPayload),
  });

  const isStreaming = Boolean(forwardPayload.stream);
  const upstreamContentType = upstream.headers.get("Content-Type") || "";

  // If upstream errored or isn't Gemini, or not streaming/JSON, handle cleanly
  if (!targetingGemini || !upstream.ok) {
    return new Response(upstream.body, {
      status: upstream.status,
      headers: {
        ...corsHeaders,
        "Content-Type":
          upstreamContentType ||
          (isStreaming ? "text/event-stream; charset=utf-8" : "application/json; charset=utf-8"),
        ...(isStreaming ? { "Cache-Control": "no-cache" } : {}),
      },
    });
  }

  // Non-streaming Gemini JSON response: capture & preserve thought_signature
  if (!isStreaming || upstreamContentType.includes("application/json")) {
    const rawText = await upstream.text();
    try {
      const json = JSON.parse(rawText);
      const mutated = await transformGeminiCompletionChunk(json, new Map(), ctx);
      return jsonResponse(mutated, upstream.status, corsHeaders);
    } catch {
      return new Response(rawText, {
        status: upstream.status,
        headers: {
          ...corsHeaders,
          "Content-Type": upstreamContentType || "application/json; charset=utf-8",
        },
      });
    }
  }

  // Streaming SSE response from Gemini: transform each `data: {...}` frame on the fly
  const transformedBody = createGeminiSseTransformStream(upstream.body, ctx);
  return new Response(transformedBody, {
    status: upstream.status,
    headers: {
      ...corsHeaders,
      "Content-Type": upstreamContentType || "text/event-stream; charset=utf-8",
      "Cache-Control": "no-cache",
      Connection: "keep-alive",
    },
  });
}

function createGeminiSseTransformStream(upstreamBody, ctx) {
  if (!upstreamBody) return null;
  const decoder = new TextDecoder("utf-8");
  const encoder = new TextEncoder();
  const streamToolState = new Map();
  let lineBuffer = "";

  return new ReadableStream({
    async start(controller) {
      const reader = upstreamBody.getReader();
      try {
        while (true) {
          const { done, value } = await reader.read();
          if (done) {
            lineBuffer += decoder.decode();
            if (lineBuffer.length > 0) {
              const out = await processSseLine(lineBuffer, streamToolState, ctx);
              controller.enqueue(encoder.encode(out));
            }
            break;
          }
          lineBuffer += decoder.decode(value, { stream: true });
          const lines = lineBuffer.split(/\r?\n/);
          lineBuffer = lines.pop() ?? "";
          for (const line of lines) {
            const out = await processSseLine(line, streamToolState, ctx);
            controller.enqueue(encoder.encode(out + "\n"));
          }
        }
        controller.close();
      } catch (err) {
        controller.error(err);
      }
    },
  });
}

async function processSseLine(line, streamToolState, ctx) {
  const trimmed = line.trim();
  if (!trimmed.startsWith("data:")) return line;
  const data = trimmed.slice(5).trim();
  if (!data || data === "[DONE]") return line;

  try {
    const obj = JSON.parse(data);
    const transformed = await transformGeminiCompletionChunk(obj, streamToolState, ctx);
    return `data: ${JSON.stringify(transformed)}`;
  } catch {
    return line;
  }
}

async function transformGeminiCompletionChunk(chunkObj, streamToolState, ctx) {
  const choices = chunkObj?.choices;
  if (!Array.isArray(choices)) return chunkObj;

  for (const choice of choices) {
    const container = choice?.delta || choice?.message;
    if (!container) continue;

    const containerSig = extractThoughtSignature(container);
    const toolCalls = container.tool_calls;
    if (!Array.isArray(toolCalls)) continue;

    for (let i = 0; i < toolCalls.length; i++) {
      const tc = toolCalls[i];
      if (!tc || typeof tc !== "object") continue;

      const idx = typeof tc.index === "number" ? tc.index : i;
      const state = streamToolState.get(idx) || { origId: "", sig: "" };

      const rawId = typeof tc.id === "string" ? tc.id.trim() : "";
      if (rawId && !rawId.startsWith(GSIG_PREFIX)) {
        state.origId = rawId;
      }

      const foundSig = extractThoughtSignature(tc) || containerSig;
      if (foundSig) {
        state.sig = foundSig;
      }
      streamToolState.set(idx, state);

      if (state.sig) {
        const stableId = state.origId || `call_${idx}_${shortHash(state.sig)}`;
        state.origId = stableId;

        // 1. Preserve standard Gemini OpenAI extra_content.google.thought_signature
        const prevExtra = tc.extra_content && typeof tc.extra_content === "object" ? tc.extra_content : {};
        const prevGoogle = prevExtra.google && typeof prevExtra.google === "object" ? prevExtra.google : {};
        tc.extra_content = {
          ...prevExtra,
          google: {
            ...prevGoogle,
            thought_signature: state.sig,
          },
        };

        // 2. Store in isolate memory + Edge Cache as fallback
        persistThoughtSignature(stableId, state.sig, ctx);

        // 3. Encode into tool_call.id so clients that only keep `id` carry it seamlessly
        const wrapped = encodeWrappedToolId(stableId, state.sig);
        if (wrapped.length <= MAX_WRAPPED_ID_LEN) {
          tc.id = wrapped;
        } else if (!tc.id) {
          tc.id = stableId;
        }
      }
    }
  }
  return chunkObj;
}

async function prepareOutgoingMessages(messages, targetingGemini) {
  if (!Array.isArray(messages)) return messages;

  const out = [];
  for (const rawMsg of messages) {
    if (!rawMsg || typeof rawMsg !== "object") {
      out.push(rawMsg);
      continue;
    }

    const msg = { ...rawMsg };

    // Unwrap wrapped tool_call_id on `tool` role responses
    if (msg.role === "tool" && typeof msg.tool_call_id === "string") {
      const decoded = decodeWrappedToolId(msg.tool_call_id);
      if (decoded) {
        msg.tool_call_id = decoded.origId;
      }
    }

    // Ensure every assistant tool_call carries its original ID + thought_signature when targeting Gemini
    if (msg.role === "assistant" && Array.isArray(msg.tool_calls)) {
      const nextCalls = [];
      for (const rawTc of msg.tool_calls) {
        if (!rawTc || typeof rawTc !== "object") {
          nextCalls.push(rawTc);
          continue;
        }
        const tc = { ...rawTc };
        let sig = extractThoughtSignature(tc);

        if (typeof tc.id === "string" && tc.id.startsWith(GSIG_PREFIX)) {
          const decoded = decodeWrappedToolId(tc.id);
          if (decoded) {
            tc.id = decoded.origId;
            if (!sig) sig = decoded.sig;
          }
        }

        if (!sig && typeof tc.id === "string" && tc.id) {
          sig = await lookupThoughtSignature(tc.id);
        }

        if (targetingGemini) {
          const finalSig = sig || "skip_thought_signature_validator";
          const prevExtra = tc.extra_content && typeof tc.extra_content === "object" ? tc.extra_content : {};
          const prevGoogle = prevExtra.google && typeof prevExtra.google === "object" ? prevExtra.google : {};
          tc.extra_content = {
            ...prevExtra,
            google: {
              ...prevGoogle,
              thought_signature: finalSig,
            },
          };
        }

        nextCalls.push(tc);
      }
      msg.tool_calls = nextCalls;
    }

    out.push(msg);
  }

  return out;
}

function extractThoughtSignature(obj) {
  if (!obj || typeof obj !== "object") return "";
  const candidates = [
    obj?.extra_content?.google?.thought_signature,
    obj?.extra_content?.google?.thoughtSignature,
    obj?.extra_content?.thought_signature,
    obj?.extra_content?.thoughtSignature,
    obj?.thought_signature,
    obj?.thoughtSignature,
  ];
  for (const val of candidates) {
    if (typeof val === "string" && val.trim()) {
      return val.trim();
    }
  }
  return "";
}

function encodeWrappedToolId(origId, sig) {
  return `${GSIG_PREFIX}${toBase64Url(origId)}.${toBase64Url(sig)}`;
}

function decodeWrappedToolId(wrappedId) {
  if (typeof wrappedId !== "string" || !wrappedId.startsWith(GSIG_PREFIX)) return null;
  const rest = wrappedId.slice(GSIG_PREFIX.length);
  const dotIdx = rest.indexOf(".");
  if (dotIdx <= 0) return null;
  const origPart = rest.slice(0, dotIdx);
  const sigPart = rest.slice(dotIdx + 1);
  if (!sigPart) return null;
  const origId = fromBase64Url(origPart);
  const sig = fromBase64Url(sigPart);
  if (!origId || !sig) return null;
  return { origId, sig };
}

function toBase64Url(str) {
  const bytes = new TextEncoder().encode(str);
  let binary = "";
  for (let i = 0; i < bytes.length; i++) {
    binary += String.fromCharCode(bytes[i]);
  }
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

function fromBase64Url(b64u) {
  try {
    let b64 = b64u.replace(/-/g, "+").replace(/_/g, "/");
    while (b64.length % 4 !== 0) b64 += "=";
    const binary = atob(b64);
    const bytes = new Uint8Array(binary.length);
    for (let i = 0; i < binary.length; i++) {
      bytes[i] = binary.charCodeAt(i);
    }
    return new TextDecoder().decode(bytes);
  } catch {
    return "";
  }
}

function shortHash(str) {
  let h = 2166136261;
  for (let i = 0; i < str.length; i++) {
    h ^= str.charCodeAt(i);
    h = Math.imul(h, 16777619);
  }
  return (h >>> 0).toString(16);
}

function persistThoughtSignature(toolCallId, sig, ctx) {
  if (!toolCallId || !sig) return;
  if (THOUGHT_SIG_MEMORY.size > 500) {
    const firstKey = THOUGHT_SIG_MEMORY.keys().next().value;
    if (firstKey) THOUGHT_SIG_MEMORY.delete(firstKey);
  }
  THOUGHT_SIG_MEMORY.set(toolCallId, sig);

  try {
    if (typeof caches !== "undefined" && caches.default) {
      const cacheKey = new Request(`https://thought-sig-cache.internal/${encodeURIComponent(toolCallId)}`);
      const cacheResp = new Response(JSON.stringify({ sig }), {
        headers: {
          "Content-Type": "application/json",
          "Cache-Control": "public, max-age=3600",
        },
      });
      const putPromise = caches.default.put(cacheKey, cacheResp).catch(() => {});
      if (ctx && typeof ctx.waitUntil === "function") {
        ctx.waitUntil(putPromise);
      }
    }
  } catch {
    // Ignore if Cache API is unavailable in local test runner
  }
}

async function lookupThoughtSignature(toolCallId) {
  if (!toolCallId) return "";
  const mem = THOUGHT_SIG_MEMORY.get(toolCallId);
  if (mem) return mem;

  try {
    if (typeof caches !== "undefined" && caches.default) {
      const cacheKey = new Request(`https://thought-sig-cache.internal/${encodeURIComponent(toolCallId)}`);
      const hit = await caches.default.match(cacheKey);
      if (hit) {
        const parsed = await hit.json();
        if (typeof parsed?.sig === "string" && parsed.sig) {
          THOUGHT_SIG_MEMORY.set(toolCallId, parsed.sig);
          return parsed.sig;
        }
      }
    }
  } catch {
    // Ignore if Cache API is unavailable
  }
  return "";
}

async function handleNativeGeminiProxy(request, url, path, env, corsHeaders) {
  const apiKey = env.GEMINI_API_KEY;
  if (!apiKey) {
    return jsonResponse(
      { error: "GEMINI_API_KEY secret is not configured on Worker" },
      500,
      corsHeaders
    );
  }

  const nativeBase = (env.GEMINI_NATIVE_BASE_URL || DEFAULT_GEMINI_NATIVE_BASE).replace(/\/$/, "");
  const suffix = path.replace(/^\/gemini/, "");
  const target = new URL(`${nativeBase}${suffix}`);
  url.searchParams.forEach((value, key) => {
    if (key.toLowerCase() !== "key") {
      target.searchParams.set(key, value);
    }
  });

  const bodyText = await request.text();
  const upstream = await fetch(target.toString(), {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "x-goog-api-key": apiKey,
    },
    body: bodyText,
  });

  const isSse = target.searchParams.get("alt") === "sse" || suffix.includes("streamGenerateContent");
  return new Response(upstream.body, {
    status: upstream.status,
    headers: {
      ...corsHeaders,
      "Content-Type":
        upstream.headers.get("Content-Type") ||
        (isSse ? "text/event-stream; charset=utf-8" : "application/json; charset=utf-8"),
      ...(isSse ? { "Cache-Control": "no-cache" } : {}),
    },
  });
}

async function safeReadJson(request) {
  try {
    return await request.json();
  } catch {
    return null;
  }
}

function normalizePath(pathname) {
  if (!pathname || pathname === "/") return "/";
  return pathname.replace(/\/+$/, "") || "/";
}

function isOriginAllowed(origin, allowedList) {
  return allowedList.some((allowed) => origin === allowed || origin.startsWith(allowed));
}

function buildCorsHeaders(origin, allowedList) {
  const allowOrigin =
    origin && isOriginAllowed(origin, allowedList) ? origin : allowedList[0] || "";
  return {
    "Access-Control-Allow-Origin": allowOrigin,
    "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
    "Access-Control-Allow-Headers": "Content-Type, Authorization, x-goog-api-key",
    Vary: "Origin",
  };
}

function jsonResponse(obj, status, extraHeaders = {}) {
  return new Response(JSON.stringify(obj), {
    status,
    headers: {
      ...extraHeaders,
      "Content-Type": "application/json; charset=utf-8",
    },
  });
}
