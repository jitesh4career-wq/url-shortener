# Code review: TrimMe v1a Link API (epic TRIM-1, TRIM-11 to TRIM-19)

Scope: `src/main`, `src/test`, `pom.xml`, `application.yml`, the Flyway migration, and the docs, checked against `docs/spec.md`, `docs/design.md`, `docs/test-plan.md`, the decisions requirements.D1-D22, design.D1-D14, test-plan.D1-D6 and implement.D1-D5, and the human-owned Cucumber contract.

Verdict: **REQUEST_CHANGES** (1 blocker, 5 majors, several minors).

Build evidence in `target/`: 7 failsafe tests pass (`LinkApiIT` 5, `ClickCountingIT` 2), the unit tests pass, and the 27 `@greenfield` scenarios passed in an acceptance run. The normal `./mvnw verify` excludes the `greenfield` tag, so those scenarios only run under `-Pacceptance`.

## 1. What is correct

- **Create** (FR-1, FR-2): 7-character `SecureRandom` codes, `INSERT ... ON CONFLICT DO NOTHING` with at most 5 attempts, the collision counter, 503 when exhausted, and 409 for taken aliases. Tombstones keep their codes, so a deleted code is never reused. `Location` and `shortUrl` come from `app.base-url` only. Non-string `url` or `alias` values give 400 through the `Object` DTO fields.
- **Safe targets** (FR-6, open-redirect risk): only absolute http/https URLs with a host. Whitespace, control and non-ASCII characters are refused, so there is no CR/LF in `Location` and no backslash tricks. User-info is refused, the 2048-character limit holds, and the TrimMe self-host check ignores case, port and trailing dot. `LinkRulesTest` covers the boundaries.
- **Authentication** (FR-8): Bearer scheme, key shape and environment prefix checked before any DB call, SHA-256 hash lookup, `revoked_at is null`, no key cache. The 401 body and `WWW-Authenticate` header are identical for every failure. The key is never logged or echoed.
- **Ownership**: foreign and unknown codes both give 404, and `softDelete` has `client_id` in its `WHERE`. `LinkApiIT` covers this.
- **Delete** (FR-5.3): soft delete first, then overwrite the cache with the gone marker, 503 on cache failure, `cache_purged` flag with a partial index, and a 5-second reconciler. Cache fill uses `SET NX`, so a stale reader cannot resurrect a deleted link. The ordering is race-safe.
- **Click counting** (FR-12): Redis `HINCRBY`, and atomic Lua rotation (`RENAME` + `SADD`) so exactly one instance wins per cycle. Each batch is applied once through the `click_flush` primary key, with sorted updates to avoid deadlocks. Concurrent flushes by several instances, or a flush racing the details read, cannot double count: the second inserter blocks on the PK and then does nothing. A leftover batch is retried safely. Fallback is a direct PostgreSQL `UPDATE`, and the redirect returns 503 if neither store works. HEAD, 404 and 410 are not counted.
- **Errors**: RFC 9457 problem+json with `urn:trimme:problem:*` types, generic 500 and 503 text, and no stack traces. Spring's own errors come out as problem+json too (documented in README, docs.D2).
- **Schema and config**: the Flyway constraints match the design (code format check, `COLLATE "C"`, fillfactor). `AppProperties` enforces https in prod and the bootstrap-key prefix. The key value is never in a message. The Redis health indicator is off and the access log is off.
- **Metrics**: the names and labels match `observability/` (`urls_created_total`, `urls_redirects_total{result}`, `urls_redirect_seconds`, `urls_code_collisions_total`, `urls_cache_requests_total{result}`).

## 2. Findings

### Blocker

**B1. The test plan is mostly not implemented.**
The plan (test-plan.D1 to D6) promises about 20 integration test classes and several unit and web-slice classes, and says tests are never skipped or weakened. Only this exists:

- integration: `LinkApiIT` (5 tests) and `ClickCountingIT` (2 tests; 200 parallel clicks instead of the planned 500);
- unit: `LinkRulesTest`, `CodeGeneratorTest` (includes the key-hash vector), `AppPropertiesTest`.

These behaviours are untested. All were explicitly planned or required by the spec:

