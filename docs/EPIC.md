# EPIC TRIM-1: TrimMe URL Shortener

| Field | Value |
|---|---|
| Epic | TRIM-1 |
| Product | TrimMe (repository `url-shortener`) |
| Written by | Product Owner, Digital Marketing Platform |
| Status | Ready for build |
| Target releases | v1 (1.0.0), v2 (1.1.0), v3 (1.2.0) |
| Design | [`PRODUCT_DESIGN.md`](PRODUCT_DESIGN.md) (target picture agreed with the product team) |

## Contents

- [1. Problem](#1-problem)
- [2. Goal and success measures](#2-goal-and-success-measures)
- [3. Users](#3-users)
- [4. Release plan](#4-release-plan)
- [5. User stories](#5-user-stories)
- [6. Non-functional requirements](#6-non-functional-requirements)
- [7. Out of scope](#7-out-of-scope)
- [8. Assumptions and dependencies](#8-assumptions-and-dependencies)
- [9. Definition of done](#9-definition-of-done)

---

## 1. Problem

Our campaign links are long and full of tracking parameters. They break in SMS and print, look untrustworthy in
social posts, and we cannot fix a wrong link once it is printed. Teams use public shortening sites, which puts
our links and click data outside the company.

## 2. Goal and success measures

A secure service that turns any long link into a short, clean one, sends people to the right page fast, and lets
each client team manage its own links and API keys.

| Measure | Target |
|---|---|
| Campaign links created through TrimMe | 90 % within three months of v1 |
| Redirect speed | 95 % of redirects in under 50 ms; repeat clicks on a link in under 10 ms |
| Client teams onboarded without help from the platform team | 100 % (self-service API keys and sandbox) |
| Personal data collected from people who click | None |

## 3. Users

| Persona | Needs |
|---|---|
| **TrimMe admin** | Creates client accounts |
| **Client developer** (marketing tool, support tools) | Gets an API key, tries the API in a sandbox, then integrates |
| **Campaign manager** (through a client's tool) | Short, readable links; knows whether a link is used |
| **Support engineer** | Removes a wrong or harmful link quickly |
| **Customer** (end user) | Clicks a short link and lands on the right page, fast, over HTTPS |

## 4. Release plan

| Release | Increment | Stories | Why |
|---|---|---|---|
| **v1** (1.0.0) | **v1a Link API** | TRIM-11 to TRIM-19 | Create, use, check and remove links; secure and fast |
| | **v1b Client portal** | TRIM-41 to TRIM-45 | Client teams get and manage their own API keys and try the API |
| **v2** (1.1.0) | Update and expiry | TRIM-21, TRIM-22 | Fix links without reprinting; time-limited campaigns |
| **v3** (1.2.0) | Bulk | TRIM-31 | Large campaigns from the marketing tool |

v1 is released only when both increments are done. Each release keeps the previous release's behaviour unchanged.

---

## 5. User stories

### v1a Link API

**TRIM-11 Create a short link**
As a client, I want to turn a long link into a short one, so that it fits anywhere and looks clean.
- Given a valid `http` or `https` link, when I create a short link (`POST /api/v1/urls` with `{"url": "…"}`), then I
  get `201 Created`, a `Location` header with the short link, and `code`, `shortUrl`, `url` and `createdAt`.
- The generated code is 7 letters and digits, unique, and cannot be guessed from other codes.
- Creating the same long link twice gives two different short links.

**TRIM-12 Choose my own alias**
As a client, I want to choose the code myself (for example `summer-sale`), so that people can read and remember the
link.
- Given an optional `alias` of 3–32 letters, digits, `-` or `_`, then the alias is the code.
- Given an alias that is already used, then I get `409 Conflict`.
- Given an alias that is too short, too long, has other characters, or is a system word (such as `api` or
  `admin`), then I get `400`.

**TRIM-13 Follow a short link**
As a customer, I want a short link to take me to the right page, without logging in.
- Given an existing short link, when I open it (`GET /{code}`), then I am sent on with `302 Found` to the original
  link, and the click is counted.
- Given an unknown code, then I get `404`.

**TRIM-14 See link details**
As a client, I want to see my link's details and how many times it was clicked.
- `GET /api/v1/urls/{code}` returns `code`, `shortUrl`, `url`, `createdAt` and `clickCount`; the count includes
  every click made so far.
- Unknown code returns `404`.

**TRIM-15 Delete a link**
As a support engineer, I want to delete a wrong or harmful link, so that nobody is sent to it any more.
- `DELETE /api/v1/urls/{code}` returns `204 No Content`.
- After deletion, opening the link and reading its details return `410 Gone`, even if the link was opened just
  before; the code is never given to another link.
- Deleting an unknown code returns `404`.

**TRIM-16 Clear errors and safe links**
As a client developer, I want clear, consistent errors, and as the company we want no harmful links.
- Only absolute `http` and `https` links up to 2048 characters are accepted; anything else (empty, malformed,
  `ftp:`, `javascript:`) returns `400`.
- All errors use the standard Problem Details format (`application/problem+json`) and never show internal details
  such as stack traces.

**TRIM-17 Only clients with an API key can manage links**
As the company, I want only known client teams to create and manage links.
- Every `/api/v1/**` call needs `Authorization: Bearer <api-key>`; without a key, or with an unknown, expired or
  revoked key, the answer is `401`.
- A client can read, change and delete only its own links; another client's link returns `403`.
- Opening a short link (`GET /{code}`) needs no key.

**TRIM-18 HTTPS everywhere**
As a customer, I want short links to be secure.
- Short links and all pages are served over HTTPS (`https://trimme.test/…` locally); plain HTTP is redirected to
  HTTPS.

**TRIM-19 Repeat clicks are fast**
As a customer, I want a short link to open instantly, even when thousands of people click it.
- A link is kept in a Redis cache for 48 hours from its creation or its last database read, so repeat clicks do not
  touch the database.
- A deleted link never redirects, even if it was cached.
- If the cache is unavailable, redirects still work (slower, from the database).
- The dashboard shows the cache hit rate.

### v1b Client portal

**TRIM-41 Admin creates client accounts**
As the TrimMe admin, I want to create an account for each client team.
- The admin signs in to the portal (`https://trimme.test/admin`) and creates a client with a name and an email
  address; the email address is the user ID.
- The client receives an email with a temporary password.
- The admin can disable a client; its API keys then stop working.

**TRIM-42 Sign in and sign out**
As a client developer, I want to sign in to the portal and sign out.
- I sign in with my email and password; on my first sign-in I must choose a new password before I can continue.
- I can sign out at any time; after 30 minutes without activity I am signed out.
- Wrong credentials show a general error that does not reveal whether the email exists.

**TRIM-43 Generate an API key**
As a client developer, I want to create an API key for my integration.
- I name the key and generate it; the full key is shown **once**, with **Copy** and **Download** buttons.
- After I leave the page, only the key's name, its last 4 characters, its creation date and when it was last used
  are shown.

**TRIM-44 Renew and revoke an API key**
As a client developer, I want to replace a key without breaking my integration, and stop a leaked key at once.
- **Renew** creates a new key (shown once, with Copy and Download); the old key keeps working for 7 days, then
  stops.
- **Revoke** stops a key immediately.

**TRIM-45 Try the API in the sandbox**
As a client developer, I want to try the API before I integrate.
- The portal links to an interactive API page (Swagger UI) in the sandbox, where I can call every endpoint with my
  sandbox key.
- Sandbox keys (`tm_test_…`) work only in the sandbox; live keys (`tm_live_…`) work only in production.
- The interactive API page is not available in production.

### v2 Update and expiry

**TRIM-21 Change where a link points**
As a client, I want to change the target of a short link, so that I can fix a mistake without reprinting.
- `PATCH /api/v1/urls/{code}` with a new `url` returns `200` with the updated details; the code stays the same.
- The next click goes to the new target, even if the old one was cached; the click count is kept.
- An invalid new link returns `400`; an unknown code `404`; a deleted link `410`.

**TRIM-22 Links that expire**
As a client, I want a link to stop working after the campaign ends.
- On create (and update), an optional `expiresInSeconds` (a positive whole number; otherwise `400`) sets the expiry;
  the response then includes `expiresAt`.
- After expiry, opening the link returns `410 Gone` and is not counted, even if the link was cached.
- Links created without an expiry, including all v1 links, never expire.

### v3 Bulk

**TRIM-31 Create many links at once**
As the marketing tool, I want to create up to 100 short links in one request, so that large campaigns are quick
to set up.
- `POST /api/v1/urls/bulk` with `{"items": [ … ]}` (each item like a single create) returns `200` with one result
  per item, in the same order: the created link, or the reason it failed.
- One bad item does not stop the others.
- An empty list or more than 100 items returns `400`.

---

## 6. Non-functional requirements

| Area | Requirement |
|---|---|
| Speed | 95 % of redirects under 50 ms (repeat clicks under 10 ms) and of creates under 100 ms, at 100 requests per second on one instance |
| Security | HTTPS only; API keys and passwords stored only as hashes; portal protected against cross-site request forgery; secrets only from environment variables |
| Privacy | No IP addresses, browser details or other personal data of people who click are stored or logged; only a click count per link |
| Monitoring (v1) | Health checks, metrics in Prometheus, a Grafana dashboard and alerts for slow redirects, errors, cache errors and downtime |
| Data | Links, accounts, keys and monitoring history survive restarts |
| Quality | Automated tests for every story; at least 80 % code coverage; style and bug checks pass |
| Technology | Java 21 and Spring Boot; PostgreSQL; Redis; Thymeleaf portal; runs in Docker |
| Look and feel | Portal: simple, white with green accents, like GitHub |

## 7. Out of scope

Self sign-up, listing or searching links, daily or top-link statistics, analytics by location, device or browser,
custom domains, billing, QR codes, a user interface for creating links.

## 8. Assumptions and dependencies

- For the proof of concept the temporary password is `admin123` (a setting); emails are caught by a local mail
  inbox (Mailpit) instead of being sent.
- Locally the product runs in its sandbox configuration at `https://trimme.test`; production runs the same build
  with production settings (live keys, no interactive API page).
- PostgreSQL, Redis, the HTTPS proxy, the mail inbox, Prometheus and Grafana are provided by the platform team
  (locally through Docker Compose).

## 9. Definition of done

- Every acceptance criterion of the release's stories is covered by an automated acceptance test, and the tests
  pass.
- Previous releases' acceptance tests still pass.
- Code reviewed; README updated; the dashboard shows the new release's metrics.
- QA sign-off and release approval by the product owner.
