# Observability

Prometheus collects the app's metrics from `/actuator/prometheus`; Grafana shows the **URL Shortener** dashboard
and evaluates the alerts.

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
docker compose up -d --build    # builds the app image, starts Caddy, app, PostgreSQL, Redis, Mailpit, Prometheus, Grafana
docker compose ps               # all seven should be "Up"
docker compose logs -f app      # follow the app's logs (Ctrl+C stops following)
docker compose down             # stop and remove the containers
```

- App: https://trimme.test (health: `/actuator/health`; host name set up in the main README)
- Prometheus: https://prometheus.trimme.test/targets (`url-shortener` should be **UP**)
- Grafana: https://grafana.trimme.test → Dashboards → URL Shortener (direct link: https://grafana.trimme.test/d/url-shortener/url-shortener)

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

- A panel stays empty until its metric has been recorded at least once (create a link, follow it). Metric names
  must not end in `_created`: the Prometheus client drops that suffix (fixed in v1.1.1, guarded by `PrometheusMetricsIT`).
- The 24-hour API panels also count the first call of a new series, which plain `increase()` would miss.
- Grafana reloads the dashboard file automatically about every 10 seconds; editing it in the Grafana UI is disabled.
- Alert notifications (email, Slack, PagerDuty) are configured per environment, not here.
- This folder is human-owned. In an orchestrator run an agent may change `grafana/dashboards/` only with a human's
  approval (policy SEC-003); everything else here is read-only for agents.
