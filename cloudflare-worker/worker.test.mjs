import test from "node:test";
import assert from "node:assert/strict";
import worker from "./worker.js";

test("GET /health returns ok and provider readiness flags", async () => {
  const req = new Request("https://proxy.example.workers.dev/health");
  const res = await worker.fetch(req, { GEMINI_API_KEY: "test-gemini-key" });
  assert.equal(res.status, 200);
  const body = await res.json();
  assert.equal(body.ok, true);
  assert.equal(body.providers.gemini, true);
  assert.equal(body.providers.deepseek_llm, false);
});

test("OPTIONS preflight returns 204 with CORS headers", async () => {
  const req = new Request("https://proxy.example.workers.dev/chat/completions", {
    method: "OPTIONS",
    headers: { Origin: "http://localhost" },
  });
  const res = await worker.fetch(req, {});
  assert.equal(res.status, 204);
  assert.equal(res.headers.get("Access-Control-Allow-Origin"), "http://localhost");
  assert.match(res.headers.get("Access-Control-Allow-Methods") || "", /POST/);
});

test("Blocks disallowed Origin header with 403", async () => {
  const req = new Request("https://proxy.example.workers.dev/health", {
    headers: { Origin: "https://evil.example.com" },
  });
  const res = await worker.fetch(req, {
    ALLOWED_ORIGINS: "smartcodestudio://oauth,http://localhost",
  });
  assert.equal(res.status, 403);
});

test("GET /auth/github/start redirects with repo and user:email scopes", async () => {
  const req = new Request("https://proxy.example.workers.dev/auth/github/start?state=xyz123");
  const res = await worker.fetch(req, { GITHUB_CLIENT_ID: "Iv1.testclient" });
  assert.equal(res.status, 302);
  const location = res.headers.get("Location");
  assert.ok(location.startsWith("https://github.com/login/oauth/authorize"));
  const parsed = new URL(location);
  assert.equal(parsed.searchParams.get("client_id"), "Iv1.testclient");
  assert.equal(parsed.searchParams.get("scope"), "repo user:email");
  assert.equal(parsed.searchParams.get("state"), "xyz123");
});

test("GET /auth/github/callback bridges back to Android deep link", async () => {
  const req = new Request("https://proxy.example.workers.dev/auth/github/callback?code=abc&state=xyz123");
  const res = await worker.fetch(req, {});
  assert.equal(res.status, 302);
  const location = res.headers.get("Location");
  assert.equal(location, "smartcodestudio://oauth/callback?code=abc&state=xyz123");
});

test("GET /models returns default models list when API keys are unset", async () => {
  const req = new Request("https://proxy.example.workers.dev/models");
  const res = await worker.fetch(req, {});
  assert.equal(res.status, 200);
  const body = await res.json();
  assert.ok(body.data.some((m) => m.id === "deepseek-v4-1-flash-1017-"));
  assert.ok(body.data.some((m) => m.id === "gemini-1.5-flash"));
});

test("POST /chat/completions returns 500 error cleanly when no API secret is set", async () => {
  const req = new Request("https://proxy.example.workers.dev/chat/completions", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({
      model: "gemini-1.5-flash",
      stream: true,
      messages: [{ role: "user", content: "hi" }],
    }),
  });
  const res = await worker.fetch(req, {});
  assert.equal(res.status, 500);
  const body = await res.json();
  assert.match(body.error, /GEMINI_API_KEY/);
});

