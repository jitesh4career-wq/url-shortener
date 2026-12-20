# Code review: TrimMe v1b client portal and guest sandbox (TRIM-21 to TRIM-25)

Run `run-20261220-154227-admin-ui`. The orchestrator's review task in this run finished without a result (it was
passed before the reviewer had answered), so this review was done afterwards by hand on the run branch, before merge.

**Verdict: approve with follow-ups.** No blocker. One major finding was fixed during the review (M1); the rest are
follow-ups for the next release.

Evidence: `./mvnw verify` (62 unit, 14 integration tests; JaCoCo, Checkstyle, SpotBugs clean) and
`./mvnw verify -Pacceptance -Dacceptance.groups=greenfield,adminui` (48 scenarios: 27 v1a, 21 v1b) pass after the fix.

## 1. What is correct

- **API unchanged.** `/api/**` keeps its stateless chain and `ApiKeyFilter`; all 27 v1a scenarios pass. The only API
  addition is `429` for guest keys.
- **Key check** (`ApiKeyRepository.findActiveKey`): one query covers revoked, `ends_at` passed, and client disabled;
  every failure is the same `401`. Renew overlap, revoke, disable and guest expiry take effect on the next request.
- **Keys shown once.** Generated with `SecureRandom`, only the SHA-256 hash and last 4 stored, rendered in the POST
  response with `no-store`, Copy and Download built in the browser; `NewKey.toString()` hides the key.
- **Tenant isolation.** Every key change has `client_id` in its WHERE clause; another client's key gives `404`
  (`KeyManagementIT.aClientCannotTouchAnotherClientsKeys`).
- **Sign-in.** BCrypt 10; locked accounts are refused before the password is checked (no password oracle); one error
  message for every failure; session id changes at sign-in and guest start; CSRF on every form; cookie `Secure`,
  `HttpOnly`, `SameSite=Lax`, 30-minute idle timeout.
- **Guest limits fail closed.** Redis errors give `503` for guest calls and refuse sign-ups; normal keys never touch
  the limiter. Guests and Swagger are off in `prod` whatever the settings say (`ProdPortalIT`).
- **Output escaping.** All templates use `th:text` / `th:attr`; no unescaped user input.
- **Secrets.** No secret values in code or config except the allow-listed acceptance placeholder in the test config.

## 2. Findings

### Major

**M1. Client IP and scheme were taken from the Caddy connection (fixed).** Without forwarded-header support every
guest behind Caddy shared the proxy's address, so the 10-sign-ups-per-hour limit applied to all guests together, and
portal redirects pointed to `http://` (one extra hop to `https://`). Fixed with
`server.forward-headers-strategy: native` in `application.yml` (Tomcat trusts `X-Forwarded-*` only from
private-network proxies; the app has no public port). README updated.

**M2. Disabling a client does not end its open portal sessions.** Its keys stop working at once, but a client who is
signed in can keep viewing, generating and revoking (now useless) keys until the session times out (30 minutes).
Follow-up: check `disabled_at` once per portal request (or keep a per-client session version) and sign out.

**M3. Portal flows have no web-layer tests of their own.** Sign-in, lockout, forced password change, CSRF and the
pages are covered only by the human acceptance scenarios. `LoginAttemptListener`, `GuestSessionFilter`,
`MustChangePasswordFilter` and the controllers have no unit or MockMvc tests.

### Minor

- **m1.** Concurrent renews of the same key can both pass `findActiveName`; the second insert hits the unique index
  and returns a `500` instead of a friendly message. Lock the row (`SELECT ... FOR UPDATE`) or catch
  `DuplicateKeyException`.
- **m2.** `touchLastUsed` runs an `UPDATE` statement on every API call (it matches no row within the minute). Cheap,
  but a Redis "last touched" key would avoid the round trip.
- **m3.** The guest rate limit is a fixed one-second window, so a guest can make 2 calls within a few milliseconds
  across a second boundary. Acceptable for a sandbox.
- **m4.** The guest link cap is count-then-insert, not atomic; with the 1-per-second limit the overshoot is at most 1.
- **m5.** `app.guest.ip-hash-key` is random per start, so with two instances the per-IP sign-up limit is per
  instance. Documented in the README; set the key in multi-instance deployments.
- **m6.** Portal `404` and `403` pages are Spring Boot's default error page (no stack traces), not styled like the
  portal.
- **m7.** Changing `app.admin.email` later creates a second admin instead of renaming the first.
- **m8.** The design (D25) named an `EnvironmentPostProcessor` for Swagger; the code uses `SandboxDocsFilter`, which
  returns `404` outside the sandbox. Same behaviour; the design text was not updated.

## 3. Consistency with earlier decisions

| Decision | Status |
|---|---|
| impact-analysis.D1-D7 | Met. |
| design.D15-D24, D26 | Met. |
| design.D25 (Swagger switch) | Met in behaviour, different mechanism (m8). |
| implement-portal.D27-D33 | Met. |
| docs.D34-D36 | README matches the code (updated for M1). |

## 4. Follow-ups for the next release

1. M2: end sessions of disabled clients.
2. M3: MockMvc tests for sign-in, lockout, password change and the guest session filter.
3. m1: friendly message on concurrent renew.
