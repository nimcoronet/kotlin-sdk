#!/usr/bin/env bash
# Runs the SDK integration tests against a fresh Coronet (with
# --anonymousAuth=users) and the reference PocketBase server on free ports
# in 8600-8649, using temporary data directories.
#
# Environment overrides:
#   CORONET_BIN           Coronet binary (default ../nimbase/tmp/coronet-dev)
#   PB_BIN                reference PocketBase binary (default ../nimbase/tmp/pocketbase-ref)
#   JAVA_HOME             JDK used by Gradle (default ../nimbase/tmp/tools/jdk-*)
#   CORONET_ADMIN_EMAIL   superuser email (default admin@example.com)
#   CORONET_ADMIN_PASSWORD superuser password (default 1234567890)

set -u

cd "$(dirname "$0")/.." || exit 1
ROOT="$(pwd)"

CORONET_BIN="${CORONET_BIN:-$ROOT/../nimbase/tmp/coronet-dev}"
PB_BIN="${PB_BIN:-$ROOT/../nimbase/tmp/pocketbase-ref}"
ADMIN_EMAIL="${CORONET_ADMIN_EMAIL:-admin@example.com}"
ADMIN_PASSWORD="${CORONET_ADMIN_PASSWORD:-1234567890}"

if [ -z "${JAVA_HOME:-}" ]; then
  if [ -d "$ROOT/../nimbase/tmp/tools/jdk-21.0.13.1+2" ]; then
    JAVA_HOME="$ROOT/../nimbase/tmp/tools/jdk-21.0.13.1+2"
  else
    for d in "$ROOT"/../nimbase/tmp/tools/jdk-*; do
      if [ -d "$d" ]; then
        JAVA_HOME="$d"
        break
      fi
    done
  fi
fi
if [ -n "${JAVA_HOME:-}" ]; then
  export JAVA_HOME
  PATH="$JAVA_HOME/bin:$PATH"
  export PATH
fi

if [ ! -x "$CORONET_BIN" ]; then
  echo "integration: Coronet binary missing or not executable: $CORONET_BIN (set CORONET_BIN)" >&2
  exit 1
fi
if [ ! -x "$PB_BIN" ]; then
  echo "integration: PocketBase binary missing or not executable: $PB_BIN (set PB_BIN)" >&2
  exit 1
fi

read -r CORONET_PORT PB_PORT < <(python3 - <<'PY'
import socket
ports = []
for p in range(8600, 8650):
    s = socket.socket()
    try:
        s.bind(("127.0.0.1", p))
        ports.append(p)
    except OSError:
        pass
    finally:
        s.close()
    if len(ports) == 2:
        break
print(ports[0] if len(ports) > 0 else "", ports[1] if len(ports) > 1 else "")
PY
)
if [ -z "$CORONET_PORT" ] || [ -z "$PB_PORT" ]; then
  echo "integration: could not find two free ports in 8600-8649" >&2
  exit 1
fi

TMP_DIR="$(mktemp -d "${TMPDIR:-/tmp}/coronet-kotlin-it.XXXXXX")" || exit 1
CO_DIR="$TMP_DIR/coronet-data"
PB_DIR="$TMP_DIR/pocketbase-data"
PB_MIG="$TMP_DIR/pocketbase-migrations"
CO_LOG="$TMP_DIR/coronet.log"
PB_LOG="$TMP_DIR/pocketbase.log"
mkdir -p "$CO_DIR" "$PB_DIR" "$PB_MIG"

CORONET_PID=""
PB_PID=""

stop_servers() {
  local pids=()
  [ -n "${CORONET_PID:-}" ] && pids+=("$CORONET_PID")
  [ -n "${PB_PID:-}" ] && pids+=("$PB_PID")
  for pid in "${pids[@]}"; do
    kill "$pid" 2>/dev/null || true
  done
  local deadline=$((SECONDS + 3))
  for pid in "${pids[@]}"; do
    while kill -0 "$pid" 2>/dev/null && [ "$SECONDS" -lt "$deadline" ]; do
      sleep 0.05
    done
    if kill -0 "$pid" 2>/dev/null; then
      kill -9 "$pid" 2>/dev/null || true
    fi
    wait "$pid" 2>/dev/null || true
  done
  CORONET_PID=""
  PB_PID=""
}

cleanup() {
  stop_servers
  rm -rf "$TMP_DIR"
}
trap 'cleanup' EXIT INT TERM

echo "Creating superusers ..."
"$CORONET_BIN" superuser upsert "$ADMIN_EMAIL" "$ADMIN_PASSWORD" --dir="$CO_DIR" >/dev/null || exit 1
"$PB_BIN" superuser upsert "$ADMIN_EMAIL" "$ADMIN_PASSWORD" --dir "$PB_DIR" >/dev/null || exit 1

echo "Starting reference PocketBase on 127.0.0.1:$PB_PORT ..."
"$PB_BIN" serve --http "127.0.0.1:$PB_PORT" --dir "$PB_DIR" --migrationsDir "$PB_MIG" >"$PB_LOG" 2>&1 &
PB_PID=$!

echo "Starting Coronet on 127.0.0.1:$CORONET_PORT ..."
"$CORONET_BIN" serve --http="127.0.0.1:$CORONET_PORT" --dir="$CO_DIR" --anonymousAuth=users >"$CO_LOG" 2>&1 &
CORONET_PID=$!

wait_health() {
  local name="$1" port="$2" pid="$3" log="$4"
  local deadline=$((SECONDS + 30))
  while [ "$SECONDS" -lt "$deadline" ]; do
    if ! kill -0 "$pid" 2>/dev/null; then
      echo "integration: $name exited before becoming healthy" >&2
      tail -20 "$log" >&2
      return 1
    fi
    if curl -fsS "http://127.0.0.1:$port/api/health" >/dev/null 2>&1; then
      return 0
    fi
    sleep 0.1
  done
  echo "integration: $name did not become healthy within 30s" >&2
  tail -20 "$log" >&2
  return 1
}

if ! wait_health "reference PocketBase" "$PB_PORT" "$PB_PID" "$PB_LOG"; then
  exit 1
fi
if ! wait_health "Coronet" "$CORONET_PORT" "$CORONET_PID" "$CO_LOG"; then
  exit 1
fi

echo "Running integration tests against PocketBase ($PB_PORT) and Coronet ($CORONET_PORT) ..."
CORONET_URL="http://127.0.0.1:$CORONET_PORT" \
POCKETBASE_URL="http://127.0.0.1:$PB_PORT" \
CORONET_ADMIN_EMAIL="$ADMIN_EMAIL" \
CORONET_ADMIN_PASSWORD="$ADMIN_PASSWORD" \
  ./gradlew test --tests '*RecordsAuthIntegrationTest*' --rerun-tasks --console=plain
RC=$?

if [ "$RC" -ne 0 ]; then
  echo "--- Coronet log ---" >&2
  tail -40 "$CO_LOG" >&2 || true
  echo "--- PocketBase log ---" >&2
  tail -40 "$PB_LOG" >&2 || true
fi

exit "$RC"
