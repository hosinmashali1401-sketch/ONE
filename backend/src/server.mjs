import { createHash, randomUUID, timingSafeEqual } from "node:crypto";
import { readFile } from "node:fs/promises";
import { createServer as createHttpsServer } from "node:https";
import { pathToFileURL } from "node:url";

const MAX_BODY_BYTES = 256 * 1024;
const MAX_MESSAGES = 50;
const MAX_MESSAGE_CHARACTERS = 16_000;
const MAX_MODEL_CHARACTERS = 128;
const RATE_WINDOW_MS = 60_000;
const DEFAULT_RATE_LIMIT = 30;
const MAX_RATE_BUCKETS = 5_000;

export function createRequestHandler({
  env = process.env,
  fetchImpl = globalThis.fetch,
  now = Date.now,
  rateLimit = DEFAULT_RATE_LIMIT,
  maxBodyBytes = MAX_BODY_BYTES,
} = {}) {
  const buckets = new Map();

  return async function handleRequest(request, response) {
    const startedAt = now();
    let status = 500;
    let path = "/";
    try {
      path = new URL(request.url ?? "/", "https://one.invalid").pathname;
      if (request.method === "GET" && path === "/healthz") {
        status = 200;
        return writeJson(response, status, { ok: true });
      }
      if (request.method !== "POST" || path !== "/v1/chat/completions") {
        status = 404;
        return writeJson(response, status, { error: "Not found." });
      }
      if (!env.ONE_BACKEND_TOKEN) {
        status = 503;
        return writeJson(response, status, { error: "Backend authentication is not configured." });
      }
      if (!isAuthorized(request.headers?.authorization, env.ONE_BACKEND_TOKEN)) {
        status = 401;
        return writeJson(response, status, { error: "Unauthorized." });
      }

      const clientAddress = request.socket?.remoteAddress ?? "unknown";
      if (isRateLimited(buckets, clientAddress, now(), rateLimit)) {
        status = 429;
        return writeJson(response, status, { error: "Request rate limit exceeded." });
      }

      const input = validateRequest(await readJson(request, maxBodyBytes));
      const content = input.provider === "openai"
        ? await requestOpenAi(input, env, fetchImpl)
        : await requestGemini(input, env, fetchImpl);
      status = 200;
      return writeJson(response, status, {
        id: `one-${randomUUID()}`,
        object: "chat.completion",
        created: Math.floor(now() / 1000),
        model: input.model,
        choices: [{ index: 0, message: { role: "assistant", content }, finish_reason: "stop" }],
      });
    } catch (error) {
      status = error instanceof HttpError ? error.status : 502;
      const message = error instanceof HttpError ? error.message : "Provider request failed.";
      return writeJson(response, status, { error: message });
    } finally {
      request.log?.({ method: request.method, path, status, durationMs: Math.max(0, now() - startedAt) });
    }
  };
}

function writeJson(response, status, body) {
  response.writeHead(status, {
    "content-type": "application/json; charset=utf-8",
    "cache-control": "no-store",
    "x-content-type-options": "nosniff",
  });
  response.end(JSON.stringify(body));
}

function isAuthorized(header, expectedToken) {
  if (typeof header !== "string" || !header.startsWith("Bearer ")) return false;
  const suppliedToken = header.slice("Bearer ".length);
  const expectedHash = createHash("sha256").update(expectedToken).digest();
  const suppliedHash = createHash("sha256").update(suppliedToken).digest();
  return timingSafeEqual(suppliedHash, expectedHash);
}

function isRateLimited(buckets, address, currentTime, limit) {
  for (const [key, bucket] of buckets) {
    if (currentTime - bucket.startedAt >= RATE_WINDOW_MS) buckets.delete(key);
  }
  if (buckets.size >= MAX_RATE_BUCKETS && !buckets.has(address)) return true;

  let bucket = buckets.get(address);
  if (!bucket || currentTime - bucket.startedAt >= RATE_WINDOW_MS) {
    bucket = { startedAt: currentTime, count: 0 };
    buckets.set(address, bucket);
  }
  bucket.count += 1;
  return bucket.count > limit;
}

async function readJson(request, maxBodyBytes) {
  const contentType = request.headers?.["content-type"] ?? "";
  if (contentType.split(";", 1)[0].trim().toLowerCase() !== "application/json") {
    throw new HttpError(415, "Content-Type must be application/json.");
  }

  const chunks = [];
  let byteCount = 0;
  for await (const chunk of request) {
    byteCount += chunk.length;
    if (byteCount > maxBodyBytes) throw new HttpError(413, "Request body is too large.");
    chunks.push(chunk);
  }
  try {
    return JSON.parse(Buffer.concat(chunks).toString("utf8"));
  } catch {
    throw new HttpError(400, "Request body must be valid JSON.");
  }
}

