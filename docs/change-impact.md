# Change impact: TrimMe v1b Client portal (TRIM-21 to TRIM-25)

Starting point: the approved v1a at tag `baseline-v1a` (`docs/spec.md`, `docs/design.md`). Contract: the 21
`@adminui` scenarios in `src/test/resources/features/v1b-client-portal/` plus all 27 `@greenfield` scenarios, which
must keep passing unchanged. The open v1a review findings (`docs/review.md`, B1 and M1 to M5) are not part of
this change.

## 1. Summary

The portal is added to the same Spring Boot application as the link API. It brings Spring Security, Thymeleaf,
Spring Mail and springdoc-openapi, one Flyway migration (`V2`), and a small change to the API-key lookup so that
disabled clients, revoked keys and renewed keys that passed their overlap all stop working. API requests and
responses stay the same for every v1a scenario and for every normal client key.

It also adds **guest access to the sandbox** (3.8): a visitor without an account gets a 2-hour sandbox key with a
low rate limit (1 request per second) and a link cap, so they can try the API at once.

## 2. What exists today (relevant to the portal)

| Area | v1a state | Gap for v1b |
|---|---|---|
| `clients` table | `id`, `name` (unique), `created_at` | No email, password, role, lockout or disabled state. The requirement says `client`; the table is `clients` |
| `api_keys` table | `id`, `client_id`, `key_hash`, `environment`, `created_at`, `revoked_at` | No name, last 4, last used, `ends_at` |
| Key lookup | `ApiKeyRepository.findClientId`: hash match and `revoked_at IS NULL` | Must also check `ends_at` and the client's disabled state |
| Authentication | `ApiKeyFilter` (servlet filter) on paths starting with `/api/`; no Spring Security | A session chain for `/admin/**` is new; `/api/**` keeps the filter |
| Bootstrap | `BootstrapInitializer` creates client `bootstrap` and its key from config | Also create the admin account from `app.admin.*` |
| Reserved aliases | `LinkRules.RESERVED` already holds `admin`, `swagger-ui`, `v3`, `login`, `logout` | None: portal and Swagger paths cannot be taken by aliases |
| Dependencies | webmvc, actuator, validation, data-jpa, flyway, postgresql, data-redis, micrometer-prometheus | Add security, thymeleaf, mail, springdoc |

## 3. Changes

### 3.1 Schema: `V2__client_portal.sql` (forward-only)

`clients`:
- `email` `varchar(254)` NULL, unique (stored lower-case). NULL for the `bootstrap` client and for clients created
  by hand in v1a; only rows with an email and a password can sign in.
- `password_hash` `varchar(100)` NULL (BCrypt).
- `role` `varchar(8)` NOT NULL DEFAULT `'CLIENT'`, CHECK in (`ADMIN`, `CLIENT`, `GUEST`).
- `must_change_password` boolean NOT NULL DEFAULT false.
- `failed_logins` int NOT NULL DEFAULT 0; `locked_until` timestamptz NULL.
- `disabled_at` timestamptz NULL (needed by "disable a client"; not listed in the requirement).

`api_keys`:
- `name` `varchar(64)` NULL (NULL for v1a keys; shown as "(unnamed)").
- `last4` `char(4)` NULL; the display prefix is the environment prefix (`tm_test_` / `tm_live_`).
- `last_used_at` timestamptz NULL; `ends_at` timestamptz NULL.
- Unique (`client_id`, `name`) among keys that are not revoked, so a row is found by name on the keys page.

All new columns are nullable or have defaults, so existing rows and the v1a code keep working during a rolling
deploy.

### 3.2 API-key lookup (the only change on the API path)

`findClientId` becomes: hash match, `revoked_at IS NULL`, `ends_at IS NULL OR ends_at > now()`, and the client's
`disabled_at IS NULL`, in one indexed query (join on the primary key). Every failure stays the same uniform 401.
`last_used_at` is updated at most once a minute per key (conditional `UPDATE ... WHERE last_used_at IS NULL OR
last_used_at < now() - interval '1 minute'`), so an API call does not become a write per request.

### 3.3 Security: three filter chains

| Order | Matcher | Chain |
|---|---|---|
| 1 | `/api/**` | Stateless, CSRF off, `permitAll` (the existing `ApiKeyFilter` keeps authenticating), no session, no form login, no default user |
| 2 | `/admin/**` | Session, form login at `/admin/login` (`username` = email, `password`), logout `POST /admin/logout`, CSRF on, `ADMIN` for `/admin/clients/**`, any signed-in user for the rest |
| 3 | everything else | `permitAll`, stateless: `/{code}` redirects, `/actuator/**`, `/error`, `/swagger-ui/**`, `/v3/api-docs/**`, `/css/**` |

`POST /admin/guest` (sandbox only) is in chain 2 and open to anonymous visitors; a `GUEST` session may open only
`/admin/guest` and logout (3.8).

