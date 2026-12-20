# Test plan: TrimMe v1a Link API (epic TRIM-1, stories TRIM-11 to TRIM-19)

Inputs: `docs/spec.md` (FR-1 to FR-15, NFR-1 to NFR-9), `docs/design.md` (sections 5 to 16), `docs/EPIC.md` and the human-owned Cucumber scenarios in `src/test/resources/features/v1a-link-api/` (tag `@greenfield`, one file per story TRIM-11 to TRIM-17).

## 1. Rules

- The acceptance scenarios and their steps (`src/test/resources/features/**`, `src/test/java/**/acceptance/**`) are a human-owned contract (CC-004). This plan never changes, disables or duplicates them. The other layers complement them.
- No test is deleted, skipped or disabled. `UrlShortenerApplicationTest` (health and prometheus) stays and must keep passing once PostgreSQL and Redis are added.
- Tests use real PostgreSQL 17 and Redis 8 in Testcontainers, the same images as `docker-compose.yml`. H2 and embedded Redis are not used.
- Unit and web-slice tests run in Surefire (`*Test`). Integration tests run in Failsafe (`*IT`). Cucumber runs only with `-Pacceptance` (the normal build excludes the tags `greenfield`, `adminui` and `brownfield`).
- Every test is deterministic: a fixed `Clock` in unit tests, no `Thread.sleep` for synchronisation (use Awaitility-style polling with a timeout, or call `ClickService.flush()` directly), and each IT cleans its data or uses unique codes.
- Dependencies that these tests need (`spring-boot-testcontainers`, `testcontainers-junit-jupiter`, `testcontainers-postgresql`) are part of the `pom.xml` change that humans must approve (design section 12).

## 2. Test layers

| Layer | Tool | Written by | Runs in |
|---|---|---|---|
| Unit | JUnit 5, AssertJ, Mockito; in-memory fakes of the ports `LinkStore`, `LinkCache`, `ClickBuffer`, `ApiKeyStore`; fixed `Clock` | coder | Surefire |
| Web slice | `@WebMvcTest` with the real filters and `ApiExceptionHandler` imported, mocked services | coder | Surefire |
| Integration (`*IT.java`) | `@SpringBootTest` or `@DataJpaTest` on real PostgreSQL and Redis containers, run by Maven Failsafe | coder | Failsafe (`./mvnw verify`) |
| Acceptance | Cucumber scenarios, already written | humans | `./mvnw verify -Pacceptance -Dacceptance.groups=greenfield` |

Note on Spring Security test support: the design (D6) uses an own `ApiKeyFilter` and no Spring Security in v1a. The web slice therefore imports `ApiKeyFilter`, `SecurityHeadersFilter` and `RequestSizeFilter` with `@Import` and drives them with plain MockMvc. If the coder adopts Spring Security later, `spring-security-test` helpers replace this setup. The test classes keep their names.

## 3. Test pyramid table: criterion to test

In the Layer column, A = acceptance (Cucumber, exists), U = unit, W = web slice, I = integration. Method names are the planned names; the coder may adjust the exact spelling but must keep one test per row.

### TRIM-11 Create a short link

| Criterion | Layer | Test class and method |
|---|---|---|
| FR-1.1 201 with `code`, `shortUrl`, `url`, `createdAt` | A | `TRIM-11-create.feature` (valid link gets a short link) |
| | W | `LinkControllerWebTest#createReturns201WithFlatBody` |
| | I | `CreateLinkIT#createPersistsLinkAndReturnsBody` |
| FR-1.2 code is 7 chars of `[A-Za-z0-9]`, secure random, not derived from the URL | A | create feature (code has 7 letters or digits) |
| | U | `ShortCodeGeneratorTest#generatesSevenAlphanumericCharacters`, `#codesAreNotSequential` (10,000 codes: all distinct, alphabet covered, no common prefix pattern), `#neverReturnsReservedWord` |
| FR-1.3 `shortUrl` = `app.base-url` + `/` + code | A | create feature (short URL ends with the code) |
| | I | `HeadersIT#shortUrlIgnoresHostAndForwardedHeaders` |
| FR-1.4 `url` echoed exactly as submitted (no normalisation) | A | create feature (field url) |
| | I | `CreateLinkIT#urlIsEchoedUnchanged` (mixed-case host, trailing space-free query with `%20`, fragment) |
| FR-1.5 `Location` is `<base-url>/api/v1/urls/<code>` | A | create feature (Location ends with the code) |
| | W | `LinkControllerWebTest#locationIsApiResourceUrl` |
| FR-1.6 two creates give two codes, also for the same URL | A | create feature (different codes) |
| | I | `CreateLinkIT#sameUrlTwiceCreatesTwoLinks` |
| FR-1.7 collision: retry up to 5 times, metric per collision, 503 afterwards, never 409 for generated codes | U | `LinkServiceTest#retriesWithNewCodeOnCollision`, `#givesUpAfterFiveCollisionsWith503`, `#neverReportsAliasTakenForGeneratedCode` |
| | I | `CollisionMetricIT#collisionIncrementsMetric` (pre-insert the code the test generator will return) |
| FR-1.8 unknown properties ignored | W | `LinkControllerWebTest#unknownPropertiesAreIgnored` (`expiresInSeconds` present, 201, no `expiresAt`) |
| FR-1.8 missing, null, blank, non-string `url`; malformed JSON gives 400 | W | `LinkControllerWebTest#invalidBodyGives400ProblemDetail` (parameterised: `{}`, `{\"url\":null}`, `{\"url\":\"  \"}`, `{\"url\":123}`, `{\"url\":[\"a\"]}`, `not json`, empty body) |
| | I | `ProblemDetailIT#invalidBodiesAreProblemDetailsThroughFullStack` |
| FR-1.8 wrong Content-Type 415, body over 8 KiB 413 | W | `RequestSizeFilterTest#rejectsDeclaredLengthOver8KiB`, `#stopsChunkedBodyAt8KiB`; `LinkControllerWebTest#textPlainGives415` |
| | I | `ProblemDetailIT#oversizedBodyGives413`, `#wrongMediaTypeGives415` |
| FR-15.2 and FR-1: link rows persist with unique code | I | `MigrationIT#linkCodeIsUnique`, `CreateLinkIT#createdLinkIsInDatabase` |