- **Redis outage** (FR-11.2, FR-12.3, test-plan.D2): redirect, create and details with Redis paused, the direct PostgreSQL click fallback, the `urls_cache_requests_total{result="error"}` increment, and recovery. `ApiExceptionHandler.handleData` and `handleUnexpected` are at 0 % coverage in the JaCoCo report.
- **Delete with Redis down** returning 503, and `reconcilePurges` repairing it later (FR-5.3). The cache-hit-then-delete case is only in Cucumber, which is excluded from the normal build.
- **PostgreSQL outage** (FR-11.4): API 503, cached redirects still served, uncached redirects 503.
- **Exactly-once restart and failure paths** (test-plan.D3): a leftover batch applied once, a shutdown flush, Redis or PostgreSQL failure during a flush, and two application contexts flushing concurrently. Only the single-context happy path is covered.
- **No unit tests** for `LinkService`, `RedirectService`, `ClickService` (fallback to PostgreSQL, 503 when both fail, idempotent flush), `ApiKeyFilter` or `ApiExceptionHandler`. The domain logic with the most risk has no fast tests.
- **Others**: bootstrap idempotence and startup refusal, metrics shape (including the low-cardinality `uri` tag), the 413 and 503 branches of the filter, malformed-percent paths, `HeadersIT` (forged `Host` and `X-Forwarded-*`), `MigrationIT` constraints, and a no-IP/no-user-agent privacy check.
- **Architecture**: no `ArchitectureTest` although design.D1 says one enforces the layering (see M3).

Required: implement the missing integration and unit tests as planned, or have a human revise `docs/test-plan.md` explicitly. The minimum for approval is:

1. Redis-pause IT (redirect, click fallback, create, delete 503 followed by reconciler repair).
2. PostgreSQL-pause IT.
3. Restart and exactly-once ITs (leftover batch, double apply, two contexts).
4. Unit tests for `ClickService`, `RedirectService`, `LinkService` and `ApiKeyFilter` with fakes or mocks.
5. A metrics IT.
6. A bootstrap and startup-validation test.

No test may be skipped. Pause and unpause must always happen in teardown (test-plan.D2).

### Major

**M1. `ApiKeyFilter` decides what to authenticate from the raw request URI.**
`request.getRequestURI().startsWith("/api/")` is evaluated on the undecoded URI, but Tomcat and Spring MVC match on the decoded path with `;params` removed. Paths such as `/api;x=1/v1/urls` and `/%61pi/v1/urls` skip the filter yet still reach `LinkController`. Today this fails closed, but only by accident: `@RequestAttribute(clientId)` is missing, so the caller gets 400 from Spring instead of the required identical 401 (requirements.D15, FR-8.2). Any future endpoint without that attribute would be an authentication bypass.
Fix: use a default-deny rule. Authenticate everything except `GET`/`HEAD /{code}` (a single segment, matched on the decoded path) and `/actuator/**`. Or normalise with `getServletPath()`. Add an IT for the path-parameter and encoded variants.

**M2. Dead and odd code in `ApiKeyFilter.writeProblem`, with untested branches.**
`PROBLEM.formatted(...).toLowerCase(Locale.ROOT).equals("") ? "" : PROBLEM.formatted(...)` formats the string twice and can never be true. JaCoCo shows the missed branch. The 413 and 503 branches of the filter are also untested.
Fix: write the formatted string once, add tests for 401, 413 and 503, and remove the unused `Locale` import.

**M3. The implementation breaks the architecture rule in design.D1 and the docs do not reflect it.**
`domain` imports `config.AppProperties` and `persistence.*` (`LinkService`, `RedirectService`, `ClickService`), and there is no ArchUnit test. design.D1, D2, D3 and D10 and the whole test plan assume ports, Spring Data JPA, Spring Security and a circuit breaker. implement.D1 chose the compact variant but nothing amends the design. `docs/design.md` and `docs/test-plan.md` are therefore partly false: for example `LinkStore`, `RedisCircuitBreakerTest` and `ApiKeyFilterWebTest`.
Fix: either add small ports and an ArchUnit test, or record an explicit design amendment (human-approved) and update the two documents. The README already admits the difference.