- Session cookie: `server.servlet.session.cookie.http-only=true`, `same-site=lax`, `secure=true`; idle timeout 30
  minutes.
- Must-change-password: a filter in chain 2 sends every request of a user with `must_change_password` to
  `/admin/password`, except that page, logout and static files.
- Lockout: a failed sign-in increments `failed_logins`; the 5th sets `locked_until = now + 15 min`; a locked
  account is refused even with the right password; success resets the counter. Unknown email, wrong password and
  locked account all redirect to `/admin/login?error` with one general message.
- Metric `portal_logins_total{result=success|failure|locked}`.

### 3.4 Pages (Thymeleaf, one layout, one CSS file)

| Page | Who | Content and hooks (from the `PortalClient` / `PortalSteps` Javadoc) |
|---|---|---|
| `GET/POST /admin/login` | anyone | form fields `username`, `password`, `_csrf` |
| `GET/POST /admin/password` | signed in | fields `newPassword`, `confirmPassword`; at least 12 characters, not the temporary password, both equal |
| `GET/POST /admin/clients` | ADMIN | list and create (`name`, `email`); each row has `data-email="…"` and a form whose action contains `/disable` |
| `POST /admin/clients/{id}/disable` | ADMIN | sets `disabled_at`; the client's keys stop working at once |
| `GET/POST /admin/keys` | signed in | list and generate (`name`); each row has `data-key-name` and `data-status` (`active` / `revoked`) on the same element, and forms with `/renew` and `/revoke` |
| `POST /admin/keys/{id}/renew`, `/revoke` | owner | the key is found by id **and** the signed-in client; another client's key is a 404 |

The page after generate or renew shows the full key once with `id="copy-key"` (Clipboard API) and
`id="download-key"` (a `trimme-<name>.env` file built in the browser). The key is never stored or returned again;
`GET /admin/keys` shows only `tm_test_…` plus the last 4. The keys page links to `/swagger-ui.html`.

### 3.5 Accounts and mail

- Start-up: create the admin from `app.admin.email` / `app.admin.initial-password` if no row has that email
  (`role = ADMIN`, `must_change_password = true`).
- Create client: name, email; password hash of `app.accounts.temp-password` (default `admin123`),
  `must_change_password = true`; then send the email. A mail failure is logged and shown as a notice; it does not
  roll back the account (the acceptance contract requires this).

### 3.6 Swagger sandbox

springdoc-openapi at `/swagger-ui.html` and `/v3/api-docs` with a Bearer security scheme for `/api/**`, enabled
only when `app.environment=sandbox` (off in `prod`, so both paths return 404 there).

### 3.7 Configuration

New properties: `app.admin.email`, `app.admin.initial-password`, `app.accounts.temp-password` (default `admin123`),
`app.keys.renew-overlap` (default `P7D`), `spring.mail.*`. The test configuration
(`src/test/resources/application.properties`) sets `app.admin.email` and `app.admin.initial-password` to the values
of `PortalSteps.ADMIN_EMAIL` and `PortalSteps.ADMIN_INITIAL_PASSWORD` (test placeholders on the SEC-001 allow-list).

### 3.8 Guest access to the sandbox (human change request)

Purpose: a visitor without an account can try every v1a API call at once.

| Topic | Decision |
|---|---|
| Availability | Only when `app.environment=sandbox` and `app.guest.enabled=true` (default true in sandbox). In `prod` the button is not rendered and `POST /admin/guest` returns 404 |
| Entry | "Try as guest" button on `/admin/login`: a POST form with CSRF to `/admin/guest` |
| Guest account | A `clients` row with `role = GUEST`, name `guest-<random>`, no email, no password, so it can never sign in with a form |
| Guest key | One sandbox key (`tm_test_` + 32 letters and digits), `name = 'guest'`, `ends_at = created + app.guest.ttl` (default `PT2H`, absolute). Shown once on `/admin/guest` with `id="copy-key"`, `id="download-key"` and the Swagger link. After `ends_at` the existing key check (3.2) refuses it with the normal 401 |
| Guest session | Signed in programmatically as `GUEST`; may open only `/admin/guest` and `POST /admin/logout`. `/admin/keys` (generate, renew, revoke) and `/admin/clients` give 403. The session ends at the same absolute time as the key (a filter compares it with `ends_at`), and also after the normal 30-minute idle timeout |
| Rate limit | For guest keys only: `app.guest.rate-per-second` (default 1) per key on every `/api/**` call, enforced in `ApiKeyFilter` after authentication. Redis counter `rl:{keyId}:{epochSecond}` with `INCR` and a 2-second expiry, so it holds across instances. Over the limit: 429 problem detail `urn:trimme:problem:rate-limited`, `Retry-After: 1`. Redis down: guest calls get 503 (fail closed); normal keys are never rate limited and do not touch this counter |
| Link cap | At most `app.guest.max-links` (default 20) links per guest client; the 21st create gives 429 with the same problem type and a detail naming the cap |
| Guest links | When the guest ends, the expiry job soft-deletes its links (and writes the cache gone marker as in v1a delete), so they then answer like any deleted link. Codes are never reused |
| Sign-up limit | `app.guest.signups-per-hour` (default 10) per client IP. The raw IP is never stored: Redis key `gs:{HMAC-SHA256(ip, app.guest.ip-hash-key)}` with a 1-hour expiry. Over the limit: the guest page shows "Too many guest sessions from your network, try again later" with status 429. The client IP comes from the servlet remote address (Caddy sets it via the trusted proxy settings); `X-Forwarded-For` from untrusted sources is ignored |
| Clean-up | A scheduled job (every 5 minutes) finds guest clients whose key ended, soft-deletes their links, revokes the key and sets `disabled_at`. Rows are kept (codes stay reserved) |
| Admin view | `/admin/clients` shows the number of active guests; guests are not listed one by one |
| Metrics | `portal_guests_created_total` (published as `portal_guest_signups_total` since v1.1.1), `api_rate_limited_total{reason=rate|links}` (planned, not implemented) |