### TRIM-12 Choose my own alias

| Criterion | Layer | Test class and method |
|---|---|---|
| FR-2.1 alias becomes the code, then `GET /<alias>` gives 302 | A | `TRIM-12-alias.feature` (alias becomes the code) |
| | I | `CreateLinkIT#aliasBecomesCodeAndRedirects` |
| FR-2.2 alias shape `^[A-Za-z0-9_-]{3,32}$` | A | alias feature outlines (ab, space, slash) and 33 characters |
| | U | `AliasPolicyTest#acceptsBoundaryLengths3And32`, `#rejectsLength2And33`, `#rejectsSpaceSlashDotAndNonAscii`, `#rejectsEmptyString` |
| | W | `LinkControllerWebTest#nonStringAliasGives400` |
| FR-2.3 reserved words refused case-insensitively (all 11) | A | alias feature outline (api, admin) |
| | U | `AliasPolicyTest#rejectsEveryReservedWordInAnyCase` (`API`, `Admin`, `swagger-ui`, `v3`, ...) |
| FR-2.4 duplicate alias gives 409, also for a deleted code or another client's code | A | alias feature (alias already used) |
| | I | `AliasConcurrencyIT#aliasOfDeletedLinkGives409`, `#aliasOfOtherClientGives409`; `CodeReuseIT#deletedCodeIsNeverIssuedAgain` |
| FR-2.5 aliases are case-sensitive | I | `AliasConcurrencyIT#sale_and_Sale_are_different_codes` |
| FR-2.6 20 parallel creates of one alias give one 201 and 19 times 409 | I | `AliasConcurrencyIT#parallelCreatesOfSameAliasYieldOneWinner` |
| Defence in depth: DB CHECK constraints on `code` and `target_url` | I | `MigrationIT#checkConstraintsRejectBadCodeAndTarget` |

### TRIM-13 Follow a short link

| Criterion | Layer | Test class and method |
|---|---|---|
| FR-3.1 active link gives 302 with `Location`, no key, no cookies | A | `TRIM-13-redirect.feature` (redirects without API key); `TRIM-17-api-keys.feature` (opening needs no key) |
| | W | `RedirectControllerWebTest#activeLinkGives302WithLocation` |
| | I | `RedirectIT#redirectNeedsNoKeyAndSetsNoCookie` |
| FR-3.2 `Cache-Control: no-store` on the redirect | W | `RedirectControllerWebTest#redirectIsNoStore` |
| | I | `RedirectIT#redirectHasNoStoreHeader` |
| FR-3.3 unknown code 404 as problem detail, no internals | A | redirect feature (unknown code) |
| | I | `RedirectIT#unknownAndMalformedCodesGive404ProblemDetail` (`/Zz9Zz9Z`, `/ab`, 40-character code, `/a%20b`, `/%00`) |
| FR-3.4 deleted gives 410 | A | `TRIM-15-delete.feature` |
| | I | `RedirectIT#deletedLinkGives410` |
| FR-3.5 no cookies, no tracking id | I | `RedirectIT#redirectSetsNoCookie` |
| FR-3.6 HEAD same status and headers, not counted | W | `RedirectControllerWebTest#headMatchesGetButDoesNotCount` (verifies `resolve(code, false)`) |
| | I | `RedirectIT#headDoesNotIncreaseClickCount` |
| FR-3.7 each GET 302 is exactly one click | I | `ClickCountingIT#eachRedirectCountsOnce` |
| FR-12.5 unknown and deleted codes are not counted | U | `RedirectServiceTest#unknownAndGoneAreNotCounted` |
| | I | `RedirectIT#clicksOnUnknownOrDeletedCodesAreNotCounted` |
| FR-14.2 `urls_redirects_total{result}` is found, not_found or gone | U | `RedirectServiceTest#recordsResultMetric` |

### TRIM-14 Link details

