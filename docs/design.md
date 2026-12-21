# Design: TrimMe v1a Link API and v1b Client portal (epic TRIM-1, stories TRIM-11 to TRIM-25)

Status: draft for human review. Inputs: `docs/spec.md` (requirements `FR-n`, `NFR-n`), `docs/EPIC.md`, the acceptance scenarios in `src/test/resources/features/v1a-link-api/` and the human-owned `observability/` dashboard and alerts.

In short: a stateless Spring Boot service with a hexagonal layout. PostgreSQL is the source of truth. Redis holds the redirect cache and write-behind click counters. Every Redis failure degrades to PostgreSQL and never to a wrong redirect or a lost click.

## 1. Scope and principles

- Build only what the spec needs for the first-year volumes (500 redirects per second at peak, 3 million links). Infrastructure is limited to what the platform offers: PostgreSQL, Redis, Caddy, Prometheus/Grafana.
- PostgreSQL is the only source of truth. Redis can be lost without losing links or deletes. At most about one second of pending click counts can be lost after a hard Redis crash (spec A10, accepted).
- No state that affects correctness lives only in one application instance, so instances can be added freely (NFR-2).
- Nothing about the people who click is stored: no IP address, user agent, referrer or per-click row (NFR-4).
- Section 20 adds the v1b client portal (TRIM-21 to TRIM-25) and guest access to the sandbox in the same
  application. Sections 1 to 19 describe v1a and stay valid; where v1b changes them (security, key check), section
  20 says so.
- Section 16 stage 3 describes a **future** multi-region target. It is **not built in v1a**; it only shows that the v1a design can grow into it.

## 2. Package layout (hexagonal)

Base package `com.example.urlshortener`. Dependencies point inwards only: `api` and `persistence` depend on `domain`; `domain` depends on neither. An ArchUnit test enforces this (`ArchitectureTest`).

```text
com.example.urlshortener
  UrlShortenerApplication
  api                          inbound adapter: HTTP
    LinkController             POST/GET/DELETE /api/v1/urls
    RedirectController         GET and HEAD /{code}
    dto/                       CreateLinkRequest, CreateLinkResponse, LinkDetailsResponse (records)
    security/                  ApiKeyAuthenticationFilter, ProblemAuthenticationEntryPoint
    error/                     ProblemDetailsAdvice, ProblemErrorController (/error), ProblemTypes
    web/                       BodySizeLimitFilter (8 KiB), ResponseHeaders
  domain                       business rules, no Spring Web, JPA or Redis imports
    model/                     ShortLink, LinkDetails, TargetUrl, Alias, RedirectOutcome, CacheLookup
    service/                   LinkService, RedirectService, ApiKeyService, ClickCountReader,
                               ClickFlushService, PurgeReconciler, CodeGenerator, SecureRandomCodeGenerator,
                               KeyHasher, BootstrapClientInitializer
    port/                      LinkRepository, ApiKeyRepository, ClientRepository, LinkCache,
                               ClickBuffer, ClickStore
    error/                     ValidationException, AliasTakenException, LinkNotFoundException,
                               LinkGoneException, CodeGenerationException, DependencyUnavailableException
  persistence                  outbound adapters
    jpa/                       LinkEntity, ClientEntity, ApiKeyEntity, ClickFlushEntity,
                               SpringDataLinkRepository (+ other Spring Data interfaces),
                               JpaLinkRepository, JpaApiKeyRepository, JpaClientRepository, JdbcClickStore
    redis/                     RedisLinkCache, RedisClickBuffer, Lua scripts (rotate, snapshot, finish)
  config                       wiring only: AppProperties (+ startup validation), SecurityConfig,
                               RedisConfig, SchedulingConfig, JacksonConfig
```

The `config` package is small glue (properties, security chain, scheduler). It contains no business rules.

Scheduled jobs (`ClickFlushJob`, `PurgeReconcileJob`, `ClickFlushCleanupJob`) are thin `@Scheduled` methods in `config` that call the domain services.

## 3. Component diagram

Colour key: blue = api layer, purple = domain, green = stores and persistence, grey = clients, proxy and external systems.

```mermaid
flowchart LR
    client([API client and customers]):::ext
    caddy[Caddy HTTPS proxy]:::ext
    prom[Prometheus and Grafana]:::ext

    subgraph apiPkg["package api"]
        sec[ApiKeyAuthenticationFilter]:::api
        size[BodySizeLimitFilter]:::api
        lc[LinkController]:::api
        rc[RedirectController]:::api
        adv[ProblemDetailsAdvice]:::api
    end

    subgraph domainPkg["package domain"]
        ks[ApiKeyService]:::domain
        ls[LinkService]:::domain
        rs[RedirectService]:::domain
        ccr[ClickCountReader]:::domain
        cfs[ClickFlushService]:::domain
        pr[PurgeReconciler]:::domain
        gen[CodeGenerator]:::domain
        val[TargetUrl and Alias rules]:::domain
    end

    subgraph persistencePkg["package persistence"]
        jpa[JPA adapters]:::store
        rcache[RedisLinkCache]:::store
        rbuf[RedisClickBuffer]:::store
        cstore[JdbcClickStore]:::store
    end

    pg[(PostgreSQL via Flyway)]:::store
    redis[(Redis with AOF)]:::store

    client -->|HTTPS| caddy
    caddy -->|HTTP| sec
    sec --> ks
    sec --> size
    size --> lc
    sec --> rc
    lc --> ls
    lc --> ccr
    rc --> rs
    adv -.maps exceptions.-> lc
    adv -.maps exceptions.-> rc
    ls --> val
    ls --> gen
    ls --> jpa
    ls --> rcache
    rs --> rcache
    rs --> rbuf
    rs --> jpa
    rs --> cstore
    ccr --> rbuf
    ccr --> cstore
    ks --> jpa
    cfs --> rbuf
    cfs --> cstore
    pr --> jpa
    pr --> rcache
    jpa --> pg
    cstore --> pg
    rcache --> redis
    rbuf --> redis
    prom -->|scrape actuator prometheus| caddy

    classDef api fill:#dbeafe,stroke:#1d4ed8,color:#1e3a8a
    classDef domain fill:#ede9fe,stroke:#6d28d9,color:#4c1d95
    classDef store fill:#dcfce7,stroke:#15803d,color:#14532d
    classDef ext fill:#f1f5f9,stroke:#475569,color:#1e293b
```

Notes on the diagram:

- Prometheus scrapes the app inside the Docker network; Caddy blocks `/actuator/prometheus` from the internet. The arrow is simplified.
- `/actuator/**` and `GET /{code}` bypass `ApiKeyService`; only `/api/**` is authenticated.
- Scheduled jobs (`ClickFlushService`, `PurgeReconciler`) run in every instance. They are safe to run concurrently (section 9).

## 4. Class diagram

```mermaid
classDiagram
    direction LR
    namespace api {
        class LinkController {
            +create(CreateLinkRequest request) ResponseEntity
            +details(String code) LinkDetailsResponse
            +delete(String code) ResponseEntity
        }
        class RedirectController {
            +follow(String code) ResponseEntity
            +peek(String code) ResponseEntity
        }
        class CreateLinkRequest {
            <<record>>
            +String url
            +String alias
        }
        class CreateLinkResponse {
            <<record>>
            +String code
            +String shortUrl
            +String url
            +Instant createdAt
        }
        class LinkDetailsResponse {
            <<record>>
            +String code
            +String shortUrl
            +String url
            +Instant createdAt
            +long clickCount
        }
        class ApiKeyAuthenticationFilter {
            +doFilterInternal(request, response, chain)
        }
        class ProblemDetailsAdvice {
            +handle(Exception e) ProblemDetail
        }
    }
    namespace domain {
        class LinkService {
            +create(UUID clientId, String url, String alias) ShortLink
            +details(UUID clientId, String code) LinkDetails
            +delete(UUID clientId, String code)
        }
        class RedirectService {
            +follow(String code, boolean countClick) RedirectOutcome
        }
        class ApiKeyService {
            +authenticate(String bearerToken) Optional~UUID~
        }
        class ClickCountReader {
            +total(String code, long dbCount) long
        }
        class ClickFlushService {
            +flush()
            +recoverOrphans()
        }
        class PurgeReconciler {
            +retryPending()
        }
        class CodeGenerator {
            <<interface>>
            +next() String
        }
        class SecureRandomCodeGenerator
        class TargetUrl {
            <<record>>
            +String value
            +of(String raw, String baseHost) TargetUrl
        }
        class Alias {
            <<record>>
            +String value
            +of(String raw) Alias
        }
        class ShortLink {
            <<record>>
            +String code
            +UUID clientId
            +String url
            +Instant createdAt
            +Instant deletedAt
            +long clickCount
            +boolean cachePurged
        }
        class RedirectOutcome {
            <<sealed interface>>
            Found(url)
            NotFound
            Gone
        }
        class LinkRepository {
            <<interface>>
            +insertIfAbsent(ShortLink link) boolean
            +find(String code) Optional~ShortLink~
            +softDelete(String code, UUID clientId) boolean
            +markPurged(String code)
            +findPendingPurge(int limit) List~String~
        }
        class ApiKeyRepository {
            <<interface>>
            +findActiveClientId(String keyHash) Optional~UUID~
        }
        class LinkCache {
            <<interface>>
            +lookup(String code) CacheLookup
            +putActive(String code, String url)
            +fillActiveIfAbsent(String code, String url)
            +putGone(String code)
        }
        class ClickBuffer {
            <<interface>>
            +increment(String code)
            +rotate() Optional~String~
            +snapshot(String code) ClickSnapshot
            +finish(String batchId)
        }
        class ClickStore {
            <<interface>>
            +addDirect(String code, long n)
            +applyBatch(String batchId, Map counts) boolean
            +appliedBatches(Collection ids) Set
        }
    }
    namespace persistence {
        class JpaLinkRepository
        class JpaApiKeyRepository
        class JdbcClickStore
        class RedisLinkCache
        class RedisClickBuffer
        class LinkEntity
    }
    LinkController --> LinkService
    LinkController --> ClickCountReader
    RedirectController --> RedirectService
    ApiKeyAuthenticationFilter --> ApiKeyService
    LinkController ..> CreateLinkRequest
    LinkController ..> CreateLinkResponse
    LinkController ..> LinkDetailsResponse
    LinkService --> CodeGenerator
    LinkService --> LinkRepository
    LinkService --> LinkCache
    LinkService ..> TargetUrl
    LinkService ..> Alias
    RedirectService --> LinkCache
    RedirectService --> LinkRepository
    RedirectService --> ClickBuffer
    RedirectService --> ClickStore
    RedirectService ..> RedirectOutcome
    ClickCountReader --> ClickBuffer
    ClickCountReader --> ClickStore
    ClickFlushService --> ClickBuffer
    ClickFlushService --> ClickStore
    PurgeReconciler --> LinkRepository
    PurgeReconciler --> LinkCache
    ApiKeyService --> ApiKeyRepository
    SecureRandomCodeGenerator ..|> CodeGenerator
    JpaLinkRepository ..|> LinkRepository
    JpaApiKeyRepository ..|> ApiKeyRepository
    JdbcClickStore ..|> ClickStore
    RedisLinkCache ..|> LinkCache
    RedisClickBuffer ..|> ClickBuffer
    JpaLinkRepository --> LinkEntity
```

## 5. Endpoints

All `/api/**` calls need `Authorization: Bearer <key>` (section 10). All JSON is flat. Timestamps are ISO-8601 UTC, truncated to milliseconds before storing so that create and details return the same value. Every error is `application/problem+json` (RFC 9457) with `type`, `title`, `status`, `detail`; validation errors add `errors: [{field, message}]`. Messages never echo submitted values.

### 5.1 Problem types

| Status | `type` | `title` | Used for |
|---|---|---|---|
| 400 | `urn:trimme:problem:validation` | Invalid request | URL or alias rule violated, missing or non-string field |
| 400 | `urn:trimme:problem:malformed-request` | Malformed request | Body is not parseable JSON |
| 401 | `urn:trimme:problem:unauthorized` | Unauthorized | Any API key problem (identical body, section 10) |
| 404 | `urn:trimme:problem:not-found` | Not found | Unknown code, another client's link, unknown path |
| 405 | `urn:trimme:problem:method-not-allowed` | Method not allowed | For example `PATCH` |
| 409 | `urn:trimme:problem:alias-taken` | Alias not available | Alias equals any existing or deleted code |
| 410 | `urn:trimme:problem:gone` | Link deleted | Deleted code |
| 413 | `urn:trimme:problem:payload-too-large` | Payload too large | Body over 8 KiB |
| 415 | `urn:trimme:problem:unsupported-media-type` | Unsupported media type | Content type is not `application/json` |
| 500 | `urn:trimme:problem:internal-error` | Internal error | Unexpected exception; generic detail, cause only in the log |
| 503 | `urn:trimme:problem:unavailable` | Service unavailable | Database down, code generation exhausted, delete or click could not be completed safely |