Configuration: `app.guest.enabled`, `app.guest.ttl`, `app.guest.rate-per-second`, `app.guest.max-links`,
`app.guest.signups-per-hour`, `app.guest.ip-hash-key` (environment variable, required when guests are enabled).

Guest risks:

| Risk | Effect if missed | Mitigation |
|---|---|---|
| Rate limit applied to normal keys | v1a clients get 429; v1a contract broken | The limiter runs only for keys whose client has `role = GUEST`; a unit test and the v1a suite prove normal keys are untouched |
| Guest links used for phishing or spam | TrimMe domain abused | 2-hour life, 20-link cap, links soft-deleted at expiry, sign-up limit per IP, sandbox only |
| Redis down | Unlimited guest traffic if failing open | Fail closed (503) for guests only |
| Mass guest sign-ups | Database growth, abuse | Per-IP sign-up limit; clean-up job; rows are small |
| Storing IP addresses | Privacy | Only a keyed hash, in Redis, for one hour |
| Guest session reaching client pages | Guest generates more keys | `GUEST` role allowed only `/admin/guest` and logout; 403 elsewhere |

Guest acceptance criteria (no human-written scenarios yet; covered by unit and integration tests):
- In sandbox, `POST /admin/guest` (with CSRF) shows a full `tm_test_` key with Copy and Download; the key creates a
  link (201).
- A second API call with the guest key within the same second gets 429 with `Retry-After: 1`; a normal key making
  the same calls never gets 429.
- With a fixed clock moved past 2 hours, the guest key gets 401 and its links no longer redirect.
- The 21st link of a guest gets 429.
- The 11th guest sign-up from one IP within an hour is refused.
- A guest session gets 403 on `/admin/keys` actions and `/admin/clients`.
- With `app.environment=prod`, the button is missing and `POST /admin/guest` returns 404.

## 4. Risks to the existing API

| Risk | Effect if missed | Mitigation |
|---|---|---|
| Spring Security on the classpath secures everything by default (generated password, 401 on all paths) | Every v1a scenario fails | Explicit chains (3.3); no `UserDetailsService` for `/api/**`; the greenfield suite runs in the same gate |
| CSRF on by default | `POST`/`DELETE /api/v1/urls` get 403 | CSRF off in chain 1 |
| Session created for API calls | Memory per call, cookies on API responses | `SessionCreationPolicy.STATELESS` in chains 1 and 3 |
| Security headers added to all responses (`Cache-Control`, `X-Frame-Options`, ...) | Header changes on API and redirect responses; no scenario checks them, and `no-store` is already set | Accepted; documented |
| `StrictHttpFirewall` rejects unusual URLs (`;`, encoded `/`, `//`) with 400 | Odd paths that reached MVC before now get 400 | Accepted; this fails closed and also covers review finding m1 |
| Key lookup gains a join and a condition | Extra latency on every API call | Join on the primary key; no change on redirects (they do not use keys) |
| `last_used_at` update on API calls | A write per call | Throttled to once a minute per key (3.2) |
| `/error` rendered by Thymeleaf for API errors | API errors lose `application/problem+json` | Keep the existing JSON handling for non-`/admin` paths |
| Flyway `V2` on a database with data | Migration fails on existing rows | Only nullable columns or defaults; no rewrites |
| springdoc with Spring Boot 4.2 | Start-up failure | Use the springdoc 3.x line built for Boot 4; licence Apache-2.0 |

