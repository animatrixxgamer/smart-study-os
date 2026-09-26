# Deploy Retain's Ktor server to Google Cloud Run — step by step

Goal: a live HTTPS URL for the AI proxy + sync, so release builds talk to the real backend.
Cost: **$0** at student scale (Cloud Run free tier: 2M requests/month, scales to zero).
Time: ~20 minutes, all commands copy-pasteable.

---

## 1. One-time gcloud setup (10 min)

```bash
# Install gcloud CLI (Linux): https://cloud.google.com/sdk/docs/install
# Then:
gcloud init                      # opens browser → sign in with your Google account
gcloud auth login

# Create a project (names are global-ish; pick any suffix)
gcloud projects create retain-api-001 --name="Retain API"
gcloud config set project retain-api-001

# Billing: required even for the free tier. Link your existing billing account:
gcloud billing accounts list
gcloud billing projects link retain-api-001 --billing-account=XXXXXX-XXXXXX-XXXXXX

# Enable the APIs Cloud Run needs:
gcloud services enable run.googleapis.com cloudbuild.googleapis.com artifactregistry.googleapis.com
```

## 2. Gather the env-var values (5 min)

| Variable | Where to get it |
|---|---|
| `GEMINI_API_KEY` | https://aistudio.google.com → "Get API key" (free tier OK) |
| `AUTH_SECRET` | `openssl rand -base64 48` (run once, save the output) |
| `GOOGLE_ANDROID_CLIENT_ID` | Your google-services.json → the `client_type: 1` client_id (`450618664350-u1a40f4rfird4s25t88t8g3pbragg521.apps.googleusercontent.com`) |

## 3. Deploy (one command from the repo root)

```bash
gcloud run deploy retain-api \
  --source server/ \
  --region europe-west1 \
  --allow-unauthenticated \
  --max-instances 1 \
  --memory 512Mi \
  --set-env-vars GEMINI_API_KEY=YOUR_KEY,AUTH_SECRET=YOUR_SECRET,GOOGLE_ANDROID_CLIENT_ID=450618664350-u1a40f4rfird4s25t88t8g3pbragg521.apps.googleusercontent.com,AI_RATE_PER_MINUTE=12
```

Cloud Build builds the Docker image from `server/Dockerfile` automatically (5–8 min first
time). It prints the service URL at the end — that's your `API_BASE_URL`
(e.g. `https://retain-api-xxxxxxxx-ew.a.run.app/`). Cloud Run's health checks probe `/health`.

Notes:
- `--max-instances 1` until the Postgres usage store lands (in-memory quota counters are per-instance).
- Region `europe-west1` is fine for Nigeria; pick `africa-south1` (Johannesburg) if latency matters.
- The app authenticates its own users via bearer tokens — `--allow-unauthenticated` only means
  Cloud Run doesn't add a second Google-IAM layer on top.

## 4. Point the app at it

- Local: `API_BASE_URL=https://retain-api-xxxx-ew.a.run.app/v1/` in `secrets.properties` (trailing slash!)
- CI/release: add the same value as the `API_BASE_URL` repo secret in GitHub.

## 5. Smoke tests — paste these (or ask me to run them with your URL)

```bash
BASE=https://retain-api-xxxx-ew.a.run.app

# 0. Health — expect {"status":"ok"}
curl -s $BASE/health

# 1. Register a test account — expect a token JSON
curl -s -X POST $BASE/v1/auth/register -H 'Content-Type: application/json' \
  -d '{"email":"smoke-test@retain.dev","password":"SmokeTest123!","display_name":"Smoke"}'
TOKEN=...   # copy from the response

# 2. Unauthenticated AI call must be REJECTED — expect {"code":"unauthenticated"} (401)
curl -s -X POST $BASE/v1/tutor/ask -H 'Content-Type: application/json' \
  -d '{"client_request_id":"t1","subject_id":"s","question":"hi","language_tag":"en"}'

# 3. Authenticated AI round-trips — expect a real answer + provenance
curl -s -X POST $BASE/v1/tutor/ask -H 'Content-Type: application/json' -H "Authorization: Bearer $TOKEN" \
  -d '{"client_request_id":"t2","subject_id":"s","question":"What is photosynthesis?","language_tag":"en"}'

# 4. Notes generation with grounding + citation resolution
curl -s -X POST $BASE/v1/generate/notes -H 'Content-Type: application/json' -H "Authorization: Bearer $TOKEN" \
  -d '{"client_request_id":"n1","subject_id":"s","source_title":"Bio","language_tag":"en","context_chunks":[{"id":"c1","text":"Photosynthesis converts light energy into chemical energy in plants."}]}'

# 5. Flashcards + quiz
curl -s -X POST $BASE/v1/generate/flashcards -H 'Content-Type: application/json' -H "Authorization: Bearer $TOKEN" \
  -d '{"client_request_id":"f1","subject_id":"s","deck_name":"Bio","requested_card_count":3,"language_tag":"en","context_chunks":[{"id":"c1","text":"Photosynthesis converts light energy into chemical energy in plants."}]}'
curl -s -X POST $BASE/v1/generate/quiz -H 'Content-Type: application/json' -H "Authorization: Bearer $TOKEN" \
  -d '{"client_request_id":"q1","subject_id":"s","question_count":2,"language_tag":"en","context_chunks":[{"id":"c1","text":"Photosynthesis converts light energy into chemical energy in plants."}]}'

# 6. Rate limiter — fire 15 quick requests; expect 429s after the 12th
for i in $(seq 1 15); do curl -s -o /dev/null -w "%{http_code} " -X POST $BASE/v1/tutor/ask \
  -H 'Content-Type: application/json' -H "Authorization: Bearer $TOKEN" \
  -d '{"client_request_id":"r'$i'","subject_id":"s","question":"q","language_tag":"en"}'; done
```

Pass criteria: 0 → `ok`; 1 → token; 2 → 401; 3–5 → model answers with `provenance` and
(non-tutor) citations whose `chunk_id` = `c1`; 6 → twelve `200`s then `429`s.

## 6. Redeploys & teardown

```bash
gcloud run deploy retain-api --source server/ --region europe-west1   # after any server/ change
gcloud run services delete retain-api --region europe-west1           # if you ever want out
```
