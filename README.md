# TrimMe — URL Shortener

A Spring Boot 4.2 / Java 21 service that shortens URLs, redirects, and counts clicks.

This repository is the **product**. Its code is written by the agentic
[SDLC orchestrator](../sdlc-orchestrator) (separate repository): the orchestrator creates a git worktree of this
repo on a branch `run/<runId>`, runs its agents (analyst, architect, tester, coder, reviewer, tech writer),
checks every change with policy rules and this repo's build, and tags a successful run `release/<runId>`.

## Requirements and design
- Requirements: the product owner's epic with user stories per release, [`docs/EPIC.md`](docs/EPIC.md)
  (v1a link API with API keys, HTTPS and Redis cache; v1b client portal with Swagger sandbox; v2 update and expiry;
  v3 bulk).
- Product design agreed before the build: [`docs/PRODUCT_DESIGN.md`](docs/PRODUCT_DESIGN.md).
- The agents write their own spec and design for each run: `docs/spec.md`, `docs/design.md`.

## What humans own here
- `src/test/resources/features/**` and `src/test/java/**/acceptance/**`: the acceptance contract (Cucumber scenarios
  and their steps). Agents may not change it (policy CC-004).
- `pom.xml` and database migrations: changes need human approval (SEC-003).
- `docs/EPIC.md` and `docs/PRODUCT_DESIGN.md`: requirements and product design written by humans.
- `Dockerfile`, `docker-compose.yml`, `.env.example`, `caddy/` and `observability/`: the container image and the
  local stack (HTTPS proxy, PostgreSQL, Redis, Mailpit, Prometheus, Grafana).

## Build and test
Needs JDK 21+ and **Docker Desktop running** (tests use throwaway PostgreSQL and Redis containers).

```bash
./mvnw verify                                             # unit + integration tests, coverage, Checkstyle, SpotBugs
./mvnw verify -Pacceptance -Dacceptance.groups=greenfield # Cucumber acceptance scenarios (fail until the product is built)
```

| Tests | Where | Report |
|---|---|---|
| Unit (`*Test.java`), integration (`*IT.java`) | `src/test/java` | `target/surefire-reports`, `target/failsafe-reports`, coverage `target/site/jacoco/index.html` |
| Acceptance (Cucumber, human-owned) | `src/test/resources/features/<release>/TRIM-nn-*.feature`, steps in `src/test/java/**/acceptance` | `target/cucumber-reports/acceptance.html` |

Tags pick a release: `greenfield` (v1a), `adminui` (v1b), `brownfield` (v2), for example
`-Dacceptance.groups=greenfield,adminui`.

## Run locally (Docker)

**One-time setup**

1. Secrets: copy `.env.example` to `.env` and set the passwords.
   ```bash
   cp .env.example .env
   ```
2. Host name: short links use `trimme.test` (`.test` is reserved for local use, so it never clashes with a real
   website).
   ```bash
   echo "127.0.0.1 trimme.test" | sudo tee -a /etc/hosts
   ```
3. Start the stack, then trust Caddy's local certificate so the browser shows `https://trimme.test` as secure.
   ```bash
   docker compose up -d --build
   ```
   ```bash
   sudo security add-trusted-cert -d -r trustRoot -k /Library/Keychains/System.keychain data/caddy/data/caddy/pki/authorities/local/root.crt
   ```

**Every day**: `docker compose up -d --build` to start, `docker compose down` to stop.

| What | Where |
|---|---|
| Short links and API | `https://trimme.test/<code>`, `https://trimme.test/api/v1/urls` |
| Client portal | `https://trimme.test/admin` (first admin from `.env`) |
| Swagger sandbox | `https://trimme.test/swagger-ui.html` |
| Emails (temporary passwords) | `http://trimme.test:8025` (Mailpit) |
| Prometheus, Grafana | `http://trimme.test:9090`, `http://trimme.test:3000` |
| PostgreSQL, Redis | `trimme.test:5432`, `trimme.test:6379` |

Locally the app runs in its **sandbox** configuration (`APP_ENVIRONMENT=sandbox`: `tm_test_` keys, Swagger on).
Production runs the same image with `APP_ENVIRONMENT=prod` (`tm_live_` keys, Swagger off).

**Data** lives in `data/` (git-ignored): `postgres`, `redis`, `prometheus`, `grafana`, `caddy`, `mailpit`. It
survives `docker compose down`, restarts and reboots; delete a folder to reset that service.

## Observability
Metrics at `/actuator/prometheus` (inside Docker only); Prometheus and Grafana with a dashboard and alerts: see
[`observability/README.md`](observability/README.md).

## Branches
- `main`: released versions.
- `feature/urlshortner`: integration branch; orchestrator run branches (`run/<runId>`) are merged here.
