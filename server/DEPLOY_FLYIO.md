# Server deploy: env-var checklist + Fly.io / Cloud Run guide

Goal: `release` builds of the APK talk to **this** Ktor server (`API_BASE_URL` in
`secrets.properties` / the `API_BASE_URL` repo secret) instead of the placeholder. Nothing
below needs the Android toolchain — Docker only.

---

## 1. Environment variables

The server reads **env vars only** — no config files are ever committed.

| Variable | Required | Default | Notes |
|---|---|---|---|
| `PORT` | no | `8080` | Fly sets its own value; never hardcode. |
| `AUTH_SECRET` | **yes (prod)** | random per boot | Base64 of ≥32 random bytes. Per-boot random keeps dev honest (tokens invalidate on restart) but **must be fixed in production** or every deploy logs everyone out. Generate: `openssl rand -base64 48`. |
| `GOOGLE_ANDROID_CLIENT_ID` | **yes (prod)** | unset | Firebase → Authentication → Sign-in method → Google → *Web SDK configuration* → Web client ID. Unset means `POST /v1/auth/google` answers 503. |
| `GEMINI_API_KEY` | **yes (AI)** | unset | Google AI Studio key. Powers `/v1/generate/*` and `/v1/tutor/ask`; WITHOUT IT those endpoints answer 502 (the app shows its error UI). Free tier: ~15 req/min, 1500 req/day — the proxy's rate limiter (next row) keeps one account from eating it all. |
| `AI_RATE_PER_MINUTE` | no | `12` | AI requests per account per minute. Default sits below the Gemini free tier (~15 req/min per key) so the provider's quota never becomes the first limit a user hits. |
| `AI_MODEL` | no | `gemini-2.0-flash` | Model id for the proxy. `flash` is the right cost/quality point for notes/cards; upgrade deliberately. |
| `ADMOB_SSV_KEYS_URL` | no | Google's verifier-keys endpoint | Only change if AdMob publishes a new key URL — **Verify** against current AdMob SSV docs. |
| `ADMOB_REWARDED_UNIT_IDS` | **yes (prod)** | unset | Comma-separated reward unit ids accepted for SSV callbacks. Unset = no rewards verified. |
| `BASE_FREE_DAILY_SCANS` | no | `10` | Must match `QuotaDefaults.FREE_DAILY_SCANS`. |
| `REWARDED_SCANS_PER_AD` | no | `2` | Should match the client's `RemoteConfig.rewardedScansPerAd`. |
| `MAX_REWARDED_ADS_PER_DAY` | no | `3` | Abuse cap. |

**Before first production deploy, also plan for (not yet wired in code):**
a real `ScanUsageStore` (Postgres) — the in-memory store warns at boot and loses counts on
restart, so quota enforcement across replicas is only as strong as that replacement.

## 2. Local check (2 minutes)

```bash
docker build -t smartstudy-api -f server/Dockerfile .
docker run --rm -p 8080:8080 \
  -e AUTH_SECRET="$(openssl rand -base64 48)" \
  -e GOOGLE_ANDROID_CLIENT_ID="1234-abc.apps.googleusercontent.com" \
  smartstudy-api
curl http://localhost:8080/health   # → {"status":"ok"}
```

## 3. Fly.io deploy

Fly is one of the cheapest fits for this container (the README already lists it first).
Every command runs from the repo root.

```bash
# one-time: install flyctl and sign in
brew install flyctl && fly auth login        # or: curl -L https://fly.io/install.sh | sh

# create the app + volume-less Postgres later if needed
fly launch --no-deploy --name smartstudy-api --region lhr \
  --dockerfile server/Dockerfile             # flyctl detects nothing, so point it at the file

# secrets (never in fly.toml, never committed)
fly secrets set \
  AUTH_SECRET="$(openssl rand -base64 48)" \
  GOOGLE_ANDROID_CLIENT_ID="1234-abc.apps.googleusercontent.com" \
  ADMOB_REWARDED_UNIT_IDS="ca-app-pub-XXXX/YYYY" \
  BASE_FREE_DAILY_SCANS=10

# every deploy after that is just:
fly deploy --dockerfile server/Dockerfile

# verify
fly status
fly logs
curl https://smartstudy-api.fly.dev/health
```