### 5.2 POST /api/v1/urls (create)

Request record: `CreateLinkRequest(String url, String alias)`. Unknown properties are ignored. Scalar coercion is switched off in the Jackson configuration, so a number for `url` or `alias` is a type error (400), not silently converted to text.

```json
{"url": "https://example.com/a?b=1", "alias": "summer-sale"}
```

Response `201`: `CreateLinkResponse(code, shortUrl, url, createdAt)`, header `Location: <app.base-url>/api/v1/urls/<code>`. `url` is returned exactly as submitted.

```json
{"code": "summer-sale", "shortUrl": "https://trimme.test/summer-sale", "url": "https://example.com/a?b=1", "createdAt": "2025-01-31T10:15:30.123Z"}
```

| Status | Condition |
|---|---|
| 201 | Created |
| 400 | Invalid or missing `url`, invalid or reserved alias, malformed JSON, non-string field |
| 401 | Key problem |
| 409 | Alias already used (also by a deleted link or another client) |
| 413 | Body over 8 KiB |
| 415 | Wrong content type |
| 503 | PostgreSQL unavailable, or five generated codes in a row collided |

### 5.3 GET /api/v1/urls/{code} (details)

Response `200`: `LinkDetailsResponse(code, shortUrl, url, createdAt, clickCount)` with `clickCount` a JSON number.

| Status | Condition |
|---|---|
| 200 | Own active link |
| 401 | Key problem |
| 404 | Unknown code, or a link owned by another client (also when that link is deleted) |
| 410 | Own link, deleted |
| 503 | PostgreSQL unavailable |

### 5.4 DELETE /api/v1/urls/{code}

| Status | Condition |
|---|---|
| 204 | Own active link soft-deleted **and** its cache entry replaced by the gone marker |
| 401 | Key problem |
| 404 | Unknown code or another client's link; nothing changes |
| 410 | Own link already deleted (after making sure the cache holds the gone marker) |
| 503 | The cache entry could not be replaced; the link is already deleted in PostgreSQL and the reconciler keeps retrying (section 9.4); a client retry is safe |

### 5.5 GET /{code} and HEAD /{code} (public redirect)

No key, no cookies. A path that is not syntactically a code (3 to 32 characters of `[A-Za-z0-9_-]`) returns 404 without touching Redis or PostgreSQL.

| Status | Condition | Headers |
|---|---|---|
| 302 | Active link | `Location: <stored url>`, `Cache-Control: no-store`; for GET the click is counted |
| 404 | Unknown code | problem+json |
| 410 | Deleted code | problem+json |
| 503 | Needed PostgreSQL is down, or the click could not be recorded anywhere | problem+json |

`HEAD` returns the same status and headers but never counts a click (two separate handler methods, `follow` and `peek`).

### 5.6 Cross-cutting behaviour

- Responses to `/api/**` carry `Cache-Control: no-store` and `X-Content-Type-Options: nosniff` (Spring Security default headers; the redirect also gets `no-store`).
- `PATCH` and other unsupported methods return 405 as problem+json. For `/api/**` the key is checked first, so a caller without a key gets 401.
- Errors raised outside MVC (security entry point, filters, container-level `/error`) are rendered by `ProblemAuthenticationEntryPoint` and `ProblemErrorController` in the same format, so no default Spring or Tomcat error body ever leaves the service.

## 6. Sequence diagrams

The boxes use the same colours as the component diagram. Red shading marks error branches that return Problem Details.

### 6.1 Create a short link

```mermaid
sequenceDiagram
    autonumber
    box rgba(71,85,105,0.10) clients
        actor Client as API client
    end
    box rgba(29,78,216,0.10) api
        participant Auth as ApiKeyAuthenticationFilter
        participant LC as LinkController
        participant Adv as ProblemDetailsAdvice
    end
    box rgba(109,40,217,0.10) domain
        participant KS as ApiKeyService
        participant LS as LinkService
    end
    box rgba(21,128,61,0.10) persistence
        participant DB as JpaLinkRepository
        participant RC as RedisLinkCache
    end

    Client->>Auth: POST /api/v1/urls with Bearer key and JSON body
    Auth->>KS: authenticate(key)
    KS->>DB: findActiveClientId(sha256 of key)
    DB-->>KS: client id or none
    alt malformed, unknown, revoked or wrong-environment key
        rect rgba(239,68,68,0.12)
            Auth-->>Client: 401 problem+json, WWW-Authenticate Bearer
        end
    else key accepted
        Auth->>LC: request with client id
        alt body over 8 KiB or content type not JSON
            rect rgba(239,68,68,0.12)
                LC-->>Adv: 413 or 415
                Adv-->>Client: problem+json
            end
        else body accepted
            LC->>LS: create(clientId, url, alias)
            LS->>LS: TargetUrl.of and Alias.of
            alt invalid url or alias
                rect rgba(239,68,68,0.12)
                    LS-->>Adv: ValidationException
                    Adv-->>Client: 400 problem+json with errors
                end
            else valid
                alt alias given
                    LS->>DB: insertIfAbsent(link with alias as code)
                    alt code already exists, active or deleted
                        rect rgba(239,68,68,0.12)
                            LS-->>Adv: AliasTakenException
                            Adv-->>Client: 409 problem+json
                        end
                    end
                else no alias
                    loop at most 5 attempts
                        LS->>DB: insertIfAbsent(link with generated code)
                        DB-->>LS: inserted, or conflict counted in urls_code_collisions_total
                    end
                    alt every attempt conflicted
                        rect rgba(239,68,68,0.12)
                            LS-->>Adv: CodeGenerationException
                            Adv-->>Client: 503 problem+json
                        end
                    end
                end
                Note over DB: Any database failure becomes 503 problem+json
                LS->>RC: putActive(code, url) with 48h TTL, best effort
                LS-->>LC: ShortLink
                LC-->>Client: 201 with body and Location header
            end
        end
    end
```

### 6.2 Follow a short link (redirect)

```mermaid
sequenceDiagram
    autonumber
    box rgba(71,85,105,0.10) clients
        actor Customer
    end
    box rgba(29,78,216,0.10) api
        participant RC as RedirectController
        participant Adv as ProblemDetailsAdvice
    end
    box rgba(109,40,217,0.10) domain
        participant RS as RedirectService
    end
    box rgba(21,128,61,0.10) persistence
        participant Cache as RedisLinkCache
        participant Buf as RedisClickBuffer
        participant DB as JpaLinkRepository
        participant Store as JdbcClickStore
    end

    Customer->>RC: GET /{code}
    alt code is not 3 to 32 characters of letters, digits, underscore, hyphen
        rect rgba(239,68,68,0.12)
            RC-->>Customer: 404 problem+json (no lookup)
        end
    else syntactically valid
        RC->>RS: follow(code, countClick = true)
        RS->>Cache: lookup(code)
        alt cached active (hit)
            RS->>Buf: increment(code)
            alt Redis counter fails
                RS->>Store: addDirect(code, 1)
                alt PostgreSQL also fails
                    rect rgba(239,68,68,0.12)
                        RS-->>Adv: DependencyUnavailableException
                        Adv-->>Customer: 503 problem+json (never an uncounted 302)
                    end
                end
            end
            RC-->>Customer: 302 Location url, Cache-Control no-store
        else cached gone marker (hit)
            rect rgba(239,68,68,0.12)
                RC-->>Customer: 410 problem+json
            end
        else miss or Redis error
            RS->>DB: find(code)
            alt no row
                rect rgba(239,68,68,0.12)
                    RC-->>Customer: 404 problem+json
                end
            else row deleted
                RS->>Cache: fillGoneIfAbsent(code), best effort
                rect rgba(239,68,68,0.12)
                    RC-->>Customer: 410 problem+json
                end
            else row active
                RS->>Cache: fillActiveIfAbsent(code, url), best effort, 48h TTL
                RS->>Buf: increment(code), fallback to addDirect as above
                RC-->>Customer: 302 Location url, Cache-Control no-store
            end
            Note over DB: PostgreSQL down on a miss becomes 503 problem+json
        end
    end
```

`HEAD /{code}` runs the same flow with `countClick = false`: no `increment`, no direct write.

### 6.3 Link details (with read-your-writes click count)

```mermaid
sequenceDiagram
    autonumber
    box rgba(71,85,105,0.10) clients
        actor Client as API client
    end
    box rgba(29,78,216,0.10) api
        participant Auth as ApiKeyAuthenticationFilter
        participant LC as LinkController
        participant Adv as ProblemDetailsAdvice
    end
    box rgba(109,40,217,0.10) domain
        participant LS as LinkService
        participant CR as ClickCountReader
    end
    box rgba(21,128,61,0.10) persistence
        participant DB as JpaLinkRepository
        participant Buf as RedisClickBuffer
        participant Store as JdbcClickStore
    end

    Client->>Auth: GET /api/v1/urls/{code}
    alt key problem
        rect rgba(239,68,68,0.12)
            Auth-->>Client: 401 problem+json
        end
    else key accepted
        Auth->>LC: request with client id
        LC->>LS: details(clientId, code)
        LS->>DB: find(code)
        alt no row, or row owned by another client
            rect rgba(239,68,68,0.12)
                LS-->>Adv: LinkNotFoundException
                Adv-->>Client: 404 problem+json
            end
        else own row, deleted
            rect rgba(239,68,68,0.12)
                LS-->>Adv: LinkGoneException
                Adv-->>Client: 410 problem+json
            end
        else own row, active
            LC->>CR: total(code)
            CR->>Buf: snapshot(code): pending count and per-batch counts, one atomic Lua call
            CR->>Store: read click_count and which snapshot batches are already applied
            CR-->>LC: click_count + pending + batches not yet applied
            LC-->>Client: 200 LinkDetailsResponse
        end
    end
```

If Redis is unavailable, `clickCount` is the PostgreSQL value only (clicks pending in Redis become visible again when Redis returns; see section 15).

### 6.4 Delete a link

```mermaid
sequenceDiagram
    autonumber
    box rgba(71,85,105,0.10) clients
        actor Client as API client
    end
    box rgba(29,78,216,0.10) api
        participant Auth as ApiKeyAuthenticationFilter
        participant LC as LinkController
        participant Adv as ProblemDetailsAdvice
    end
    box rgba(109,40,217,0.10) domain
        participant LS as LinkService
        participant PR as PurgeReconciler
    end
    box rgba(21,128,61,0.10) persistence
        participant DB as JpaLinkRepository
        participant Cache as RedisLinkCache
    end

    Client->>Auth: DELETE /api/v1/urls/{code}
    alt key problem
        rect rgba(239,68,68,0.12)
            Auth-->>Client: 401 problem+json
        end
    else key accepted
        Auth->>LC: request with client id
        LC->>LS: delete(clientId, code)
        LS->>DB: softDelete(code, clientId): set deleted_at, cache_purged = false where active and owned
        alt one row changed
            LS->>Cache: putGone(code), overwrites the cached link
            alt Redis call fails
                rect rgba(239,68,68,0.12)
                    LS-->>Adv: DependencyUnavailableException
                    Adv-->>Client: 503 problem+json (row stays flagged for PurgeReconciler)
                end
            else overwritten
                LS->>DB: markPurged(code)
                LC-->>Client: 204
            end
        else no row changed
            LS->>DB: find(code)
            alt no row, or owned by another client
                rect rgba(239,68,68,0.12)
                    Adv-->>Client: 404 problem+json
                end
            else own row already deleted
                opt cache_purged is still false
                    LS->>Cache: putGone(code), failure gives 503
                    LS->>DB: markPurged(code)
                end
                rect rgba(239,68,68,0.12)
                    Adv-->>Client: 410 problem+json
                end
            end
        end
    end
    loop every 5 seconds in every instance
        PR->>DB: findPendingPurge(100)
        PR->>Cache: putGone(code), then markPurged
    end
```

### 6.5 Click flush (background)

```mermaid
sequenceDiagram
    autonumber
    box rgba(109,40,217,0.10) domain
        participant Job as ClickFlushService
    end
    box rgba(21,128,61,0.10) persistence
        participant Buf as RedisClickBuffer
        participant Store as JdbcClickStore
    end

    loop every second in every instance
        Job->>Buf: rotate(): one Lua call adds a batch id to the batches set, renames pending to batch key
        alt nothing pending, or another instance rotated first
            Buf-->>Job: no batch
        else batch rotated
            Buf-->>Job: batch id and its counts
            Job->>Store: applyBatch(id, counts): one transaction inserts click_flush(id), adds counts in code order
            alt id already in click_flush
                Store-->>Job: already applied, nothing added
            else applied
                Store-->>Job: applied
            end
            Job->>Buf: finish(id): remove id from batches set, delete the batch key
        end
    end
    Note over Job,Store: If PostgreSQL fails, the batch stays in Redis (AOF) and recoverOrphans retries it. The click_flush primary key makes a retry add nothing twice.
```

