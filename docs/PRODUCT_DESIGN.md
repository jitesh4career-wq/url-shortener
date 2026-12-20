# TrimMe URL Shortener — Product Design

| Field | Value |
|---|---|
| Product | **TrimMe**, a URL shortener with a client portal (Spring Boot service, repository `url-shortener`) |
| Status | Product finalization: agreed by the product team before the build |
| Date | 2026-12-19 |
| Input | Product epic: [`EPIC.md`](EPIC.md) |
| Role in the build | The target picture for the product team. The SDLC orchestrator builds the product from the epic's release requirements: its analyst writes `docs/spec.md` and its architect writes `docs/design.md`. Where they differ from this document, the acceptance tests decide. |

## Contents

- [1. Purpose and releases](#1-purpose-and-releases)
- [2. Scope decisions](#2-scope-decisions)
- [3. Requirements](#3-requirements)
- [4. API and portal](#4-api-and-portal)
- [5. Architecture](#5-architecture)
- [6. Class diagram](#6-class-diagram)
- [7. Sequence diagrams](#7-sequence-diagrams)
- [8. Data model](#8-data-model)
- [9. Key design decisions](#9-key-design-decisions)
- [10. Security and privacy](#10-security-and-privacy)
- [11. Errors](#11-errors)
- [12. Configuration and environments](#12-configuration-and-environments)
- [13. Local environment and data](#13-local-environment-and-data)
- [14. Observability](#14-observability)
- [15. Testing strategy](#15-testing-strategy)
- [16. Scaling beyond the prototype](#16-scaling-beyond-the-prototype)
- [17. Out of scope](#17-out-of-scope)
- [18. Open questions](#18-open-questions)

---

## 1. Purpose and releases

TrimMe turns long URLs into short links, redirects them fast, and lets each client team manage its own API keys.
Locally it runs at `https://trimme.test`.

| Release | Increment | Content | Built by | Contract |
|---|---|---|---|---|
| **v1** (1.0.0) | **v1a Link API** | Create (optional alias), redirect, details with click count, delete; API-key security; HTTPS; Redis cache; observability | Orchestrator run 1, `--mode=api` (agents called through the Claude API) | Cucumber `@greenfield` |
| | **v1b Client portal** | Admin creates clients; sign in / out with first-login password reset; generate, renew, revoke API keys; Swagger sandbox | Orchestrator run 2, `--mode=chat` (agent prompts run in a chat assistant) | Cucumber `@adminui` (written before run 2) |
| **v2** (1.1.0) | Update and expiry | Change a link's target; optional expiry (`410` after expiry) | Orchestrator, brownfield | Cucumber `@brownfield` |
| **v3** (1.2.0) | Bulk | Create many short links in one request | Orchestrator | Written before the build |

Building v1 in two runs keeps each run small and shows both orchestrator modes under the same governance (task
graph, gates, approvals, audit). The paths, field names and status codes fixed by the acceptance tests are **not
negotiable**; the internals are.

---

## 2. Scope decisions

| Capability | Release | Reason |
|---|---|---|
| Create, alias, redirect, details, delete | v1a | The smallest useful link service |
| API key per client, link ownership | v1a | Only known teams may create and manage links; added later it would break v1 clients |
| HTTPS | v1a | Links are public; plain HTTP is not acceptable |
| Redis cache for redirects (48 h) | v1a | Redirects outnumber creates about 100 to 1; repeat clicks must not touch the database |
| Client portal and Swagger sandbox | v1b | Teams onboard themselves without the platform team |
| Change the target URL, expiry | v2 | Fix links without reprinting; time-limited campaigns |
| Bulk create | v3 | Campaigns with hundreds of links |
| Self sign-up, listing and searching links, daily statistics, top links | Left out | Not needed by the first users |
| Analytics on location, device, browser, language or referrer | Left out | Needs personal data; conflicts with the privacy rule |
| Custom domains, billing, QR codes | Left out | Not part of this product |

---

## 3. Requirements

### 3.1 Functional

| ID | Release | Requirement |
|---|---|---|
| F1 | v1a | Create: `POST /api/v1/urls` → `201`, `Location` header, body with `code`, `shortUrl`, `url`, `createdAt` |
| F2 | v1a | Generated code: 7 characters `[A-Za-z0-9]`, unique, not guessable in sequence |
| F3 | v1a | Optional `alias`: 3–32 characters `[A-Za-z0-9_-]`, used as the code; taken → `409`; invalid or reserved → `400` |
| F4 | v1a | Redirect `GET /{code}`: public; `302` with `Location`; counts the click |
| F5 | v1a | Details `GET /api/v1/urls/{code}`: `code`, `shortUrl`, `url`, `createdAt`, `clickCount` (exact, including clicks not yet written to the database) |
| F6 | v1a | Delete `DELETE /api/v1/urls/{code}`: `204`; afterwards redirect and details return `410`, even if the link was cached; unknown code `404` |
| F7 | v1a | Only absolute `http`/`https` URLs, at most 2048 characters; anything else `400` |
| F8 | v1a | Errors as RFC 7807 Problem Details; no stack traces |
| F9 | v1a | `/api/v1/**` needs `Authorization: Bearer <api-key>`; missing, unknown, expired or revoked key → `401`; another client's link → `403` |
| F10 | v1a | HTTPS only; HTTP redirected to HTTPS; HSTS header |
| F11 | v1a | Redis cache `code → url` for 48 hours, filled on create and on a cache miss; evicted on delete; fails open to the database |
| F12 | v1b | Admin creates a client (name, email = user ID); a temporary password is emailed; admin can disable a client (its keys stop working) |
| F13 | v1b | Portal sign in / sign out; first sign-in forces a new password; 30-minute idle timeout; 5 failed sign-ins lock the account for 15 minutes |
| F14 | v1b | Generate a named API key: shown once, with Copy and Download; afterwards only name, last 4 characters, created and last-used dates |
| F15 | v1b | Renew: new key (shown once); the old key stops 7 days later. Revoke: stops at once |
| F16 | v1b | Swagger UI and the OpenAPI document only in the sandbox; sandbox keys `tm_test_…`, live keys `tm_live_…`; a key from the wrong environment → `401` |
| F17 | v2 | Update `PATCH /api/v1/urls/{code}`: change `url` and/or expiry; `200`; the next redirect uses the new target (cache evicted) |
| F18 | v2 | Optional `expiresInSeconds` (positive integer, else `400`); response has `expiresAt`; after expiry redirect returns `410`, even from the cache; cache TTL capped at the expiry |
| F19 | v3 | Bulk create `POST /api/v1/urls/bulk`: 1–100 items; one result per item in input order; a bad item does not stop the others |

### 3.2 Non-functional

| Area | Target |
|---|---|
| Stack | Java 21, Spring Boot 4.2, Maven Wrapper; Spring Security; Thymeleaf; constructor injection; records for DTOs |
| Storage | PostgreSQL 17; schema only via Flyway migrations; tests use a throwaway PostgreSQL container (Testcontainers) |
| Cache | Redis 8 through Spring Data Redis; tests use a throwaway Redis container |
| Performance (single instance) | Redirect p95 < 50 ms, cached < 10 ms; create p95 < 100 ms at 100 requests/s |
| Quality | `./mvnw verify` green: unit tests, line coverage ≥ 80 %, Checkstyle, SpotBugs |
| Privacy | No IP address, user agent or other personal data of people who click is stored or logged; only a click count per link |
| Operability | Health and readiness probes, Prometheus metrics, Grafana dashboard and alerts, structured logs |
| Look and feel | Portal: plain HTML and CSS, white with green accents (GitHub-like); no JavaScript framework |

---

## 4. API and portal

### 4.1 Link API

| Method | Path | Release | Auth | Success | Errors |
|---|---|---|---|---|---|
| `GET` | `/{code}` | v1a | **Public** | `302` + `Location` | `404` unknown, `410` deleted or expired |
| `POST` | `/api/v1/urls` | v1a (+v2 expiry) | Bearer key | `201` + `Location` | `400`, `401`, `409` alias taken |
| `GET` | `/api/v1/urls/{code}` | v1a | Bearer key | `200` | `401`, `403`, `404`, `410` deleted |
| `DELETE` | `/api/v1/urls/{code}` | v1a | Bearer key | `204` | `401`, `403`, `404` |
| `PATCH` | `/api/v1/urls/{code}` | v2 | Bearer key | `200` | `400`, `401`, `403`, `404`, `410` |
| `POST` | `/api/v1/urls/bulk` | v3 | Bearer key | `200` (result per item) | `400`, `401` |
| `GET` | `/actuator/health` | v1a | Public | `200` | — |

### 4.2 Portal (Thymeleaf, session sign-in)

| Path | Who | Page or action |
|---|---|---|
| `GET /admin/login`, `POST /admin/login` | Anyone | Sign-in form (email, password) |
| `POST /admin/logout` | Signed in | Sign out |
| `GET/POST /admin/password` | Signed in | Choose a new password (forced on first sign-in) |
| `GET /admin/keys` | Client | API keys: name, `tm_test_…abcd`, created, last used, status; buttons Generate, Renew, Revoke |
| `POST /admin/keys` | Client | Generate → result page with the full key once, **Copy** and **Download** (`trimme-<name>.env`, made in the browser) |
| `POST /admin/keys/{id}/renew`, `/revoke` | Client | Renew (old key ends in 7 days) or revoke (ends now) |
| `GET /admin/clients`, `POST /admin/clients` | Admin | List clients; create a client (name, email) → temporary password emailed |
| `POST /admin/clients/{id}/disable` | Admin | Disable a client and its keys |
| `GET /swagger-ui.html`, `/v3/api-docs` | Anyone, **sandbox only** | Interactive API page; the client pastes a sandbox key under *Authorize* |

```text
┌──────────────────────────────────────────────────────────────┐
│ TrimMe                                   jane@team.example ▾ │
├──────────────────────────────────────────────────────────────┤
│ API keys                                  [ Generate key ]   │
│ ──────────────────────────────────────────────────────────── │
│ marketing-tool   tm_test_••••7Qf2   created 19 Dec   used 2m │
│                                       [ Renew ]  [ Revoke ]  │
│ Try the API in the sandbox →                                 │
└──────────────────────────────────────────────────────────────┘
```

### 4.3 Examples

**Create** (`alias` optional; `expiresInSeconds` is an optional v2 field)
```http
POST /api/v1/urls
Authorization: Bearer tm_test_8fK2pQ9xLmN4vB7cR1sT6yU3wZ0aE5dH
Content-Type: application/json

{"url": "https://example.com/docs?id=42", "alias": "docs-42"}
```
```http
HTTP/1.1 201 Created
Location: https://trimme.test/docs-42

{"code": "docs-42", "shortUrl": "https://trimme.test/docs-42", "url": "https://example.com/docs?id=42",
 "createdAt": "2026-12-19T10:15:00Z"}
```

**Redirect** (no key)
```http
GET /docs-42
```
```http
HTTP/1.1 302 Found
Location: https://example.com/docs?id=42
Cache-Control: no-store
```

**Details**
```json
{"code": "docs-42", "shortUrl": "https://trimme.test/docs-42", "url": "https://example.com/docs?id=42",
 "createdAt": "2026-12-19T10:15:00Z", "clickCount": 2}
```

**Update** (v2; every field optional; `"expiresInSeconds": null` removes the expiry)
```http
PATCH /api/v1/urls/docs-42
Authorization: Bearer tm_test_…

{"url": "https://example.com/docs/v2", "expiresInSeconds": 86400}
```

**Bulk create** (v3)
```json
{"created": 2, "failed": 1, "results": [
  {"index": 0, "status": 201, "link": {"code": "aB3xY9k", "shortUrl": "https://trimme.test/aB3xY9k"}},
  {"index": 1, "status": 400, "problem": {"title": "Invalid URL", "detail": "Only http and https URLs are allowed."}},
  {"index": 2, "status": 201, "link": {"code": "c-page", "shortUrl": "https://trimme.test/c-page"}}]}
```

**Error**
```http
HTTP/1.1 401 Unauthorized
WWW-Authenticate: Bearer
Content-Type: application/problem+json

{"type": "https://trimme.test/problems/unauthorized", "title": "API key missing or invalid", "status": 401}
```

### 4.4 Validation rules

| Field | Rule | Error |
|---|---|---|
| `url` | Required on create, optional on update; absolute URI; scheme `http` or `https`; has a host; ≤ 2048 characters; no user-info | `400` |
| `alias` | Optional; 3–32 characters `[A-Za-z0-9_-]`; not reserved (`api`, `admin`, `actuator`, `health`, `error`, `swagger-ui`, `v3`, …) | `400`; taken → `409` |
| `expiresInSeconds` | Optional; integer ≥ 1; `null` allowed in update | `400` |
| `items` | 1–100 entries, each validated like a create | `400` only if the list itself is invalid |
| Portal password | At least 12 characters; not the temporary password | Form error |

---

## 5. Architecture

Hexagonal (ports and adapters): the domain knows nothing about HTTP, Redis or the database.

```mermaid
flowchart LR
    User([Browser / client tool])
    CADDY[Caddy<br/>HTTPS, HTTP→HTTPS]
    subgraph app [TrimMe app]
        subgraph web [web - inbound adapters]
            RC[RedirectController<br/>GET /code, public]
            UC[UrlController<br/>/api/v1/urls, Bearer key]
            PORTAL[Portal controllers<br/>/admin, Thymeleaf, session]
            SW[Swagger UI<br/>sandbox only]
            SEC[Security<br/>API-key filter, form login]
        end
        subgraph domain [domain - business rules]
            SVC[ShortUrlService]
            KEYS[ApiKeyService]
            ACC[AccountService]
            GEN[CodeGenerator]
        end
        subgraph out [outbound adapters]
            REPO[JPA repositories]
            CACHE[RedisLinkCache<br/>RedisClickBuffer]
            MAIL[SmtpMailer]
        end
    end
    DB[(PostgreSQL)]
    RD[(Redis)]
    MP[Mailpit<br/>local inbox]
    User --> CADDY --> SEC
    SEC --> RC
    SEC --> UC
    SEC --> PORTAL
    SEC --> SW
    RC --> SVC
    UC --> SVC
    PORTAL --> KEYS
    PORTAL --> ACC
    SEC --> KEYS
    SVC --> GEN
    SVC --> REPO
    SVC --> CACHE
    KEYS --> REPO
    ACC --> REPO
    ACC --> MAIL
    REPO --> DB
    CACHE --> RD
    MAIL --> MP
```

| Package | Contents | Depends on |
|---|---|---|
| `…api` | Link and redirect controllers, request / response records, Problem Details handler | `domain` |
| `…portal` | Thymeleaf controllers, form records, templates in `src/main/resources/templates` (v1b) | `domain` |
| `…security` | Two filter chains: Bearer API key for `/api/**`, form login for `/admin/**`; public redirect | `domain` |
| `…domain` | `ShortUrl`, `Client`, `ApiKey`, services, ports (`ShortUrlRepository`, `LinkCache`, `ClickBuffer`, `ApiKeyRepository`, `ClientRepository`, `Mailer`), generator, validator | nothing (plain Java + `java.time`) |
| `…persistence` | JPA entities and repositories, Redis cache and click buffer, port implementations | `domain` |
| `…config` | `AppProperties`, `Clock`, scheduled jobs (click flush), bootstrap of the admin and the bootstrap key | all |

---

## 6. Class diagram

```mermaid
classDiagram
    class ShortUrlService {
        +create(ClientId owner, String url, String alias, Long expiresInSeconds) ShortUrl
        +resolveForRedirect(String code) String
        +find(ClientId caller, String code) ShortUrlView
        +delete(ClientId caller, String code)
        +update(ClientId caller, String code, UrlUpdate) ShortUrl
    }
    class ApiKeyService {
        +generate(ClientId, String name, Environment) NewApiKey
        +renew(ClientId, KeyId) NewApiKey
        +revoke(ClientId, KeyId)
        +authenticate(String rawKey) Optional~ClientId~
    }
    class AccountService {
        +createClient(String name, String email) Client
        +changePassword(ClientId, String current, String next)
        +disable(ClientId)
    }
    class LinkCache {
        <<interface>>
        +get(String code) Optional~CachedLink~
        +put(String code, CachedLink link, Duration ttl)
        +evict(String code)
    }
    class ClickBuffer {
        <<interface>>
        +increment(String code)
        +pending(String code) long
        +drain() Map~String,Long~
    }
    class ShortUrl {
        <<record>>
        String code
        String url
        ClientId owner
        Instant createdAt
        Instant deletedAt
        Instant expiresAt
        long clickCount
    }
    class ApiKey {
        <<record>>
        KeyId id
        ClientId owner
        String name
        String hash
        String last4
        Environment environment
        Instant createdAt
        Instant lastUsedAt
        Instant endsAt
        Instant revokedAt
        +isActive(Instant now) boolean
    }
    class Client {
        <<record>>
        ClientId id
        String name
        String email
        String passwordHash
        Role role
        boolean mustChangePassword
        boolean enabled
    }
    ShortUrlService --> LinkCache
    ShortUrlService --> ClickBuffer
    ShortUrlService --> ShortUrlRepository
    ApiKeyService --> ApiKeyRepository
    AccountService --> ClientRepository
    AccountService --> Mailer
    ApiKey --> Client
    ShortUrl --> Client
```

`NewApiKey` holds the raw key only in memory, for the one page that shows it; it is never stored or logged.

---

## 7. Sequence diagrams

### 7.1 Create (with API key)

```mermaid
sequenceDiagram
    actor C as Client tool
    participant F as ApiKeyFilter
    participant K as ApiKeyService
    participant UC as UrlController
    participant S as ShortUrlService
    participant R as ShortUrlRepository
    participant L as LinkCache (Redis)
    C->>F: POST /api/v1/urls, Authorization: Bearer tm_test_…
    F->>K: authenticate(rawKey)
    K->>K: SHA-256(rawKey), look up active key for this environment
    alt no valid key
        F-->>C: 401 Problem Details
    end
    F->>UC: request as client X
    UC->>S: create(X, url, alias)
    S->>R: insert(ShortUrl owner X) (retry on generated-code collision)
    alt alias taken
        S-->>C: 409 Problem Details
    end
    S->>L: put(code, url, 48 h)
    UC-->>C: 201 Created, Location: https://trimme.test/code
```

### 7.2 Redirect (public, cached)

```mermaid
sequenceDiagram
    actor B as Browser
    participant RC as RedirectController
    participant S as ShortUrlService
    participant L as LinkCache (Redis)
    participant R as ShortUrlRepository
    participant CB as ClickBuffer (Redis)
    B->>RC: GET /{code}
    RC->>S: resolveForRedirect(code)
    S->>L: get(code)
    alt cache hit (and not expired, v2)
        L-->>S: url
    else miss, or Redis down
        S->>R: findByCode(code)
        alt unknown
            S-->>B: 404 Problem Details
        else deleted or expired
            S-->>B: 410 Problem Details (not counted)
        end
        S->>L: put(code, url, 48 h)
    end
    S->>CB: increment(code) (Redis down: database increment)
    RC-->>B: 302 Found, Location: url
    Note over CB,R: Every 5 s a job drains the buffer: UPDATE click_count = click_count + n
```

### 7.3 Generate and renew an API key (portal)

```mermaid
sequenceDiagram
    actor D as Client developer
    participant P as Portal
    participant K as ApiKeyService
    participant R as ApiKeyRepository
    D->>P: POST /admin/keys {name} (session + CSRF token)
    P->>K: generate(client, name, sandbox)
    K->>K: raw = "tm_test_" + 32 random Base62 chars
    K->>R: save(hash = SHA-256(raw), last4)
    K-->>P: NewApiKey(raw)
    P-->>D: page with the key once: Copy, Download
    D->>P: POST /admin/keys/{id}/renew
    P->>K: renew(client, id)
    K->>R: old key endsAt = now + 7 days; save new key
    P-->>D: page with the new key once
```

---

## 8. Data model

```mermaid
erDiagram
    CLIENT ||--o{ API_KEY : owns
    CLIENT ||--o{ SHORT_URL : owns
    CLIENT {
        bigint id PK
        varchar name
        varchar email UK "user ID"
        varchar password_hash "BCrypt (v1b)"
        varchar role "ADMIN or CLIENT (v1b)"
        boolean must_change_password "(v1b)"
        boolean enabled
        int failed_logins "(v1b)"
        timestamp locked_until "(v1b)"
        timestamp created_at
    }
    API_KEY {
        bigint id PK
        bigint client_id FK
        varchar name
        char key_hash UK "SHA-256 hex"
        char last4
        varchar environment "sandbox or prod"
        timestamp created_at
        timestamp last_used_at
        timestamp ends_at "set on renew"
        timestamp revoked_at
    }
    SHORT_URL {
        bigint id PK
        varchar code UK "7-char code or alias"
        varchar url "max 2048"
        bigint owner_client_id FK
        timestamp created_at
        timestamp deleted_at
        timestamp expires_at "(v2)"
        bigint click_count
    }
```

| Increment | Migrations | Change |
|---|---|---|
| v1a | `V1__clients_keys_links.sql` | `client` (`id`, `name`, `email`, `enabled`, `created_at`), `api_key`, `short_url` |
| v1b | `V2__portal_accounts.sql` | `client`: `password_hash`, `role`, `must_change_password`, `failed_logins`, `locked_until` |
| v2 | `V3__add_expiry.sql` | `short_url.expires_at` (nullable, so v1 links never expire) |

The agents choose the exact file names; migrations are forward-only. **Redis keys**: `link:{code}` → target URL
(TTL 48 h; v2 caps it at the expiry); `clicks:{code}` → pending click count (append-only file on, so it survives a
Redis restart). Redis runs with `maxmemory-policy volatile-lru`: when memory is full it drops only cached links
(they have a TTL), never pending counts.

---

## 9. Key design decisions

| # | Decision | Alternatives | Reason |
|---|---|---|---|
| D1 | **Random 7-char Base62 code**, insert and retry on collision (max 5) | Counter + Base62; hash of the URL | Not guessable; no shared counter; 62⁷ ≈ 3.5 × 10¹² codes |
| D2 | **302 with `Cache-Control: no-store`**, not 301 | 301 | Browsers cache 301s: clicks would not be counted, deletes and updates would not take effect |
| D3 | **Aliases and codes share one namespace**; reserved words blocked | Separate alias table | One lookup on redirect; a link never hides a system path |
| D4 | **Soft delete**, then `410` | Hard delete, `404` | A code is never reused for a different target |
| D5 | **API key sent as a Bearer token** (`Authorization: Bearer tm_…`) | Custom `X-API-Key` header; OAuth 2 / JWT | Standard header; simple; moving to OAuth later changes only the token check |
| D6 | **Keys stored as SHA-256 hashes, passwords as BCrypt** | Encrypted keys | A database leak reveals no usable key. SHA-256 suits random 190-bit keys (fast lookup); BCrypt suits human passwords |
| D7 | **Key shown once; renew keeps the old key 7 days** | Viewable keys; immediate cut-over | Same as GitHub tokens; clients rotate without downtime |
| D8 | **Link ownership**: a client manages only its own links (`403` otherwise) | Any key manages any link | Teams cannot delete each other's campaigns |
| D9 | **Two Spring Security filter chains**: stateless Bearer for `/api/**`, session + CSRF for `/admin/**` | One chain | Each part gets the protection it needs |
| D10 | **Redis cache-aside, 48 h, filled on create** | Cache only on first click; Caffeine per instance | Even the first click is fast; shared across instances, so an eviction applies everywhere |
| D11 | **Click counts batched in Redis**, flushed every 5 s; details add the pending count | One database `UPDATE` per click | Cached redirects touch no database; counts stay exact |
| D12 | **Cache fails open**: on Redis errors the database serves the redirect and counts the click | Fail the request | A cache outage slows redirects but never breaks them |
| D13 | **One build, configured per environment** (`APP_ENVIRONMENT=sandbox` or `prod`) | Separate sandbox code or a second instance locally | What is demonstrated is exactly what ships; one local instance is enough |
| D14 | **HTTPS ends at a reverse proxy** (Caddy locally, CDN or load balancer in production) | TLS inside Spring Boot | No certificates in the app; the same design locally and in production |
| D15 | **PostgreSQL everywhere, tests included** (Testcontainers; no H2) | H2 for tests; MySQL | Same database as production; BSD driver (the MySQL driver is GPL); case-sensitive text |
| D16 | **Bulk create returns a result per item** (v3) | All-or-nothing | One bad URL must not block the other 99 |

---

## 10. Security and privacy

| Threat / rule | Measure |
|---|---|
| Eavesdropping | HTTPS only; HTTP → HTTPS redirect; HSTS; secure, HttpOnly, SameSite=Lax session cookie |
| Unauthorised API use | Bearer API key on `/api/**`; keys scoped to one environment (`tm_test_` sandbox, `tm_live_` prod) |
| Leaked key | Revoke at once; renew with 7-day overlap; `last_used_at` shows whether a key is in use |
| Stolen database | Keys as SHA-256 hashes, passwords as BCrypt; no raw key is ever stored or logged |
| Cross-site request forgery (portal) | Spring Security CSRF tokens on every portal form |
| Password guessing | 5 failed sign-ins lock the account for 15 minutes; one general error message ("Email or password is wrong") |
| Temporary password | Forced change on first sign-in; the proof of concept uses the setting `app.accounts.temp-password=admin123`, production a random one per account |
| One client touching another's links | Ownership check (`403`) |
| Malicious targets | Only `http`/`https`; no user-info; ≤ 2048 characters |
| Enumeration | Random codes; no list endpoint |
| Exposed internals | Caddy serves only `/actuator/health` from Actuator; Prometheus scrapes the app inside the Docker network; Swagger only in the sandbox |
| Information leakage | Problem Details only; no stack traces, SQL or class names |
| Personal data (GDPR) | Nothing about people who click is stored; client accounts hold only name and email |
| Secrets | DB credentials, admin bootstrap password and keys only from environment variables (`.env`, never committed) |

---

## 11. Errors

All API errors are `application/problem+json` with a stable `type` URI. Portal errors are shown on the page.

| Situation | Status | `type` suffix |
|---|---|---|
| Invalid URL, alias, expiry, bulk list or JSON | 400 | `invalid-request` (with `errors[]`) |
| Missing, unknown, expired, revoked or wrong-environment key | 401 | `unauthorized` (with `WWW-Authenticate: Bearer`) |
| Another client's link | 403 | `forbidden` |
| Unknown code | 404 | `not-found` |
| Alias already in use | 409 | `alias-taken` |
| Link deleted / expired (v2) | 410 | `deleted` / `expired` |
| No free code after 5 attempts | 503 | `code-space-busy` |
| Unexpected error | 500 | `internal-error` (details only in the server log, with a trace id) |

---

## 12. Configuration and environments

| Property | Default | Meaning |
|---|---|---|
| `app.environment` | `sandbox` | `sandbox` or `prod`: decides the key prefix and whether Swagger is on |
| `app.base-url` | `http://localhost:8080` | Prefix of `shortUrl`; Docker sets `https://trimme.test` |
| `app.cache.ttl` | `48h` | Redis lifetime of a cached link |
| `app.clicks.flush-interval` | `5s` | How often pending click counts are written to the database |
| `app.keys.renew-overlap` | `7d` | How long a renewed key keeps working |
| `app.accounts.temp-password` | `admin123` (proof of concept) | Temporary password for new clients |
| `app.admin.email`, `app.admin.initial-password` | from `.env` | The first admin account, created at start-up if missing (must change password) |
| `app.security.bootstrap-client-key` | empty | Optional key for a bootstrap client, used by the acceptance tests |
| `spring.datasource.*`, `spring.data.redis.*`, `spring.mail.*` | localhost | Set by Docker to `postgres`, `redis`, `mailpit:1025` |

| | Sandbox (local demo) | Production |
|---|---|---|
| Build | Same image | Same image |
| `APP_ENVIRONMENT` | `sandbox` | `prod` |
| Keys | `tm_test_…` | `tm_live_…` |
| Swagger UI | On | Off |
| Temporary password | `admin123` | Random per account |
| Email | Caught by Mailpit | Real mail server |
| HTTPS | Caddy with a local certificate | CDN or load balancer |

---

## 13. Local environment and data

`docker compose up -d --build` starts the whole stack. Data lives in folders under `data/` in the repository (not
committed), so it survives `docker compose down`, restarts and reboots; only deleting a folder removes its data.

| Service | URL (local) | Data folder |
|---|---|---|
| Caddy (HTTPS proxy) | `https://trimme.test` (HTTP redirects to HTTPS) | `data/caddy` (local certificate) |
| TrimMe app (sandbox) | behind Caddy; portal at `/admin`, Swagger at `/swagger-ui.html` | — |
| PostgreSQL 17 | `trimme.test:5432` | `data/postgres` |
| Redis 8 | `trimme.test:6379` | `data/redis` (append-only file) |
| Mailpit (email inbox) | `http://trimme.test:8025` | `data/mailpit` |
| Prometheus | `http://trimme.test:9090` | `data/prometheus` (30 days) |
| Grafana | `http://trimme.test:3000` | `data/grafana` |

One-time setup: the host name in `/etc/hosts`, and trusting Caddy's local certificate (see the README).

---

## 14. Observability

Part of v1. The app exposes health, metrics and logs; Prometheus collects the metrics and Grafana shows them.

```mermaid
flowchart LR
    APP["TrimMe app<br/>/actuator/prometheus"] -- "scrape every 15 s<br/>(inside Docker)" --> PROM["Prometheus"]
    PROM --> GRAF["Grafana<br/>dashboard + alerts"]
    APP -- "JSON logs (stdout)" --> LOGS["Log viewer<br/>(Loki later)"]
```

| Signal | v1 | How |
|---|---|---|
| **Health** | ✅ | `/actuator/health` with liveness and readiness probes |
| **Metrics** | ✅ | Micrometer with the Prometheus registry, endpoint `/actuator/prometheus` (not exposed through Caddy) |
| **Dashboard** | ✅ | Grafana, provisioned from the repository |
| **Alerts** | ✅ | Grafana alert rules |
| **Logs** | ✅ | Structured JSON to stdout with a trace id; never API keys, passwords, client IPs or target query strings |
| Traces, central logs | Later | OpenTelemetry, Tempo, Loki (see section 16.1) |

| Metric | Type | Meaning |
|---|---|---|
| `urls_created_total` | Counter | Short URLs created |
| `urls_redirects_total{result="found\|not_found\|gone"}` | Counter | Redirects by outcome |
| `urls_redirect_seconds` | Timer (histogram) | Redirect latency |
| `urls_cache_requests_total{result="hit\|miss\|error"}` | Counter | Redis lookups on redirect; hit rate = hit / (hit + miss) |
| `urls_code_collisions_total` | Counter | Code collisions that needed a retry |
| `api_auth_failures_total{reason="missing\|invalid\|revoked\|wrong_environment"}` | Counter | Rejected API keys |
| `portal_logins_total{result="success\|failure\|locked"}` | Counter | Portal sign-ins (v1b) |
| `http_server_requests_seconds`, `jvm_*`, `process_*` | Spring | Endpoint latency and status; memory, CPU |

**Dashboard "URL Shortener"**: creates per minute; redirects by result; redirect latency p50 / p95 / p99; cache hit
rate and lookups by result; HTTP 4xx / 5xx by endpoint; collisions; JVM heap and CPU; instance up.

**Alerts**: redirect p95 > 50 ms for 5 min; 5xx rate > 1 % for 5 min; instance down for 1 min; collisions rising;
Redis cache errors for 5 min.

---

## 15. Testing strategy

| Layer | What | Tools | Written by | Runs in |
|---|---|---|---|---|
| Unit | `ShortUrlService` (fakes, fixed `Clock`), `ApiKeyService` (generate, hash, renew overlap, revoke), `AccountService` (lockout, forced reset), `CodeGenerator`, URL validation | JUnit 5, AssertJ, Mockito (`*Test.java`) | Coder agent | Build gate (Surefire) |
| Web slice | Status codes, headers, JSON, Problem Details; `401` / `403`; portal pages and CSRF | `@WebMvcTest`, Spring Security test | Coder agent | Build gate |
| Integration | Migrations, unique constraints, ownership queries; Redis cache and click buffer; fail-open when Redis is stopped; key filter through the full stack; concurrent clicks | `*IT.java` with Testcontainers PostgreSQL and Redis (`@ServiceConnection`) | Coder agent, from the tester's plan | Build gate (Failsafe); the `integration-tests` gate requires at least one |
| **Acceptance (BDD)** | Every story's acceptance criteria as Gherkin scenarios, black-box over HTTP | **Cucumber** feature files (`src/test/resources/features/`, tagged `@greenfield` / `@adminui` / `@brownfield` and `@TRIM-nn`) with step definitions in `…acceptance` | **Humans** (agents cannot edit them, policy CC-004) | Acceptance gate: `./mvnw verify -Pacceptance -Dacceptance.groups=<tags>` |
| QA sign-off | Exploratory checks in the sandbox: portal look and flow, Swagger, emails, error messages | Manual | QA | Human approval |

**Reports** (copied into each orchestrator run under `runs/<runId>/test-reports/`): Cucumber HTML
(`target/cucumber-reports/acceptance.html`, feature by feature), JSON and JUnit XML; JaCoCo coverage
(`target/site/jacoco`); Surefire and Failsafe results.

The acceptance steps call the API with the key from `app.security.bootstrap-client-key`, which the test configuration
sets. Coverage ≥ 80 % lines (JaCoCo); Checkstyle and SpotBugs with zero findings.

---

## 16. Scaling beyond the prototype

Not needed for the prototype; listed so the design does not block it.

| Concern | Path |
|---|---|
| Durable storage | Managed PostgreSQL (same Flyway migrations), connection pool sizing, backups |
| Redirect latency at high traffic | Redis cache from v1; next, a small in-process cache (Caffeine, seconds-long TTL) in front of Redis for the hottest links |
| Write load from click counting | Already batched through Redis in v1; at higher volume, publish click events to a queue |
| More instances | Stateless service behind a load balancer; codes are random, so no coordination is needed; portal sessions move to Redis (Spring Session) |
| Very high creation rates | Pre-generated code pools, or a distributed ID (Snowflake-style) encoded in Base62 and scrambled to stay non-sequential |

### 16.1 Long-term roadmap: multi-region

The big picture as the business grows. Redirects outnumber creates by about 100 to 1, so reads are served
locally everywhere and writes stay simple.

**Phase 1: two data centres in North America (redundancy)**

| Concern | Approach |
|---|---|
| Traffic | Cloudflare or Akamai routes each user to the nearest healthy data centre and fails over on health checks |
| Database | One primary PostgreSQL in DC-A, a replica in DC-B; the replica is promoted if DC-A fails |
| Writes | Always to the primary |
| Redirects | Local replica, plus a short-lived cache at the CDN edge |
| Codes | Unchanged: random code and unique index (one primary still decides) |

**Phase 2: two data centres per region (Latin America, Europe, Asia, Africa …)**

| Concern | Approach |
|---|---|
| Codes | Each data centre creates codes on its own. The 41 bits of a 7-char Base62 code hold a data-centre id (5 bits, up to 32 data centres) and a counter (36 bits); counters come in blocks from a small central allocator. The bits are scrambled with a keyed, reversible shuffle, so codes stay non-sequential and 7 characters long. Unique by construction: no collisions, no retries. Unscrambling a code gives its home data centre |
| Home region | Every link stores a `home_region` field. Its record lives only in its **home region pair** (for example North America and Latin America), not in every region |
| Redirect of a code | The edge decodes the home data centre from the code and routes to that region pair |
| Redirect of an alias | An alias carries no region, so a small global index `alias → home_region` is copied to every region; the full record stays in the home pair |
| Alias creation | Checked and reserved in the global alias index (one authority, conditional write), so an alias is unique worldwide |
| Edge cache | Popular links are cached at the CDN edge with a short lifetime (`CDN-Cache-Control`; browsers still get `no-store`), so far-away users rarely pay the trip to the home region. Purged on update, delete or expiry |
| Clicks and stats | Counted where the redirect happens (edge logs or events), combined asynchronously per link; totals may lag by a few seconds |
| Data residency | Full URLs stay in their home region pair, which suits rules such as GDPR; only the alias → region index is global (codes carry their region inside them) |
| Domain | One global short domain; the CDN routes to regions, so links never change when regions are added |
| Event backbone (Kafka) | One Kafka cluster per data centre (managed: AWS MSK, Confluent Cloud or Azure Event Hubs); the app publishes locally, so a redirect never waits for another region. Every event carries `region` and `dc` |
| Observability | An OpenTelemetry Collector in each data centre sends logs and traces to Kafka (`otel.logs`, `otel.traces`); MirrorMaker 2 copies them to a central observability region, which feeds Loki (logs) and Tempo (traces). Each data centre's Prometheus writes to central Mimir. Grafana shows one global view, filterable by region and data centre |

**Event flow (Phase 2)**

```mermaid
flowchart LR
    subgraph DC1 [Region A · data centre 1]
        A1[TrimMe app] --> K1[(Kafka)]
        O1[OTel Collector] --> K1
        P1[Prometheus]
    end
    subgraph DC2 [Region B · data centre 1]
        A2[TrimMe app] --> K2[(Kafka)]
        O2[OTel Collector] --> K2
        P2[Prometheus]
    end
    subgraph CENTRAL [Central observability region]
        KC[(Kafka)]
        LOKI[Loki · logs]
        TEMPO[Tempo · traces]
        MIMIR[Mimir · metrics]
        GRAF[Grafana<br/>global view by region / dc]
    end
    K1 -- "MirrorMaker 2<br/>otel.*" --> KC
    K2 -- "MirrorMaker 2<br/>otel.*" --> KC
    KC --> LOKI
    KC --> TEMPO
    P1 -- remote write --> MIMIR
    P2 -- remote write --> MIMIR
    LOKI --> GRAF
    TEMPO --> GRAF
    MIMIR --> GRAF
    K1 --> AGG1[Click aggregator<br/>Cache invalidator]
    K2 --> AGG2[Click aggregator<br/>Cache invalidator]
```

| Topic | Producer | Consumers | Crosses regions? |
|---|---|---|---|
| `trimme.clicks` | App, on every redirect (code, time, region, dc; no personal data) | Click aggregator: sums per link and writes the total to the link's home region | Only the sums |
| `trimme.link-events` | App, on create, update, delete, expiry | Cache invalidator: purges Redis and the CDN edge in every region | Yes (small) |
| `otel.logs`, `otel.traces` | OpenTelemetry Collector | Central Loki and Tempo | Yes, to the observability region |

Trade-off: a user far from a link's home region pays one extra hop on a cache miss. In return, storage and
replication stay small, and each region keeps its own data.

---

## 17. Out of scope

Self sign-up, listing and searching links, daily statistics and top links, analytics based on personal data
(location, device, browser, language, referrer), custom domains, billing, QR codes, a UI for creating links.

---

## 18. Open questions

1. **Production identity:** keep TrimMe accounts, or sign in to the portal with the company's identity provider
   (SSO) later?
2. **Key lifetime:** should keys also expire on their own (for example after a year)?
3. **Should deleted codes ever be reused?** Current design: never (D4).
4. **Block-list for harmful targets:** required before the service is exposed outside the company?
5. **Bulk limit:** is 100 items per request enough?