| Criterion | Layer | Test class and method |
|---|---|---|
| FR-4.1 own active link gives 200 with `code`, `shortUrl`, `url`, `createdAt`, numeric `clickCount` | W | `LinkControllerWebTest#detailsReturnsFlatBodyWithNumericClickCount` |
| | I | `DetailsIT#detailsOfOwnLink` |
| FR-4.2 `clickCount` includes clicks still buffered in Redis (2 opens give 2) | A | `TRIM-14-details.feature` (details include every click) |
| | U | `ClickServiceTest#countForIncludesPendingClicks` |
| | I | `DetailsIT#countIncludesClicksNotYetFlushed` (flush job disabled by long interval, 3 opens, details show 3), `#detailsDuringFlushNeverShowShortCount` (concurrent opens and timer flush) |
| FR-4.2 Redis unreachable: details answer from PostgreSQL | I | `RedisOutageIT#detailsStillWorksWithRedisDown` |
| FR-4.3 unknown code 404 | A | details feature (unknown code) |
| | I | `DetailsIT#unknownCodeGives404` |
| FR-4.3 own deleted link 410 | A | delete feature (details after delete) |
| FR-9.2 another client's link (active or deleted) 404 | I | `CrossClientIT#detailsOfOtherClientsLinkIs404`, `#detailsOfOtherClientsDeletedLinkIs404` |

### TRIM-15 Delete a link

| Criterion | Layer | Test class and method |
|---|---|---|
| FR-5.1 own active link gives 204, no body | A | `TRIM-15-delete.feature` (deleted link is gone) |
| | W | `LinkControllerWebTest#deleteReturns204WithoutBody` |
| FR-5.2 afterwards redirect 410 and owner's details 410 as problem details | A | delete feature (first scenario) |
| | I | `DeleteIT#redirectAndDetailsAreGoneAfterDelete` |
| FR-5.3 a link already served from cache is 410 right after 204 | A | delete feature (stopped even if cached) |
| | U | `LinkServiceTest#deleteWritesTombstoneBeforeMarkingDeleted` (call order on fakes) |
| | I | `DeleteIT#cachedLinkIsGoneImmediately`, `CacheIT#slowReaderCannotOverwriteTombstone` (`SET NX` fill after delete) |
| FR-5.3, FR-11.3 Redis cannot take the tombstone: 503 and nothing is deleted | U | `LinkServiceTest#redisFailureOnTombstoneGives503AndKeepsLink` |
| | I | `DeleteRedisOutageIT#deleteWithRedisDownGives503AndLinkStaysActive` (Redis container paused, then unpaused; link still redirects) |
| FR-5.3 PostgreSQL error after tombstone: best-effort tombstone removal, 503 | U | `LinkServiceTest#databaseFailureAfterTombstoneRemovesTombstone` |
| FR-5.4 deleted code never reused (generated or alias), row kept | I | `CodeReuseIT#deletedCodeStaysInTableWithDeletedAt`, `#aliasOfDeletedLinkIsRefused`, `#generatorRetriesWhenCodeBelongsToDeletedLink` |
| FR-5.5 unknown code or other client's link 404, nothing changed; repeat delete 410 | A | delete feature (unknown code) |
| | I | `DeleteIT#repeatDeleteGives410`, `CrossClientIT#deleteOfOtherClientsLinkIs404AndKeepsLinkActive` |
| FR-5.6 click count retained for deleted link, not exposed | I | `DeleteIT#clickCountSurvivesDeleteInDatabase` |
| Concurrent deletes of one link: one 204, others 410 | I | `DeleteIT#parallelDeletesGiveOne204` |

### TRIM-16 Clear errors, safe links

| Criterion | Layer | Test class and method |
|---|---|---|
| FR-6.1 empty or blank, at most 2048 chars (2049 refused) | A | `TRIM-16-validation.feature` (empty; 2100 characters) |
| | U | `UrlPolicyTest#acceptsExactly2048Characters`, `#rejects2049Characters`, `#rejectsBlank` |
| FR-6.2 only absolute http/https with host; other schemes refused | A | validation feature outline (not a url, ftp, javascript) |
| | U | `UrlPolicyTest#rejectsFtpJavascriptDataFileAndRelative`, `#acceptsUppercaseScheme`, `#rejectsMissingHost` (`http:///x`, `https://`) |
| FR-6.3 no whitespace, control characters or user-info | U | `UrlPolicyTest#rejectsWhitespaceAndControlCharacters` (space, tab, newline, NUL), `#rejectsUserInfo` (`https://user:pass@host`, `https://a@b`), `#rejectsUnencodedNonAscii` |
| FR-6.4 link to TrimMe itself refused (shortUrl cannot be shortened) | A | validation feature (link to TrimMe itself) |
| | U | `UrlPolicyTest#rejectsOwnHostIgnoringCasePortAndTrailingDot`, `#acceptsSimilarLookingOtherHost` (`trimme.test.evil.com`, `xtrimme.test`) |
| | I | `CreateLinkIT#ownShortLinkIsRefused` (uses the real `shortUrl` of a created link) |
| FR-6.5 private and internal hosts are accepted in v1a (documents D14) | U | `UrlPolicyTest#privateAddressesAreNotBlockedInV1a` |
| All violations are 400 with `errors` array | W | `ApiExceptionHandlerWebTest#validationErrorsListFieldAndMessage`, `LinkControllerWebTest#allFieldErrorsAreCollected` (bad url and bad alias in one request give two entries) |
| FR-7.1 every error is `application/problem+json` with `type`, `title`, `status`, `detail` | A | steps 'response is a problem detail' in the features |
| | W | `ApiExceptionHandlerWebTest#mapsEveryExceptionToStatusAndTypeUrn` (one case per row of the design mapping table, 400 to 503 and 500) |
| | I | `ProblemDetailIT#everyErrorKindIsProblemJson` (401, 404, 405 for `PATCH`, 410, 413, 415, 500 via a test-only throwing endpoint) |
| FR-7.2 no stack traces, class names, SQL or hosts in responses | A | step 'shows no internal details' (unknown code) |
| | I | `ProblemDetailIT#unexpectedExceptionIsGeneric500`, `#malformedPercentEncodingIsProblemDetail` (container-level error through `ProblemErrorController`), `#databaseErrorDoesNotLeakSql` |
| FR-7.3 `detail` never echoes an API key | I | `ApiKeyIT#responsesNeverEchoTheKey` |