## 7. Data model and storage

PostgreSQL with Spring Data JPA (Hibernate, `ddl-auto=validate`, `open-in-view=false`). The schema is created only by Flyway migrations in `src/main/resources/db/migration` (human approval under policy SEC-003).

| Migration | Content |
|---|---|
| `V1__clients_and_keys.sql` | `clients`, `api_keys` |
| `V2__links.sql` | `links` and indexes |
| `V3__click_flush.sql` | `click_flush` |

```sql
clients(
  id          uuid primary key,
  name        text not null unique,
  created_at  timestamptz not null)

api_keys(
  id          uuid primary key,
  client_id   uuid not null references clients(id),
  key_hash    char(64) not null unique,          -- hex SHA-256, never the plain key
  environment varchar(8) not null check (environment in ('sandbox','prod')),
  created_at  timestamptz not null,
  revoked_at  timestamptz null)

links(
  code         varchar(32) collate "C" primary key,   -- case-sensitive, tombstones keep the code
  client_id    uuid not null references clients(id),
  url          varchar(2048) not null,
  created_at   timestamptz not null,
  deleted_at   timestamptz null,                      -- soft delete = tombstone
  click_count  bigint not null default 0,
  cache_purged boolean not null default true,
  constraint links_code_format check (code ~ '^[A-Za-z0-9_-]{3,32}$'))
  with (fillfactor = 85)

create index links_pending_purge_idx on links (deleted_at)
  where deleted_at is not null and cache_purged = false;

click_flush(
  batch_id   uuid primary key,
  applied_at timestamptz not null)
```

- The primary key on `code` is the only uniqueness guard. It covers active and deleted links, so a code is never reused (FR-2.4, FR-5.4) and two concurrent creates of one alias give one 201 and one 409 (FR-2.6).
- Create uses a single statement `INSERT ... ON CONFLICT (code) DO NOTHING` and reads the affected row count. A collision is therefore a normal return value, not an exception that aborts a transaction.
- `click_count` is not indexed, and `fillfactor = 85` lets PostgreSQL do heap-only updates. The batched click updates then do not bloat the indexes.
- `links_pending_purge_idx` is partial and nearly always empty. It serves only the purge reconciler.
- `click_flush` rows older than 7 days are deleted daily (`ClickFlushCleanupJob`).
- v2 room: adding a nullable `expires_at` later is a metadata-only change and the `url` column is already updatable, so existing rows need no data migration. v1a exposes neither.
- Clients and keys: no portal in v1a. `BootstrapClientInitializer` (an `ApplicationRunner`) creates, idempotently, the client `bootstrap` and the hash of `app.security.bootstrap-client-key` (`ON CONFLICT DO NOTHING`) when the property is set. v1b adds key management on the same tables.

## 8. Short-code generation and collision handling

- `SecureRandomCodeGenerator` draws 7 characters from the 62 characters `[A-Za-z0-9]` with a shared `java.security.SecureRandom` and `nextInt(62)` per character (no modulo bias). Codes are not sequential, not derived from the URL and not guessable from each other (FR-1.2).
- Reserved words are at most 11 characters and none has 7 characters, and the generator has no hyphen. A generated code can never be reserved. `AliasPolicy` still applies the reserved check to any code before insert as a safeguard.
- Collision handling: `insertIfAbsent` returns false on a conflict. The service increments `urls_code_collisions_total`, draws a new code, and tries at most 5 times, then returns 503. The client never sees 409 for a generated code. A generated code can also collide with an alias; the same constraint covers it.
- Code space: 62^7 = 3.52 x 10^12. At 50 million links (year 3) one attempt collides with probability about 1.4 x 10^-5. At 50,000 creates per day that is about 0.7 collisions per day, and five collisions in a row (about 10^-25) are not a practical risk. The existing alert (more than 5 per hour) therefore signals real trouble such as a broken random source.

## 9. Redis: link cache and click counting

Redis is used for two jobs. Neither job holds data that PostgreSQL does not also hold, except pending click counts.

### 9.1 Keys

| Key | Type | Content | TTL |
|---|---|---|---|
| `link:{code}` | string | the target URL (starts with `http`), or the marker `~gone` | 48 h |
| `{clicks}:pending` | hash | code to clicks not yet rotated | none |
| `{clicks}:batches` | set | ids of rotated batches not yet finished | none |
| `{clicks}:batch:<id>` | hash | code to clicks of one rotated batch | none |

The `{clicks}` hash tag keeps the three click keys in one slot, so the scripts keep working if Redis later runs in cluster mode. `docker-compose.yml` sets `maxmemory-policy volatile-lru`. Only keys with a TTL (`link:*`) can be evicted; click keys have no TTL and are never evicted.

### 9.2 Link cache rules

- **Fill on create.** After the insert, `LinkService.create` writes `link:{code}` with `SET ... EX 48h` (unconditional overwrite). The first click of a new link is a cache hit, and any older entry for the code is replaced. The write is best effort: a Redis failure is counted as a cache error and the create still succeeds, because PostgreSQL is the truth.
- **Active TTL 48 hours.** Cached active links expire 48 hours after they were last written. Popular links are re-filled on the next miss.
- **Fill on miss.** A cache miss reads PostgreSQL and fills with `SET NX EX 48h`. `NX` means a gone marker written by a concurrent delete can never be overwritten by a stale read. Deleted rows are filled the same way with `~gone`.
- **No negative caching of unknown codes.** A not-found code is read from PostgreSQL by primary key each time (cheap, and no stale not-found entry can outlive a later create). If a flood of random codes ever shows up, section 16 lists a Bloom filter in front. `urls_cache_requests_total` counts one lookup per redirect: `hit` (active or gone marker), `miss`, `error`.
- Redis calls use Lettuce with a 50 ms command timeout and `REJECT_COMMANDS` while disconnected, so an outage fails fast instead of queueing.

### 9.3 Click counting (write-behind, exactly once)

1. **Count.** After a 302 decision, `ClickBuffer.increment` runs `HINCRBY {clicks}:pending code 1`. One hot code is one hash field, fine at 2,000 per second.
2. **Fallback.** If Redis fails, `ClickStore.addDirect` runs `UPDATE links SET click_count = click_count + 1`. If that fails too, the redirect returns 503, so a 302 is never served uncounted (FR-12.3).
3. **Flush every second, in every instance.** `rotate` is one Lua script: add a batch id to `{clicks}:batches`, `RENAME {clicks}:pending` to `{clicks}:batch:<id>`. `RENAME` is atomic, so exactly one instance wins per cycle and the others see no key and do nothing. No lock is needed.
4. **Apply.** One transaction inserts `click_flush(batch_id)` and adds the batch counts in sorted code order (no deadlocks). If the insert hits the primary key, the batch is already applied and nothing is added.
5. **Finish.** After commit, `finish` removes the id from the set and deletes the batch key (one Lua script).
6. **Crash safety.** A batch left in Redis (instance died, PostgreSQL was down) is picked up by `recoverOrphans`, which handles batches older than 30 seconds. The `click_flush` key makes the retry add nothing twice, even if the original instance is still alive. Counts survive a restart of the app or of Redis (AOF `appendonly yes`). A hard Redis crash can lose the last fsync window of about one second (accepted, spec D8). On graceful shutdown a `SmartLifecycle` bean runs a final flush.
7. **Exact read.** `ClickCountReader.total` calls one atomic Lua script that returns the pending count plus the count per unfinished batch for the code. It then reads `click_count` and the set of those batch ids that already exist in `click_flush`. The result is `click_count + pending + batches not yet applied`. Every 302 returned before the request is included once: a batch counted from Redis is excluded exactly when PostgreSQL already contains it.

### 9.4 Delete and the cache (FR-5.3)

Delete first commits the soft delete (`deleted_at`, `cache_purged = false`) and then overwrites `link:{code}` with `~gone`. It returns 204 only after that overwrite succeeded and `cache_purged` was set. An overwrite (not a `DEL`) is used so that a concurrent fill-on-miss cannot bring the link back (the fill uses `NX`).

If Redis is down at that moment the answer is 503. The row stays flagged, and `PurgeReconciler` (every 5 seconds, in every instance, reading the partial index) overwrites the marker as soon as Redis answers, so an old entry cannot come back to life after a Redis outage. A repeated delete by the client does the same work immediately. The repeat is answered with 410 only once the marker is in place.

## 10. Security

- **Spring Security** is used with a stateless chain: no session, no cookies, CSRF off (no browser sessions), default security headers. Rules: `/api/**` authenticated; `GET and HEAD /{code}`, `/actuator/**` and `/error` permitted.
- `ApiKeyAuthenticationFilter` runs inside the security chain, before any controller, validation or lookup, so a caller without a valid key always gets 401 for create, details and delete (FR-8.2).
- The filter accepts `Authorization: Bearer <key>` (scheme case-insensitive). The key must match `[A-Za-z0-9_]{1,128}` and start with the prefix of the configured environment (`tm_test_` in `sandbox`, `tm_live_` in `prod`). Otherwise it is refused without a database call. This is why `tm_live_AcceptanceTestKey...` fails in the sandbox.
- Otherwise the key is hashed with SHA-256 (hex) and looked up in `api_keys` by the unique `key_hash` column with `revoked_at is null`. There is no plain-text comparison and no in-memory key cache, so a revoked key stops working immediately. The extra lookup costs about 0.5 ms and only create, details and delete use it (under 1 request per second even in year 3).
- Every failure (missing header, malformed, unknown, revoked, wrong environment) produces the same problem body and `WWW-Authenticate: Bearer`. The key is never logged or echoed.
- Startup checks (`AppProperties` validation; the application refuses to start): `app.base-url` must be `https://` when `app.environment` is `prod`; `app.security.bootstrap-client-key` must match the environment prefix and may not start with `tm_test_` in `prod`; its value is never logged.
- `shortUrl` and `Location` use `app.base-url` only, never `Host` or `X-Forwarded-*`. TLS ends at Caddy. HSTS is set by Caddy.
- Privacy: Tomcat access log disabled explicitly; request IPs and user agents are not logged; no cookies are set.

## 11. Validation rules and where they are enforced

| Rule | Enforced in | Backstop |
|---|---|---|
| JSON parseable, `url` present and a string, `alias` a string if present | `api`: Jackson (strict scalars) and `@NotNull` on `url`; errors mapped in `ProblemDetailsAdvice` (400) | none |
| Content type `application/json` (415), body at most 8 KiB (413) | `api`: Spring MVC and `BodySizeLimitFilter` (checks `Content-Length` and counts streamed bytes) | none |
| API key | `api`: `ApiKeyAuthenticationFilter` with `domain.ApiKeyService` | unique `key_hash`, FK |
| URL: not blank, at most 2048 characters | `domain`: `TargetUrl.of` | `varchar(2048)` |
| URL: no whitespace, control characters or non-ASCII characters (callers percent-encode) | `domain`: `TargetUrl.of` | none |
| URL: parses as absolute `java.net.URI`, scheme `http` or `https` (case-insensitive), non-empty host, no user-info | `domain`: `TargetUrl.of` | none |
| URL: host is not the host of `app.base-url` (case-insensitive, port and trailing dot ignored) | `domain`: `TargetUrl.of(raw, baseHost)` | none |
| Alias: 3 to 32 characters of `[A-Za-z0-9_-]`, case-sensitive | `domain`: `Alias.of` | `links_code_format` check |
| Alias: not reserved (`api admin actuator swagger-ui v3 login logout health error static assets`), case-insensitive | `domain`: `Alias.of` | none |
| Alias or generated code unique across active and deleted links | `persistence`: `INSERT ... ON CONFLICT DO NOTHING` | primary key on `links.code` |
| Ownership: only the owner sees or deletes a link | `domain`: `LinkService` (404 for others) | `softDelete` has `client_id` in its `WHERE` |
| Code syntax in a redirect path | `api`: `RedirectController` (404, no store access) | none |

Known limitation: Java's `URI` leaves the host empty for names with an underscore (for example `a_b.example`). Such targets are refused with 400. This is acceptable for campaign links, and a future relaxation is possible.

`ValidationException` carries the field errors; the advice returns them as the `errors` array without echoing values.

## 12. Error handling

- `ProblemDetailsAdvice` extends Spring's `ResponseEntityExceptionHandler` and maps domain exceptions to the table in 5.1. Spring MVC's own exceptions (405, 415, unreadable body, missing handler) come out as problem+json too.
- `DataAccessException`, Redis connection failures that cannot be absorbed, and `DependencyUnavailableException` map to 503. Everything else maps to a generic 500 whose `detail` is fixed text. The exception is logged server-side only, and the log contains no URL, code, key or client data (FR-14.7).
- Stack traces, class names and SQL never leave the service. `server.error.include-*` stays at `never`.

## 13. Technology choices

