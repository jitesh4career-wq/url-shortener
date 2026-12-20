# TrimMe URL Shortener (v1a Link API)

TrimMe is a Spring Boot 4.2 / Java 21 service that creates short links, redirects customers to the original page, and counts every click.

- Client tools call a small JSON API with an **API key** to create, inspect and delete links. Each client sees only its own links.
- Customers open the short links **without a key**. Redirects are served from a Redis cache and every click is counted.
- PostgreSQL is the source of truth (schema by Flyway). Redis holds the link cache and pending click counts.

This is release v1a. The client portal (v1b), changing links and expiry (v2) and bulk create (v3) are not part of it.

## Contents

1. [Run it](#run-it)
2. [Quick start with curl](#quick-start-with-curl)
3. [Endpoints](#endpoints)
4. [Errors](#errors)
5. [Link and alias rules](#link-and-alias-rules)
6. [API keys](#api-keys)
7. [Configuration](#configuration)
8. [Behaviour worth knowing](#behaviour-worth-knowing)
9. [Limitations](#limitations)
10. [Build and test](#build-and-test)
11. [Run the whole stack in Docker](#run-the-whole-stack-in-docker)
12. [Observability](#observability)
13. [More documentation](#more-documentation)

## Run it

You need JDK 21+, a PostgreSQL 17 database and a Redis (7 or 8). Docker is the easiest way to get both:

```bash
docker run -d --name trimme-pg -p 5432:5432 \
  -e POSTGRES_DB=urlshortener -e POSTGRES_USER=urlshortener -e POSTGRES_PASSWORD=dev postgres:17
docker run -d --name trimme-redis -p 6379:6379 redis:8
```

Start the service with a sandbox environment and a bootstrap API key (the key must start with `tm_test_` and contain only letters, digits and underscores):

```bash
export POSTGRES_PASSWORD=dev
export APP_ENVIRONMENT=sandbox
export APP_SECURITY_BOOTSTRAP_CLIENT_KEY="tm_test_$(openssl rand -hex 16)"
echo "$APP_SECURITY_BOOTSTRAP_CLIENT_KEY"      # this is your API key
./mvnw spring-boot:run
```

The service listens on `http://localhost:8080`. Flyway creates the schema at start-up, and the bootstrap client and its key are created idempotently (only the key's SHA-256 hash is stored).

**Why `APP_ENVIRONMENT=sandbox`?** The default environment is `prod`, and `prod` refuses to start unless `app.base-url` is an `https://` URL. For plain local HTTP use `sandbox`. See [Configuration](#configuration).

If Redis is not reachable at start-up the service logs a warning and still starts. Redirects then use PostgreSQL only.

## Quick start with curl

```bash
KEY="$APP_SECURITY_BOOTSTRAP_CLIENT_KEY"

# 1. Create a short link
curl -i -X POST http://localhost:8080/api/v1/urls \
  -H "Authorization: Bearer $KEY" -H 'Content-Type: application/json' \
  -d '{"url":"https://example.com/landing?utm_source=mail"}'

# 2. Open it (no key needed); -i shows the 302 and the Location header
curl -i http://localhost:8080/<code>

# 3. Look at its details and click count
curl -s http://localhost:8080/api/v1/urls/<code> -H "Authorization: Bearer $KEY"

# 4. Delete it
curl -i -X DELETE http://localhost:8080/api/v1/urls/<code> -H "Authorization: Bearer $KEY"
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
curl -i -X POST http://localhost:8080/api/v1/urls \
  -H "Authorization: Bearer $KEY" -H 'Content-Type: application/json' \
  -d '{"url":"https://example.com/a?b=1","alias":"summer-sale"}'
```

```http
HTTP/1.1 201
Location: http://localhost:8080/api/v1/urls/summer-sale
Content-Type: application/json

{"code":"summer-sale","shortUrl":"http://localhost:8080/summer-sale","url":"https://example.com/a?b=1","createdAt":"2026-01-31T10:15:30.123Z"}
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
curl -s http://localhost:8080/api/v1/urls/summer-sale -H "Authorization: Bearer $KEY"
```

```json
{"code":"summer-sale","shortUrl":"http://localhost:8080/summer-sale","url":"https://example.com/a?b=1","createdAt":"2026-01-31T10:15:30.123Z","clickCount":2}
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
curl -i -X DELETE http://localhost:8080/api/v1/urls/summer-sale -H "Authorization: Bearer $KEY"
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
curl -i http://localhost:8080/summer-sale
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
| 500 | `urn:trimme:problem:internal-error` | Unexpected error (generic text; the cause is only in the server log) |
| 503 | `urn:trimme:problem:unavailable` | Database down, no free code, click or cache purge could not be completed |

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

- Keys start with `tm_test_` in the `sandbox` environment and `tm_live_` in `prod`. A key of the other kind is refused.
- A missing, malformed, unknown, revoked or wrong-environment key all give the **same** `401` body and `WWW-Authenticate: Bearer`, so a caller cannot tell why.
- Only the SHA-256 hash of a key is stored. There is no key cache, so a revoked key stops working immediately.
- Each link belongs to the client of the key that created it; other clients get `404`.

There is no portal yet. The platform team creates clients and keys by hand: see [`docs/operations.md`](docs/operations.md). For tests and the sandbox, `app.security.bootstrap-client-key` creates a client named `bootstrap` with that key at start-up.

## Configuration

Settings can be given as environment variables (relaxed binding, shown below) or as normal Spring properties.

| Property | Environment variable | Default | Description |
|---|---|---|---|
| `app.environment` | `APP_ENVIRONMENT` | `prod` | `sandbox` (keys `tm_test_`) or `prod` (keys `tm_live_`). Any other value stops start-up |
| `app.base-url` | `APP_BASE_URL` | `http://localhost:8080` | Public base URL used to build `shortUrl` and `Location`. Must have a host. **Must be `https://` in `prod`** |
| `app.security.bootstrap-client-key` | `APP_SECURITY_BOOTSTRAP_CLIENT_KEY` | empty | Optional key of a `bootstrap` client created at start-up. Must match the environment prefix; the application refuses to start otherwise. Never logged |
| `app.clicks.flush-interval` | `APP_CLICKS_FLUSH_INTERVAL` | `PT1S` | How often pending click counts are written to PostgreSQL |
| `spring.datasource.url` | `SPRING_DATASOURCE_URL` | `jdbc:postgresql://localhost:5432/${POSTGRES_DB:urlshortener}` | PostgreSQL connection |
| `spring.datasource.username` | `POSTGRES_USER` / `SPRING_DATASOURCE_USERNAME` | `urlshortener` | |
| `spring.datasource.password` | `POSTGRES_PASSWORD` / `SPRING_DATASOURCE_PASSWORD` | empty | |
| `spring.data.redis.host` / `.port` | `SPRING_DATA_REDIS_HOST` / `SPRING_DATA_REDIS_PORT` | `localhost` / `6379` | Redis connection. Command timeout is 50 ms, connect timeout 500 ms |
| `server.port` | `SERVER_PORT` | `8080` | HTTP port |

Fixed in code (not configurable): link cache TTL 48 hours, cache purge reconciliation every 5 seconds, request body limit 8 KiB, at most 5 attempts to generate a free code.

Actuator exposes `health`, `info` and `prometheus` without a key. The Redis health indicator is switched off on purpose, so a Redis outage does not take an instance out of service.

## Behaviour worth knowing

- **Fast redirects.** An active link is served from Redis (`link:<code>`); a cache miss reads PostgreSQL and fills the cache. A deleted link is cached as a "gone" marker, so it cannot come back from the cache.
- **Every click counted.** Each `302` to a `GET` increments a Redis counter. Every second each instance moves the pending counts into a batch and applies it to PostgreSQL exactly once (a primary-key guard on the batch id), so several instances and retries never double count. Link details flush pending counts first, so they always show every click served so far.
- **Redis down.** Redirects, creates and details keep working from PostgreSQL, clicks are added directly to PostgreSQL, and the metric `urls_cache_requests_total{result="error"}` rises. Delete answers `503` until the cache entry can be replaced. If a click cannot be recorded in Redis or PostgreSQL, the redirect returns `503` instead of serving an uncounted click.
- **PostgreSQL down.** `/api/**` returns `503`. Redirects of cached links are still served and counted in Redis; others return `503`.
- **Privacy.** Only counters are stored: no IP address, user agent, referrer, cookie or per-click record. Tomcat's access log is off.
- **TLS** ends at the Caddy proxy. The application speaks plain HTTP and does not read `X-Forwarded-*` headers.

## Limitations

- **No rate limiting or quotas.** A leaked key can create links until it is revoked.
- **No client portal or key management.** Keys are created by hand ([`docs/operations.md`](docs/operations.md)).
- **No update, expiry, listing, search or bulk create.** `PATCH` returns `405`, and `expiresInSeconds` in a request is ignored.
- **No CORS.** The API is meant to be called by servers, not by browsers.
- **Targets are not scanned** for malware or phishing, and private or internal hosts are allowed.
- **Click loss window.** After a hard crash of Redis, up to about one second of pending click counts can be lost (links and deletes are not affected). Graceful restarts lose nothing.
- **Body size limit** is checked through the `Content-Length` header only; chunked bodies are left to the container limits.
- Link details always show the PostgreSQL count only when Redis is down, so clicks still pending in Redis appear again once Redis is back.
- The service has no circuit breaker; with Redis unreachable each redirect can wait up to the 50 ms Redis timeout before falling back.

### Open review findings (v1a)

The orchestrator's reviewer accepted the behaviour (all 27 acceptance scenarios and 7 integration tests pass) but
asked for more work before production. The full list is in [`docs/review.md`](docs/review.md); the main items:

- **B1:** many tests from [`docs/test-plan.md`](docs/test-plan.md) are not written yet: Redis and PostgreSQL outage
  tests, exactly-once flush tests, parallel alias creation, and unit tests for the services.
- **M1:** the domain uses the persistence classes directly instead of ports (design D1).
- **M2:** Lettuce is not set to reject commands while Redis is disconnected, so a click can be counted twice
  during Redis trouble.
- **M3:** the Hikari connection timeout and a scheduler pool of 2 or more are not configured.
- **M4:** errors raised outside Spring MVC are not returned as `application/problem+json`.
- **M5:** the 8 KiB body limit does not cover chunked request bodies (see above).

## Build and test

Needs JDK 21+ and **Docker running** (tests start throwaway PostgreSQL 17 and Redis 8 containers with Testcontainers).

```bash
./mvnw verify                                              # unit + integration tests, JaCoCo, Checkstyle, SpotBugs
./mvnw verify -Pacceptance -Dacceptance.groups=greenfield  # Cucumber acceptance scenarios for v1a
```

| Tests | Where | Report |
|---|---|---|
| Unit (`*Test.java`) | `src/test/java` | `target/surefire-reports` |
| Integration (`*IT.java`, real PostgreSQL and Redis) | `src/test/java` | `target/failsafe-reports`, coverage in `target/site/jacoco/index.html` |
| Acceptance (Cucumber, human-owned contract) | `src/test/resources/features/<release>/TRIM-nn-*.feature` | `target/cucumber-reports/acceptance.html` |

The test configuration (`src/test/resources/application.properties`) sets `app.environment=sandbox` and `app.security.bootstrap-client-key=tm_test_AcceptanceTestKey000000000000000`, which is the key the acceptance tests use.

What humans own in this repository: the acceptance features and steps, `pom.xml`, database migrations, `docs/EPIC.md`, `Dockerfile`, `docker-compose.yml`, `caddy/` and `observability/`.

## Run the whole stack in Docker

`docker-compose.yml` starts the app behind Caddy (HTTPS) together with PostgreSQL, Redis, Mailpit, Prometheus and Grafana. It is shared with the later client portal (v1b), so it still asks for `APP_ADMIN_EMAIL` and `APP_ADMIN_INITIAL_PASSWORD`; v1a ignores them.

1. Create a `.env` file next to `docker-compose.yml` with at least `POSTGRES_PASSWORD`, `APP_ADMIN_EMAIL` and `APP_ADMIN_INITIAL_PASSWORD` (copy `.env.example` if present).
2. Map the host name: `echo "127.0.0.1 trimme.test" | sudo tee -a /etc/hosts`.
3. Start: `docker compose up -d --build`. Stop: `docker compose down`.
4. Optionally trust Caddy's local certificate so the browser accepts `https://trimme.test`:
   `sudo security add-trusted-cert -d -r trustRoot -k /Library/Keychains/System.keychain data/caddy/data/caddy/pki/authorities/local/root.crt` (macOS).

The compose file runs the app with `APP_ENVIRONMENT=sandbox` and `APP_BASE_URL=https://trimme.test`, and does not set a bootstrap key. Either create a key by hand ([`docs/operations.md`](docs/operations.md)) or add `APP_SECURITY_BOOTSTRAP_CLIENT_KEY: tm_test_...` to the `app` service environment.

| What | Where |
|---|---|
| Short links and API | `https://trimme.test/<code>`, `https://trimme.test/api/v1/urls` |
| Prometheus, Grafana | `http://trimme.test:9090`, `http://trimme.test:3000` |
| PostgreSQL, Redis | `trimme.test:5432`, `trimme.test:6379` |

Through Caddy only `/actuator/health` is public; metrics stay inside the Docker network. Data lives in `data/` (git-ignored) and survives restarts. Redis runs with the append-only file so pending click counts survive a restart.

## Observability

Metrics are exposed at `/actuator/prometheus`, tagged `application="url-shortener"`:

| Metric | Meaning |
|---|---|
| `urls_created_total` | Links created |
| `urls_redirects_total{result=found\|not_found\|gone}` | Redirect outcomes |
| `urls_redirect_seconds` | Redirect latency histogram |
| `urls_code_collisions_total` | Generated-code collisions |
| `urls_cache_requests_total{result=hit\|miss\|error}` | Redis cache lookups |

Prometheus, the Grafana dashboard and the alerts are described in [`observability/README.md`](observability/README.md). No metric label or log line contains a code, URL, key or client data.

## More documentation

- [`docs/EPIC.md`](docs/EPIC.md): the product owner's epic and stories.
- [`docs/spec.md`](docs/spec.md): functional and non-functional requirements for v1a.
- [`docs/design.md`](docs/design.md): the architecture and the scaling path. The implementation is deliberately more compact than the design (plain `JdbcClient` and a servlet filter for API keys instead of JPA adapters and Spring Security).
- [`docs/test-plan.md`](docs/test-plan.md): the test plan.
- [`docs/operations.md`](docs/operations.md): creating clients and API keys by hand.

Branches: `main` holds released versions; `feature/urlshortner` is the integration branch for orchestrator run branches (`run/<runId>`).
