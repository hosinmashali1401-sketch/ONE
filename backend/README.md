# ONE secure backend

This Node.js 22+ service stores OpenAI and Gemini provider keys on the server, requires a separate bearer token from the Android app, enforces HTTPS, bounds request size and rate, and returns one normalized Chat Completions response shape.

## Configure and run

1. Copy `.env.example` to `.env`; `.env` is ignored by Git and must not be committed.
2. Set `ONE_BACKEND_TOKEN` to a random value with at least 32 characters, and provide both `OPENAI_API_KEY` and `GEMINI_API_KEY` from their respective provider dashboards.
3. Install a trusted TLS certificate and set `TLS_CERT_FILE` and `TLS_KEY_FILE` to readable paths. The service serves HTTPS directly; do not expose it over plaintext HTTP.
4. From the `backend/` directory, start with `node --env-file=.env src/server.mjs`. No third-party Node packages are required.
5. In ONE settings, enter the HTTPS origin, the model ID for the selected provider, and the same backend bearer token. The app stores that token encrypted with Android Keystore. Provider keys are never sent to the app.

Example token generation: `openssl rand -hex 32`. Use a secret manager for all production values. The process logs only route, status and duration; it never logs credentials or request bodies. The in-memory rate limit is per source IP and resets when the process restarts. If using a reverse proxy, enforce additional rate limits there because this service does not trust forwarded IP headers.

The backend has tests with mocked provider responses. These verify request translation and security checks, but they do not replace live provider verification. Live calls require valid provider keys, a deployed HTTPS endpoint and a backend token.

## API contract

`POST /v1/chat/completions`, authenticated with `Authorization: Bearer <ONE_BACKEND_TOKEN>`.

Request: `{"provider":"openai|gemini","model":"...","messages":[{"role":"user|assistant","content":"..."}]}`

Response: `{"choices":[{"message":{"role":"assistant","content":"..."}}]}`

`GET /healthz` returns only `{"ok":true}` and does not expose configuration.
