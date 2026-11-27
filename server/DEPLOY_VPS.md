# Server deploy: any VPS (Oracle Cloud Always Free, Hetzner, ...)

Fly's free allowance is gone, so this is the cheapest always-on home for the Ktor
server: one small Linux box that builds the image from `server/Dockerfile` with
Docker Compose, with Caddy in front for automatic HTTPS. There is no registry, no
CI image pipeline and no scale-to-zero cold start; the only bill is the VM
(Oracle's Ampere A1 free tier: 4 OCPU / 24 GB, indefinitely).

The image is built **on the VM**, for the VM's own CPU architecture — no arm64
emulation, no image pushed to GHCR, one command to deploy.

**Verify before relying on it:** Oracle's Always Free shape availability and
limits, and current prices elsewhere, change. This guide assumes Ubuntu 22.04/24.04
and Docker; nothing else is installed on the host.

Files:

| File | Purpose |
|---|---|
| `deploy/vps/docker-compose.yml` | builds the API image + Caddy (ports 80/443) |
| `deploy/vps/Caddyfile` | reverse proxy + automatic Let's Encrypt certificate |
| `deploy/vps/.env.example` | runtime env template (secrets, never committed) |

The server is stateless except for its in-memory quota/progress stores, so there
is nothing to back up yet — a restart loses today's counters and everyone's
progress snapshot, exactly as on Fly.

---

## 1. Create the VM

Oracle Cloud → **Compute → Instances → Create instance**.

- **Image:** Canonical Ubuntu 22.04 (or 24.04).
- **Shape:** `VM.Standard.A1.Flex` (Ampere, aarch64) — **2 OCPU / 12 GB**. That is
  inside the Always Free allowance and is a comfortable size for the Gradle build
  inside Docker (1 OCPU / 6 GB also works but builds slowly; the 1 GB AMD
  `VM.Standard.E2.1.Micro` will OOM — add swap, step 4).
- **Networking:** assign a public IPv4 address, keep the default VCN.
- **SSH key:** upload your public key (`~/.ssh/id_ed25519.pub`).

Then open the ports — **both** layers matter, and forgetting the second is the
usual "the port is open but nothing answers" bug:

1. **VCN firewall:** VCN → Security Lists → default → Add Ingress Rules:
   source `0.0.0.0/0`, TCP **80** and **443** (22 is already open).
2. **Instance firewall** (Oracle's Ubuntu images ship restrictive iptables):

```bash
sudo iptables -I INPUT 5 -p tcp --dport 80 -j ACCEPT
sudo iptables -I INPUT 5 -p tcp --dport 443 -j ACCEPT
sudo netfilter-persistent save            # persists across reboot
# Oracle Linux instead: sudo firewall-cmd --permanent --add-port={80,443}/tcp && sudo firewall-cmd --reload
```

## 2. Install Docker

```bash
sudo apt-get update && sudo apt-get install -y docker.io docker-compose-v2
sudo usermod -aG docker "$USER"       # log out and back in (or newgrp docker) to take effect
docker compose version                # needs the v2 plugin
```

## 3. Put the repo on the box

The compose file builds from the repo root (context `../..`), so the checkout has
to be on the VM. Copy it from your machine, in the repo root:

```bash
rsync -az --delete --exclude .git --exclude .gradle --exclude /build \
  --exclude '*/build' --exclude deploy/vps/.env \
  ./ ubuntu@<VM_IP>:/opt/retain/
ssh ubuntu@<VM_IP> 'cd /opt/retain && (test -f deploy/vps/.env || cp deploy/vps/.env.example deploy/vps/.env) && chmod 600 deploy/vps/.env'
```

No `rsync` locally? `scp -r . ubuntu@<VM_IP>:/opt/retain` works and just uploads
more. On a public repo you can `git clone <url> /opt/retain` instead — then
updates are `git pull` rather than a re-copy.

Edit `.env` (`/opt/retain/deploy/vps/.env`), which sits **next to the compose
file** so compose reads `SITE_ADDRESS` from it:

- `SITE_ADDRESS` — a domain whose A record points at the VM, or
  `<VM_IP>.sslip.io` (e.g. `203.0.113.10.sslip.io`). sslip.io resolves to the IP
  in the name, so Caddy can get a real certificate without buying a domain. The
  app talks HTTPS, so plain `http://<IP>:8080` would be rejected by Android's
  cleartext policy.
- `AUTH_SECRET` — `openssl rand -base64 48`. Set it **once**; changing it signs
  every user out.
- `GOOGLE_ANDROID_CLIENT_ID` — the Firebase *Web* client id.
- `GEMINI_API_KEY` — the AI Studio key. Only the server sees it.

## 4. Build and run

```bash
cd /opt/retain/deploy/vps
docker compose up -d --build
```

The first build compiles the server (Gradle + tests inside Docker) and takes
~10 minutes on 2 OCPUs; later builds reuse the layer cache and finish in seconds
when only source files changed. 1 GB boxes need swap first:

```bash
sudo fallocate -l 2G /swapfile && sudo chmod 600 /swapfile
sudo mkswap /swapfile && sudo swapon /swapfile
echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab
```

Verify:

```bash
docker compose ps                 # both services Up
docker compose logs -f api        # startup errors, "Responding at"
curl "https://$SITE_ADDRESS/health"          # {"status":"ok"}
curl -s -o /dev/null -w '%{http_code}\n' "https://$SITE_ADDRESS/v1/announcements"
```

Certificate issuance takes ~10–30 s on the first request; if Caddy logs
`obtain certificate` failures, port 80 is still blocked (step 1).

## 5. Point the app at it

Set `API_BASE_URL=https://<SITE_ADDRESS>/v1/` in `secrets.properties` locally and
as a repo secret for CI builds (trailing slash required by Retrofit), then
rebuild the APK. Release builds route every generation call through this server,
so `GEMINI_API_KEY` lives only here.

## 6. Day-2 operations

```bash
cd /opt/retain/deploy/vps
docker compose up -d --build                # deploy: re-copy/pull the repo first, then this
docker compose logs -f --tail=100 api       # logs
docker compose restart api                  # after editing .env
docker compose down                         # stop; caddy_data volume keeps the certs
sudo reboot                                 # everything comes back: restart: unless-stopped
```

Redeploying is always the same two steps: refresh the checkout (`rsync` — the
`--delete` run must keep `--exclude deploy/vps/.env`, or it removes your secrets
file — or `git pull`), then `docker compose up -d --build` from `deploy/vps`. Old images
pile up — reclaim disk with `docker image prune -f` (and `docker builder prune -f`
if builds get slow on a small boot volume).

`.env` is not part of the checkout (`rsync` skips nothing, but `.gitignore` keeps
it out of git), so `AUTH_SECRET` survives redeploys. The certificate and its
renewals live in the `caddy_data` volume; keep that volume if you recreate the
stack.

### Troubleshooting

| Symptom | Cause → fix |
|---|---|
| `curl https://…` times out, `docker compose ps` fine | VCN ingress rule or instance iptables missing (step 1). Test from the VM itself: `curl -I http://localhost`. |
| Caddy: `no such host` / certificate error | `SITE_ADDRESS` does not resolve to this VM's public IP. Check `dig +short <address>`. |
| `api` restarts in a loop, log mentions Base64 | `AUTH_SECRET` is not Base64 → regenerate with `openssl rand -base64 48`. |
| `502` from Caddy | API not up yet (JVM warmup ~10 s) or crashed — `docker compose logs api`. |
| AI endpoints `502 ai_provider_unavailable` | `GEMINI_API_KEY` missing/invalid → fix `.env`, `docker compose up -d`. |
| Everything 401s after a deploy | `AUTH_SECRET` changed. Restore the previous value. |
| Build killed / `exit code 137` | Out of memory: use the 2 OCPU / 12 GB A1 shape, or add swap (step 4). |
| Build succeeds but the container runs the old code | Compose reused a stale layer/image: `docker compose build --no-cache api && docker compose up -d`. |
| `no space left on device` mid-build | Build cache on a small boot volume: `docker builder prune -f && docker image prune -f`. |
| `docker: 'compose' is not a docker command` | Old Compose v1: install `docker-compose-v2` (step 2). |
| Choppy CPU / OOM under load | Bump the A1 flex shape to 2 OCPU / 12 GB (still free) and `docker compose up -d`. |

### Scaling note

Do not run more than one `api` container. `ScanUsageStore` and the progress
store are in-memory and per-process, so a second replica would enforce its own
counters. Postgres is the prerequisite for scaling out (section 1 of
`server/DEPLOY_FLYIO.md`), not more VMs.
