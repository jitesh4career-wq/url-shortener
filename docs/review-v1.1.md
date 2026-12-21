# Code review: TrimMe v1.1 hardening (round 3, after fix round 2)

Run `run-20261220-173332-hardening`, task `review`, attempt 3. Round 2 approved with one new major (M3: one Redis
token key per click for 10 minutes). The product owner asked to "make the token TTL configurable
(app.clicks.token-ttl, default PT10M)". This round reviews that change (`ClickBuffer`, `ClickBufferTest`, README) and
confirms the earlier rounds still hold.

**Verdict: APPROVE.** The requested change is correct, tested and documented. No blockers and no open majors; the
rest of M3 (metric, load test) is a minor follow-up.

Evidence: `./mvnw verify` (83 unit, 18 integration tests; JaCoCo, Checkstyle, SpotBugs clean) and
`./mvnw verify -Pacceptance -Dacceptance.groups=greenfield,adminui` (48 scenarios) pass.

## 1. Status of all findings

| Finding | Round | Status |
|---|---|---|
| M1 Redis timeout can double count a click | 1 | Resolved in fix round 1 (one-time tokens and reconciliation). |
| M2 no test proves the Redis behaviour | 1 | Resolved in fix round 1 (`RedisPauseIT`: 4 with the fix, 7 without). |
| M3 one Redis key per click for 10 minutes | 2 | **Mitigated.** The lifetime is now `app.clicks.token-ttl`, so operators choose the trade-off between Redis memory and the outage length that is still reconciled. Metric and load test remain (now m1). |

## 2. What is correct in fix round 2

- `ClickBuffer` takes `@Value("${app.clicks.token-ttl:PT10M}") Duration` and passes the seconds to the Lua script's
  `SET ... EX`; the default keeps today's behaviour (600 s).
- A lifetime below 1 second (or missing) stops start-up with a clear message, instead of an invalid `EX 0` at the
  first click.
- `ClickBuffer` is `final`, which fixes SpotBugs `CT_CONSTRUCTOR_THROW` in code (no exclusion); Mockito 5 still mocks
  it in `ClickServiceTest`.
- `ClickBufferTest` checks that the configured value reaches the script, the 10-minute default, and the refused
  values.
- README: the configuration table explains the memory-versus-outage trade-off with a sizing figure, and the
  exactly-once limits now refer to the setting.

## 3. Findings

### Blocker

None.

### Major

None open.

### Minor

- **m1.** (Rest of M3) No metric yet for the number of live click tokens or the uncertain-click queue, and Redis is
  not sized from a load test. Add a gauge and an alert before production traffic.
- **m2.** A lifetime shorter than the flush interval plus a typical Redis stall (for example 1 to 5 seconds) makes
  reconciliation rarely succeed, so fallback clicks would usually stay counted twice. The README explains the
  trade-off; a log warning for values under a minute would help.
- **m3.** Round 2 m1: `wasCounted` deletes the token before the PostgreSQL correction succeeds (rare over-count, never
  a loss).
- **m4.** Round 2 m3: `docs/design.md` §9.3 does not describe the token and reconciliation step yet.
- **m5.** Earlier minors unchanged: the 500 ms connect wait with a packet-dropping Redis, `ParallelAliasIT` cannot
  force overlap in the database, `ClickFlushIT` tests the repository guard only, the 2 s pool wait.
- **m6.** Orchestrator wording (not product code): fix-round and re-review prompts still say "your previous attempt
  failed ... rolled back" and name `docs/review.md` instead of `docs/review-v1.1.md`.

## 4. Consistency with earlier decisions

| Decision | Status |
|---|---|
| implement-hardening.D1-D5 | Met. |
| review-fix-1.D6-D8 | Met. |
| review-fix-2.D9 (configurable, validated TTL) | Met. |
| review-fix-2.D10 (final class instead of a SpotBugs exclusion) | Met; follows the repository rule. |
| v1 API and portal behaviour | Unchanged; 48 acceptance scenarios pass; no schema change. |

## 5. Follow-ups after v1.1

1. m1: token and uncertain-queue metrics, Redis sizing from a load test.
2. m3: delete the token only after the PostgreSQL correction succeeds.
3. m4: describe the token step in `docs/design.md` §9.3.
4. Still open from v1a: PostgreSQL-outage tests, ports and adapters, problem+json outside MVC, chunked body limit.