New dependencies (all Apache-2.0): `spring-boot-starter-security`, `spring-boot-starter-thymeleaf`,
`spring-boot-starter-mail`, `springdoc-openapi-starter-webmvc-ui`. `pom.xml` and `V2` need human approval
(SEC-003).

## 5. Acceptance criteria for the portal

| Story | Criterion | Scenario |
|---|---|---|
| TRIM-21 | The admin creates a client (name, email); it is listed with `data-email`; its first sign-in with `admin123` goes to `/admin/password` | `TRIM-21-accounts` 1 |
| TRIM-21 | A client opening `/admin/clients` gets 403 | `TRIM-21-accounts` 2 |
| TRIM-21 | After the admin disables a client, its key gets 401 | `TRIM-21-accounts` 3 |
| TRIM-22 | Anonymous `/admin/keys` redirects to `/admin/login` | `TRIM-22-sign-in` 1 |
| TRIM-22 | Until the password is changed, `/admin/keys` redirects to `/admin/password` | `TRIM-22-sign-in` 2 |
| TRIM-22 | A new password under 12 characters, or equal to `admin123`, is refused | `TRIM-22-sign-in` 3 |
| TRIM-22 | After a valid change, `/admin/keys` returns 200 | `TRIM-22-sign-in` 4 |
| TRIM-22 | Wrong password and unknown email give the same `/admin/login?error` page | `TRIM-22-sign-in` 5 |
| TRIM-22 | After 5 failures the right password is refused | `TRIM-22-sign-in` 6 |
| TRIM-22 | After `POST /admin/logout`, `/admin/keys` redirects to sign-in | `TRIM-22-sign-in` 7 |
| TRIM-22 | A form post without `_csrf` gets 403 | `TRIM-22-sign-in` 8 |
| TRIM-22 | The session cookie set at sign-in is HttpOnly and SameSite=Lax | `TRIM-22-sign-in` 9 |
| TRIM-23 | Generate shows a full `tm_test_` key (20+ letters or digits after the prefix), Copy and Download for `trimme-<name>.env`; the key creates a link (201); the list shows it `active` without the full key | `TRIM-23-generate-key` 1 |
| TRIM-23 | Another client's keys page does not list the key | `TRIM-23-generate-key` 2 |
| TRIM-24 | Renew shows a new key; both the new and the old key create links during the overlap | `TRIM-24-renew-revoke` 1 |
| TRIM-24 | Revoke: the key gets 401 at once and is listed `revoked` | `TRIM-24-renew-revoke` 2 |
| TRIM-24 | Revoking another client's key returns 404 and the key keeps working | `TRIM-24-renew-revoke` 3 |
| TRIM-25 | `/v3/api-docs` returns 200 and mentions `bearer` and `/api/v1/urls`; `/swagger-ui.html` reaches 200; the keys page links to it | `TRIM-25-sandbox` 1 to 3 |
| All | The 27 `@greenfield` scenarios pass unchanged | v1a suite |

Not covered by acceptance scenarios (to be covered by unit or web tests): the 30-minute idle timeout, the 15-minute
unlock, the Secure cookie flag, Swagger being off in `prod`, the mail content, `last_used_at`, and the
`portal_logins_total` metric.

## 6. Ambiguities and resolutions

| Ambiguity | Resolution | Source |
|---|---|---|
| Requirement says table `client`; schema has `clients` | Add the columns to `clients` | assumption (code) |
| How "disable" is stored | New `disabled_at` column; checked in the key lookup and at sign-in | assumption |
| Is the admin a client row? | Yes, `role = ADMIN` in `clients`; it can also hold keys | requirement (role column) |
| Generated key format | Environment prefix plus 32 random letters and digits (no `_`), from `SecureRandom` | scenario (key pattern) |
| Do v1a keys appear in the portal? | Yes, named "(unnamed)", for the client that owns them; renew and revoke work | assumption |
| Status of a renewed old key | `active` until `ends_at`, then shown as `expired` | assumption |
| Mail failure on create | Account kept, failure logged and shown | scenario contract (`PortalSteps`) |
| Status for another client's key | 404, not 403, so key ids are not confirmed | scenario |
| Guest TTL: idle or absolute? | Absolute 2 hours for key and session | human change request |
| Guest rate limit scope | Per guest key, only on `/api/**`; redirects are not limited | human change request; assumption for redirects |
| What happens to guest links at expiry | Soft-deleted by the clean-up job | human change request |
| Redis down for the guest limiter | Guest calls get 503 (fail closed) | human change request |

## 7. Out of scope

- The v1a review findings (`docs/review.md`).
- Password reset by email, MFA, SSO, audit pages, client self-registration.
- Key expiry chosen by the client and reminder emails (TRIM-43, v3), client domains (TRIM-42).
- Rate limiting of sign-ins beyond the account lockout, and rate limits for normal client keys.
- CAPTCHA for guest sign-up, and converting a guest into a real client account.