### TRIM-17 Only known clients

| Criterion | Layer | Test class and method |
|---|---|---|
| FR-8.1 missing, unknown, live-in-sandbox key gives 401 problem detail with `WWW-Authenticate: Bearer` | A | `TRIM-17-api-keys.feature` (no key, unknown key, live key in sandbox) |
| | U | `ApiKeyServiceTest#rejectsMissingMalformedUnknownRevokedAndWrongEnvironment` |
| | W | `ApiKeyFilterWebTest#failureWritesProblemDetailAndChallengeHeader` |
| FR-8.1 all failures have identical body shape and wording | I | `ApiKeyIT#allKeyFailuresAreIndistinguishable` (compare bodies for: no header, `Basic x`, `Bearer`, empty key, 129-character key, unknown key, revoked key, `tm_live_` key in sandbox) |
| FR-8.2 401 comes before 400, 404, 410, 413, 415 | I | `ApiKeyIT#authenticationRunsBeforeValidationAndLookup` (bad body and unknown code with no key give 401) |
| FR-8.2 unknown paths under `/api/` give 401 (default deny) | I | `ApiKeyIT#unknownApiPathWithoutKeyIs401` |
| FR-8.3 environment prefix per `app.environment` | U | `ApiKeyServiceTest#sandboxAcceptsOnlyTestPrefixProdOnlyLivePrefix` |
| | I | `ApiKeyIT#liveKeyWithSameBodyIsRefusedInSandbox` |
| FR-8.4 only the SHA-256 hash is stored; plain key never stored, logged or returned | U | `ApiKeyServiceTest#hashIsSha256Hex` (known vector) |
| | I | `ApiKeyIT#databaseHoldsOnlyTheHash` (reads `api_key`, asserts no column contains the key), `#keyIsNotLogged` (captured log output) |
| FR-8.5 redirect and Actuator need no key | A | api-keys feature (opening needs no key) |
| | I | `ApiKeyIT#actuatorHealthAndPrometheusNeedNoKey`; existing `UrlShortenerApplicationTest` |
| FR-8.6 revoked key refused immediately | I | `ApiKeyIT#revokedKeyIsRefusedImmediately` (create works, set `revoked_at`, next call 401) |
| FR-9.1 owner set from the key | I | `CrossClientIT#linkIsOwnedByAuthenticatedClient` |
| FR-9.2 other client gets 404 for details and delete, same as unknown code | I | `CrossClientIT#otherClientSeesNotFoundIdenticalToUnknownCode` (compare status and body shape) |
| FR-9.3 no list endpoint | W | `LinkControllerWebTest#getOnCollectionIsNotAllowed` (405, no listing) |
| FR-9.4 redirects public for every owner | I | `CrossClientIT#redirectOfOtherClientsLinkIsPublic` |
| FR-13.1 schema has client and key tables | I | `MigrationIT#clientAndApiKeyTablesExist` |
| FR-13.2 bootstrap client created idempotently, key stored hashed | I | `BootstrapIT#bootstrapClientIsCreatedOnce` (start context twice on the same database, one client row, one key row) |
| FR-13.3 invalid combinations refuse start-up, key never logged | U | `AppPropertiesTest#prodRejectsTestPrefixBootstrapKey`, `#sandboxRejectsLivePrefixBootstrapKey`, `#emptyBootstrapKeyIsAllowed`, `#defaultEnvironmentIsProd` |
| | I | `BootstrapIT#applicationFailsToStartWithTestKeyInProd` (`ApplicationContextRunner`) |

### TRIM-18 Secure links (HTTPS)

TLS ends at Caddy (`caddy/Caddyfile`, human-owned). The application tests assert what the application controls.

| Criterion | Layer | Test class and method |
|---|---|---|
| FR-10.1 app speaks plain HTTP behind the proxy | A | all scenarios call over `http://localhost` |
| FR-10.2 `shortUrl` and `Location` use only `app.base-url` | I | `HeadersIT#forgedHostAndXForwardedHeadersDoNotChangeLinks` |
| FR-10.3 prod requires an https base URL, else start-up fails | U | `AppPropertiesTest#prodRequiresHttpsBaseUrl`, `#sandboxAllowsHttpBaseUrl`, `#defaultBaseUrlIsLocalhost8080` |
| FR-10.4 `X-Content-Type-Options: nosniff`; `Cache-Control: no-store` on `/api/**` | W | `SecurityHeadersFilterTest#setsNosniffEverywhereAndNoStoreOnApi` |
| | I | `HeadersIT#apiResponsesAreNoStoreAndNosniff` |

### TRIM-19 Popular links stay fast

