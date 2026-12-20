# Code review: TrimMe v1.1 hardening

Run `run-20261220-173332-hardening`, task `review`. Scope: the configuration changes (Lettuce, Hikari) and the new
tests added on top of tag `v1`.

**Verdict: APPROVE.** No blockers. The change does what the change request asks, changes no API, page or schema
behaviour, and all gates pass. Two major gaps remain in what the new tests prove; they are follow-ups, not blockers.

Evidence: `./mvnw verify` (74 unit, 17 integration tests; JaCoCo, Checkstyle, SpotBugs clean) and
`./mvnw verify -Pacceptance -Dacceptance.groups=greenfield,adminui` (48 scenarios) pass.

## 1. What is correct

- **Lettuce** (`RedisClientConfig`): uses `LettuceClientOptionsBuilderCustomizer`, so Spring Boot's own options
  (500 ms connect timeout, socket options) are kept and only `REJECT_COMMANDS` and `autoReconnect` change. Replacing
  `ClientOptions` would have silently dropped the connect timeout.
- **Hikari**: `connection-timeout: 2000` is correctly a number of milliseconds (Hikari does not bind durations here),
  with a comment saying so.
- **`RedisDownIT`** really runs without Redis: the log shows the start-up warning and `RedisConnectionFailureException`
  from the flush. It checks create, three redirects and details with `clickCount` 3, so the PostgreSQL fallback
  counts every click.
- **`ParallelAliasIT`**: eight requests released by one latch; asserts exactly one `201` and seven `409`, which
  matches the `ON CONFLICT DO NOTHING` insert.
- **`ClickFlushIT`**: the same batch id applied twice counts once, and a new batch adds on top (4 + 1 = 5); this is
  the `click_flush` primary-key guard.
- **`LinkServiceTest`**: 12 focused unit tests covering generated codes, collisions and giving up after five,
  alias taken, validation, cache failure on create, the guest cap, details (flush, other client 404, deleted 410),
  delete (gone marker, second delete 410 with a pending purge retried, 503 when the purge fails twice) and purge
  reconciliation.
- **Test isolation**: `RedisContainerInitializer` opts out only when `test.redis.unreachable=true`; every other test
  still gets the shared container.
- No acceptance files touched; no secrets added.

## 2. Findings

### Blocker

None.

### Major

**M1. Double counting is reduced, not removed.** `REJECT_COMMANDS` covers a *disconnected* Redis. If Redis is
connected but slow, `buffer.increment` can time out after 50 ms while the `INCR` still runs in Redis; `ClickService`
then also adds the click in PostgreSQL, so it is counted twice. Rare, but the README wording ("never replayed and
counted twice") is about the disconnect case only. Follow-up: make the increment idempotent per request (for example
a request id in the batch), or accept and document the small over-count on Redis timeouts.

**M2. The M2 fix itself has no test.** `RedisDownIT` proves the fallback works while Redis is down, but nothing
proves that commands are rejected rather than queued, or that no click is replayed after Redis comes back. Follow-up:
an integration test that pauses the Redis container (or uses a proxy such as Toxiproxy), records clicks, resumes it,
and checks the count after a flush.

### Minor

- **m1.** With a Redis host that drops packets (instead of refusing), each command can still wait for the 500 ms
  connect timeout before the fallback; `RedisDownIT` uses a refused port and does not cover this.
- **m2.** `ParallelAliasIT` cannot guarantee that the eight requests overlap in the database; it still checks the
  outcome, but a database-level test (parallel `LinkRepository.insert`) would prove the race more directly.
- **m3.** `ClickFlushIT` tests the repository guard, not `ClickService.flush` (rotate, read, apply, finish), so a
  crash between apply and finish is covered only by reasoning.
- **m4.** A 2 s pool wait also turns short pool exhaustion under load into `503`s (pool size is the default 10).
  Fine for now; size the pool from load tests.
- **m5.** The chat prompt's answer template says "summary and decisions are enough" also for reviewers, although the
  verdict is required (orchestrator wording, not product code).

## 3. Consistency with earlier decisions

| Decision | Status |
|---|---|
| implement-hardening.D1 (customizer keeps Boot options) | Met. |
| implement-hardening.D2 (Hikari 2000 ms) | Met. |
| implement-hardening.D3 (unreachable Redis per test) | Met; isolation verified. |
| implement-hardening.D4 (flush test on the repository) | Met; see m3. |
| implement-hardening.D5 (out-of-scope items listed) | Met in the README. |
| v1 API and portal behaviour | Unchanged; 48 acceptance scenarios pass. |

## 4. Follow-ups

1. M2: a pause/resume Redis test for the rejected-commands behaviour.
2. M1: decide between idempotent increments and documenting the over-count on Redis timeouts; fix the README wording.
3. PostgreSQL-outage tests (still open from v1a).
