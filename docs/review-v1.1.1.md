# Code review: TrimMe v1.1.1 metrics fix

Run `run-20261220-220144-metrics-fix`, task `review`, attempt 1. Scope: the change from `v1.1` to the end of
`implement-metrics-fix` (6 files: `LinkService`, `GuestService`, `LinkServiceTest`, new `PrometheusMetricsIT`,
the Grafana dashboard, README).

**Verdict: APPROVE.** The bug is fixed at its cause, the dashboard queries match, and a new test reads the real
Prometheus output so the same mistake fails the build. No blockers, no majors.

Evidence: `./mvnw verify` (83 unit, 19 integration tests; JaCoCo, Checkstyle, SpotBugs clean) and
`./mvnw verify -Pacceptance -Dacceptance.groups=greenfield,adminui` (48 scenarios) pass. The dashboard change was
approved by the human under policy SEC-003.

## 1. The bug and the fix

The Prometheus client follows OpenMetrics, which reserves the `_created` suffix for counter creation timestamps.
`urls.created` was therefore published as `urls_total` and `portal.guests.created` as `portal_guests_total`; the
dashboard queried `urls_created_total` and showed nothing.

| Counter (code) | Published as | Used by |
|---|---|---|
| `urls.shortened` | `urls_shortened_total` | Dashboard "Links created (24 h)" and "Links created per minute", README |
| `portal.guest.signups` | `portal_guest_signups_total` | README |

## 2. What is correct

- Both names keep their meaning, labels are unchanged, and no label carries a code, URL, key or client data.
- The two dashboard queries are the only dashboard edits; panels, alerts and other queries are untouched. The
  alert rules use `urls_redirect_seconds_bucket` and are not affected.
- `PrometheusMetricsIT` creates a link, follows it and creates a guest, then parses `/actuator/prometheus` and checks
  the dashboard's names plus the absence of the two wrong names. With the old counter name restored it fails
  ("could not find urls_shortened_total"), so it really guards the bug.
- No other counter name ends in a reserved suffix (`_created`, `_total`, `_info`, `_bucket`, `_count`, `_sum`).
- No API, portal, database or acceptance-test change.

## 3. Findings

### Blocker

None.

### Major

None.

### Minor

- **m1.** `docs/spec.md` §140, `docs/design.md` §909 and `docs/change-impact.md` still name `urls_created_total` and
  `portal_guests_created_total`. They record what earlier runs decided; add a note that v1.1.1 renamed them.
- **m2.** History: counts recorded before the deploy stay under `urls_total`, so "Links created (24 h)" starts from
  zero after the upgrade. Acceptable for a patch; mention it in the release note.
- **m3.** `PrometheusMetricsIT` checks the metrics a link, a redirect and a guest produce. `portal_logins_total` and
  `urls_code_collisions_total` appear only after a sign-in or a collision and are not checked.
- **m4.** (Existing before this change) `docs/change-impact.md` lists `api_rate_limited_total{reason}`, but the code
  has no such counter; guest rate limiting is visible only as HTTP `429` in `http_server_requests_seconds`.

## 4. Consistency with decisions

| Decision | Status |
|---|---|
| implement-metrics-fix.D1 (new names, labels unchanged) | Met |
| implement-metrics-fix.D2 (test on the scraped output, proven) | Met |
| implement-metrics-fix.D3 (only the two dashboard queries change) | Met |
| v1.1 behaviour and the 48 acceptance scenarios | Unchanged, pass |