| Criterion | Layer | Test class and method |
|---|---|---|
| FR-11.1 cached redirect needs no PostgreSQL read | U | `RedirectServiceTest#cacheHitSkipsStore` |
| | I | `CacheIT#secondRedirectIsServedWithoutDatabaseRead` (Hibernate statistics or a statement counter stays at 0 after the first open) |
| FR-11.1 cache fill, TTL and negative entries | I | `CacheIT#missFillsCacheWithTtl` (TTL between 1 and 3600 s), `#notFoundMarkerHas30SecondTtl`, `#createdCodeRedirectsEvenAfterNegativeEntry`, `#cacheEntryFormatIsOnlyUrlTombstoneOrNotFound` |
| FR-11.1 cache evict on delete (tombstone) | I | `CacheIT#deleteWritesTombstone` |
| FR-11.2 Redis slow or down: redirect, create, details work from PostgreSQL | U | `RedirectServiceTest#cacheErrorFallsBackToStore`, `RedisCircuitBreakerTest#opensAfterFiveFailuresAndProbesAfterFiveSeconds` (fixed `Clock`) |
| | I | `RedisOutageIT#redirectCreateAndDetailsWorkWithRedisPaused` (docker pause; assertions on status, `Location`, click counted) |
| FR-11.2 `urls_cache_requests_total{result=\"error\"}` visible | I | `RedisOutageIT#cacheErrorMetricIsIncremented`, `MetricsIT#cacheResultsHitMissError` |
| FR-11.2 Redis recovers: cache and counting resume | I | `RedisOutageIT#serviceRecoversAfterRedisReturns` |
| NFR-7 health stays UP with Redis down | I | `HealthIT#healthIsUpWhileRedisIsDown`, `#healthIsDownWhenPostgresIsDown` |
| FR-11.4 PostgreSQL down: `/api/**` gives 503, cached redirects still served and counted, uncached redirects 503 | W | `ApiExceptionHandlerWebTest#dataAccessExceptionGives503WithRetryAfter` |
| | I | `DatabaseOutageIT#apiGives503`, `#cachedRedirectStillWorksAndIsCounted`, `#uncachedRedirectGives503`, `#recoversAfterUnpause` |
| FR-11.5 a single failing component never gives a 500 with internals | I | `RedisOutageIT#noInternalDetailsDuringOutage`, `DatabaseOutageIT#noInternalDetailsDuringOutage` |
| FR-12.1 exactly one click per 302, in bursts and with several instances | U | `ClickServiceTest#recordIncrementsBufferOnce` |
| | I | `ClickCountingIT#fiveHundredParallelRedirectsAreAllCounted`, `#twoInstancesFlushingConcurrentlyCountExactlyOnce` (two application contexts on the same containers, advisory lock) |
| FR-12.2 no PostgreSQL write per redirect | I | `ClickCountingIT#updateStatementsStayFarBelowClickCount` (for example 500 clicks, at most a handful of `UPDATE link`) |
| FR-12.3 Redis down: click goes straight to PostgreSQL; neither possible gives 503 | U | `ClickServiceTest#fallsBackToStoreWhenBufferFails`, `#throwsWhenBothFail`, `RedirectServiceTest#redirectIs503WhenClickCannotBeRecorded` |
| | I | `RedisOutageIT#clickIsAddedDirectlyToPostgres`, `DatabaseOutageIT#cachedRedirectWithBothDownGives503` |
| FR-12.3 flush at shutdown; leftover batch applied once after crash; repeated apply idempotent | U | `ClickServiceTest#flushAppliesLeftoverBatchOnlyOnce` (fake store with idempotency table) |
| | I | `ClickRestartIT#leftoverBatchIsAppliedOnce`, `#batchAlreadyAppliedIsOnlyDeleted`, `#shutdownFlushesPendingClicks`, `#redisFailureDuringFlushKeepsCountsInRedis`, `#postgresFailureDuringFlushRollsBackAndRetries` |
| FR-12.4 only counters stored, no per-click rows, no IP or user agent | I | `MigrationIT#noTableHasPerClickOrPersonalColumns` (inspects `information_schema`: only `click_count` and `click_flush_batch(batch_id, applied_at)`), `ClickCountingIT#logsContainNoIpOrUserAgent` |
| FR-14.1 to 14.5 metric names and labels | I | `MetricsIT#requiredMetricsExistWithLabels` (scrapes `/actuator/prometheus`) |
| FR-14.6, 14.7 `uri` tag is a template; no code, URL, key or client in labels | I | `MetricsIT#uriTagsAreRouteTemplates`, `#noLabelContainsCodeUrlOrKey` |
| NFR-1 redirect p95 under 50 ms, cached under 10 ms, create p95 under 100 ms | I | `RedirectLatencyIT#cachedRedirectP95`, `#uncachedRedirectP95`, `#createP95` (generous thresholds against flakiness; the production alert is the real watchdog) |

### Cross-cutting: data, schema, build