function validateRequest(input) {
  if (!input || typeof input !== "object" || Array.isArray(input)) {
    throw new HttpError(400, "Request body must be an object.");
  }
  if (input.provider !== "openai" && input.provider !== "gemini") {
    throw new HttpError(400, "Provider must be openai or gemini.");
  }
  if (typeof input.model !== "string" ||
      input.model.length === 0 ||
      input.model.length > MAX_MODEL_CHARACTERS ||
      !/^[A-Za-z0-9._:-]+$/.test(input.model)) {
    throw new HttpError(400, "Model name is invalid.");
  }
  if (!Array.isArray(input.messages) ||
      input.messages.length === 0 ||
      input.messages.length > MAX_MESSAGES) {
    throw new HttpError(400, `Messages must contain between 1 and ${MAX_MESSAGES} entries.`);
  }
  const messages = input.messages.map((message) => {
    if (!message || (message.role !== "user" && message.role !== "assistant") ||
        typeof message.content !== "string" ||
        message.content.trim().length === 0 ||
        message.content.length > MAX_MESSAGE_CHARACTERS) {
      throw new HttpError(400, "Each message needs a supported role and non-empty text.");
    }
    return { role: message.role, content: message.content };
  });
  return { provider: input.provider, model: input.model, messages };
}

async function requestOpenAi(input, env, fetchImpl) {
  if (!env.OPENAI_API_KEY) throw new HttpError(503, "OpenAI is not configured on the backend.");
  const response = await callProvider(fetchImpl, "https://api.openai.com/v1/chat/completions", {
    method: "POST",
    headers: {
      authorization: `Bearer ${env.OPENAI_API_KEY}`,
      "content-type": "application/json",
    },
    body: JSON.stringify({ model: input.model, messages: input.messages }),
    signal: AbortSignal.timeout(45_000),
  });
  const payload = await parseProviderResponse(response);
  const content = payload.choices?.[0]?.message?.content;
  if (typeof content !== "string" || content.trim().length === 0) {
    throw new HttpError(502, "OpenAI returned no assistant text.");
  }
  return content.trim();
}

async function requestGemini(input, env, fetchImpl) {
  if (!env.GEMINI_API_KEY) throw new HttpError(503, "Gemini is not configured on the backend.");
  const endpoint = new URL(
    `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(input.model)}:generateContent`,
  );
  const response = await callProvider(fetchImpl, endpoint, {
    method: "POST",
    headers: {
      "x-goog-api-key": env.GEMINI_API_KEY,
      "content-type": "application/json",
    },
    body: JSON.stringify({
      contents: input.messages.map((message) => ({
        role: message.role === "assistant" ? "model" : "user",
        parts: [{ text: message.content }],
      })),
    }),
    signal: AbortSignal.timeout(45_000),
  });
  const payload = await parseProviderResponse(response);
  const content = payload.candidates?.[0]?.content?.parts
    ?.map((part) => part.text)
    .filter((text) => typeof text === "string")
    .join("")
    .trim();
  if (!content) throw new HttpError(502, "Gemini returned no assistant text.");
  return content;
}

async function callProvider(fetchImpl, endpoint, options) {
  try {
    const response = await fetchImpl(endpoint, options);
    if (!response.ok) {
      throw new HttpError(502, `Provider request failed with HTTP ${response.status}.`);
    }
    return response;
  } catch (error) {
    if (error instanceof HttpError) throw error;
    throw new HttpError(502, "Provider connection failed.");
  }
}

async function parseProviderResponse(response) {
  try {
    return await response.json();
  } catch {
    throw new HttpError(502, "Provider returned an invalid response.");
  }
}

function validateStartupConfiguration(env) {
  for (const name of ["ONE_BACKEND_TOKEN", "OPENAI_API_KEY", "GEMINI_API_KEY", "TLS_CERT_FILE", "TLS_KEY_FILE"]) {
    if (!env[name]) throw new Error(`${name} must be configured.`);
  }
  if (env.ONE_BACKEND_TOKEN.length < 32) {
    throw new Error("ONE_BACKEND_TOKEN must contain at least 32 characters.");
  }
}

class HttpError extends Error {
  constructor(status, message) {
    super(message);
    this.status = status;
  }
}

if (import.meta.url === pathToFileURL(process.argv[1]).href) {
  validateStartupConfiguration(process.env);
  const port = Number(process.env.PORT ?? 8443);
  if (!Number.isInteger(port) || port < 1 || port > 65_535) {
    throw new Error("PORT must be an integer from 1 to 65535.");
  }
  const [cert, key] = await Promise.all([
    readFile(process.env.TLS_CERT_FILE),
    readFile(process.env.TLS_KEY_FILE),
  ]);
  const handler = createRequestHandler();
  const server = createHttpsServer({ cert, key }, (request, response) => {
    request.log = (entry) => console.info(JSON.stringify(entry));
    void handler(request, response);
  });
  server.listen(port, process.env.HOST ?? "0.0.0.0", () => {
    console.info(JSON.stringify({ event: "listening", host: process.env.HOST ?? "0.0.0.0", port }));
  });
  for (const signal of ["SIGINT", "SIGTERM"]) {
    process.on(signal, () => server.close(() => process.exit(0)));
  }
}
