#!/usr/bin/env bash
# Stops TrimMe started with scripts/start-local.sh (macOS, Linux, WSL).
#
#   scripts/stop-local.sh           stop the service and the containers (data kept)
#   scripts/stop-local.sh --purge   also delete the containers and the database volume (asks first)
set -uo pipefail
cd "$(dirname "$0")/.."

PID_FILE=target/local-run.pid
if ! command -v docker >/dev/null && [ -x "$HOME/.docker/bin/docker" ]; then
  export PATH="$HOME/.docker/bin:$PATH"
fi

kill_tree() {   # stops a process and all its children (Maven starts the service as a child process)
  local pid=$1 child
  for child in $(pgrep -P "$pid" 2>/dev/null); do kill_tree "$child"; done
  kill "$pid" 2>/dev/null
}

if [ -f "$PID_FILE" ] && kill -0 "$(cat "$PID_FILE")" 2>/dev/null; then
  pid=$(cat "$PID_FILE")
  kill_tree "$pid"
  for _ in $(seq 1 20); do kill -0 "$pid" 2>/dev/null || break; sleep 1; done
  echo "Service stopped."
else
  echo "Service is not running."
fi
rm -f "$PID_FILE"

if command -v docker >/dev/null && docker info >/dev/null 2>&1; then
  docker stop trimme-pg trimme-redis >/dev/null 2>&1 && echo "Containers stopped (data kept)."
  if [ "${1:-}" = "--purge" ]; then
    read -r -p "Delete the containers and ALL local TrimMe data (volume trimme-pg-data)? This cannot be undone. [y/N] " answer
    if [[ "$answer" =~ ^[Yy] ]]; then
      docker rm -f trimme-pg trimme-redis >/dev/null 2>&1
      docker volume rm trimme-pg-data >/dev/null 2>&1
      echo "Containers and data deleted."
    fi
  fi
fi
