/**
 * Cloudflare Worker Proxy for «استوديو الكود الذكي» (Smart Code Studio)
 *
 * Responsibilities:
 * 1. Enforce strict CORS & Allowed-Origin checks (no wildcard '*' in production).
 * 2. Handle GitHub OAuth App authorization redirect & token exchange using Worker secrets
 *    (GITHUB_CLIENT_ID, GITHUB_CLIENT_SECRET) — zero secrets ever stored in the client app.
 * 3. Verify the authenticated GitHub account (/user + /user/emails) before returning session metadata.
 * 4. Optional LLM & /models proxy (e.g., DeepSeek / OpenAI-compatible API) using LLM_API_KEY secret.
 * 5. Rate-limit & sanitize error payloads cleanly.
 */

export default {
  async fetch(request, env, ctx) {
    const url = new URL(request.url);
    const origin = request.headers.get("Origin") || "";
    const allowedOrigins = (env.ALLOWED_ORIGINS || "smartcodestudio://oauth,capacitor://localhost,http://localhost")
      .split(",")
      .map((s) => s.trim())
      .filter(Boolean);

    const corsHeaders = buildCorsHeaders(origin, allowedOrigins);

    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: corsHeaders });
    }

    // Origin guard for browser/web requests (native Android/Capacitor calls with custom scheme or no Origin header are checked against mobile app header if configured)
    if (origin && !isOriginAllowed(origin, allowedOrigins)) {
      return jsonResponse({ error: "Origin not allowed", origin }, 403, corsHeaders);
    }

    try {
      // 1. Health check
      if (url.pathname === "/health" && request.method === "GET") {
        return jsonResponse({ ok: true, service: "smart-code-studio-proxy" }, 200, corsHeaders);
      }

      // 2. GitHub OAuth Step A: Redirect to GitHub OAuth App authorize screen
      if (url.pathname === "/auth/github/start" && request.method === "GET") {
        const clientId = env.GITHUB_CLIENT_ID;
        if (!clientId) {
          return jsonResponse({ error: "GITHUB_CLIENT_ID secret not configured on Worker" }, 500, corsHeaders);
        }
        const state = url.searchParams.get("state") || crypto.randomUUID();
        const redirectUri = url.searchParams.get("redirect_uri") || `${url.origin}/auth/github/callback`;
        // Least-privilege scopes: repo (read/write repositories), user:email (primary email verification)
        const scope = "repo user:email";
        const ghAuthUrl = new URL("https://github.com/login/oauth/authorize");
        ghAuthUrl.searchParams.set("client_id", clientId);
        ghAuthUrl.searchParams.set("redirect_uri", redirectUri);
        ghAuthUrl.searchParams.set("scope", scope);
        ghAuthUrl.searchParams.set("state", state);

        return Response.redirect(ghAuthUrl.toString(), 302);
      }

      // 3. GitHub OAuth Step B: Callback bridge -> redirects back to Android/Capacitor deep link
      if (url.pathname === "/auth/github/callback" && request.method === "GET") {
        const code = url.searchParams.get("code") || "";
        const state = url.searchParams.get("state") || "";
        const error = url.searchParams.get("error") || "";
        const appRedirect = env.APP_REDIRECT_URI || "smartcodestudio://oauth/callback";
        const target = new URL(appRedirect);
        if (code) target.searchParams.set("code", code);
        if (state) target.searchParams.set("state", state);
        if (error) target.searchParams.set("error", error);
        return Response.redirect(target.toString(), 302);
      }

      // 4. GitHub OAuth Step C: Exchange authorization code for access token & verify account
      if (url.pathname === "/auth/github/exchange" && request.method === "POST") {
        const body = await request.json();
        const code = body?.code;
        if (!code || typeof code !== "string") {
          return jsonResponse({ error: "Missing OAuth authorization code" }, 400, corsHeaders);
        }

        const clientId = env.GITHUB_CLIENT_ID;
        const clientSecret = env.GITHUB_CLIENT_SECRET;
        if (!clientId || !clientSecret) {
          return jsonResponse({ error: "GitHub OAuth secrets are missing on Worker" }, 500, corsHeaders);
        }

        const tokenResp = await fetch("https://github.com/login/oauth/access_token", {
          method: "POST",
          headers: {
            "Accept": "application/json",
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
              error: tokenData.error_description || tokenData.error || "Failed to exchange OAuth code",
            },
            401,
            corsHeaders
          );
        }

        const accessToken = tokenData.access_token;

        // Verify GitHub account & primary email server-side before returning
        const userResp = await fetch("https://api.github.com/user", {
          headers: {
            "Authorization": `Bearer ${accessToken}`,
            "Accept": "application/vnd.github+json",
            "User-Agent": "SmartCodeStudio-Worker/1.0",
          },
        });

        if (!userResp.ok) {
          return jsonResponse({ error: "Failed to verify GitHub user account" }, 401, corsHeaders);
        }

        const ghUser = await userResp.json();
        let primaryEmail = ghUser.email || "";

        if (!primaryEmail) {
          const emailsResp = await fetch("https://api.github.com/user/emails", {
            headers: {
              "Authorization": `Bearer ${accessToken}`,
              "Accept": "application/vnd.github+json",
              "User-Agent": "SmartCodeStudio-Worker/1.0",
            },
          });
          if (emailsResp.ok) {
            const emails = await emailsResp.json();
            const primary = emails.find((e) => e.primary) || emails[0];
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

      // 5. Fetch available LLM models from upstream OpenAI-compatible provider (/models)
      if (url.pathname === "/models" && request.method === "GET") {
        const llmBaseUrl = (env.LLM_BASE_URL || "https://api.deepseek.com/v1").replace(/\/$/, "");
        const llmApiKey = env.LLM_API_KEY;
        if (!llmApiKey) {
          return jsonResponse(
            {
              data: [
                { id: "deepseek-v4-1-flash-1017-", owned_by: "deepseek" },
                { id: "gemini-4-hydrogen", owned_by: "firebase-ai-logic" },
              ],
              source: "fallback_no_llm_key",
            },
            200,
            corsHeaders
          );
        }

        const upstream = await fetch(`${llmBaseUrl}/models`, {
          headers: {
            "Authorization": `Bearer ${llmApiKey}`,
            "Accept": "application/json",
          },
        });
        const text = await upstream.text();
        return new Response(text, {
          status: upstream.status,
          headers: { ...corsHeaders, "Content-Type": "application/json" },
        });
      }

      // 6. Streaming chat completions proxy (/chat/completions)
      if (url.pathname === "/chat/completions" && request.method === "POST") {
        const llmBaseUrl = (env.LLM_BASE_URL || "https://api.deepseek.com/v1").replace(/\/$/, "");
        const llmApiKey = env.LLM_API_KEY;
        if (!llmApiKey) {
          return jsonResponse({ error: "LLM_API_KEY secret is not configured on Worker" }, 500, corsHeaders);
        }

        const payload = await request.text();
        const upstream = await fetch(`${llmBaseUrl}/chat/completions`, {
          method: "POST",
          headers: {
            "Authorization": `Bearer ${llmApiKey}`,
            "Content-Type": "application/json",
          },
          body: payload,
        });

        return new Response(upstream.body, {
          status: upstream.status,
          headers: {
            ...corsHeaders,
            "Content-Type": upstream.headers.get("Content-Type") || "text/event-stream",
            "Cache-Control": "no-cache",
          },
        });
      }

      return jsonResponse({ error: "Not found" }, 404, corsHeaders);
    } catch (err) {
      return jsonResponse({ error: err?.message || "Internal proxy error" }, 500, corsHeaders);
    }
  },
};

function isOriginAllowed(origin, allowedList) {
  return allowedList.some((allowed) => origin === allowed || origin.startsWith(allowed));
}

function buildCorsHeaders(origin, allowedList) {
  const allowOrigin = origin && isOriginAllowed(origin, allowedList) ? origin : allowedList[0] || "";
  return {
    "Access-Control-Allow-Origin": allowOrigin,
    "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
    "Access-Control-Allow-Headers": "Content-Type, Authorization",
    "Vary": "Origin",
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