| Criterion | Layer | Test class and method |
|---|---|---|
| FR-15.1 schema only through Flyway; Hibernate `validate` passes | I | `MigrationIT#migrationsApplyOnEmptyDatabase`, `#hibernateValidatesMappingAgainstSchema`, `#ddlAutoIsNone` |
| FR-15.2 lookup by code uses the primary-key index, case-sensitive | I | `MigrationIT#codeLookupUsesPrimaryKeyIndex` (`EXPLAIN`), `#codeIsCaseSensitive` |
| FR-15.4 schema ready for v2 without rewriting rows | I | `MigrationIT#addingNullableColumnKeepsExistingRows` (documents the design decision; does not add v2 columns to the product) |
| Flyway migrations are not editable once applied | I | `MigrationIT#migrationChecksumsAreStable` (second start on the same database succeeds) |
| NFR-8 `./mvnw verify` with Checkstyle, SpotBugs, JaCoCo | build | all new classes follow the Checkstyle rules (constructor injection, no star imports, 140 columns); the JaCoCo report is produced from Surefire and Failsafe |
| NFR-9 v1a behaviour stays for later releases | A | the `@greenfield` suite is kept in every later run |

## 4. Integration tests (`*IT.java`)

At least one `*IT.java` is mandatory (the `integration-tests` gate). The following classes are planned; each uses the shared Testcontainers PostgreSQL and Redis.

| Class | What it proves |
|---|---|
| `MigrationIT` | Flyway applies on an empty database; Hibernate `validate` passes; primary key and unique constraints on `link.code`, `api_key.key_hash`, `client.name`; CHECK constraints; case-sensitive code lookup; no per-click or personal columns |
| `CreateLinkIT` | Full-stack create with real keys; persisted row; alias path; echoed URL; own short link refused |
| `AliasConcurrencyIT` | 20 parallel creates of one alias give one 201 and the rest 409; case sensitivity; alias of deleted or foreign code |
| `CodeReuseIT` | A deleted code stays as tombstone and is never reissued, neither as alias nor as generated code |
| `RedirectIT` | 302, `no-store`, no cookie, 404, 410, HEAD not counted, unknown and deleted codes not counted |
| `CacheIT` | Cache put, get, TTL and evict (Redis keys `link:<code>` with `A`, `G`, `N` values); hit without DB read; `SET NX` fill never overwrites a tombstone; negative entries replaced after create |
| `DetailsIT` | Details with buffered clicks (read your writes), 404, 410 |
| `CrossClientIT` | A second client (inserted by the test) cannot read or delete the first client's links; 404 identical to unknown code; redirects public |
| `DeleteIT` | 204, then 410 on redirect and details; cached link gone at once; repeat delete 410; parallel deletes |
| `DeleteRedisOutageIT` | Redis paused: delete gives 503 and the link stays active; after unpause it redirects and can be deleted |
| `ClickCountingIT` | 500 parallel clicks counted exactly; two application contexts flushing concurrently; far fewer UPDATEs than clicks; no IP or user agent in logs |
| `ClickRestartIT` | Counts flushed exactly once: leftover batch applied once, idempotent re-apply, flush on shutdown, Redis or PostgreSQL failure during flush |
| `RedisOutageIT` | Redis paused: redirects, creates, details work; click goes to PostgreSQL; error metric visible; recovery |
| `DatabaseOutageIT` | PostgreSQL paused: API 503 with `Retry-After`, cached redirects served and counted, uncached 503; recovery |
| `ApiKeyIT` | 401 and 403 behaviour through the full stack: all failure kinds identical, 401 before 400 and 404, revoked key refused at once, wrong environment, only hash stored, public endpoints |
| `ProblemDetailIT` | Every error status through the full stack is `application/problem+json` with no internals |
| `HeadersIT` | `shortUrl` from `app.base-url` regardless of `Host` and `X-Forwarded-*`; `nosniff`; `no-store` on API |
| `MetricsIT` | Metric names, labels and cardinality on `/actuator/prometheus` |
| `BootstrapIT` | Bootstrap client and key created once and idempotently; wrong combinations refuse start-up |
| `CollisionMetricIT` | Forced collisions increment `urls_code_collisions_total` and still give 201 |
| `HealthIT` | Health UP with Redis down; DOWN with PostgreSQL down |
| `RedirectLatencyIT` | p95 thresholds for cached and uncached redirects and for create |

About the API key requirement: the spec and acceptance scenarios use 401 for every key failure (no 403 in v1a, requirements.D15). `ApiKeyIT` therefore asserts 401 for all key problems and asserts that there is no 403 for key problems. Access to another client's link is 404 (requirements.D11), asserted in `CrossClientIT`. If a human later introduces 403 for some case, `ApiKeyIT` is the one place to update.

### Infrastructure for the integration tests

- Containers start once per JVM, with the same images as `docker-compose.yml` (`postgres:17`, `redis:8`). Two wiring options exist: `@ServiceConnection` beans in a `@TestConfiguration` imported by the `*IT` classes, and a static `ApplicationContextInitializer` registered in `src/test/resources/META-INF/spring.factories`. The initializer is required for the human-owned Cucumber Spring configuration and for `UrlShortenerApplicationTest`, because those classes cannot import a test configuration (design D14). The `*IT` classes use the same containers through the initializer; `@ServiceConnection` is used where a class needs its own containers (for example the two-context test).
- `src/test/resources/application.properties` is already specified by the design: `app.environment=sandbox`, `app.base-url=http://localhost:8080`, `app.security.bootstrap-client-key=tm_test_AcceptanceTestKey000000000000000`.
- A test helper `ItSupport` (in `src/test/java/.../support`, not in the acceptance package) provides: an HTTP client that does not follow redirects, `insertClient(name, key, environment)` which writes the SHA-256 hash, `pauseRedis()` / `unpauseRedis()` and `pausePostgres()` / `unpausePostgres()` via the Docker client (`pauseContainerCmd`), and `flushRedis()`. Pause and unpause always happen in `@BeforeEach` and `@AfterEach` (or a JUnit extension) so a failing test cannot leave a container paused.
- Outage tests set Lettuce timeouts as in production (50 ms) so that `docker pause` shows up as a timeout and the circuit breaker is exercised. They are not run in parallel with other ITs (`@Execution(SAME_THREAD)` or a dedicated Failsafe fork).
- The flush interval is a property, so `DetailsIT` can set it large (no timer flush) and `ClickCountingIT` can set it small, or call `ClickService.flush()` directly.
- Time-dependent unit tests use a fixed `Clock`; the circuit breaker and cache TTL logic take the `Clock` as constructor argument.