**M4. The 8 KiB body limit is not enforced for chunked or undeclared bodies (spec FR-1.8, implement.D5).**
The filter only checks `Content-Length`. Jackson reads the entire stream, so an authenticated client can send an arbitrarily large chunked body. Authentication runs first, so the risk is limited to known clients, but the stated 413 requirement is not met and the README documents it as a limitation.
Fix: wrap the request in a byte-counting `HttpServletRequestWrapper` that throws, mapped to 413. Alternatively set Tomcat `max-swallow-size`/`max-http-post-size` for the app, and test it.

**M5. Missing integration test for read-your-writes `clickCount` while a flush runs (FR-4.2).**
`details()` flushes inside the request and then reads the row. The logic looks correct (see section 1), but it is the most concurrency-sensitive spec statement and the test plan calls for `DetailsIT#detailsDuringFlushNeverShowShortCount` with concurrent opens and the timer flush. Add it together with the two-context test in B1. It is also worth deciding whether every details call should perform a full flush. At low API rates this is acceptable, but record that as a decision.

### Minor

- m1. With Redis down, each redirect pays up to two 50 ms timeouts (cache read and counter) plus PostgreSQL. Design section 14 claims p95 under 50 ms "holds even with Redis degraded", which is not arithmetically true. `ClickService.record` also logs a WARN per click during an outage, which can flood logs at 2,000 per second. Consider a short "skip Redis for N seconds" switch; design.D10 allows it as a follow-up.
- m2. `RedirectService` calls `registry.timer("urls.redirect")` and `registry.counter(...)` on every request (a meter lookup each time). Cache the meters. `urls_redirects_total{result=found}` is not counted when the click recording fails with 503.
- m3. Bootstrap rotation: changing `app.security.bootstrap-client-key` leaves the old key's hash active. `api_keys.environment` is stored but never checked at authentication (only the prefix is). Document or enforce.
- m4. `spring-boot-starter-data-jpa` (Hibernate with `ddl-auto: validate`, no entities) and `spring-boot-starter-validation` are not used by the code. `spring-boot-starter-jdbc` would be enough. Removing dependencies needs human approval (pom.xml is human-owned).
- m5. `ClickCountingIT` uses 200 parallel clicks, not the planned 500, and has no statement-count assertion for "no UPDATE per click" (FR-12.2).
- m6. Lettuce is not configured with `REJECT_COMMANDS` while disconnected (design.D10 says fail fast). The 50 ms command timeout bounds the delay, but this is untested.
- m7. The ApiKeyFilter is registered as a plain servlet `@Component`, so Actuator requests pass through it too (only sets `nosniff`). That is harmless but undocumented.

## 3. Consistency with earlier decisions

| Decision | Status |
|---|---|
| requirements.D2-D22 | Honoured in code (codes, 302 + `no-store`, 410, uniform 401, 404 for foreign links, base-url, HEAD not counted). Exception: D15 "authentication before everything" is only partly true for odd URLs (M1). |
| design.D1 (layers + ArchUnit) | Not met (M3). |
| design.D2, D3 (JPA, Spring Security) | Replaced by implement.D1 with no design amendment (M3). |
| design.D4-D8 | Met in substance. |
| design.D10 (50 ms timeouts, no circuit breaker) | Met (see m1, m6). |
| design.D11, test-plan.D6, implement.D4 (test infrastructure) | Met: jdbc:tc URL and a Redis initializer in `spring.factories`. |
| test-plan.D1-D5 | Not met (B1). |
| implement.D5 (chunked bodies) | Known gap, now M4. |
| docs.D1, D2 | README matches the code. |

## 4. Required actions before approval

1. B1: implement the planned integration and unit tests (outage, restart, exactly-once, services, filter, metrics, bootstrap). No skipped or weakened tests.
2. M1: default-deny authentication matching, with an IT for encoded and path-parameter URLs.
3. M2: clean up `writeProblem` and test the 413 and 503 branches.
4. M3: reconcile the design and test-plan documents (or the code) and add an architecture check or an explicit amendment.
5. M4: enforce the 8 KiB limit for streamed bodies.
6. M5: add the details-during-flush IT.
