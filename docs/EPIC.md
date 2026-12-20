# EPIC TRIM-1: TrimMe URL Shortener

| Field | Value |
|---|---|
| Epic | TRIM-1 |
| Product | TrimMe (repository `url-shortener`) |
| Written by | Product Owner, Digital Marketing Platform |
| Status | Ready for refinement |
| Target releases | v1, v2, v3 |

## 1. Problem

Our campaign links are long and full of tracking parameters. They break in SMS and print, look untrustworthy in
social posts, and cannot be fixed once printed. Teams use public shortening sites, which puts our links and click
data outside the company.

## 2. Goal and success measures

A secure, company-owned service that turns long links into short ones, sends people to the right page fast, and
lets each client team manage its own links.

| Measure | Target |
|---|---|
| Campaign links created through TrimMe | 90 % within three months of v1 |
| Redirects | Feel instant, also for popular links clicked by thousands of people (see section 6) |
| Client teams onboarded without help from the platform team | All |
| Personal data collected from people who click | None |

## 3. Users

| Persona | Needs |
|---|---|
| TrimMe admin | Creates client accounts |
| Client developer | Gets an API key, tries the API, then integrates the marketing tool |
| Campaign manager | Short, readable links; knows whether a link is used |
| Customer | Clicks a short link and lands on the right page, safely |

## 4. Release plan

| Release | Stories | Why |
|---|---|---|
| v1a Link API | TRIM-11 to TRIM-19 | Create, use, check and remove links; secure and fast |
| v1b Client portal | TRIM-21 to TRIM-25 | Client teams manage their own API keys |
| v2 | TRIM-31, TRIM-32 | Fix links without reprinting; time-limited campaigns |
| v3 | TRIM-41 to TRIM-43 | Large campaigns in one go; links on the client's own domain; keys that expire |

Each release keeps the previous release's behaviour. Acceptance scenarios for each story are written with QA
(`src/test/resources/features/`) before the build.

## 5. User stories

### v1a Link API

- **TRIM-11 Create a short link.** As a client, I want to turn a long link into a short one that fits anywhere.
  Short links should not be guessable from each other.
- **TRIM-12 Choose my own alias.** As a client, I want to pick a readable code such as `summer-sale`. Codes already
  in use, or words the system needs, cannot be taken.
- **TRIM-13 Follow a short link.** As a customer, I want a short link to take me to the right page without logging
  in. Every click is counted.
- **TRIM-14 See link details.** As a client, I want to see my link and how often it was clicked.
- **TRIM-15 Delete a link.** As a client, I want to delete my own wrong link so nobody reaches it again, and its
  code is never reused.
- **TRIM-16 Clear errors, safe links.** As a client developer, I want clear, consistent errors. As the company, we
  accept only normal web links (never links to TrimMe itself) and never expose internal details.
- **TRIM-17 Only known clients.** As the company, I want only client teams with an API key to create and manage
  links, and each team to see only its own links. Following a link stays public.
- **TRIM-18 Secure links.** As a customer, I want short links served securely (HTTPS).
- **TRIM-19 Popular links stay fast.** As a customer, I want popular links to open instantly, and the service to
  keep working if a supporting component is slow or down.

### v1b Client portal

- **TRIM-21** The admin creates client accounts; the client gets a temporary password by email.
- **TRIM-22** Clients sign in and out, and must change the temporary password first.
- **TRIM-23** Clients generate an API key, see it only once, and can copy or download it.
- **TRIM-24** Clients renew a key without breaking their integration, and revoke a leaked key at once.
- **TRIM-25** Clients try the API in a sandbox before going live.

### v2 and v3

- **TRIM-31** Change where a link points, without changing the short link.
- **TRIM-32** Links that stop working when a campaign ends.
- **TRIM-41** Create many links in one request.
- **TRIM-42 Use our own domain.** As a client, I want short links on my own domain (for example
  `go.acme.com/summer`), so that customers trust them. I prove I own the domain; my links then use it, served
  securely. A link opens only on its owner's domain or on TrimMe's own.
- **TRIM-43 Keys that expire.** As a client, I want to choose when a new API key expires (never, 90 days or one
  year) and get reminder emails before it does, so that forgotten keys stop working without surprising us.

## 6. Non-functional requirements

### Volume and growth

| Period | Redirects per day | New links per day | Links in total | Peak redirects per second |
|---|---|---|---|---|
| First 3 months | 100,000 | 2,000 | about 200,000 | 50 (campaign burst) |
| End of year 1 | 1 million | 10,000 | about 3 million | 500 |
| End of year 3 | 10 million | 50,000 | about 50 million | 2,000, from several regions |

People click far more than clients create: expect 50 to 100 redirects for every new link. Links are kept until
someone deletes them.

### Quality targets

- **Speed:** 95 % of redirects in under 50 ms; popular links in under 10 ms. 95 % of creates in under 100 ms.
- **Availability:** 99.9 %. Redirects keep working when a supporting component fails.
- **Security:** HTTPS only; secrets never stored in plain text.
- **Privacy:** nothing about the people who click is stored, only counts.
- **Monitoring:** we can see health, speed, errors and usage on a dashboard, with alerts.
- **Data:** nothing is lost when the service restarts.
- **Quality:** automated tests for every story; the team's code-quality checks pass.

## 7. Out of scope

Self sign-up, listing or searching links, statistics beyond a click count, billing, QR codes.
Later: scanning targets for malware or phishing, and removal of harmful links by TrimMe staff.

## 8. Definition of done

- The story's acceptance scenarios pass, and earlier releases' scenarios still pass.
- Code reviewed; README updated; QA sign-off; release approved by the product owner.
