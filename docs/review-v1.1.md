# Code review: TrimMe v1.1 hardening (round 2, after fix round 1)

Run `run-20261220-173332-hardening`, task `review`, attempt 2. Round 1 approved with two majors; the product owner
asked to fix them ("fix M1 and M2"). This round reviews the fix (`ClickService`, `ClickBuffer`, `LinkRepository`,
`RedisPauseIT`, `ClickServiceTest`, `RedisClientConfigTest`, README) and the round-1 changes again.

**Verdict: APPROVE.** Both round-1 majors are resolved and proven by a test that fails without the fix. No blockers.
One new major is about Redis capacity, not correctness; it is a follow-up.

Evidence: `./mvnw verify` (80 unit, 18 integration tests; JaCoCo, Checkstyle, SpotBugs clean) and
`./mvnw verify -Pacceptance -Dacceptance.groups=greenfield,adminui` (48 scenarios) pass.

## 1. Round-1 findings

| Finding | Status |
|---|---|
| M1 Redis timeout can double count a click | **Resolved.** Each increment carries a one-time token; the Lua script does `SET NX` on the token and the `HINCRBY` atomically, so a late or resent command counts once. A fallback click keeps its token and the next flush takes it back from PostgreSQL if Redis counted it after all. |
| M2 no test proves the Redis behaviour | **Resolved.** `RedisPauseIT` freezes the real Redis container during three clicks and resumes it; the count is exactly 4. The coder showed that the same test fails with 7 when reconciliation is switched off, so the test detects the bug. `RedisClientConfigTest` checks `REJECT_COMMANDS`, auto-reconnect and that Boot's connect timeout is kept. |
| m1-m4 (round 1) | Unchanged; still minor (see below). |
| m5 orchestrator wording | Still present (see m6). |

## 2. What is correct in the fix

- The token key `{clicks}:token:<uuid>` uses the same hash tag as the pending hash, so the script's keys share one
  slot (cluster-safe).
- Reconciliation runs at the start of every flush and in the details request, so `GET /api/v1/urls/{code}` shows the
  corrected count. If Redis is still unreachable, the click stays queued for the next flush.
- The queue is bounded (100 000) and the counter cannot go negative (`GREATEST(click_count + n, 0)`).
- A click is never lost: every failure path either counts in Redis or in PostgreSQL, or returns `503`.
- `RedisPauseIT` warms the increment script first, which matches production and avoids a false pass (a late
  `EVALSHA` of an unknown script fails with `NOSCRIPT`). The container is resumed in `finally`.
- The README states the remaining limits honestly (instance stops before reconciling, or an outage longer than the
  10-minute token lifetime: a click can be counted twice, never lost).

## 3. Findings

### Blocker

None.

### Major

**M3. One Redis key per click for 10 minutes.** Every click now writes a token key with a 600 s TTL in addition to
the hash increment. At 1 000 clicks per second that is about 600 000 live keys (tens of MB) and twice the Redis
writes. Correct, but it changes Redis sizing. Follow-up: make the TTL configurable, size Redis from a load test, and
add a metric for keys or memory used by tokens.

### Minor

- **m1.** `wasCounted` deletes the token before the PostgreSQL correction succeeds. If the `DEL` times out but runs,
  or the `addClicks(-1)` fails, the click is re-queued but its token is gone, so the next check says "not counted" and
  the click stays counted twice. Rare; same direction as the documented limit (over-count, never loss).
- **m2.** The overflow path of the uncertain-click queue (more than 100 000) has no unit test, and there is no metric
  for the queue length.
- **m3.** `docs/design.md` §9.3 (click counting) does not describe the token and reconciliation step yet.
- **m4.** Round-1 m1: a Redis host that drops packets still costs up to the 500 ms connect timeout per command.
- **m5.** Round-1 m2-m4 unchanged: `ParallelAliasIT` cannot force overlap in the database; `ClickFlushIT` tests the
  repository guard only; a 2 s pool wait turns short pool exhaustion into `503`.
- **m6.** Orchestrator wording (not product code): the fix-round and re-review prompts are headed "your previous
  attempt failed ... the workspace was rolled back", which is not true for a fix round, and they name `docs/review.md`
  instead of this task's `docs/review-v1.1.md`.

## 4. Consistency with earlier decisions

| Decision | Status |
|---|---|
| implement-hardening.D1-D5 | Met. |
| review.D2 (README claim limited to what is true) | Met: README rewritten for the token design and its limits. |
| review-fix-1.D6 (token per click in one Lua script) | Met. |
| review-fix-1.D7 (in-memory reconciliation, bounded) | Met; see m1, m2. |
| review-fix-1.D8 (pause test with warm-up) | Met; the test fails without the fix. |
| v1 API and portal behaviour | Unchanged; 48 acceptance scenarios pass; no schema change. |

## 5. Follow-ups

1. M3: configurable token TTL, Redis sizing from a load test, token metrics.
2. m1: delete the token only after the PostgreSQL correction succeeds.
3. m3: describe the token step in `docs/design.md` §9.3.
4. Still open from v1a: PostgreSQL-outage tests, ports and adapters, problem+json outside MVC, chunked body limit.