Each choice was judged against the epic targets: 2,000 redirects per second peak in year 3, 95 % of redirects under 50 ms (popular ones under 10 ms), 99.9 % availability, 50 million links.

| Area | Chosen | Alternatives considered | Why |
|---|---|---|---|
| Data access | Spring Data JPA (Hibernate) with native queries for the hot atomic statements | JdbcClient only; jOOQ; MyBatis | Default stack for the platform, enough for three small tables. Native `INSERT ... ON CONFLICT` and `UPDATE ... SET click_count = click_count + ?` keep the hot paths single-statement. JdbcClient would also work; JPA keeps entity validation (`ddl-auto=validate`) against the Flyway schema. |
| Migrations | Flyway (fixed by the platform) | Liquibase | Platform constraint. |
| Source of truth | PostgreSQL (fixed) | none | One primary lookup by key at 50 million rows is a few page reads. Year-3 storage is about 20 to 30 GB (section 14). |
| Redirect cache | Redis, filled on create and on miss, 48 h TTL | In-process Caffeine only; no cache; PostgreSQL read replicas only | Shared by all instances, so a delete is visible everywhere at once (the 204 means no instance can still serve it). An in-process cache would need a broadcast to be invalidated, or would serve stale redirects for its TTL. PostgreSQL alone would meet 50 ms but not the under 10 ms target for popular links nor the burst of thousands of clicks. |
| Redis client | Lettuce (Spring Boot default) | Jedis; Redisson | Non-blocking, thread-safe connection, supports Lua scripts and timeouts; no extra library. |
| TTL | 48 hours, no sliding refresh | 15 minutes; no TTL; sliding TTL | A long TTL gives a high hit rate and almost no PostgreSQL reads for live campaigns. Filling on create avoids the first miss. Deletes do not rely on the TTL because they overwrite the entry. Memory stays small because only links created or clicked in 48 hours are cached. |
| Click counting | Redis hash write-behind, batched into PostgreSQL once per second, exactly-once via `click_flush` | Direct `UPDATE` per click; per-click event rows; Kafka | Direct updates would put a row lock on a hot code at 2,000 updates per second and break FR-12.2. Event rows violate the privacy requirement. Kafka adds a component for one number. Write-behind costs one Redis call per click. |
| API key security | Spring Security with a custom filter, SHA-256 key hash | Plain servlet filter; API gateway; bcrypt or argon2 hashes | Spring Security gives stateless handling, tested default headers and correct filter order. Keys carry at least 192 bits of randomness, so a fast hash is safe and allows a lookup by hash. bcrypt would cost tens of milliseconds per call and could not be looked up by hash. |
| Scheduling | Spring `@Scheduled`, in every instance | Quartz; ShedLock; a leader election | Every job is idempotent and atomic (`RENAME`, primary-key guard, overwrite). Running in every instance needs no coordination. |
| Code generation | `SecureRandom`, 7 characters | Sequence plus base62; hash of URL; Snowflake id | Sequential or hashed codes are guessable (TRIM-11). Random codes need collision handling, which is trivial at this occupancy. |
| Errors | Spring `ProblemDetail` (RFC 9457) | Custom error DTO | Built in, matches the spec. |
| Metrics | Micrometer (existing), names fixed by `observability/` | New metric names | Dashboard and alerts must keep working. |
| Resilience | Timeouts and fallbacks in code, no circuit breaker in v1a | Resilience4j | A 50 ms Redis timeout and fail-fast reconnect bound the worst case to two timeouts per redirect. A breaker is a section 16 item if the cache error alert fires often. |
| Rate limiting | none in v1a | Redis token bucket; Caddy rate limit | Out of scope (D18); recorded as a risk. |
| Messaging | none in v1a | Kafka, RabbitMQ | Not needed at v1a volumes. Kafka appears only in the stage 3 target. |
| Tests | JUnit, Testcontainers PostgreSQL and Redis, ArchUnit, Cucumber (existing) | H2; embedded Redis | H2 and embedded Redis hide real behaviour; the platform requires real PostgreSQL. |

### 13.1 Build and configuration changes (need human approval)

Dependencies to add to `pom.xml` (artifact names to be confirmed against the Spring Boot 4.2 BOM by the coder): `spring-boot-starter-data-jpa`, `spring-boot-starter-flyway` with `flyway-database-postgresql`, PostgreSQL JDBC driver (runtime), `spring-boot-starter-data-redis`, `spring-boot-starter-security`. Test scope: `spring-boot-testcontainers`, `testcontainers-junit-jupiter`, `testcontainers-postgresql`, `archunit-junit5`, Spring Security test. No new dependency is needed for Awaitility, AssertJ or JUnit.

`src/main/resources/application.yml` additions: Hikari `maximum-pool-size 20` and `connection-timeout 1000 ms` (a database outage returns 503 quickly); `spring.data.redis.timeout 50ms`, `connect-timeout 200ms`; `spring.jpa.hibernate.ddl-auto validate`; `management.health.redis.enabled false` (a Redis outage must not take the instance out of service, NFR-7); `server.tomcat.accesslog.enabled false`; `app.*` properties with these defaults:

| Property | Default |
|---|---|
| `app.base-url` | `http://localhost:8080` |
| `app.environment` | `prod` |
| `app.security.bootstrap-client-key` | empty |
| `app.cache.active-ttl` | `48h` |
| `app.clicks.flush-interval` | `1s` |
| `app.codes.max-attempts` | `5` |

Test infrastructure: the acceptance glue code is human-owned and starts the application without Testcontainers. Therefore `src/test/resources/META-INF/spring.factories` registers an `ApplicationContextInitializer` (`TestInfrastructureInitializer`) that starts one shared PostgreSQL and one shared Redis container per JVM and sets the datasource and Redis properties. It serves the acceptance suite, the existing `UrlShortenerApplicationTest` and all `*IT` tests. `src/test/resources/application.properties` sets `app.environment=sandbox`, `app.base-url=http://localhost:8080` and `app.security.bootstrap-client-key=tm_test_AcceptanceTestKey000000000000000`.

## 14. Capacity estimate

Inputs from epic section 6. Averages are per-day totals divided by 86,400 seconds.

| Period | Redirects per day | Average redirects per s | Peak redirects per s | Creates per day | Average creates per s | Links in total |
|---|---|---|---|---|---|---|
| First 3 months | 100,000 | 1.2 | 50 | 2,000 | 0.02 | about 200,000 |
| End of year 1 | 1 million | 12 | 500 | 10,000 | 0.12 | about 3 million |
| End of year 3 | 10 million | 116 | 2,000 | 50,000 | 0.6 (peaks of about 6) | about 50 million |

**Storage in PostgreSQL.** A link row is about 350 bytes with an average target of 200 characters: row header and fixed columns about 90 bytes, `url` about 200, `code` about 8, plus the primary-key index entry about 40 to 50. With UTM-heavy URLs of 400 characters it is about 550 bytes. Numbers include the primary-key index but not WAL or backups:

| Point in time | Links | Storage (200-char URLs) | Storage (400-char URLs) |
|---|---|---|---|
| Now (3 months) | 200,000 | about 70 MB | about 110 MB |
| End of year 1 | 3 million | about 1.1 GB | about 1.7 GB |
| End of year 3 | 50 million | about 17 GB | about 28 GB |

Plan for twice that (bloat, WAL, replica) when sizing disks: about 60 GB at year 3. Clients, keys and `click_flush` are negligible.

**Redis memory.** Only links created or clicked in the last 48 hours are cached, about 300 bytes each. Year 3 creates add about 100,000 entries (30 MB) in 48 hours. The upper bound is every redirected link being distinct: year 1 about 300 MB, year 3 about 3 GB. In practice campaign traffic is concentrated on few links, so tens of megabytes are realistic. The compose file's 256 MB is enough for the first months. Raise `maxmemory` to 512 MB at year 1 and 1 GB at year 3. Eviction only lowers the hit rate. The click keys are tiny (at most the distinct codes clicked in about one second).

**Code space.** The format allows 62^7 = 3.52 x 10^12 generated codes. 50 million links use 0.0014 % of it. Aliases (3 to 32 characters) share the same table.

**Throughput of one instance (estimate, to be confirmed by the load test in NFR-1).** A cache-hit redirect is one Redis `GET` plus one `HINCRBY` on the same data centre network (about 0.3 ms each) plus request handling, so about 1 to 2 ms of service time. With about 2 vCPU one instance should sustain about 1,500 to 3,000 redirects per second. A cache miss adds one primary-key read (about 1 ms) and the Hikari pool of 20 connections allows several thousand misses per second. Creates cost about 5 ms (key lookup, insert, cache write), so one instance handles hundreds per second against a need of under 10. One Redis handles far more than the 4,000 operations per second of the year-3 peak.

**What this means for deployment.** Run at least 2 instances from the first day (availability and rolling restarts, not load). Year 1 (500 per second) needs no more. Year 3 (2,000 per second) needs 2 to 3 instances with headroom. PostgreSQL write load from clicks is at most one transaction per second per instance (about 1 to 500 row updates in it), and creates are a handful per second. A single PostgreSQL primary and a single Redis are enough for the whole first year and beyond (section 16).

**Latency budget.** Redirect with cache hit about 2 ms at the service (target under 10 ms). With a miss about 5 ms. 95 % under 50 ms holds even with Redis degraded: two timeouts of 50 ms are the worst case, which is why the 50 ms Redis timeout is a ceiling and not a typical value. Create about 10 ms (target under 100 ms).

## 15. Resilience and metrics

| Failure | Behaviour |
|---|---|
| Redis slow or down | Lookups fail within 50 ms, `urls_cache_requests_total{result="error"}` rises (existing alert). Redirects read PostgreSQL. Clicks are added directly to PostgreSQL. Creates succeed without cache fill. Delete returns 503 until the gone marker is written (reconciler keeps trying). `/actuator/health` stays UP. Details may undercount clicks still pending in Redis until it returns. |
| PostgreSQL down | `/api/**` returns 503. Redirects of cached links are still served and counted in Redis. Misses return 503. Batches stay in Redis and are applied after recovery. |
| Both down | Redirects return 503 (never an uncounted 302). Health goes DOWN because of the database. |
| Instance crash | Nothing is lost. Pending counts are in Redis (AOF) and any instance applies them. Orphaned batches are recovered after 30 seconds. |
| Redis hard crash | Up to about 1 second of pending counts can be lost (accepted). Links and deletes are unaffected. Stale entries cannot appear because a fresh Redis starts empty. Entries recovered from AOF are overwritten for deleted links by the reconciler if the purge was still pending. |
| Flush failure | Counts remain in Redis. The next cycle or `recoverOrphans` retries. They are applied once. |

Metrics (names and labels fixed by `observability/`):

| Metric | Where recorded |
|---|---|
| `urls_created_total` | `LinkService.create` after a successful insert |
| `urls_redirects_total{result=found/not_found/gone}` | `RedirectService` |
| `urls_redirect_seconds` (histogram enabled in `application.yml`) | `RedirectController` timer around the whole handling |
| `urls_code_collisions_total` | `LinkService`, once per conflict |
| `urls_cache_requests_total{result=hit/miss/error}` | `RedisLinkCache.lookup`, once per lookup |
| `http_server_requests_seconds_*` | Spring MVC, with route-template `uri` (`/{code}`, never the actual code) |

> **Note (v1.1.1):** the counters were renamed: links created are published as `urls_shortened_total` and guest
> sign-ups as `portal_guest_signups_total`, because the Prometheus client drops a `_created` suffix. See
> `docs/review-v1.1.1.md`.

No label, log line or trace attribute contains a code, URL, key or client data.

## 16. Scaling path

The v1a service is stateless, so most growth means adding instances. Each stage below is entered when its trigger is reached, not before.

### 16.1 Stage 1: v1a, up to about 500 redirects per second (to end of year 1)

- 2 application instances behind Caddy (`reverse_proxy` with both, health checks on `/actuator/health`), 1 PostgreSQL primary with regular backups, 1 Redis with AOF `everysec`.
- Nothing else to build. Alerts on redirect p95, 5xx, instance down, collisions and cache errors already exist.

### 16.2 Stage 2: 500 to 2,000 redirects per second, one region (year 1 to year 3)

Trigger: sustained redirect p95 above 20 ms, PostgreSQL CPU above 50 %, or the need for automatic failover.

