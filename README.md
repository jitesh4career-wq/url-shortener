# URL Shortener

A Spring Boot 4.2 / Java 21 service that shortens URLs, redirects, and counts clicks.

This repository is the **product**. Its code is written by the agentic
[SDLC orchestrator](../URLShortner) (separate repository): the orchestrator creates a git worktree of this
repo on a branch `run/<runId>`, runs its agents (analyst, architect, tester, coder, reviewer, tech writer),
checks every change with policy rules and this repo's build, and tags a successful run `release/<runId>`.

## What humans own here
- `src/test/java/**/acceptance/**`: the acceptance contract. Agents may not change it (policy CC-004).
- `pom.xml` and database migrations: changes need human approval (SEC-003).

## Build and run
```bash
./mvnw verify                                             # compile, unit tests, Checkstyle, SpotBugs
./mvnw verify -Pacceptance -Dacceptance.groups=greenfield # acceptance contract (fails until the product is built)
./mvnw spring-boot:run                                    # http://localhost:8080
```

## Branches
- `main`: released versions.
- `feature/urlshortner`: integration branch; orchestrator run branches (`run/<runId>`) are merged here.