**Machine sizing:** the `shared-cpu-1x @ 512mb` preset is enough for the reward/quota
endpoints; the AI-proxy endpoints are I/O-bound (they mostly wait on the provider).

### 3b. Free option: Google Cloud Run (scale-to-zero)

Fly has no free tier anymore — the smallest always-on machine is roughly **$2–3/month**.
For a study app with bursty, student-hours traffic the *free* home is **Cloud Run**, which
scales to zero: no traffic → no running container → no bill. Current free allowance is
**2 million requests/month** plus 180k vCPU-seconds — far above what a hobby app needs
(**Verify current limits** at cloud.google.com/run/pricing; free tiers change).

Two trade-offs vs Fly (both acceptable until Postgres lands):
- The **in-memory `ScanUsageStore` resets on scale-to-zero** and is per-instance. Run with
  `--max-instances=1` so quota stays coherent, and accept that a cold start forgets the
  day's counters.
- Cold starts after idle are a few seconds on the first request. Fine for a study tool.

```bash
# one-time: install gcloud, create/select a project, enable billing on the project
# (billing required to deploy, but the free tier keeps the actual bill at $0)
gcloud services enable run.googleapis.com cloudbuild.googleapis.com

# deploy from the repo root — Cloud Build picks up server/Dockerfile automatically
gcloud run deploy smartstudy-api \
  --source . \
  --dockerfile server/Dockerfile \
  --region europe-west1 \
  --allow-unauthenticated \
  --min-instances=0 --max-instances=1 \
  --set-env-vars "AUTH_SECRET=$(openssl rand -base64 48 | tr -d '\n'),GOOGLE_ANDROID_CLIENT_ID=1234-abc.apps.googleusercontent.com,BASE_FREE_DAILY_SCANS=10"

# verify
curl https://smartstudy-api-<hash>-ew.a.run.app/health

# later deploys: rerun the same command (new image, same URL) — AUTH_SECRET stays only if
# you re-pass it; store it properly instead:
gcloud run services update smartstudy-api --region europe-west1 \
  --update-secrets=AUTH_SECRET=auth-secret:latest   # Secret Manager, survives redeploys
```

Keep the same env-var checklist as Fly (section 1) and point `API_BASE_URL` at the
`*.run.app` URL afterwards.

**Endpoints:** `GET /health`, `POST /v1/auth/google`, `GET|POST /v1/sync/progress`, and
`DELETE /v1/me` (account deletion — purges progress, quota and bonus-credit rows, then
invalidates the account's tokens; Play requires the app to offer this in-app).

**Health checks:** Fly's default HTTP check hits `/` — either add a `[[http_service.checks]]`
for `/health` in `fly.toml` or accept the default 200. `/health` is unauthenticated on
purpose: it must answer for the platform's check without a token.

**Scale-out caveat (read before adding a second machine):** with the default in-memory
`ScanUsageStore`, each replica keeps its own counters. Run ONE machine until the Postgres
store lands, or use `fly scale count 1 --max-per-region 1` to make that explicit.

## 4. Point the app at it

1. Local/release builds: put `API_BASE_URL=https://smartstudy-api.fly.dev/v1/` in
   `secrets.properties` (gitignored) — see `secrets.properties.example`.
2. CI: add `API_BASE_URL` as a GitHub repo secret (`Settings → Secrets and variables →
   Actions`); the workflow already writes it into `secrets.properties` at build time.
3. Keep `ENVIRONMENT=production` for store builds so the direct-to-Gemini path stays off and
   every generation call flows through this server (no key in the APK, App Check attestation
   enforced server-side later via the `X-Firebase-AppCheck` header).

## 5. Post-deploy checklist

- [ ] `curl /health` returns ok from the public URL.
- [ ] `fly logs` shows the "in-memory usage store" warning only if you accept single-machine quota.
- [ ] Sign-in from the app succeeds (Google client id matches the Firebase web client id).
- [ ] A rewarded-ad callback verifies (`ad_event=verified` in logs) with the real unit id.
- [ ] `AUTH_SECRET` is fixed (a second deploy does not sign anyone out).
- [ ] `API_BASE_URL` secret updated in GitHub + local `secrets.properties`.