- 3 or 4 instances.
- PostgreSQL: one streaming replica with automatic failover. Redirect cache misses and nothing else read from the replica (fall back to the primary when the replica does not find a code, because of replication lag). Create, delete, details, key lookups and click writes stay on the primary. Add PgBouncer if instances times pool size exceed about 150 connections.
- Redis: primary plus replica with Sentinel (or the platform's managed Redis). Raise `maxmemory` to 1 GB.
- If random-code floods against unknown codes show up in the 404 rate: a Bloom filter of all codes in each instance (rebuilt hourly), or short negative caching.
- If Redis slowness (not outage) causes p95 breaches: a simple circuit breaker around the Redis adapter, and an optional 2 to 5 second in-process cache of popular links (only if the product owner accepts that a delete then takes up to that long to reach every instance; it would relax the strict delete rule).
- Partition or archive nothing: 50 million rows fit comfortably in one table.

### 16.3 Stage 3: target architecture for several regions (FUTURE, NOT BUILT IN v1a)

> This section describes the intended target if the service must serve 2,000 redirects per second from several regions (epic section 6, year 3). **None of it is built in v1a.** It is included because the v1a design (stateless instances, code as the only key, delete by overwrite, counts as sums, no personal data) was chosen so that this target needs no redesign of the core. Every item needs its own spec and product decisions before it is built.

Trigger: users in more than one region where cross-region latency or a regional outage breaks the targets, or a data-residency requirement.

Three open points had to be settled for stage 3. The target below answers them:

1. **Where does a link live, and how does the edge find it from the code alone?** (sections Phase 2, code format, edge routing)
2. **How do clicks and deletes reach every region without a shared database?** (Kafka)
3. **How is the whole system watched, and how do full URLs stay in their region?** (observability, residency)

```mermaid
flowchart TB
    users([Customers and client tools]):::ext
    cdn["CDN edge: nearest healthy data centre, caches popular 302 for a short TTL, browsers still get no-store"]:::ext
    users --> cdn

    subgraph region1["Region 1: phase 1 pair, home of every 7-character code"]
        subgraph dc1a["Data centre 1A"]
            app1a[TrimMe instances]:::api
            redis1a[(Redis)]:::store
            kafka1a[["Kafka: clicks and link-events"]]:::store
            pgp[("PostgreSQL primary")]:::store
        end
        subgraph dc1b["Data centre 1B"]
            app1b[TrimMe instances]:::api
            redis1b[(Redis)]:::store
            kafka1b[["Kafka: clicks and link-events"]]:::store
            pgr[("PostgreSQL promotable replica")]:::store
        end
        pgp -->|streaming replication| pgr
    end

    subgraph region2["Region 2: phase 2, home of its own 8-character codes"]
        subgraph dc2a["Data centre 2A"]
            app2a[TrimMe instances]:::api
            redis2a[(Redis)]:::store
            kafka2a[["Kafka: clicks and link-events"]]:::store
            pg2p[("PostgreSQL primary of region 2")]:::store
        end
    end

    idx[("Alias to home-region index, a copy in every region")]:::store
    cdn -->|7 characters| app1a
    cdn -->|7 characters, failover| app1b
    cdn -->|8 characters decoding to region 2| app2a
    cdn -.consults.-> idx
    app1a --> redis1a
    app1a --> pgp
    app1b --> redis1b
    app1b -->|writes| pgp
    app2a --> redis2a
    app2a --> pg2p
    app1a --> kafka1a
    app2a --> kafka2a
    kafka1a -->|only click sums and delete events cross regions| kafka2a
    kafka2a --> kafka1a
    kafka1a -.purge Redis and CDN.-> cdn

    subgraph obs["Central observability"]
        otel[OpenTelemetry collectors, one per data centre]:::ext
        mimir[Mimir metrics]:::ext
        loki[Loki logs]:::ext
        tempo[Tempo traces]:::ext
        graf["One Grafana view by region"]:::ext
        otel --> mimir
        otel --> loki
        otel --> tempo
        mimir --> graf
        loki --> graf
        tempo --> graf
    end
    app1a -.telemetry.-> otel
    app2a -.telemetry.-> otel

    classDef api fill:#dbeafe,stroke:#1d4ed8,color:#1e3a8a
    classDef domain fill:#ede9fe,stroke:#6d28d9,color:#4c1d95
    classDef store fill:#dcfce7,stroke:#15803d,color:#14532d
    classDef ext fill:#f1f5f9,stroke:#475569,color:#1e293b
```

#### Edge: CDN in front of everything

- The CDN steers each user to the nearest healthy data centre (health check on `/actuator/health`) and caches popular redirects at the edge with a short TTL (at most 30 seconds). Browsers still receive `Cache-Control: no-store`; the short TTL applies only between edge and origin.
- Clicks served from the edge cache never reach the origin. The edge therefore counts the redirects it serves per code and reports only the sums (every few seconds) to the nearest data centre's `clicks` topic. It records no IP address or user agent.
- A delete purges the edge entry (purge by code) as part of the `link-events` flow below. A delete therefore reaches the edge within the purge time and at most one edge TTL (30 seconds) after. This relaxes the v1a rule "after 204 the link is gone immediately" for other data centres and the edge. **It needs a product-owner decision before stage 3.** The data centre that handled the delete keeps the v1a guarantee: it answers 204 only after its own Redis marker is written and the CDN purge request was accepted.

#### Phase 1: two data centres in one region

- Two data centres in the same region, each with TrimMe instances, Redis and Kafka. One PostgreSQL primary (data centre A) and one promotable streaming replica (data centre B). Failover is automatic (a Patroni-style manager) and the CDN moves traffic to the healthy side.
- Instances in B send all writes (creates, deletes, key lookups, click flush) to the primary over the in-region link (a few milliseconds). B reads cache misses from the replica and falls back to the primary when the code is not found (replication lag).
- Use synchronous replication to the standby in this pair (with automatic fall-back to asynchronous if the standby is lost). A failover must never lose a delete, or a harmful link would come back.
- Each data centre has its own Redis. A link created in one is cached there (fill on create); the other fills on first miss. The `link-events` topic (below) removes stale entries.
- v1a codes (7 characters, plus aliases of any length) live here and keep working unchanged.

#### Phase 2: region pairs, each link has a home region

Each region is a phase 1 pair. A link's home region is the region where it was created (each client has a home region and a regional API address). Its full URL, its row and its click total live only there.

**Code format.** Phase 2 generated codes have **8 characters**, 62^8 = 2.2 x 10^14 possible strings. The value behind a code is 47 bits: 7 bits data-centre id, 32 bits counter, 8 bits check value (a keyed hash of the first 39 bits). These 47 bits are scrambled with a keyed format-preserving permutation (Feistel with cycle-walking) and written as 8 base62 characters. Properties:

- The counter is **block allocated**: an instance leases a block (for example 4,096 values) from its data centre's allocator row in one statement, then hands out values without further coordination. Lost blocks after a crash are harmless.
- Codes look random (the scrambling hides the counter) but the edge, which holds the key, can decode the data-centre id and the check value, so it can route any phase 2 code to its home region without a lookup.
- Issuable phase 2 codes: 2^39 (about 5.5 x 10^11) in total, which is more than 10,000 times the year-3 link count.

**Compatibility rule (the 7 versus 8 characters, and aliases).**

1. v1a generated codes stay **7 characters** and live in the phase 1 data centres. Phase 2 generated codes are **8 characters**. Because the length differs, a phase 2 generated code can never equal an existing v1a generated code.
2. The edge routes **every 7-character code to the phase 1 region**. To keep that rule true, an alias of exactly 7 characters is always created in (or forwarded to) the phase 1 region, where PostgreSQL's primary key enforces uniqueness against all 7-character codes.
3. Aliases of any other length are recorded in the **global alias index**, a small table `alias to home region` (no URLs). It is written through one primary and **copied to every region**, so any edge or region can read it locally. Before phase 2 starts, every existing v1a alias of length other than 7 is backfilled into it.
4. An alias can also have 8 characters. Therefore: (a) the **phase 2 generator checks its local copy of the alias index and skips any value that is already an alias**, and (b) **alias creation refuses any 8-character value that decodes to a valid phase 2 code** (it passes the check value; about 0.25 % of 8-character strings). The refusal is answered with the same 409 as a taken alias, so the code scheme is not revealed. Because of (b), an alias created after phase 2 starts can never equal a code the generator might issue, so the copy lag of the index cannot create a conflict. Only v1a aliases can, and those are backfilled before phase 2 starts.
5. The edge resolves a code in this order: (i) alias index hit gives the alias's home region; (ii) length 7 gives the phase 1 region; (iii) length 8 and valid decode gives the region of the decoded data-centre id; (iv) otherwise the code cannot exist and the edge answers 404 itself, with a negative TTL of at most 5 seconds to cover index copy lag. This also keeps random-code floods away from the databases.

Phase 2 generated codes keep the v1a insert-and-retry safety net unchanged: `ON CONFLICT DO NOTHING` plus the collision metric.

Creates reach the client's home region (regional API address). Client and key hashes (no URLs) are copied read-only to every region so keys work everywhere; revocation then takes effect within the copy delay (seconds), which stays inside the spec's 60 seconds.

**Cost of a far user.** A non-popular link is served from its home region, so a distant user pays one wide-area round trip (about 100 to 150 ms) on a cold edge miss. Popular links come from the edge cache. This is accepted: the 50 ms p95 target applies at the service.

#### Kafka per data centre (answer to open point 2)

- **`clicks` topic.** The flush job of v1a (section 9.3) publishes one message per link and batch (`code`, `count`, `batchId`) instead of writing PostgreSQL directly. Only **sums** cross regions: the home region's consumer adds each sum to `click_count`, using `batchId` with the same primary-key guard as `click_flush`, so redelivery adds nothing twice. Edge counters use the same topic.
- **`link-events` topic.** A delete publishes `{code, deleted}`. Consumers in **every region** overwrite `link:{code}` with the gone marker in their Redis and purge the CDN entry. Events carry the code only, no URL. Delete events are replicated between regions (cluster replication) and are idempotent. Phase 1 needs `link-events` (two Redis instances); `clicks` is needed from phase 2.
- If Kafka is unavailable, redirects keep working from Redis and PostgreSQL. Click sums wait in Redis (the v1a buffer) and are published later. Deletes stay pending in the reconciler (section 9.4) and are retried.

#### Central observability (answer to open point 3)

- One OpenTelemetry collector per data centre receives metrics (the existing Micrometer metrics, unchanged names), logs and traces and sends them to central **Mimir** (metrics), **Loki** (logs) and **Tempo** (traces). Every series carries `region` and `dc` labels.
- **One Grafana** shows the existing dashboard and alerts with a region selector; alert rules run in Mimir. The rule from v1a (no codes, URLs or keys in telemetry) is what makes central storage safe.
- `observability/` is human-owned; the move to a central stack is a platform task.

#### Data residency (answer to open point 3)

**Full URLs stay in their home region**: in its PostgreSQL, backups and Redis. What crosses regions is limited to: click sums, delete events (codes), the alias index (alias to region), client and key hashes, and telemetry without URLs. One transient exception exists: the CDN edge keeps the redirect response of popular links for at most 30 seconds. Clients with a strict residency requirement can switch the edge cache off for their links (the origin then answers with no caching).

#### Stage 3 decisions to take later

- Accept the relaxed delete timing for other regions and the edge (at most one edge TTL after the purge).
- Choose the CDN product and the Kafka and PostgreSQL failover tooling.
- Decide the default home region per client and how a link could move to another region (not planned).

## 17. How each acceptance criterion maps to a component and a test

Tests are of three kinds. Unit tests (`*Test`) need no infrastructure. Integration tests (`*IT`, failsafe) run the application against real PostgreSQL and Redis in Testcontainers. Acceptance tests are the Cucumber scenarios (`@greenfield`, human-owned).

| Spec | Component | Tests |
|---|---|---|
| FR-1.1 to 1.6 create, `Location`, no de-duplication | `LinkController`, `LinkService`, `JpaLinkRepository` | `LinkServiceTest`; `CreateLinkIT`; `TRIM-11-create.feature` |
| FR-1.2 and 8: code format, randomness | `SecureRandomCodeGenerator` | `SecureRandomCodeGeneratorTest` (format, no reserved, spread) |
| FR-1.7 collision retry, metric, 503 | `LinkService`, `JpaLinkRepository.insertIfAbsent` | `LinkServiceTest` with a fake repository that conflicts; `CodeCollisionIT` (forced conflicts, counter and 503) |
| FR-1.8, FR-7.1 body and type errors (400, 413, 415) | `CreateLinkRequest` binding, `BodySizeLimitFilter`, `ProblemDetailsAdvice` | `ProblemDetailsAdviceTest`; `BodySizeLimitFilterTest`; `ErrorFormatIT` |
| FR-2.1 to 2.5 alias rules | `Alias`, `LinkService` | `AliasTest`; `TRIM-12-alias.feature`; `AliasIT` (deleted codes and another client's codes give 409, case-sensitivity) |
| FR-2.6 concurrent same alias | primary key on `links.code` | `ConcurrentAliasIT` (many threads, exactly one 201) |
| FR-3.1 to 3.5, 3.7 redirect | `RedirectController`, `RedirectService` | `RedirectServiceTest`; `RedirectIT` (headers, no cookies); `TRIM-13-redirect.feature` |
| FR-3.6 HEAD not counted | `RedirectController.peek` | `RedirectIT` |
| FR-4.1 to 4.3 details | `LinkController`, `LinkService`, `ClickCountReader` | `TRIM-14-details.feature`; `LinkDetailsIT` (404 for foreign link, 410 own deleted) |
| FR-5.1, 5.2, 5.5, 5.6 delete | `LinkService.delete`, `JpaLinkRepository.softDelete` | `LinkServiceTest`; `TRIM-15-delete.feature`; `DeleteIT` (repeat delete 410, foreign 404) |
| FR-5.3 cached link gone after 204, 503 when cache cannot be written | `RedisLinkCache.putGone`, `PurgeReconciler` | `DeleteCacheIT` (open, delete, open gives 410; Redis paused gives 503; after resume reconciler overwrites the entry); `PurgeReconcilerTest` |
| FR-5.4 codes never reused | primary key, tombstone | `DeleteIT` (alias of deleted code gives 409) |
| FR-6.1 to 6.5 safe targets | `TargetUrl` | `TargetUrlTest` (table of cases: 2048 and 2049, schemes, user-info, whitespace, self host with port and case, trailing dot); `TRIM-16-validation.feature` |
| FR-7.2, 7.3 no internals, no key echo | `ProblemDetailsAdvice`, `ProblemErrorController` | `ErrorFormatIT` (forced 500, unknown path, 405); `ProblemDetailsAdviceTest` |
| FR-8.1 to 8.4 API keys | `ApiKeyAuthenticationFilter`, `ApiKeyService`, `KeyHasher` | `ApiKeyServiceTest`; `KeyHasherTest`; `AuthenticationIT` (revoked key, wrong environment, identical bodies); `TRIM-17-api-keys.feature` |
| FR-8.2 authentication before validation | security filter order | `AuthenticationIT` (bad body and no key gives 401) |
| FR-8.5 public endpoints | `SecurityConfig` | `UrlShortenerApplicationTest` (unchanged); `AuthenticationIT` |
| FR-8.6 revocation | no key cache | `AuthenticationIT` (revoke, next call 401) |
| FR-9.1 to 9.4 ownership | `LinkService`, `softDelete` with `client_id` | `OwnershipIT` (two clients) |
| FR-10.1 to 10.4 base URL, headers | `AppProperties` validation, `ResponseHeaders`, Spring Security headers | `AppPropertiesTest` (prod needs https); `StartupValidationIT`; `CreateLinkIT` (spoofed `Host` and `X-Forwarded-Host` ignored) |
| FR-11.1 to 11.3, 11.5 Redis down or slow | `RedisLinkCache`, `RedirectService` | `RedisOutageIT` (container paused, and a context pointing at a closed port): redirect 302, click counted, create and delete behaviour, metric `error` |
| FR-11.4 PostgreSQL down | `ProblemDetailsAdvice` | `DatabaseOutageIT`: API 503, cached redirect still 302 |
| FR-11.6 cache behaviour | `RedisLinkCache`, `LinkService.create` | `CacheIT` (entry after create with 48 h TTL, entry after miss, no entry for unknown code) |
| FR-12.1, 12.2 exact counting, no write per redirect | `RedisClickBuffer`, `ClickFlushService` | `ClickCountingIT` (500 concurrent clicks on one code, count exact; SQL statement count stays low) |
| FR-12.3 restart, Redis down, 503 | `ClickBuffer`, `ClickStore`, `ClickFlushService` | `ClickFlushRecoveryIT` (orphan batch applied once, retried batch adds nothing twice); `ClickCountReaderTest`; `RedisOutageIT` (direct write); `ClickDurabilityIT` |
| FR-12.4 only counters stored | schema | `SchemaIT` (no per-click table, `links` columns as designed); `PrivacyIT` (no IP or user agent in logs) |
| FR-12.5 unknown and deleted not counted | `RedirectService` | `RedirectIT` |
| FR-13.1 to 13.3 bootstrap client and key | `BootstrapClientInitializer`, `AppProperties` | `BootstrapClientInitializerIT` (idempotent); `StartupValidationIT` (wrong prefix, `tm_test_` in prod refused); the acceptance suite |
| FR-13.4 operator note | documentation | Reviewed by the tech writer (README or `docs/operations.md`) |
| FR-14.1 to 14.7 metrics | listed in section 15 | `MetricsIT` (names, labels, low cardinality, no code in `uri`) |
| FR-15.1 to 15.4 migrations, constraints | Flyway migrations | `MigrationIT` (migrate from empty, `ddl-auto=validate`); `SchemaIT` (constraints) |
| NFR-1 speed | whole redirect path | `RedirectLatencyIT` (cache hit p95 under 10 ms, miss under 50 ms, against containers); existing alert |
| NFR-2, NFR-3 statelessness, availability | all state in Redis and PostgreSQL | `RedisOutageIT`; `TwoInstanceIT` (two contexts on shared stores: click total exact, delete seen by both) |
| NFR-7 health | `management.health.redis.enabled=false` | `HealthIT` (Redis paused, health UP; PostgreSQL down gives DOWN) |
| NFR-8 quality | build | `./mvnw verify` (Checkstyle, SpotBugs, JaCoCo); `ArchitectureTest` (domain does not depend on api or persistence) |

## 18. Items for human attention

1. **Approvals:** the `pom.xml` dependencies and the three Flyway migrations (SEC-003, section 13.1 and 7). The test initializer under `src/test/resources/META-INF`.
2. **Compose and Caddy (human-owned):** consider raising Redis `maxmemory` to 512 MB at year 1; confirm the Caddy access log does not store client IP addresses (NFR-4 only binds the application). Run at least two app instances in production.
3. **Operator note** for creating clients and keys by hand (FR-13.4) is to be written with the README update.
4. **Open risks carried from the spec:** no rate limiting (a leaked key can create links until revoked), up to about 1 second of counts lost on a hard Redis crash, no malware scanning of targets.
5. **Stage 3** (section 16.3) needs a product decision on delete timing across regions and a separate spec before any work starts.

## 19. Decisions

| Id | Decision | Based on |
|---|---|---|
| D1 | Hexagonal layout `api` / `domain` / `persistence` plus a thin `config`; ArchUnit enforces the dependency direction | requirements.D2 |
| D2 | PostgreSQL is the only source of truth; Spring Data JPA with native single-statement hot queries; schema by Flyway only; soft delete tombstones keep codes | requirements.D2, D9 |
| D3 | Spring Security stateless chain with a custom Bearer key filter; SHA-256 hash lookup, no key cache (immediate revocation) | requirements.D15, D16, D22 |
| D4 | Redis link cache: filled on create and on miss, 48 h TTL, gone marker overwrite on delete, no negative caching of unknown codes | requirements.D6, D8, D10 |
| D5 | Click counting is write-behind: Redis hash, one-second atomic rotation, exactly-once apply via `click_flush`, direct PostgreSQL fallback, 503 if neither works | requirements.D7, D8 |
| D6 | Delete commits to PostgreSQL first, then overwrites the cache; 204 only after both; `cache_purged` flag and a reconciler repair failed purges | requirements.D9, D10, D11 |
| D7 | 7-character `SecureRandom` codes, at most 5 attempts, collision metric, 503 when exhausted | requirements.D2, D5 |
| D8 | Errors are RFC 9457 problem+json with `urn:trimme:problem:*` types; one uniform 401 | requirements.D2, D15 |
| D9 | Content validation lives in domain value objects (`TargetUrl`, `Alias`); the API layer checks only structure; database constraints are the backstop | requirements.D4, D12, D13 |
| D10 | Health ignores Redis; Redis timeouts 50 ms; no circuit breaker and no rate limiting in v1a | requirements.D8, D18 |
| D11 | Test infrastructure starts shared Testcontainers through a `spring.factories` initializer because the acceptance glue is human-owned | requirements.D16 |
| D12 | Run at least two instances from the start; one PostgreSQL primary and one Redis are enough for year 1 | requirements.D1 |
| D13 | Scaling path in three stages; stage 3 is a future multi-region target (CDN, two phases, Kafka, central observability, residency) and not built in v1a | requirements.D18 |
| D14 | Stage 3 compatibility rule: 7-character codes stay in the phase 1 data centres; phase 2 codes have 8 characters with scrambled data-centre id and block counter; aliases through a replicated alias index; generator skips known aliases and alias creation refuses valid-decoding 8-character values | requirements.D4 |

## 20. v1b Client portal and guest sandbox (TRIM-21 to TRIM-25)

Inputs: `docs/change-impact.md` (decisions impact-analysis.D1 to D7) and the 21 `@adminui` scenarios in
`src/test/resources/features/v1b-client-portal/`. The v1a API keeps its behaviour for every normal client key; the
27 `@greenfield` scenarios run in the same acceptance gate.

The portal lives in the same application and Docker image. It follows the code as built in v1a (services call the
repository classes directly; review finding M1 about ports is not part of this change).

### 20.1 Packages and classes (new or changed)

```text
com.example.urlshortener
  security                     NEW: Spring Security wiring
    SecurityConfig             three SecurityFilterChain beans (20.3), BCryptPasswordEncoder, AuthenticationManager
    AccountUserDetailsService  loads ADMIN / CLIENT rows by lower-case email (never GUEST, never disabled)
    LoginAttemptListener       success and failure events: failed_logins, locked_until, portal_logins_total
    MustChangePasswordFilter   sends a signed-in user with must_change_password to /admin/password
    GuestSessionFilter         ends a GUEST session at the guest key's ends_at (absolute 2 hours)
    PortalUser                 record principal: clientId, email, role, mustChangePassword
  portal                       NEW: web layer of the portal (Thymeleaf controllers, form records)
    LoginController            GET /admin/login (button "Try as guest" only when guests are enabled)
    PasswordController         GET/POST /admin/password
    ClientAdminController      GET/POST /admin/clients, POST /admin/clients/{id}/disable   (ADMIN)
    KeyController              GET/POST /admin/keys, POST /admin/keys/{id}/renew, /revoke   (CLIENT, ADMIN)
    GuestController            POST /admin/guest, GET /admin/guest                          (sandbox only)
    forms/                     CreateClientForm, NewPasswordForm, NewKeyForm (records with Bean Validation)
  domain                       NEW services
    AccountService             create client (temporary password, mail), disable, change password, ensure admin
    KeyService                 generate, renew (old ends_at = now + overlap), revoke, list for one client
    GuestService               create guest (client + key), active guest count, expire guests (job)
    ApiKeyFactory              SecureRandom: prefix + 32 letters and digits; returns plain key once + hash + last4
    PasswordPolicy             at least 12 characters, not the temporary password, both fields equal
  persistence                  NEW / CHANGED
    AccountRepository          NEW: clients rows with account columns (JdbcClient, like v1a)
    ApiKeyRepository           CHANGED: findActiveKey(hash) -> KeyOwner(keyId, clientId, role); create, renew,
                               revoke (all with client_id in the WHERE clause), touchLastUsed (throttled)
    GuestLimiter               NEW: Redis counters for the guest rate limit and the sign-up limit (Lua INCR+EXPIRE)
  api
    ApiKeyFilter               CHANGED: uses findActiveKey; for role GUEST checks GuestLimiter (429 / 503);
                               calls touchLastUsed
  config
    AppProperties              CHANGED: admin, accounts, keys, guest settings (20.8)
    BootstrapInitializer       CHANGED: also AccountService.ensureAdmin()
    ScheduledJobs              CHANGED: guest expiry job every 5 minutes; scheduler pool size 2
    SandboxDocsEnvironmentPostProcessor  NEW: turns springdoc on only when app.environment=sandbox
src/main/resources
  templates/admin/             layout.html, login.html, password.html, clients.html, keys.html, key-shown.html,
                               guest.html
  static/css/portal.css        one CSS file: white background, green primary buttons, GitHub-like
  static/js/key.js             Copy (Clipboard API) and Download (Blob, trimme-<name>.env), no framework
  db/migration/V2__client_portal.sql
```

Colour key for the diagrams: blue = web/API layer, purple = domain services, green = database/cache/persistence,
grey = browser, clients and external systems.

```mermaid
flowchart LR
  browser([Browser]):::ext
  apiclient([API client / Swagger UI]):::ext
  subgraph security [security]
    chains[SecurityConfig<br/>3 filter chains]:::api
    uds[AccountUserDetailsService]:::api
    attempts[LoginAttemptListener]:::api
    mcp[MustChangePasswordFilter]:::api
    gsf[GuestSessionFilter]:::api
  end
  subgraph portal [portal]
    login[LoginController]:::api
    pwd[PasswordController]:::api
    clients[ClientAdminController]:::api
    keys[KeyController]:::api
    guest[GuestController]:::api
  end
  subgraph api [api]
    filter[ApiKeyFilter]:::api
    links[LinkController / RedirectController]:::api
  end
  subgraph domain [domain]
    acc[AccountService]:::domain
    ks[KeyService]:::domain
    gs[GuestService]:::domain
    factory[ApiKeyFactory]:::domain
    linksvc[LinkService]:::domain
  end
  subgraph persistence [persistence]
    accrepo[AccountRepository]:::store
    keyrepo[ApiKeyRepository]:::store
    limiter[GuestLimiter]:::store
    linkrepo[LinkRepository / LinkCache]:::store
  end
  pg[(PostgreSQL)]:::store
  redis[(Redis)]:::store
  mail([Mail server / Mailpit]):::ext

  browser --> chains --> login & pwd & clients & keys & guest
  chains --> uds --> accrepo
  chains --> attempts --> accrepo
  pwd & clients --> acc --> accrepo
  acc --> mail
  keys --> ks --> factory
  ks --> keyrepo
  guest --> gs --> factory
  gs --> accrepo & keyrepo & limiter
  gs --> linkrepo
  apiclient --> filter --> keyrepo
  filter --> limiter
  filter --> links --> linksvc --> linkrepo
  accrepo & keyrepo & linkrepo --> pg
  limiter & linkrepo --> redis

  classDef api fill:#dbeafe,stroke:#1d4ed8,color:#1e3a8a
  classDef domain fill:#ede9fe,stroke:#6d28d9,color:#4c1d95
  classDef store fill:#dcfce7,stroke:#15803d,color:#14532d
  classDef ext fill:#f1f5f9,stroke:#475569,color:#1e293b
```

```mermaid
classDiagram
  class PortalUser {
    <<record>>
    UUID clientId
    String email
    Role role
    boolean mustChangePassword
  }
  class Role {
    <<enumeration>>
    ADMIN
    CLIENT
    GUEST
  }
  class KeyOwner {
    <<record>>
    UUID keyId
    UUID clientId
    Role role
  }
  class NewKey {
    <<record>>
    UUID keyId
    String name
    String plainKey
    String last4
  }
  class KeyView {
    <<record>>
    UUID keyId
    String name
    String display
    Instant createdAt
    Instant lastUsedAt
    String status
  }
  class AccountService {
    +createClient(name, email) MailOutcome
    +disable(clientId)
    +changePassword(clientId, newPassword)
    +ensureAdmin()
  }
  class KeyService {
    +generate(clientId, name) NewKey
    +renew(clientId, keyId) NewKey
    +revoke(clientId, keyId)
    +list(clientId) List~KeyView~
  }
  class GuestService {
    +createGuest(ipHash) NewKey
    +activeGuests() long
    +expireEndedGuests() int
  }
  class ApiKeyFactory {
    +create(prefix) NewKey
  }
  class PasswordPolicy {
    +check(newPassword, confirm) List~String~
  }
  class ApiKeyRepository {
    +findActiveKey(hash) Optional~KeyOwner~
    +touchLastUsed(keyId)
    +insert(clientId, name, hash, last4, env, endsAt)
    +endAt(clientId, keyId, instant) boolean
    +revoke(clientId, keyId) boolean
  }
  class GuestLimiter {
    +allowCall(keyId) Decision
    +allowSignup(ipHash) boolean
  }
  PortalUser --> Role
  KeyOwner --> Role
  KeyService --> ApiKeyFactory
  KeyService --> ApiKeyRepository
  GuestService --> ApiKeyFactory
  GuestService --> GuestLimiter
  AccountService --> PasswordPolicy
  KeyService ..> NewKey
  KeyService ..> KeyView
```

### 20.2 Data model: `V2__client_portal.sql`

```sql
ALTER TABLE clients
    ADD COLUMN email                varchar(254) NULL,
    ADD COLUMN password_hash        varchar(100) NULL,
    ADD COLUMN role                 varchar(8)   NOT NULL DEFAULT 'CLIENT'
        CHECK (role IN ('ADMIN', 'CLIENT', 'GUEST')),
    ADD COLUMN must_change_password boolean      NOT NULL DEFAULT false,
    ADD COLUMN failed_logins        integer      NOT NULL DEFAULT 0,
    ADD COLUMN locked_until         timestamptz  NULL,
    ADD COLUMN disabled_at          timestamptz  NULL;
CREATE UNIQUE INDEX clients_email_uq ON clients (email) WHERE email IS NOT NULL;
CREATE INDEX clients_guest_idx ON clients (role) WHERE role = 'GUEST' AND disabled_at IS NULL;

ALTER TABLE api_keys
    ADD COLUMN name         varchar(64) NULL,
    ADD COLUMN last4        char(4)     NULL,
    ADD COLUMN last_used_at timestamptz NULL,
    ADD COLUMN ends_at      timestamptz NULL;
CREATE UNIQUE INDEX api_keys_client_name_uq ON api_keys (client_id, name)
    WHERE revoked_at IS NULL AND name IS NOT NULL;
```

- Emails are stored lower-case (the service lower-cases them), so the plain unique index is case-insensitive in
  practice.
- The client `name` stays unique (v1a). Portal names are free text; the service appends a short suffix if a name is
  already taken. Guest names are `guest-` plus 10 random letters and digits.
- The key lookup (20.4) joins `api_keys` to `clients` on the primary key; `key_hash` is already unique-indexed.
- Renewing keeps the name: the old row gets `ends_at` and keeps its name until it ends, so the partial unique index
  includes only rows that are not revoked. Renew therefore revokes nothing; the **new** row gets the name and the
  old row is renamed to `<name> (old)` in the same transaction.

### 20.3 Security filter chains

| Order | `securityMatcher` | Session | CSRF | Rules |
|---|---|---|---|---|
| 1 | `/api/**` | `STATELESS` | off | `permitAll`; `ApiKeyFilter` (servlet filter, as in v1a) keeps authenticating and answering 401/429/503. No `httpBasic`, no form login |
| 2 | `/admin/**` | `IF_REQUIRED`, `changeSessionId` on sign-in | on (cookie-less session token, hidden `_csrf` field) | `/admin/login`, `POST /admin/guest`, `/admin/guest` (when enabled) open; `/admin/clients/**` needs `ADMIN`; `/admin/keys/**` needs `ADMIN` or `CLIENT`; `GUEST` may open only `/admin/guest` and logout; anything else under `/admin/**` authenticated |
| 3 | any other request | `STATELESS` | off | `permitAll` (`/{code}`, `/actuator/**`, `/error`, `/swagger-ui/**`, `/v3/api-docs/**`, `/css/**`, `/js/**`) |

- Form login: `loginPage("/admin/login")`, `loginProcessingUrl("/admin/login")`, parameters `username` and
  `password`, `defaultSuccessUrl("/admin/keys")`, `failureUrl("/admin/login?error")` for **every** failure type
  (bad credentials, unknown user, locked, disabled), so the page and message are always the same.
- Logout: `POST /admin/logout` (CSRF protected), invalidates the session, redirects to `/admin/login?logout`.
- Access denied: status 403 with a small Thymeleaf page; unauthenticated `/admin/**` redirects to `/admin/login`.
- Cookie: `server.servlet.session.cookie.http-only=true`, `same-site=lax`, `secure=true`, `name=TRIMME_SESSION`;
  `server.servlet.session.timeout=30m`. Caddy terminates TLS; the Secure flag is honoured by browsers on HTTPS.
- Default security headers stay on for all chains (accepted in change-impact section 4).
- No `UserDetailsService` is used by chains 1 and 3; Spring Boot's generated default user is disabled because a
  `UserDetailsService` bean exists.
- `MustChangePasswordFilter` (chain 2, after authentication): if the principal has `mustChangePassword`, every
  request except `/admin/password`, `/admin/logout`, `/css/**` and `/js/**` redirects (302) to `/admin/password`.
  After a successful change, the controller replaces the principal in the security context with
  `mustChangePassword = false`.
- `GuestSessionFilter` (chain 2): for a `GUEST` principal, if the guest's key `ends_at` has passed, it invalidates
  the session and redirects to `/admin/login?expired`.

### 20.4 API-key check and guest limits (changed `ApiKeyFilter`)

```sql
SELECT k.id, k.client_id, c.role
FROM api_keys k JOIN clients c ON c.id = k.client_id
WHERE k.key_hash = :hash AND k.revoked_at IS NULL
  AND (k.ends_at IS NULL OR k.ends_at > now()) AND c.disabled_at IS NULL
```

Order inside the filter for `/api/**`: header and prefix check (v1a, no DB) -> `findActiveKey` -> 401 if empty ->
if role is `GUEST`: `GuestLimiter.allowCall(keyId)` -> 429 or 503 -> body size check (v1a) ->
`touchLastUsed(keyId)` -> controller. For the link cap, `LinkService.create` receives the client role: for `GUEST`
it counts the client's links that are not deleted (`SELECT count(*) ... WHERE client_id = :c AND deleted_at IS
NULL`, indexed) and refuses the 21st with 429. The count can be passed by one or two links under concurrent
creates; this is accepted for a sandbox guest.

`GuestLimiter.allowCall`: one Lua script, `INCR rl:{keyId}:{epochSecond}`; if the result is 1, `EXPIRE 2`; allowed
when the result is at most `app.guest.rate-per-second`. Any Redis error makes `allowCall` return `UNAVAILABLE`, and
the filter answers 503 (fail closed for guests). Normal keys never call the limiter, so a Redis outage changes
nothing for them.

`touchLastUsed`: `UPDATE api_keys SET last_used_at = now() WHERE id = :id AND (last_used_at IS NULL OR
last_used_at < now() - interval '1 minute')`. A failure is logged and ignored (it never fails the API call).

New problem type: `urn:trimme:problem:rate-limited`, status 429, title "Too many requests", header
`Retry-After: 1`; detail "Guest keys allow 1 request per second." or "Guest keys allow at most 20 links."

### 20.5 Pages and the HTML hooks

| Page | Template | Hooks the acceptance tests use |
|---|---|---|
| `/admin/login` | `login.html` | form `POST /admin/login` with `username`, `password`, `_csrf`; error text from `?error`; guest form `POST /admin/guest` (sandbox only) |
| `/admin/password` | `password.html` | `newPassword`, `confirmPassword`, `_csrf`; errors re-render the page (200) and keep the user on `/admin/password` |
| `/admin/clients` | `clients.html` | create form (`name`, `email`); `<tr data-email="...">` rows with a form `action=".../clients/{id}/disable"`; active guest count |
| `/admin/keys` | `keys.html` | generate form (`name`); `<tr data-key-name="..." data-status="active|revoked|expired">` with forms `.../keys/{id}/renew` and `.../keys/{id}/revoke`; link `href="/swagger-ui.html"` |
| after generate / renew / guest | `key-shown.html`, `guest.html` | the full key once, `id="copy-key"`, `id="download-key"`, the file name `trimme-<name>.env`, `href="/swagger-ui.html"` |

- Generate and renew answer the POST with the page directly (status 200, no redirect), so the plain key is never
  put in a URL, a flash attribute or the session. The response has `Cache-Control: no-store`.
- `key.js` reads the key from the page, copies it with `navigator.clipboard.writeText`, and builds the download
  with a `Blob` (`TRIMME_API_KEY=<key>`); no server endpoint returns the key again.
- A key that belongs to another client (renew or revoke) gives 404 (`ResponseStatusException`), because every
  repository call has `client_id` in its `WHERE` clause.
- The layout shows the signed-in email, a sign-out button (POST form) and, in the sandbox, a "Sandbox" badge.

### 20.6 Page flows

```mermaid
sequenceDiagram
  autonumber
  box rgba(241,245,249,0.6) Outside
    participant B as Browser
  end
  box rgba(219,234,254,0.6) security and portal
    participant SC as SecurityConfig chain 2
    participant L as LoginAttemptListener
    participant M as MustChangePasswordFilter
    participant P as PasswordController
  end
  box rgba(220,252,231,0.6) persistence
    participant A as AccountRepository
  end
  B->>SC: POST /admin/login (username, password, _csrf)
  SC->>A: load account by email
  alt unknown, wrong password, locked or disabled
    rect rgba(239,68,68,0.12)
      SC->>L: failure event
      L->>A: failed_logins + 1, lock 15 min at the 5th
      SC-->>B: 302 /admin/login?error (one general message)
    end
  else password correct
    SC->>L: success event
    L->>A: failed_logins = 0, locked_until = null
    SC-->>B: 302 /admin/keys (new session id, cookie HttpOnly, SameSite=Lax)
    B->>M: GET /admin/keys
    alt must_change_password
      M-->>B: 302 /admin/password
      B->>P: POST /admin/password (newPassword, confirmPassword)
      alt too short, temporary password or not equal
        rect rgba(239,68,68,0.12)
          P-->>B: 200 password page with the reason
        end
      else valid
        P->>A: store BCrypt hash, must_change_password = false
        P-->>B: 302 /admin/keys
      end
    else password already changed
      M-->>B: keys page
    end
  end
```

```mermaid
sequenceDiagram
  autonumber
  box rgba(241,245,249,0.6) Outside
    participant B as Browser
    participant C as API client
  end
  box rgba(219,234,254,0.6) portal and api
    participant K as KeyController
    participant F as ApiKeyFilter
  end
  box rgba(237,233,254,0.6) domain
    participant S as KeyService
  end
  box rgba(220,252,231,0.6) persistence
    participant R as ApiKeyRepository
  end
  B->>K: POST /admin/keys (name, _csrf)
  K->>S: generate(clientId, name)
  S->>R: insert(hash, last4, name, environment)
  K-->>B: 200 key page: full key once, Copy, Download, no-store
  C->>F: POST /api/v1/urls (Bearer key)
  F->>R: findActiveKey(hash)
  F-->>C: 201 (v1a flow)
  B->>K: POST /admin/keys/{id}/renew
  K->>S: renew(clientId, keyId)
  alt key not owned by this client
    rect rgba(239,68,68,0.12)
      K-->>B: 404
    end
  else owned
    S->>R: old key ends_at = now + 7 days, new key inserted
    K-->>B: 200 key page with the new key
  end
  B->>K: POST /admin/keys/{id}/revoke
  K->>S: revoke(clientId, keyId)
  S->>R: revoked_at = now (client_id in WHERE)
  C->>F: POST /api/v1/urls (revoked key)
  rect rgba(239,68,68,0.12)
    F-->>C: 401 problem (same as every key failure)
  end
```

```mermaid
sequenceDiagram
  autonumber
  box rgba(241,245,249,0.6) Outside
    participant B as Browser
    participant C as API client
  end
  box rgba(219,234,254,0.6) portal and api
    participant G as GuestController
    participant F as ApiKeyFilter
  end
  box rgba(237,233,254,0.6) domain
    participant GS as GuestService
  end
  box rgba(220,252,231,0.6) persistence
    participant GL as GuestLimiter (Redis)
    participant R as Repositories (PostgreSQL)
  end
  B->>G: POST /admin/guest (_csrf), sandbox only
  G->>GL: allowSignup(HMAC of client IP)
  alt more than 10 sign-ups this hour
    rect rgba(239,68,68,0.12)
      G-->>B: 429 guest page "try again later"
    end
  else allowed
    G->>GS: createGuest()
    GS->>R: GUEST client + key with ends_at = now + 2 h
    G-->>B: 200 guest page: key once, Copy, Download, Swagger link (GUEST session)
  end
  C->>F: POST /api/v1/urls (guest key)
  F->>R: findActiveKey (role GUEST)
  F->>GL: allowCall(keyId)
  alt second call in the same second
    rect rgba(239,68,68,0.12)
      F-->>C: 429 rate-limited, Retry-After: 1
    end
  else Redis unavailable
    rect rgba(239,68,68,0.12)
      F-->>C: 503 (fail closed, guests only)
    end
  else allowed
    F-->>C: 201, or 429 at the 21st link
  end
  Note over GS,R: every 5 minutes: ended guests get their links soft-deleted (cache gone marker), key revoked, client disabled
```

### 20.7 Accounts, mail and the admin

- `AccountService.ensureAdmin()` at start-up: if no row has `app.admin.email`, insert `role = ADMIN`, BCrypt hash
  of `app.admin.initial-password`, `must_change_password = true`. Both settings are required when the portal is on;
  the application refuses to start without them (the values are never logged).
- `createClient(name, email)`: inserts `role = CLIENT`, hash of `app.accounts.temp-password` (default `admin123`),
  `must_change_password = true`, then sends a plain-text mail with the sign-in URL and the temporary password through
  `JavaMailSender`. A `MailException` is logged (without the password) and the page shows "Account created; the
  email could not be sent". The account is kept.
- `disable(clientId)`: sets `disabled_at`; its keys fail at once (20.4) and its users cannot sign in
  (`AccountUserDetailsService` returns a disabled user, which fails with the same general error).
- BCrypt strength 10 (about 70 ms per check). Lockout: `failed_logins` reaches 5 -> `locked_until = now + 15 min`;
  the counter resets on success or after the lock ends.

### 20.8 Configuration

| Property | Default | Notes |
|---|---|---|
| `app.admin.email`, `app.admin.initial-password` | none (required) | environment variables in Docker; test values from `PortalSteps` |
| `app.accounts.temp-password` | `admin123` | requirement |
| `app.keys.renew-overlap` | `P7D` | old key keeps working this long after renew |
| `app.guest.enabled` | `true` in sandbox, forced `false` in prod | |
| `app.guest.ttl` | `PT2H` | absolute life of guest key and session |
| `app.guest.rate-per-second` | `1` | per guest key |
| `app.guest.max-links` | `20` | per guest |
| `app.guest.signups-per-hour` | `10` | per client IP (hashed) |
| `app.guest.ip-hash-key` | random per start when empty | HMAC key for the IP hash; a random key only resets the counters on restart |
| `spring.mail.host`, `spring.mail.port` | none | Mailpit locally (`docker-compose.yml`) |
| `springdoc.api-docs.enabled`, `springdoc.swagger-ui.enabled` | set by `SandboxDocsEnvironmentPostProcessor` | true only in sandbox, unless set explicitly |

`springdoc.swagger-ui.path=/swagger-ui.html`; an `OpenAPI` bean adds the `bearerAuth` HTTP Bearer scheme and applies
it to `/api/**` operations.

### 20.9 Technology choices (v1b)

| Need | Choice | Alternatives considered | Why |
|---|---|---|---|
| Sign-in, sessions, CSRF | Spring Security 7 (Boot starter) | Hand-written filter (as v1a's API key) | Form login, session fixation protection, CSRF and password encoding are security-critical and well tested in Spring Security |
| Pages | Thymeleaf | React/Vue SPA, JSP | Requirement: server-rendered, no JavaScript framework; Thymeleaf escapes output by default |
| Password hashing | BCrypt (strength 10) | Argon2, PBKDF2 | Requirement; built into Spring Security, no native library |
| Mail | Spring Mail (`JavaMailSender`) | Provider SDK | Requirement; works with Mailpit locally and any SMTP relay |
| API docs | springdoc-openapi 3.x (Boot 4 line) | Hand-written OpenAPI file | Generated from the controllers, so it cannot drift |
| Guest limits | Redis counters with a Lua script | Bucket4j, in-memory limiter | Redis already runs; one atomic script; holds across instances; no new dependency |
| Sessions storage | In-memory Tomcat sessions | Spring Session with Redis | Portal traffic is tiny; with two instances Caddy uses sticky sessions (`lb_policy cookie`) for `/admin/*`. Spring Session is the next step if sticky routing is not wanted |

New dependencies (Apache-2.0, versions managed by Spring Boot except springdoc): `spring-boot-starter-security`,
`spring-boot-starter-thymeleaf`, `spring-boot-starter-mail`, `org.springdoc:springdoc-openapi-starter-webmvc-ui`
(3.x), and for tests `spring-security-test`. They need human approval (SEC-003), as does `V2__client_portal.sql`.

### 20.10 Capacity (portal and guests)

- Portal: a few hundred client teams in year 1, a few page views per team per day: far below 1 request per second.
  BCrypt costs about 70 ms of one CPU per sign-in.
- Guests: at most 10 new guests per hour per IP; each guest can make at most 1 API request per second and 20 links,
  and lives 2 hours. Even 1,000 active guests add at most 1,000 requests per second of cheap 429/201 work and 20,000
  short-lived links, which the year-1 sizing (section 14) absorbs. Redis holds one small counter per active guest per
  second (2-second expiry) and one per signing-up IP per hour.
- Storage: one `clients` row and one `api_keys` row per guest (about 300 bytes); guests are disabled, not deleted,
  so codes stay reserved. At 1,000 guests a day this is about 100 MB per year.

### 20.11 Tests and acceptance mapping

| Criterion | Component | Test |
|---|---|---|
| TRIM-21 create client, list, first sign-in to change password | `ClientAdminController`, `AccountService`, `MustChangePasswordFilter` | `TRIM-21-accounts` 1; `AccountServiceTest` |
| TRIM-21 client gets 403 on admin pages | `SecurityConfig` chain 2 | `TRIM-21-accounts` 2; `SecurityConfigTest` (`@WebMvcTest` + `spring-security-test`) |
| TRIM-21 disabled client's key gets 401 | `ApiKeyRepository.findActiveKey` | `TRIM-21-accounts` 3; `ApiKeyRepositoryIT` |
| TRIM-22 sign-in, change password, weak passwords, lockout, logout, CSRF, cookie | `SecurityConfig`, `LoginAttemptListener`, `PasswordPolicy`, `PasswordController` | `TRIM-22-sign-in` 1 to 9; `PasswordPolicyTest`, `LoginAttemptListenerTest` (fixed clock for the 15-minute unlock) |
| TRIM-23 generate once, copy/download, works on API, own keys only | `KeyController`, `KeyService`, `ApiKeyFactory`, `key.js` | `TRIM-23-generate-key` 1 and 2; `ApiKeyFactoryTest` (format, randomness, hash) |
| TRIM-24 renew overlap, revoke, other client's key 404 | `KeyService`, `ApiKeyRepository` | `TRIM-24-renew-revoke` 1 to 3; `KeyServiceTest` (fixed clock: old key ends after 7 days) |
| TRIM-25 sandbox API docs and Swagger, link from keys page | springdoc, `SandboxDocsEnvironmentPostProcessor` | `TRIM-25-sandbox` 1 to 3; `SandboxDocsIT` with `app.environment=prod` gives 404 |
| v1a unchanged | chain 1, `ApiKeyFilter` | 27 `@greenfield` scenarios; `ApiKeyFilterTest`: normal keys never call `GuestLimiter` |
| Guest key and session end after 2 h | `GuestService`, `ApiKeyRepository`, `GuestSessionFilter` | `GuestServiceTest`, `GuestSessionFilterTest` (fixed clock) |
| Guest 1 request per second, 503 when Redis is down | `GuestLimiter`, `ApiKeyFilter` | `GuestLimiterIT` (Testcontainers Redis), `ApiKeyFilterTest` |
| Guest 20-link cap, sign-up limit, expiry job | `LinkService`, `GuestController`, `GuestService` | `GuestApiIT` |
| Guest off in prod | `GuestController`, `LoginController` | `GuestDisabledIT` (`app.environment=prod`) |

The test configuration (`src/test/resources/application.properties`) adds `app.admin.email` and
`app.admin.initial-password` with the values from `PortalSteps` (placeholders on the SEC-001 allow-list). No mail
server runs in tests; the mail failure path is exercised by the acceptance scenarios.

### 20.12 Decisions (v1b)

| Id | Decision | Based on |
|---|---|---|
| D15 | Portal in the same application: new `security` and `portal` packages, services in `domain`, JdbcClient repositories in `persistence`, following the v1a code as built | impact-analysis.D3 |
| D16 | Three `SecurityFilterChain`s: `/api/**` stateless permitAll with the existing `ApiKeyFilter`; `/admin/**` session, form login, CSRF, roles; everything else permitAll and stateless | impact-analysis.D3 |
| D17 | One migration `V2__client_portal.sql`: account columns, role ADMIN/CLIENT/GUEST, `disabled_at` on `clients`; name, last4, last_used_at, ends_at on `api_keys`; partial unique indexes | impact-analysis.D1 |
| D18 | Key check joins `clients`: not revoked, not past `ends_at`, client not disabled; same 401 for every failure; `last_used_at` throttled to once a minute | impact-analysis.D2, D5 |
| D19 | Keys: prefix + 32 SecureRandom letters and digits; only SHA-256 hash and last 4 stored; the plain key is rendered once in the POST response with `no-store`, never redirected or stored in the session | impact-analysis.D4 |
| D20 | All sign-in failures go to `/admin/login?error`; lockout after 5 failures for 15 minutes via authentication events; BCrypt strength 10; must-change-password enforced by a filter | impact-analysis.D6, requirement |
| D21 | Another client's key gives 404 (client id in every WHERE clause); a mail failure keeps the account and shows a notice | impact-analysis.D6 |
| D22 | Guests: sandbox only; GUEST client and key with absolute 2-hour `ends_at`; GUEST session limited to its page and ended by `GuestSessionFilter` | impact-analysis.D7 |
| D23 | Guest limits in Redis with one Lua script: 1 request per second per guest key (429, `Retry-After: 1`, 503 when Redis fails), 20-link cap, 10 sign-ups per hour per HMAC-hashed IP; normal keys never touch the limiter | impact-analysis.D7 |
| D24 | Guest expiry job every 5 minutes soft-deletes guest links (with the v1a gone marker), revokes the key and disables the client; rows are kept so codes stay reserved; scheduler pool 2 | impact-analysis.D7 |
| D25 | Swagger (springdoc 3.x) only in sandbox, switched by an `EnvironmentPostProcessor`; Bearer security scheme on `/api/**` | requirement |
| D26 | In-memory sessions with sticky routing for `/admin/*` at two instances; Spring Session with Redis is the documented next step | impact-analysis.D3 |
