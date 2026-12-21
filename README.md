# TrimMe URL Shortener (v1.1.1: Link API and client portal)

> **Built by an agentic orchestrator.** This product was written and evolved by the
> [SDLC Orchestrator](https://github.com/jitesh4career-wq/sdlc-orchestrator): agents for analysis, design, code,
> review and docs, checked by build, test, acceptance and policy gates, with human approvals. Each release is a git
> tag produced by one orchestrator run: `baseline-v1a` → `v1` → `v1.1` → `v1.1.1`. The run audit logs and reports
> are in the orchestrator's [`docs/runs/`](https://github.com/jitesh4career-wq/sdlc-orchestrator/tree/main/docs/runs);
> the human-owned acceptance tests (`src/test/resources/features/`) are the contract the agents had to pass.
> The developer-setup scripts, the HTTPS tool subdomains, the Grafana API panels and some docs were added by hand.

TrimMe is a Spring Boot 4.2 / Java 21 service that creates short links, redirects customers to the original page, and counts every click.

- Client tools call a small JSON API with an **API key** to create, inspect and delete links. Each client sees only its own links.
- Customers open the short links **without a key**. Redirects are served from a Redis cache and every click is counted.
- Client teams manage their API keys themselves in a **web portal** at `/admin`; an admin creates the client accounts.
- In the sandbox, anyone can **try the API as a guest** for 2 hours, and the API is described in **Swagger UI**.
- PostgreSQL is the source of truth (schema by Flyway). Redis holds the link cache, pending click counts and the guest rate limits.

This is release v1.1.1: the v1a Link API, the v1b client portal, v1.1 hardening (Redis and database resilience, exactly-once click counting, more tests) and the v1.1.1 metrics fix (two counters had the wrong Prometheus names). Changing links and expiry (v2) and bulk create (v3) are not part of it.

## Contents

1. [Run it](#run-it)
2. [Quick start with curl](#quick-start-with-curl)
3. [Endpoints](#endpoints)
4. [Errors](#errors)
5. [Link and alias rules](#link-and-alias-rules)
6. [API keys](#api-keys)
7. [Client portal](#client-portal)
8. [Guest access and Swagger sandbox](#guest-access-and-swagger-sandbox)
9. [Configuration](#configuration)
10. [Behaviour worth knowing](#behaviour-worth-knowing)
11. [Limitations](#limitations)
12. [Build and test](#build-and-test)
13. [Run the whole stack in Docker](#run-the-whole-stack-in-docker)
14. [Look at the database](#look-at-the-database)
15. [Observability](#observability)
16. [More documentation](#more-documentation)

## Run it

> **Quickest way: one command to start, one to stop.** You need JDK 21+ and Docker running; nothing else to set up
> first. From the repository root (`<folder you cloned into>/url-shortener`):
>
> | | macOS, Linux, WSL | Windows PowerShell |
> |---|---|---|
> | Start | `scripts/start-local.sh` | `powershell -ExecutionPolicy Bypass -File scripts\start-local.ps1` |
> | Stop | `scripts/stop-local.sh` | `powershell -ExecutionPolicy Bypass -File scripts\stop-local.ps1` |
> | Stop and delete all local data | `scripts/stop-local.sh --purge` | `... scripts\stop-local.ps1 -Purge` |
>
> The start script:
> 1. checks Java and Docker and says what is missing;
> 2. **takes care of the domain**: if `trimme.test` is not in your hosts file, the macOS/Linux script asks to add it
>    (your computer password, once); on Windows run the script once in PowerShell **as Administrator** to add it.
>    Without it everything still works on `http://localhost`;
> 3. starts PostgreSQL 17 and Redis 8 in Docker on free ports (5432 and 6379, or the next free ones, so it also works
>    while the full Docker stack is running); data is kept in the volume `trimme-pg-data`;
> 4. starts the service in the background and waits until it is healthy (log: `target/local-run.log`);
> 5. prints the portal and Swagger URLs, an API key and the first admin's password.
>
> Running it again while TrimMe is up just says so. The sections below explain each step by hand.

You need JDK 21+, a PostgreSQL 17 database and a Redis (7 or 8). Docker is the easiest way to get both, and the
tests need it anyway.

### Install Docker (once)

| Platform | Install | Check |
|---|---|---|
| macOS | Docker Desktop for Mac (download from docker.com, or `brew install --cask docker`), then start it from Applications. If `docker` is not found in a new terminal: `export PATH="$HOME/.docker/bin:$PATH"` (add it to `~/.zshrc`). Free alternative: `brew install colima docker && colima start` | `docker info` |
| Windows | Docker Desktop for Windows (download from docker.com, or `winget install Docker.DockerDesktop`); it sets up WSL 2 when asked. Restart, start Docker Desktop, and for WSL turn on *Settings → Resources → WSL integration* for your Ubuntu. Free alternative inside WSL: `sudo apt install -y docker.io` | `docker info` |
| Linux | `sudo apt install -y docker.io docker-compose-v2 && sudo usermod -aG docker "$USER"` (log out and in again) | `docker info` |

`docker info` must print a "Server" section; if it says it cannot connect, Docker is not running yet.

### Start PostgreSQL and Redis

```bash
docker run -d --name trimme-pg -p 5432:5432 \
  -e POSTGRES_DB=urlshortener -e POSTGRES_USER=urlshortener -e POSTGRES_PASSWORD=dev \
  -v trimme-pg-data:/var/lib/postgresql/data postgres:17
docker run -d --name trimme-redis -p 6379:6379 redis:8
docker ps          # both containers must show "Up"
```

The named volume `trimme-pg-data` keeps the database when the container is removed. Day to day:

```bash
docker stop trimme-pg trimme-redis      # stop (data kept)
docker start trimme-pg trimme-redis     # start again, e.g. after a restart
docker logs trimme-pg                   # see what a container is doing
docker rm -f trimme-pg trimme-redis     # remove the containers (the volume and its data stay)
docker volume rm trimme-pg-data         # delete the database for good
```

PowerShell: the same commands work; put each `docker run` on one line (PowerShell does not use `\` to continue
lines). If port 5432 or 6379 is taken by a locally installed PostgreSQL or Redis, stop that service first.

### Start the service

Map the TrimMe domain to your machine once (Windows: add the same line to `C:\Windows\System32\drivers\etc\hosts`):

```bash
echo "127.0.0.1 trimme.test" | sudo tee -a /etc/hosts
```

Start the service with a sandbox environment and a bootstrap API key (the key must start with `tm_test_` and contain only letters, digits and underscores). Run the Maven Wrapper (`./mvnw`) from the **repository root**, `<folder you cloned into>/url-shortener` (the folder that contains `pom.xml` and `mvnw`). The examples assume you cloned into `~/workspace`:

```bash
cd ~/workspace/url-shortener      # <folder you cloned into>/url-shortener: the repository root, with pom.xml and mvnw
export POSTGRES_PASSWORD=dev
export APP_BASE_URL=http://trimme.test:8080        # used in shortUrl and Location
export APP_ENVIRONMENT=sandbox
export APP_SECURITY_BOOTSTRAP_CLIENT_KEY="tm_test_$(openssl rand -hex 16)"
echo "$APP_SECURITY_BOOTSTRAP_CLIENT_KEY"      # this is your API key
export APP_ADMIN_EMAIL=admin@trimme.test         # first portal admin
export APP_ADMIN_INITIAL_PASSWORD="$(openssl rand -base64 12)"
echo "$APP_ADMIN_INITIAL_PASSWORD"             # sign in with this once, then choose your own
./mvnw spring-boot:run
```

Then open `http://trimme.test:8080/admin/login` for the portal and `http://trimme.test:8080/swagger-ui.html` for the API sandbox. Without a mail server, client creation still works and the page tells you the email was not sent.

The service listens on port 8080 (`http://trimme.test:8080`). Flyway creates the schema at start-up, and the bootstrap client and its key are created idempotently (only the key's SHA-256 hash is stored).

**Why `APP_ENVIRONMENT=sandbox`?** The default environment is `prod`, and `prod` refuses to start unless `app.base-url` is an `https://` URL. For plain local HTTP use `sandbox`. See [Configuration](#configuration).

If Redis is not reachable at start-up the service logs a warning and still starts. Redirects then use PostgreSQL only.

### On Windows

**Recommended: WSL 2 (Ubuntu).** Install it once in PowerShell as Administrator with `wsl --install -d Ubuntu-24.04`,
then install JDK 21 and git inside Ubuntu (`sudo apt install -y openjdk-21-jdk git`), clone into your Linux home
(`~`, not `/mnt/c`, which is slow) and run **exactly the commands above** in the Ubuntu terminal. For Docker, use
Docker Desktop with *Settings → Resources → WSL integration* turned on for Ubuntu. Add the hosts entry in
**Windows**, because the browser runs there.

**Native PowerShell** also works for the service and its tests. Before cloning, run
`git config --global core.autocrlf input`. Then, with Docker Desktop running:

```powershell
docker run -d --name trimme-pg -p 5432:5432 -e POSTGRES_DB=urlshortener -e POSTGRES_USER=urlshortener -e POSTGRES_PASSWORD=dev -v trimme-pg-data:/var/lib/postgresql/data postgres:17
docker run -d --name trimme-redis -p 6379:6379 redis:8

# once, in PowerShell as Administrator: map the TrimMe domain (then continue in a normal PowerShell)
Add-Content -Path "$env:SystemRoot\System32\drivers\etc\hosts" -Value "127.0.0.1 trimme.test"

cd $HOME\workspace\url-shortener   # <folder you cloned into>\url-shortener: the repository root, with pom.xml and mvnw.cmd
$env:POSTGRES_PASSWORD = "dev"
$env:APP_ENVIRONMENT = "sandbox"
$env:APP_BASE_URL = "http://trimme.test:8080"
$env:APP_SECURITY_BOOTSTRAP_CLIENT_KEY = "tm_test_" + [guid]::NewGuid().ToString("N"); $env:APP_SECURITY_BOOTSTRAP_CLIENT_KEY
$env:APP_ADMIN_EMAIL = "admin@trimme.test"
$env:APP_ADMIN_INITIAL_PASSWORD = "Init-" + [guid]::NewGuid().ToString("N").Substring(0, 12); $env:APP_ADMIN_INITIAL_PASSWORD
.\mvnw.cmd spring-boot:run
```

The curl examples below work in PowerShell with `curl.exe` (not the `curl` alias) or in Git Bash. Without Docker,
install PostgreSQL 17 and Redis yourself (on Windows, most easily inside WSL) and skip the two `docker run` lines; the
tests (`mvnw verify`) always need Docker.

## Quick start with curl

The examples use the TrimMe domain `https://trimme.test` (the Docker stack, see [Run the whole stack in Docker](#run-the-whole-stack-in-docker)). With `./mvnw spring-boot:run` use `http://trimme.test:8080` instead; `shortUrl` and `Location` always use `app.base-url`.

```bash
KEY="$APP_SECURITY_BOOTSTRAP_CLIENT_KEY"   # or a guest key from https://trimme.test/admin/login → Try as guest

# 1. Create a short link
curl -i -X POST https://trimme.test/api/v1/urls \
  -H "Authorization: Bearer $KEY" -H 'Content-Type: application/json' \
  -d '{"url":"https://example.com/landing?utm_source=mail"}'

# 2. Open it (no key needed); -i shows the 302 and the Location header
curl -i https://trimme.test/<code>

# 3. Look at its details and click count
curl -s https://trimme.test/api/v1/urls/<code> -H "Authorization: Bearer $KEY"

# 4. Delete it
curl -i -X DELETE https://trimme.test/api/v1/urls/<code> -H "Authorization: Bearer $KEY"
```

## Endpoints

| Operation | Method and path | Auth | Success |
|---|---|---|---|
| Create | `POST /api/v1/urls` | API key | `201` + JSON body + `Location` |
| Details | `GET /api/v1/urls/{code}` | API key | `200` + JSON body |
| Delete | `DELETE /api/v1/urls/{code}` | API key | `204`, no body |
| Follow | `GET /{code}` (also `HEAD`) | none | `302` + `Location` |
| Health | `GET /actuator/health` | none | `200` |
| Metrics | `GET /actuator/prometheus` | none in the app | `200` |

All timestamps are ISO-8601 UTC. All success bodies are flat JSON objects. Every `/api/**` response carries `Cache-Control: no-store` and `X-Content-Type-Options: nosniff`.

### Create a link: `POST /api/v1/urls`

Request body (`Content-Type: application/json`, at most 8 KiB):

| Field | Required | Description |
|---|---|---|
| `url` | yes | Target, an absolute `http`/`https` URL (see [rules](#link-and-alias-rules)) |
| `alias` | no | Your own code, for example `summer-sale`. Without it a random 7-character code is generated |

Unknown JSON properties are ignored. A non-string `url` or `alias` (for example a number) gives `400`.

```bash
curl -i -X POST https://trimme.test/api/v1/urls \
  -H "Authorization: Bearer $KEY" -H 'Content-Type: application/json' \
  -d '{"url":"https://example.com/a?b=1","alias":"summer-sale"}'
```

```http
HTTP/1.1 201
Location: https://trimme.test/api/v1/urls/summer-sale
Content-Type: application/json

{"code":"summer-sale","shortUrl":"https://trimme.test/summer-sale","url":"https://example.com/a?b=1","createdAt":"2026-01-31T10:15:30.123Z"}
```

- `url` is returned exactly as submitted.
- `shortUrl` and `Location` are built from `app.base-url`, never from request headers such as `Host` or `X-Forwarded-*`.
- Creating the same URL twice gives two different links.

| Status | When |
|---|---|
| `201` | Created |
| `400` | Invalid or missing `url`, invalid or reserved alias, malformed JSON |
| `401` | Missing or invalid API key |
| `409` | The alias is already used. This includes aliases of deleted links and of other clients' links |
| `413` | Request body larger than 8 KiB (declared in `Content-Length`) |
| `415` | Content type is not JSON |
| `503` | PostgreSQL unavailable, or no free generated code was found after 5 attempts |

### Link details: `GET /api/v1/urls/{code}`

```bash
curl -s https://trimme.test/api/v1/urls/summer-sale -H "Authorization: Bearer $KEY"
```

```json
{"code":"summer-sale","shortUrl":"https://trimme.test/summer-sale","url":"https://example.com/a?b=1","createdAt":"2026-01-31T10:15:30.123Z","clickCount":2}
```

`clickCount` (a JSON number) includes every click already served, also those still waiting in Redis to be written to PostgreSQL.

| Status | When |
|---|---|
| `200` | Your own active link |
| `401` | Missing or invalid API key |
| `404` | Unknown code, **or a link that belongs to another client** (indistinguishable) |
| `410` | Your own link, already deleted |
| `503` | PostgreSQL unavailable |

### Delete a link: `DELETE /api/v1/urls/{code}`

```bash
curl -i -X DELETE https://trimme.test/api/v1/urls/summer-sale -H "Authorization: Bearer $KEY"
```

```http
HTTP/1.1 204
```

The link is soft-deleted: the row stays as a tombstone, so **a deleted code is never issued again**, neither generated nor as an alias.

| Status | When |
|---|---|
| `204` | Deleted, and no cached copy can serve it any more |
| `401` | Missing or invalid API key |
| `404` | Unknown code or another client's link; nothing changes |
| `410` | Your link was already deleted |
| `503` | The link is deleted in PostgreSQL but its cache entry could not be replaced yet (Redis down). A background job keeps retrying; repeating the request is safe |

### Follow a link: `GET /{code}` and `HEAD /{code}`

No API key and no cookies.

```bash
curl -i https://trimme.test/summer-sale
```

```http
HTTP/1.1 302
Location: https://example.com/a?b=1
Cache-Control: no-store
```

| Status | When |
|---|---|
| `302` | Active link. A `GET` counts exactly one click |
| `404` | Unknown code, or a path that is not a valid code |
| `410` | Deleted link |
| `503` | The click could not be recorded anywhere, or PostgreSQL is needed and down |

`HEAD` returns the same status and headers but **never counts a click**. Responses with 404, 410 or 503 are not counted either.

## Errors

Every error is an RFC 9457 problem detail with `Content-Type: application/problem+json` and the members `type`, `title`, `status` and `detail`. Responses never contain stack traces, class names, SQL or submitted values, and never echo an API key.

Errors produced by the service use `urn:trimme:problem:*` types:

| Status | `type` | Used for |
|---|---|---|
| 400 | `urn:trimme:problem:validation` | Invalid `url` or `alias`; adds an `errors` array of `{field, message}` |
| 401 | `urn:trimme:problem:unauthorized` | Any API key problem |
| 404 | `urn:trimme:problem:not-found` | Unknown code, or another client's link |
| 409 | `urn:trimme:problem:alias-taken` | Alias not available |
| 410 | `urn:trimme:problem:gone` | Deleted link |
| 413 | `urn:trimme:problem:payload-too-large` | Body over 8 KiB |
| 429 | `urn:trimme:problem:rate-limited` | Guest keys only: more than 1 request per second (with `Retry-After: 1`), or more than 20 links |
| 500 | `urn:trimme:problem:internal-error` | Unexpected error (generic text; the cause is only in the server log) |
| 503 | `urn:trimme:problem:unavailable` | Database down, no free code, click or cache purge could not be completed; for guest keys also when Redis cannot check the rate limit |

Errors raised by Spring itself (malformed JSON, `405` for an unsupported method such as `PATCH`, `415`, an unknown path) are also problem+json, but carry Spring's default `type` (`about:blank`). Errors that occur before Spring MVC (for example a bad request line rejected by Tomcat) use Spring Boot's generic error body.

Examples:

```http
HTTP/1.1 401
WWW-Authenticate: Bearer
Content-Type: application/problem+json

{"type":"urn:trimme:problem:unauthorized","title":"Unauthorized","status":401,"detail":"A valid API key is required."}
```

```http
HTTP/1.1 400
Content-Type: application/problem+json

{"type":"urn:trimme:problem:validation","title":"Invalid request","status":400,"detail":"The request is not valid.","errors":[{"field":"url","message":"must be an absolute http or https URL"}]}
```

```http
HTTP/1.1 409
Content-Type: application/problem+json

{"type":"urn:trimme:problem:alias-taken","title":"Alias not available","status":409,"detail":"The alias is not available."}
```

```http
HTTP/1.1 429
Retry-After: 1
Content-Type: application/problem+json

{"type":"urn:trimme:problem:rate-limited","title":"Too many requests","status":429,"detail":"Guest keys allow 1 request(s) per second."}
```

```http
HTTP/1.1 410
Content-Type: application/problem+json

{"type":"urn:trimme:problem:gone","title":"Link deleted","status":410,"detail":"The link has been deleted."}
```

Authentication runs first: without a valid key you always get `401` on `/api/**`, never `400`, `404` or `410`.

## Link and alias rules

**Target `url`** is refused with `400` unless it:

- is not blank and at most 2048 characters;
- contains no whitespace, control characters or non-ASCII characters (percent-encode them);
- is an absolute URL with scheme `http` or `https` (any case) and a host;
- has no user-info part (`https://user:pass@host/` is refused);
- does not point at TrimMe itself, that is its host differs from the host of `app.base-url` (case-insensitive, port and trailing dot ignored). This stops short links from being shortened again.

Host names with an underscore (such as `a_b.example`) are not accepted by Java's URI parser and are refused. Private and internal addresses are **not** blocked in v1a.

**`alias`** must be 3 to 32 characters of `A-Z a-z 0-9 _ -`. Aliases are case-sensitive (`Sale` and `sale` are different). These words are reserved, in any case: `api`, `admin`, `actuator`, `swagger-ui`, `v3`, `login`, `logout`, `health`, `error`, `static`, `assets`.

**Generated codes** are 7 random characters from `A-Za-z0-9` (cryptographically secure, not sequential, not derived from the URL).

## API keys

Every `/api/**` call needs `Authorization: Bearer <key>`.

- Keys start with `tm_test_` in the `sandbox` environment and `tm_live_` in `prod`, followed by 32 random letters and digits. A key of the other kind is refused.
- A missing, malformed, unknown, revoked, expired (renewed key after its overlap, ended guest key) or wrong-environment key, or a key of a disabled client, all give the **same** `401` body and `WWW-Authenticate: Bearer`, so a caller cannot tell why.
- Only the SHA-256 hash of a key is stored. There is no key cache, so a revoked key stops working immediately.
- Each link belongs to the client of the key that created it; other clients get `404`.

- Normal keys are never rate limited; guest keys are (see [Guest access](#guest-access-and-swagger-sandbox)).

Clients create, renew and revoke their keys in the [client portal](#client-portal). For tests and the sandbox, `app.security.bootstrap-client-key` still creates a client named `bootstrap` with that key at start-up; keys can also be created by hand ([`docs/operations.md`](docs/operations.md)).

## Client portal

Server-rendered pages (Thymeleaf, no JavaScript framework) under `/admin`, in the same application. Locally: `http://trimme.test:8080/admin/login`; in the Docker stack: `https://trimme.test/admin/login`.

**Signing in**

- Sign in with your email and password. Every failure shows the same message. After **5 failed sign-ins** in a row the account is locked for **15 minutes**.
- New accounts (and the first admin) must choose a new password at the first sign-in: every page redirects to `/admin/password` until a password of **at least 12 characters**, different from the temporary one, is saved.
- The session cookie `TRIMME_SESSION` is `Secure`, `HttpOnly` and `SameSite=Lax`; sessions end after **30 minutes** without activity. All forms carry a CSRF token. Sign out with the **Sign out** button (`POST /admin/logout`).

**Admin: clients** (`/admin/clients`, role `ADMIN`)

- The first admin is created at start-up from `app.admin.email` and `app.admin.initial-password` if no account has that email.
- **Create client:** team name and email (the user ID). The account gets the temporary password `app.accounts.temp-password` (default `admin123`), which is emailed to the client (Spring Mail; locally Mailpit). If the email cannot be sent, the account is still created and the page says so, so the admin can pass the password on another way.
- **Disable:** the client can no longer sign in and all its keys stop working at once. Admin accounts cannot be disabled here. The page also shows how many guest sessions are active.

**API keys** (`/admin/keys`, roles `CLIENT` and `ADMIN`)

- The list shows each key's name, prefix and last 4 characters, created and last used time (updated at most once a minute) and status (`active`, `revoked`, `expired`).
- **Generate:** give the key a name (unique among your active keys). The full key is shown **once**, with **Copy** (clipboard) and **Download** (`trimme-<name>.env` containing `TRIMME_API_KEY=<key>`, built in the browser). The page is sent with `Cache-Control: no-store`; no page or endpoint ever shows the key again.
- **Renew:** creates a new key with the same name (shown once); the old key keeps working for `app.keys.renew-overlap` (default 7 days) and is then refused, so you can switch without downtime.
- **Revoke:** the key stops working immediately.
- You only ever see and change your own keys; another client's key id answers `404`.

## Guest access and Swagger sandbox

Only when `app.environment=sandbox` (never in `prod`, whatever `app.guest.enabled` says):

- **Swagger UI** at `/swagger-ui.html` (API description at `/v3/api-docs`) describes `/api/**`. Use **Authorize** with a `tm_test_` key. In `prod` both paths answer `404`.
- **Try as guest:** the sign-in page has a **Try as guest** button. It creates a guest account and shows a guest key once (Copy / Download `trimme-guest.env`), then links to Swagger UI. No sign-up is needed.
- Guest limits: the key and the guest session end after **2 hours** (absolute); **1 API request per second** (`429` with `Retry-After: 1`); at most **20 links**; at most **10 guest sign-ups per hour** per client IP (the IP is kept only as a keyed hash in Redis for an hour). If Redis cannot be reached, guest API calls get `503` and new guests are refused; normal keys are not affected.
- Every 5 minutes a job ends guests whose key has run out: their links are deleted (they answer `410`), the key is revoked and the guest account disabled.

## Configuration

Settings can be given as environment variables (relaxed binding, shown below) or as normal Spring properties.

| Property | Environment variable | Default | Description |
|---|---|---|---|
| `app.environment` | `APP_ENVIRONMENT` | `prod` | `sandbox` (keys `tm_test_`) or `prod` (keys `tm_live_`). Any other value stops start-up |
| `app.base-url` | `APP_BASE_URL` | `http://localhost:8080` | Public base URL used to build `shortUrl` and `Location`. Must have a host. **Must be `https://` in `prod`** |
| `app.security.bootstrap-client-key` | `APP_SECURITY_BOOTSTRAP_CLIENT_KEY` | empty | Optional key of a `bootstrap` client created at start-up. Must match the environment prefix; the application refuses to start otherwise. Never logged |
| `app.admin.email` | `APP_ADMIN_EMAIL` | empty | Email of the first portal admin, created at start-up if missing. When empty, no admin is created |
| `app.admin.initial-password` | `APP_ADMIN_INITIAL_PASSWORD` | empty | The admin's first password; must be changed at the first sign-in. Never logged |
| `app.accounts.temp-password` | `APP_ACCOUNTS_TEMP_PASSWORD` | `admin123` | Temporary password of new client accounts |
| `app.keys.renew-overlap` | `APP_KEYS_RENEW_OVERLAP` | `P7D` | How long a renewed key keeps working |
| `app.guest.enabled` | `APP_GUEST_ENABLED` | `true` | Guest access (only ever active in `sandbox`) |
| `app.guest.ttl` | `APP_GUEST_TTL` | `PT2H` | Life of a guest key and session |
| `app.guest.rate-per-second` | `APP_GUEST_RATE_PER_SECOND` | `1` | API requests per second per guest key |
| `app.guest.max-links` | `APP_GUEST_MAX_LINKS` | `20` | Links per guest |
| `app.guest.signups-per-hour` | `APP_GUEST_SIGNUPS_PER_HOUR` | `10` | Guest sign-ups per hour per client IP |
| `app.guest.ip-hash-key` | `APP_GUEST_IP_HASH_KEY` | random per start | Key for hashing client IPs. Set it when running several instances |
| `spring.mail.host` / `.port` | `SPRING_MAIL_HOST` / `SPRING_MAIL_PORT` | not set | Mail server for temporary passwords (Mailpit `mailpit:1025` in Docker) |
| `app.clicks.flush-interval` | `APP_CLICKS_FLUSH_INTERVAL` | `PT1S` | How often pending click counts are written to PostgreSQL |
| `app.clicks.token-ttl` | `APP_CLICKS_TOKEN_TTL` | `PT10M` | How long Redis remembers each click's one-time token. A click that fell back to PostgreSQL during a Redis stall is reconciled only if Redis is back within this time. Shorter uses less Redis memory (one small key per click while it lives, about 60–90 MB per 1 000 clicks/s at 10 minutes); longer covers longer outages. At least 1 second |
| `spring.datasource.url` | `SPRING_DATASOURCE_URL` | `jdbc:postgresql://localhost:5432/${POSTGRES_DB:urlshortener}` | PostgreSQL connection |
| `spring.datasource.username` | `POSTGRES_USER` / `SPRING_DATASOURCE_USERNAME` | `urlshortener` | |
| `spring.datasource.password` | `POSTGRES_PASSWORD` / `SPRING_DATASOURCE_PASSWORD` | empty | |
| `spring.data.redis.host` / `.port` | `SPRING_DATA_REDIS_HOST` / `SPRING_DATA_REDIS_PORT` | `localhost` / `6379` | Redis connection. Command timeout is 50 ms, connect timeout 500 ms |
| `server.port` | `SERVER_PORT` | `8080` | HTTP port |

Fixed in code or `application.yml`: link cache TTL 48 hours, cache purge reconciliation every 5 seconds, guest expiry every 5 minutes, request body limit 8 KiB, at most 5 attempts to generate a free code, portal session timeout 30 minutes, sign-in lockout 5 failures / 15 minutes, BCrypt strength 10.

Actuator exposes `health`, `info` and `prometheus` without a key. The Redis health indicator is switched off on purpose, so a Redis outage does not take an instance out of service.

## Behaviour worth knowing

- **Fast redirects.** An active link is served from Redis (`link:<code>`); a cache miss reads PostgreSQL and fills the cache. A deleted link is cached as a "gone" marker, so it cannot come back from the cache.
- **Every click counted.** Each `302` to a `GET` increments a Redis counter. Every second each instance moves the pending counts into a batch and applies it to PostgreSQL exactly once (a primary-key guard on the batch id), so several instances and retries never double count. Link details flush pending counts first, so they always show every click served so far.
- **Redis down.** Redirects, creates and details keep working from PostgreSQL, clicks are added directly to PostgreSQL, and the metric `urls_cache_requests_total{result="error"}` rises. Delete answers `503` until the cache entry can be replaced. If a click cannot be recorded in Redis or PostgreSQL, the redirect returns `503` instead of serving an uncounted click.
- **PostgreSQL down.** `/api/**` returns `503`. Redirects of cached links are still served and counted in Redis; others return `503`.
- **Privacy.** Only counters are stored: no IP address, user agent, referrer, cookie or per-click record. Tomcat's access log is off.
- **TLS** ends at the Caddy proxy. The application speaks plain HTTP and takes the client IP and `https` scheme from `X-Forwarded-*` headers sent by a proxy on a private network (Tomcat's default trusted proxies); short links are still built only from `app.base-url`.

## Limitations

- **No rate limiting or quotas for normal keys** (only guest keys are limited). A leaked key can create links until it is revoked in the portal.
- **Portal sessions live in memory.** With more than one instance, `/admin` needs sticky routing; a restart signs everyone out.
- **No password reset by email.** An admin creates a new account; a locked account unlocks after 15 minutes.
- **No update, expiry, listing, search or bulk create.** `PATCH` returns `405`, and `expiresInSeconds` in a request is ignored.
- **No CORS.** The API is meant to be called by servers, not by browsers.
- **Targets are not scanned** for malware or phishing, and private or internal hosts are allowed.
- **Exactly-once limits.** A click that fell back to PostgreSQL during a Redis stall is reconciled by the instance
  that served it, within the token lifetime (`app.clicks.token-ttl`, default 10 minutes). If that instance stops first, or Redis is out for longer,
  such a click can be counted twice; it is never lost.
- **Click loss window.** After a hard crash of Redis, up to about one second of pending click counts can be lost (links and deletes are not affected). Graceful restarts lose nothing.
- **Body size limit** is checked through the `Content-Length` header only; chunked bodies are left to the container limits.
- Link details always show the PostgreSQL count only when Redis is down, so clicks still pending in Redis appear again once Redis is back.
- The service has no circuit breaker; with Redis unreachable each redirect can wait up to the 50 ms Redis timeout before falling back.

### Open review findings

Four reviews describe the code: [`docs/review.md`](docs/review.md) (v1a API),
[`docs/review-v1b.md`](docs/review-v1b.md) (client portal), [`docs/review-v1.1.md`](docs/review-v1.1.md)
(hardening, approved after two fix rounds) and [`docs/review-v1.1.1.md`](docs/review-v1.1.1.md) (metrics fix).

Done in v1.1 (from the v1a review):

- **B1 (partly):** integration tests for a Redis outage (`RedisDownIT`), a Redis stall with late commands
  (`RedisPauseIT`), parallel creation of one alias (`ParallelAliasIT`: exactly one `201`, the rest `409`) and the
  exactly-once click flush (`ClickFlushIT`); unit tests for `LinkService`, `ClickService` and `ClickBuffer`.
- **M2:** Lettuce rejects commands while Redis is disconnected. Each click also carries a one-time token: Redis
  counts it only once (a resend after reconnecting is ignored), and a click that fell back to PostgreSQL because Redis
  timed out is taken back from PostgreSQL if Redis ran it late. `RedisPauseIT` proves it (it fails without the fix).
  The token lifetime is configurable (`app.clicks.token-ttl`).
- **M3:** the Hikari connection timeout is 2 s (a lost database answers `503` quickly); the scheduler pool is 2.

Still open:

- From v1a: PostgreSQL-outage tests (rest of B1); the domain uses the persistence classes directly instead of ports
  (M1, design D1); errors raised outside Spring MVC are not `application/problem+json` (M4); the 8 KiB body limit does
  not cover chunked request bodies (M5).
- From the portal review: a disabled client's open portal session keeps working until it times out (M2); no
  MockMvc tests of their own for sign-in, lockout and the password change (M3).
- From the v1.1 review (minor): no metric yet for live click tokens and unreconciled clicks, and Redis is not sized
  from a load test (each click keeps a token key for `app.clicks.token-ttl`); very short token lifetimes make
  reconciliation rare; the token is deleted before the PostgreSQL correction, so a rare click can still be counted
  twice; `docs/design.md` §9.3 does not describe the token step yet.
- From the v1.1.1 review (minor): link counts recorded before the upgrade stay under the old name `urls_total`;
  `PrometheusMetricsIT` does not cover sign-in and collision metrics; `docs/change-impact.md` lists an
  `api_rate_limited_total` metric that was never implemented (guest limits show as HTTP `429` only).

## Build and test

Needs JDK 21+ and **Docker running** (tests start throwaway PostgreSQL 17 and Redis 8 containers with Testcontainers). Run from the repository root (the folder with `pom.xml`); reports are written to its `target/` folder.

```bash
cd ~/workspace/url-shortener                               # <folder you cloned into>/url-shortener
./mvnw verify                                              # unit + integration tests, JaCoCo, Checkstyle, SpotBugs
./mvnw verify -Pacceptance -Dacceptance.groups=greenfield,adminui  # Cucumber acceptance: v1a API and v1b portal
```

Windows PowerShell: `.\mvnw.cmd verify` and `.\mvnw.cmd verify -Pacceptance "-Dacceptance.groups=greenfield,adminui"`
(the quotes keep PowerShell from splitting the argument); in WSL use the commands above.

| Tests | Where | Report |
|---|---|---|
| Unit (`*Test.java`) | `src/test/java` | `target/surefire-reports` |
| Integration (`*IT.java`, real PostgreSQL and Redis) | `src/test/java` | `target/failsafe-reports`, coverage in `target/site/jacoco/index.html` |
| Acceptance (Cucumber, human-owned contract) | `src/test/resources/features/<release>/TRIM-nn-*.feature` | `target/cucumber-reports/acceptance.html` |

The test configuration (`src/test/resources/application.properties`) sets `app.environment=sandbox` and `app.security.bootstrap-client-key=tm_test_AcceptanceTestKey000000000000000`, which is the key the acceptance tests use, and the admin email and initial password that the portal acceptance steps (`PortalSteps`) sign in with.

What humans own in this repository: the acceptance features and steps, `pom.xml`, database migrations, `docs/EPIC.md`, `Dockerfile`, `docker-compose.yml`, `caddy/` and `observability/`.

## Run the whole stack in Docker

`docker-compose.yml` starts the app behind Caddy (HTTPS) together with PostgreSQL, Redis, Mailpit, Prometheus and Grafana. It needs `APP_ADMIN_EMAIL` and `APP_ADMIN_INITIAL_PASSWORD` for the first portal admin.

1. Create `.env` from the template: `cp .env.example .env` (Windows: `copy .env.example .env`), then replace both
   `change-me` values (`POSTGRES_PASSWORD`, `APP_ADMIN_INITIAL_PASSWORD`). `.env` is git-ignored; never commit it.
   Compose refuses to start while a required value is missing.
2. Map the host names (the app and its tools): `echo "127.0.0.1 trimme.test grafana.trimme.test prometheus.trimme.test mail.trimme.test" | sudo tee -a /etc/hosts` (macOS, Linux). Windows, in PowerShell as Administrator: `Add-Content -Path "$env:SystemRoot\System32\drivers\etc\hosts" -Value "127.0.0.1 trimme.test grafana.trimme.test prometheus.trimme.test mail.trimme.test"` (also when Docker runs in WSL: the browser runs in Windows).
3. Start: `docker compose up -d --build`. Stop: `docker compose down`.
4. Optionally trust Caddy's local certificate so the browser accepts `https://trimme.test`:
   `sudo security add-trusted-cert -d -r trustRoot -k /Library/Keychains/System.keychain data/caddy/data/caddy/pki/authorities/local/root.crt` (macOS).
   Windows, in PowerShell as Administrator from the repository folder: `certutil -addstore -f Root data\caddy\data\caddy\pki\authorities\local\root.crt`.

The compose file runs the app with `APP_ENVIRONMENT=sandbox` and `APP_BASE_URL=https://trimme.test`, and does not set a bootstrap key. Either create a key by hand ([`docs/operations.md`](docs/operations.md)) or add `APP_SECURITY_BOOTSTRAP_CLIENT_KEY: tm_test_...` to the `app` service environment.

| What | Where |
|---|---|
| Short links and API | `https://trimme.test/<code>`, `https://trimme.test/api/v1/urls` |
| Client portal, Swagger UI | `https://trimme.test/admin/login`, `https://trimme.test/swagger-ui.html` |
| Mailpit (emails with temporary passwords) | `https://mail.trimme.test` |
| Grafana dashboard | `https://grafana.trimme.test/d/url-shortener/url-shortener` (viewing needs no login; admin `admin`/`admin`, changed at first sign-in) |
| Prometheus | `https://prometheus.trimme.test` |
| PostgreSQL, Redis | `trimme.test:5432`, `trimme.test:6379` |

The tools have their own HTTPS subdomains because the stack sends an HSTS header for `trimme.test`: a browser that has opened the portal refuses plain HTTP on `trimme.test:<port>`. They also answer directly on `http://localhost:8025`, `:3000` and `:9090`.

Through Caddy only `/actuator/health` is public; metrics stay inside the Docker network. Data lives in `data/` (git-ignored) and survives restarts. Redis runs with the append-only file so pending click counts survive a restart.

## Look at the database

Any PostgreSQL client works. A free, quick one for macOS and Windows is **DBeaver Community** (Apache-2.0):
`brew install --cask dbeaver-community` (macOS) or `winget install dbeaver.dbeaver` (Windows). Then *New Database
Connection → PostgreSQL* (let it download the driver once):

| Setting | Docker stack | Local run (`scripts/start-local.sh`) |
|---|---|---|
| Host | `localhost` | `localhost` |
| Port | `5432` | the port the script prints (`5432`, or the next free one, e.g. `5433` while the stack runs) |
| Database / user | `urlshortener` / `urlshortener` | `urlshortener` / `urlshortener` |
| Password | `POSTGRES_PASSWORD` from `.env` | `dev` |

Without installing anything, use `psql` inside the container (Docker stack; for the local run use `trimme-pg`):

```bash
docker exec -it url-shortener-postgres-1 psql -U urlshortener -d urlshortener
```

```sql
select code, url, click_count, created_at from links where deleted_at is null order by created_at desc limit 10;
```

| Table | Contents |
|---|---|
| `links` | Short codes, target URLs, click counts, soft-delete time |
| `clients` | Clients and portal accounts (passwords hashed) |
| `api_keys` | API keys, stored only as SHA-256 hashes |
| `click_flush` | Bookkeeping for exactly-once click counting |
| `flyway_schema_history` | Applied database migrations |

Pending clicks wait in Redis for up to a second before they reach `links.click_count`.

## Observability

Metrics are exposed at `/actuator/prometheus`, tagged `application="url-shortener"`:

| Metric | Meaning |
|---|---|
| `urls_shortened_total` | Links created |
| `urls_redirects_total{result=found\|not_found\|gone}` | Redirect outcomes |
| `urls_redirect_seconds` | Redirect latency histogram |
| `urls_code_collisions_total` | Generated-code collisions |
| `urls_cache_requests_total{result=hit\|miss\|error}` | Redis cache lookups |
| `portal_logins_total{result=success\|failure\|locked}` | Portal sign-ins |
| `portal_guest_signups_total` | Guest accounts created |

Names never end in `_created`: the Prometheus client reserves that suffix and would drop it (`urls.created` became `urls_total` before v1.1.1). `PrometheusMetricsIT` reads `/actuator/prometheus` and checks the link, redirect, cache and guest metric names.

The Grafana dashboard **URL Shortener** has a top row (instance, links created, redirects, redirect p95, 5xx rate), an **API operations** section (create, get details, redirect and delete calls in 24 h, calls per minute, responses by status), link and redirect graphs, cache, JVM and CPU panels. Prometheus, the dashboard and the alerts are described in [`observability/README.md`](observability/README.md). No metric label or log line contains a code, URL, key or client data.

## More documentation

- [`docs/EPIC.md`](docs/EPIC.md): the product owner's epic and stories.
- [`docs/spec.md`](docs/spec.md): functional and non-functional requirements for v1a.
- [`docs/review-v1b.md`](docs/review-v1b.md): code review of the v1b portal and guest access (open follow-ups M2, M3).
- [`docs/review-v1.1.md`](docs/review-v1.1.md): code review of the v1.1 hardening (approved; minor follow-ups).
- [`docs/review-v1.1.1.md`](docs/review-v1.1.1.md): code review of the v1.1.1 metrics fix (approved; minor follow-ups).
- [`docs/change-impact.md`](docs/change-impact.md): impact analysis of the v1b portal and guest access.
- [`docs/design.md`](docs/design.md): the architecture and the scaling path (§20: client portal and guest sandbox). The implementation is deliberately more compact than the design (plain `JdbcClient` and a servlet filter for API keys instead of JPA adapters and Spring Security).
- [`docs/test-plan.md`](docs/test-plan.md): the test plan.
- [`docs/operations.md`](docs/operations.md): creating clients and API keys by hand.

Branches: `main` holds released versions; `feature/urlshortner` is the integration branch for orchestrator run branches (`run/<runId>`).
