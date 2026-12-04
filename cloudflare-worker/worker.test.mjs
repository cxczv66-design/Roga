import test from "node:test";
import assert from "node:assert/strict";
import worker from "./worker.js";

test("GET /health returns ok", async () => {
  const req = new Request("https://proxy.example.workers.dev/health");
  const res = await worker.fetch(req, {});
  assert.equal(res.status, 200);
  const body = await res.json();
  assert.equal(body.ok, true);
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

test("GET /models returns default models list when LLM_API_KEY is unset", async () => {
  const req = new Request("https://proxy.example.workers.dev/models");
  const res = await worker.fetch(req, {});
  assert.equal(res.status, 200);
  const body = await res.json();
  assert.ok(body.data.some((m) => m.id === "deepseek-v4-1-flash-1017-"));
});