## 5. Edge cases

| Area | Case | Expected | Test |
|---|---|---|---|
| URL | empty, blank, whitespace only, `null`, number, array | 400 problem detail | `LinkControllerWebTest#invalidBodyGives400ProblemDetail` |
| URL | exactly 2048 characters / 2049 characters | 201 / 400 | `UrlPolicyTest`, `CreateLinkIT#maximumLengthUrlIsAccepted` |
| URL | uppercase `HTTPS://`, no host, `http:///x`, `//example.com`, `mailto:`, `data:`, `file:` | accepted / 400 as in FR-6 | `UrlPolicyTest` |
| URL | control characters, space, tab, newline, user-info, raw non-ASCII | 400 | `UrlPolicyTest` |
| URL | host equals `app.base-url` host with other case, port, trailing dot | 400 | `UrlPolicyTest` |
| URL | host that only looks similar (`trimme.test.evil.com`) | accepted | `UrlPolicyTest` |
| Alias | length 2, 3, 32, 33; characters space, slash, dot, unicode | 400 for invalid, 201 for 3 and 32 | `AliasPolicyTest` |
| Alias | reserved words in any case (`API`, `Swagger-UI`) | 400 | `AliasPolicyTest` |
| Alias | `Sale` versus `sale` | two different links | `AliasConcurrencyIT` |
| Alias | same alias as deleted link, as another client's link | 409 | `CodeReuseIT`, `AliasConcurrencyIT` |
| Alias | 20 parallel creates | one 201, 19 times 409 | `AliasConcurrencyIT` |
| Body | malformed JSON, empty body, wrong content type, over 8 KiB declared and chunked, unknown properties | 400, 400, 415, 413, 413, ignored | `LinkControllerWebTest`, `RequestSizeFilterTest`, `ProblemDetailIT` |
| Codes | unknown code, wrong shape (2 or 40 characters, bad percent-encoding, `/%00`) | 404 without touching Redis or PostgreSQL for bad shapes | `RedirectServiceTest#badShapeSkipsStores`, `RedirectIT` |
| Codes | code of an unknown link requested, then link created with that code as alias | redirects at once (negative cache replaced or not used) | `CacheIT#createdCodeRedirectsEvenAfterNegativeEntry` |
| Collision | generated code exists (active or deleted) | retry; 503 after 5 | `LinkServiceTest`, `CollisionMetricIT` |
| Concurrency | 500 clicks in parallel on one code, two instances flushing | exact count | `ClickCountingIT` |
| Concurrency | details read during a flush | never lower than served clicks | `DetailsIT#detailsDuringFlushNeverShowShortCount` |
| Concurrency | two deletes of one link; delete racing a cache fill | one 204 and one 410; tombstone wins | `DeleteIT`, `CacheIT` |
| Keys | missing header, `Basic`, `Bearer` with no key, key over 128 characters, characters outside `[A-Za-z0-9_]`, unknown, revoked, `tm_live_` in sandbox, `tm_test_` in prod | identical 401 with `WWW-Authenticate: Bearer` | `ApiKeyServiceTest`, `ApiKeyIT` |
| Keys | valid key but invalid body and unknown code | 401 first | `ApiKeyIT` |
| Keys | key revoked between two calls | second call 401 | `ApiKeyIT` |
| Ownership | other client reads or deletes a link (active or deleted) | 404, link unchanged | `CrossClientIT` |
| Cache after delete | link cached by a redirect, then deleted | 410 immediately | `DeleteIT#cachedLinkIsGoneImmediately` |
| Cache after delete | Redis down at delete time | 503, link not deleted | `DeleteRedisOutageIT` |
| Cache after delete | slow reader fills cache after the tombstone | tombstone stays (`SET NX`) | `CacheIT#slowReaderCannotOverwriteTombstone` |
| Cache (v2, later) | cached link after update or expiry | not in v1a; the v2 scenarios `TRIM-31` and `TRIM-32` are `@brownfield` and stay out of this run. The v1a design keeps the tombstone-first order so v2 can reuse it | n/a |
| Redis | timeout, connection refused, circuit open | cache skipped, click to PostgreSQL, 302 still returned | `RedisOutageIT`, `RedisCircuitBreakerTest` |
| Redis | recovery after outage | cache and buffer used again | `RedisOutageIT#serviceRecoversAfterRedisReturns` |
| PostgreSQL | down during create, details, delete, uncached redirect | 503 with `Retry-After`, no internals | `DatabaseOutageIT` |
| Clicks | HEAD requests, 404 and 410 responses | not counted | `RedirectIT` |
| Clicks | crash between claim and commit; crash after commit, before key deletion | applied once | `ClickRestartIT` |
| Methods | `PATCH`, `PUT` on `/api/v1/urls/{code}`; `POST /{code}` | 405 problem detail | `ProblemDetailIT#unsupportedMethodsGive405` |
| Privacy | no cookies on redirect; no IP or user agent in logs or tables | none present | `RedirectIT`, `ClickCountingIT`, `MigrationIT` |
| Config | prod with http base URL; prod with `tm_test_` bootstrap key; default environment | start-up fails; default is prod | `AppPropertiesTest`, `BootstrapIT` |

