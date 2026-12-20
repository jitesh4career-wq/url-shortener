# Observability

Prometheus collects the app's metrics from `/actuator/prometheus`; Grafana shows the **URL Shortener** dashboard
and evaluates the alerts. Design: [`docs/PRODUCT_DESIGN.md` section 14](../docs/PRODUCT_DESIGN.md#14-observability).

## Contents

| File | Purpose |
|---|---|
| `prometheus/prometheus.yml` | Scrape config for Docker Compose (app at `app:8080`) |
| `prometheus/prometheus-local.yml` | Scrape config when Prometheus runs on the host (app at `localhost:8080`) |
| `grafana/provisioning/datasources/prometheus.yml` | Prometheus data source (uid `prometheus`) |
| `grafana/provisioning/dashboards/dashboards.yml` | Loads the dashboards folder |
| `grafana/provisioning/alerting/alerts.yml` | Alert rules: redirect p95 > 50 ms, 5xx > 1 %, instance down, collisions rising, Redis cache errors |
| `grafana/dashboards/url-shortener.json` | The dashboard |

## Run with Docker (everything in containers)

```bash
docker compose up -d --build    # builds the app image, starts app + PostgreSQL + Prometheus + Grafana
docker compose ps               # all four should be "Up"
docker compose logs -f app      # follow the app's logs (Ctrl+C stops following)
docker compose down             # stop and remove the containers
```

- App: https://trimme.test (health: `/actuator/health`; host name set up in the main README)
- Prometheus: http://trimme.test:9090/targets (`url-shortener` should be **UP**)
- Grafana: http://trimme.test:3000 → Dashboards → URL Shortener

After a code change, run `docker compose up -d --build` again to rebuild the app image.

## Run without Docker (Homebrew; the app runs with `./mvnw spring-boot:run`)

```bash
brew install prometheus grafana
prometheus --config.file=observability/prometheus/prometheus-local.yml
```

```bash
PROMETHEUS_URL=http://localhost:9090 \
DASHBOARDS_DIR="$PWD/observability/grafana/dashboards" \
GF_PATHS_PROVISIONING="$PWD/observability/grafana/provisioning" \
grafana server --homepath "$(brew --prefix grafana)/share/grafana"
```

## Notes

- Panels for `urls_*` metrics stay empty until the application code records them (names in the design doc).
- Alert notifications (email, Slack, PagerDuty) are configured per environment, not here.
- This folder is human-owned: agents in an orchestrator run cannot write here.
