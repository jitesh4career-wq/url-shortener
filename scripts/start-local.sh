#!/usr/bin/env bash
# Starts TrimMe locally with one command (macOS, Linux, WSL). Stop it with scripts/stop-local.sh.
#
#   1. checks Java and Docker;
#   2. offers to add "127.0.0.1 trimme.test" to /etc/hosts if it is missing (asks for your password once);
#   3. starts PostgreSQL 17 and Redis 8 in Docker, on free ports (5432 and 6379, or the next free ones);
#   4. starts the service in the background and waits until it is healthy;
#   5. prints the portal and Swagger URLs, an API key and the first admin's password.
#
# Log: target/local-run.log. Optional environment variables (generated or chosen when not set):
#   APP_SECURITY_BOOTSTRAP_CLIENT_KEY  API key, must start with tm_test_
#   APP_ADMIN_EMAIL                    first portal admin (default admin@trimme.test)
#   APP_ADMIN_INITIAL_PASSWORD         used only on the very first start, when the admin is created
#   TRIMME_PG_PORT, TRIMME_REDIS_PORT, TRIMME_APP_PORT   host ports (default: 5432, 6379, 8080 or the next free one)
set -euo pipefail
cd "$(dirname "$0")/.."     # the repository root, where pom.xml and mvnw are

PG=trimme-pg
REDIS=trimme-redis
PID_FILE=target/local-run.pid
LOG_FILE=target/local-run.log

say()  { printf '%s\n' "$*"; }
fail() { printf 'Error: %s\n' "$*" >&2; exit 1; }
in_use() { (exec 3<>"/dev/tcp/127.0.0.1/$1") 2>/dev/null; }
free_port() { local p=$1; while in_use "$p"; do p=$((p + 1)); done; echo "$p"; }

# Already running?
if [ -f "$PID_FILE" ] && kill -0 "$(cat "$PID_FILE")" 2>/dev/null; then
  say "TrimMe is already running (PID $(cat "$PID_FILE")). Stop it with scripts/stop-local.sh."
  exit 0
fi

# 1. Tools
command -v java >/dev/null || fail "Java not found: install JDK 21 or newer."
if ! command -v docker >/dev/null && [ -x "$HOME/.docker/bin/docker" ]; then
  export PATH="$HOME/.docker/bin:$PATH"     # Docker Desktop on macOS
fi
command -v docker >/dev/null || fail "Docker not found: install Docker Desktop (or Colima / Docker Engine)."
docker info >/dev/null 2>&1 || fail "Docker is installed but not running: start Docker Desktop (or 'colima start')."

# 2. Domain name
APP_HOST=localhost
if grep -qE '^[[:space:]]*127\.0\.0\.1[[:space:]].*trimme\.test' /etc/hosts 2>/dev/null; then
  APP_HOST=trimme.test
elif [ -t 0 ]; then
  say "The TrimMe domain trimme.test is not in /etc/hosts yet."
  read -r -p "Add '127.0.0.1 trimme.test' now? Needs your computer password once. [Y/n] " answer
  if [ -z "$answer" ] || [[ "$answer" =~ ^[Yy] ]]; then
    echo "127.0.0.1 trimme.test" | sudo tee -a /etc/hosts >/dev/null && APP_HOST=trimme.test && say "Added."
  fi
fi
[ "$APP_HOST" = localhost ] && say "Using http://localhost (add '127.0.0.1 trimme.test' to /etc/hosts to use the domain)."

# 3. Containers
start_container() {   # name, container port, host port, docker run arguments...
  local name=$1 cport=$2 hport=$3; shift 3
  if docker ps --format '{{.Names}}' | grep -qx "$name"; then
    docker port "$name" "$cport" | head -1 | sed 's/.*://'      # running: report its host port
    return
  fi
  if docker ps -a --format '{{.Names}}' | grep -qx "$name"; then
    if docker start "$name" >/dev/null 2>&1; then
      docker port "$name" "$cport" | head -1 | sed 's/.*://'
      return
    fi
    docker rm -f "$name" >/dev/null      # left over from a failed start: create it again
  fi
  docker run -d --name "$name" -p "$hport:$cport" "$@" >/dev/null || fail "could not start $name"
  echo "$hport"
}

PG_PORT=$(start_container "$PG" 5432 "${TRIMME_PG_PORT:-$(free_port 5432)}" \
  -e POSTGRES_DB=urlshortener -e POSTGRES_USER=urlshortener -e POSTGRES_PASSWORD=dev \
  -v trimme-pg-data:/var/lib/postgresql/data postgres:17)
REDIS_PORT=$(start_container "$REDIS" 6379 "${TRIMME_REDIS_PORT:-$(free_port 6379)}" redis:8)
say "PostgreSQL on port $PG_PORT, Redis on port $REDIS_PORT."

printf "Waiting for PostgreSQL"
for _ in $(seq 1 60); do
  docker exec "$PG" pg_isready -q -U urlshortener -d urlshortener 2>/dev/null && break
  printf "."; sleep 1
done
docker exec "$PG" pg_isready -q -U urlshortener -d urlshortener 2>/dev/null || fail "PostgreSQL did not start: docker logs $PG"
say " ready."

# 4. Service
APP_PORT=${TRIMME_APP_PORT:-$(free_port 8080)}
export SERVER_PORT=$APP_PORT
export POSTGRES_PASSWORD=dev
export SPRING_DATASOURCE_URL="jdbc:postgresql://localhost:$PG_PORT/urlshortener"
export SPRING_DATA_REDIS_PORT=$REDIS_PORT
export APP_ENVIRONMENT=sandbox
export APP_BASE_URL="${APP_BASE_URL:-http://$APP_HOST:$APP_PORT}"
export APP_SECURITY_BOOTSTRAP_CLIENT_KEY="${APP_SECURITY_BOOTSTRAP_CLIENT_KEY:-tm_test_$(openssl rand -hex 16)}"
export APP_ADMIN_EMAIL="${APP_ADMIN_EMAIL:-admin@trimme.test}"
export APP_ADMIN_INITIAL_PASSWORD="${APP_ADMIN_INITIAL_PASSWORD:-Init-$(openssl rand -hex 6)}"

mkdir -p target
say "Starting the service on port $APP_PORT (log: $LOG_FILE) ..."
nohup ./mvnw -q spring-boot:run > "$LOG_FILE" 2>&1 &
echo $! > "$PID_FILE"

for _ in $(seq 1 180); do
  curl -fs "http://localhost:$APP_PORT/actuator/health" >/dev/null 2>&1 && break
  kill -0 "$(cat "$PID_FILE")" 2>/dev/null || { tail -20 "$LOG_FILE" >&2; rm -f "$PID_FILE"; fail "the service stopped; see $LOG_FILE"; }
  sleep 1
done
curl -fs "http://localhost:$APP_PORT/actuator/health" >/dev/null || fail "the service did not become healthy in 3 minutes; see $LOG_FILE"

# 5. Summary
cat <<INFO

  TrimMe is running.

  Portal:       $APP_BASE_URL/admin/login
  API sandbox:  $APP_BASE_URL/swagger-ui.html
  API key:      $APP_SECURITY_BOOTSTRAP_CLIENT_KEY
  Admin:        $APP_ADMIN_EMAIL / $APP_ADMIN_INITIAL_PASSWORD
                (this password works only on the very first start; afterwards use the one you chose)

  Log:          tail -f $LOG_FILE
  Stop:         scripts/stop-local.sh

INFO