## 6. Coverage map: what the acceptance scenarios already cover

The Cucumber scenarios are the agreed contract. The other layers add what they cannot reach (internals, failures, concurrency, boundaries) and never repeat a scenario.

| Feature file (story) | Scenarios | Criteria already covered | Added by this plan (not duplicated) |
|---|---|---|---|
| `TRIM-11-create.feature` | valid link gets a short link; different links get different codes | FR-1.1 to 1.6 on the happy path (status, 7-character code, `shortUrl` and `Location` suffix, `url` echo, `createdAt`, distinct codes) | Generator quality, collision retry and metric, body errors (400, 413, 415), unknown properties, persisted data, forged `Host` header |
| `TRIM-12-alias.feature` | alias becomes code and redirects; duplicate 409; invalid aliases (short, space, slash, `api`, `admin`); 33 characters | FR-2.1 to 2.4 core cases | Boundaries (3, 32), full reserved list and case-insensitivity, case sensitivity, deleted and foreign codes, parallel creates, non-string alias |
| `TRIM-13-redirect.feature` | redirect without key; unknown code 404 with problem detail and no internals | FR-3.1, FR-3.3 | `no-store`, no cookie, HEAD, click counting rules, bad code shapes, cache behaviour, 410, outages, metrics |
| `TRIM-14-details.feature` | details after two opens show 2; unknown code 404 | FR-4.1 and FR-4.2 (simple), FR-4.3 (unknown) | Pending clicks in Redis, concurrency with the flush, Redis down, other client's link 404, deleted link 410 on details |
| `TRIM-15-delete.feature` | delete then redirect and details 410; cached link gone after delete; unknown code 404 | FR-5.1 to 5.3 (happy path), FR-5.5 (unknown) | Redis down gives 503 and no change, tombstone order and `SET NX`, code never reused, repeat delete 410, other client 404, parallel deletes, retained count |
| `TRIM-16-validation.feature` | malformed, ftp, javascript, empty; 2100 characters; link to TrimMe itself | FR-6.1, 6.2, 6.4 (main cases), FR-7.1 (problem detail on 400) | 2048 and 2049 boundary, user-info, whitespace, own host variants, all-errors list, 401 to 503 problem details, no internals for 500 and DB errors |
| `TRIM-17-api-keys.feature` | no key on create, details and delete gives 401; unknown key 401; live key in sandbox 401; redirect needs no key | FR-8.1 (three failure kinds), FR-8.5 (redirect) | Identical wording of failures, order before validation, revoked key, hash-only storage, malformed headers, `/api` default deny, Actuator public, ownership between clients, bootstrap behaviour |
| none (TRIM-18) | no scenario | HTTPS is covered by Caddy; none in app | Base-URL rules, prod https check, headers |
| none (TRIM-19) | the cached-delete scenario in TRIM-15 touches the cache only | caching of a delete | Everything about speed, Redis and PostgreSQL outages, click buffering, exactness under load, restart, metrics |

Not covered by any layer in v1a, by decision: rate limiting (requirements.D18), list or search endpoints, CORS, scanning targets for malware, v2 features (`PATCH`, `expiresInSeconds`) and v3. The v2 scenarios in `v2-update-expiry/` are tagged `@brownfield`. They are excluded from the default build and are not run for v1a; the only v1a behaviour tied to them is that `PATCH` returns 405 and `expiresInSeconds` is ignored (`ProblemDetailIT`, `LinkControllerWebTest`).

## 7. How to run

```bash
./mvnw verify                                              # unit, web slice, integration, JaCoCo, Checkstyle, SpotBugs
./mvnw verify -Pacceptance -Dacceptance.groups=greenfield  # Cucumber @greenfield (needs the product complete)
```

Docker must be running (Testcontainers). Reports: `target/surefire-reports`, `target/failsafe-reports`, `target/site/jacoco/index.html`, `target/cucumber-reports/acceptance.html`.

## 8. Open points for humans

1. The `pom.xml` additions for Testcontainers and the new `spring.factories` file under `src/test/resources/META-INF/` need approval together with the product dependencies (SEC-003).
2. The latency tests use thresholds that are generous on CI hardware; they catch regressions, not the 50 ms and 10 ms targets in production. The Grafana alert (`observability/`) remains the true check.
3. Pausing containers with the Docker client needs access to the Docker socket, as Testcontainers already does. In CI without it the outage ITs cannot run; this plan does not allow disabling them, so CI must provide Docker.
4. Design open point 5 (`allow-coercion-of-scalars`) is tested by `LinkControllerWebTest#invalidBodyGives400ProblemDetail` with `{\"url\":123}`. If that test fails, a strict string deserializer is needed, as noted in the design.
