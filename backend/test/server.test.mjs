import assert from "node:assert/strict";
import { Readable } from "node:stream";
import test from "node:test";
import { createRequestHandler } from "../src/server.mjs";

const TOKEN = "0123456789abcdef0123456789abcdef";
const OPENAI_KEY = "server-side-openai-key";
const GEMINI_KEY = "server-side-gemini-key";

function makeRequest(body, {
  method = "POST",
  url = "/v1/chat/completions",
  authorization = `Bearer ${TOKEN}`,
  contentType = "application/json",
  address = "127.0.0.1",
} = {}) {
  const request = Readable.from([Buffer.from(typeof body === "string" ? body : JSON.stringify(body))]);
  request.method = method;
  request.url = url;
  request.headers = { "content-type": contentType };
  if (authorization) request.headers.authorization = authorization;
  request.socket = { remoteAddress: address };
  return request;
}

function makeResponse() {
  return {
    status: 0,
    headers: {},
    body: "",
    writeHead(status, headers) {
      this.status = status;
      this.headers = headers;
    },
    end(body) {
      this.body = body;
    },
  };
}

function parse(response) {
  return JSON.parse(response.body);
}

const requestBody = {
  provider: "openai",
  model: "gpt-4o-mini",
  messages: [{ role: "user", content: "Hello" }],
};

test("rejects requests without backend bearer authorization", async () => {
  let providerCalled = false;
  const handler = createRequestHandler({
    env: { ONE_BACKEND_TOKEN: TOKEN },
    fetchImpl: async () => {
      providerCalled = true;
      throw new Error("must not run");
    },
  });
  const response = makeResponse();

  await handler(makeRequest(requestBody, { authorization: null }), response);

  assert.equal(response.status, 401);
  assert.equal(providerCalled, false);
});

test("forwards OpenAI requests with the server-side key and normalizes assistant output", async () => {
  const env = { ONE_BACKEND_TOKEN: TOKEN, OPENAI_API_KEY: OPENAI_KEY };
  let call;
  const handler = createRequestHandler({
    env,
    fetchImpl: async (url, options) => {
      call = { url: String(url), options };
      return {
        ok: true,
        json: async () => ({ choices: [{ message: { content: "  OpenAI answer  " } }] }),
      };
    },
  });
  const response = makeResponse();

  await handler(makeRequest(requestBody), response);

  assert.equal(response.status, 200);
  assert.equal(call.url, "https://api.openai.com/v1/chat/completions");
  assert.equal(call.options.headers.authorization, `Bearer ${OPENAI_KEY}`);
  assert.equal(JSON.parse(call.options.body).messages[0].content, "Hello");
  assert.equal(parse(response).choices[0].message.content, "OpenAI answer");
  assert.equal(response.headers["cache-control"], "no-store");
});

test("maps assistant roles and keeps the Gemini key out of the request URL", async () => {
  const env = { ONE_BACKEND_TOKEN: TOKEN, GEMINI_API_KEY: GEMINI_KEY };
  let call;
  const handler = createRequestHandler({
    env,
    fetchImpl: async (url, options) => {
      call = { url: String(url), options };
      return {
        ok: true,
        json: async () => ({
          candidates: [{ content: { parts: [{ text: "Gemini " }, { text: "answer" }] } }],
        }),
      };
    },
  });
  const response = makeResponse();

  await handler(
    makeRequest({
      provider: "gemini",
      model: "gemini-2.5-flash",
      messages: [
        { role: "user", content: "Question" },
        { role: "assistant", content: "Previous reply" },
      ],
    }),
    response,
  );

  assert.equal(response.status, 200);
  assert.match(call.url, /models\/gemini-2\.5-flash:generateContent$/);
  assert.equal(new URL(call.url).search, "");
  assert.equal(call.options.headers["x-goog-api-key"], GEMINI_KEY);
  assert.equal(JSON.parse(call.options.body).contents[1].role, "model");
  assert.equal(parse(response).choices[0].message.content, "Gemini answer");
});

test("rejects malformed provider input before calling the provider", async () => {
  const handler = createRequestHandler({
    env: { ONE_BACKEND_TOKEN: TOKEN },
    fetchImpl: async () => {
      throw new Error("must not run");
    },
  });
  const response = makeResponse();

  await handler(makeRequest({ provider: "other", model: "x", messages: [] }), response);

  assert.equal(response.status, 400);
  assert.match(parse(response).error, /Provider/);
});

test("enforces a per-address request limit", async () => {
  let now = 1_000;
  const handler = createRequestHandler({
    env: { ONE_BACKEND_TOKEN: TOKEN, OPENAI_API_KEY: OPENAI_KEY },
    now: () => now,
    rateLimit: 1,
    fetchImpl: async () => ({ ok: true, json: async () => ({ choices: [{ message: { content: "ok" } }] }) }),
  });
  const first = makeResponse();
  const second = makeResponse();

  await handler(makeRequest(requestBody), first);
  await handler(makeRequest(requestBody), second);

  assert.equal(first.status, 200);
  assert.equal(second.status, 429);
  now += 60_001;
  const third = makeResponse();
  await handler(makeRequest(requestBody), third);
  assert.equal(third.status, 200);
});

test("rejects unsupported content types and oversized bodies", async () => {
  const handler = createRequestHandler({
    env: { ONE_BACKEND_TOKEN: TOKEN },
    maxBodyBytes: 8,
  });
  const contentTypeResponse = makeResponse();
  await handler(makeRequest("{}", { contentType: "text/plain" }), contentTypeResponse);
  assert.equal(contentTypeResponse.status, 415);

  const invalidJsonMimeResponse = makeResponse();
  await handler(
    makeRequest("{}", { contentType: "application/jsonp" }),
    invalidJsonMimeResponse,
  );
  assert.equal(invalidJsonMimeResponse.status, 415);

  const oversizedResponse = makeResponse();
  await handler(makeRequest("123456789"), oversizedResponse);
  assert.equal(oversizedResponse.status, 413);
});

test("exposes only a minimal unauthenticated health check", async () => {
  const handler = createRequestHandler({ env: {} });
  const response = makeResponse();

  await handler(makeRequest("", { method: "GET", url: "/healthz", authorization: undefined }), response);

  assert.equal(response.status, 200);
  assert.deepEqual(parse(response), { ok: true });
});