test("POST /chat/completions routes Gemini model requests using GEMINI_API_KEY and preserves streaming", async () => {
  const originalFetch = globalThis.fetch;
  let capturedUrl = "";
  let capturedAuth = "";
  let capturedBody = null;

  globalThis.fetch = async (url, init) => {
    capturedUrl = String(url);
    capturedAuth = init?.headers?.Authorization || "";
    capturedBody = JSON.parse(init?.body || "{}");
    return new Response("data: {\"choices\":[{\"delta\":{\"content\":\"أهلاً\"}}]}\n\ndata: [DONE]\n\n", {
      status: 200,
      headers: { "Content-Type": "text/event-stream; charset=utf-8" },
    });
  };

  try {
    const req = new Request("https://proxy.example.workers.dev/chat/completions", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        model: "gemini-1.5-flash",
        stream: true,
        messages: [{ role: "user", content: "مرحبا" }],
      }),
    });
    const res = await worker.fetch(req, { GEMINI_API_KEY: "secret-gem-key" });
    assert.equal(res.status, 200);
    assert.equal(capturedUrl, "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions");
    assert.equal(capturedAuth, "Bearer secret-gem-key");
    assert.equal(capturedBody.model, "gemini-1.5-flash");
    assert.equal(capturedBody.stream, true);
    const text = await res.text();
    assert.match(text, /أهلاً/);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("POST /chat/completions preserves Gemini thought_signature across SSE tool_calls and follow-up turns", async () => {
  const originalFetch = globalThis.fetch;
  const capturedBodies = [];

  globalThis.fetch = async (_url, init) => {
    const parsed = JSON.parse(init?.body || "{}");
    capturedBodies.push(parsed);

    if (capturedBodies.length === 1) {
      const chunk1 = JSON.stringify({
        choices: [
          {
            index: 0,
            delta: {
              role: "assistant",
              tool_calls: [
                {
                  index: 0,
                  id: "call_gem_99",
                  type: "function",
                  function: { name: "list_files", arguments: "{}" },
                  extra_content: {
                    google: { thought_signature: "CiQ_REAL_GEMINI_SIG_XYZ==" },
                  },
                },
              ],
            },
          },
        ],
      });
      return new Response(`data: ${chunk1}\n\ndata: [DONE]\n\n`, {
        status: 200,
        headers: { "Content-Type": "text/event-stream; charset=utf-8" },
      });
    }

    return new Response(`data: ${JSON.stringify({ choices: [{ delta: { content: "تم فحص الملفات." } }] })}\n\ndata: [DONE]\n\n`, {
      status: 200,
      headers: { "Content-Type": "text/event-stream; charset=utf-8" },
    });
  };

  try {
    // Turn 1: Gemini returns a tool call with thought_signature
    const req1 = new Request("https://proxy.example.workers.dev/chat/completions", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        model: "gemini-2.5-flash",
        stream: true,
        messages: [{ role: "user", content: "اعرض الملفات" }],
      }),
    });
    const res1 = await worker.fetch(req1, { GEMINI_API_KEY: "secret-gem-key" });
    assert.equal(res1.status, 200);
    const sseText = await res1.text();
    const firstFrame = JSON.parse(sseText.split("\n")[0].replace(/^data:\s*/, ""));
    const emittedTc = firstFrame.choices[0].delta.tool_calls[0];
    assert.equal(emittedTc.extra_content.google.thought_signature, "CiQ_REAL_GEMINI_SIG_XYZ==");
    assert.ok(emittedTc.id.startsWith("gsig."));

    // Turn 2: Client sends back ONLY the wrapped ID (without extra_content)
    const req2 = new Request("https://proxy.example.workers.dev/chat/completions", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        model: "gemini-2.5-flash",
        stream: true,
        messages: [
          { role: "user", content: "اعرض الملفات" },
          {
            role: "assistant",
            content: "",
            tool_calls: [
              {
                id: emittedTc.id,
                type: "function",
                function: { name: "list_files", arguments: "{}" },
              },
            ],
          },
          {
            role: "tool",
            tool_call_id: emittedTc.id,
            name: "list_files",
            content: "{\"files\":[\"README.md\"]}",
          },
        ],
      }),
    });
    const res2 = await worker.fetch(req2, { GEMINI_API_KEY: "secret-gem-key" });
    assert.equal(res2.status, 200);

    const forwardedTurn2 = capturedBodies[1];
    assert.equal(forwardedTurn2.messages[1].tool_calls[0].id, "call_gem_99");
    assert.equal(
      forwardedTurn2.messages[1].tool_calls[0].extra_content.google.thought_signature,
      "CiQ_REAL_GEMINI_SIG_XYZ=="
    );
    assert.equal(forwardedTurn2.messages[2].tool_call_id, "call_gem_99");
  } finally {
    globalThis.fetch = originalFetch;
  }
});
