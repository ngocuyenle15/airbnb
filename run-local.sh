#!/usr/bin/env sh

set -eu

SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
# Max seconds to wait for each service to answer HTTP on its port (replaces a fixed sleep).
STARTUP_TIMEOUT_SECONDS=${STARTUP_TIMEOUT_SECONDS:-120}

SERVICES="
discovery-service
listing-service
user-service
wishlist-service
notification-service
rating-service
booking-service
payment-service
activity-service
api-gateway
"

service_port() {
  case "$1" in
    discovery-service) echo 8761 ;;
    listing-service) echo 8081 ;;
    user-service) echo 8082 ;;
    wishlist-service) echo 8083 ;;
    notification-service) echo 8084 ;;
    rating-service) echo 8085 ;;
    booking-service) echo 8086 ;;
    payment-service) echo 8087 ;;
    activity-service) echo 8089 ;;
    api-gateway) echo 8888 ;;
    *) return 1 ;;
  esac
}

# Ready = the port answers any HTTP status (401/404 included). Fails if the process dies.
wait_until_ready() {
  service=$1
  pid=$2
  port=$(service_port "$service")
  waited=0
  while [ "$waited" -lt "$STARTUP_TIMEOUT_SECONDS" ]; do
    if ! kill -0 "$pid" 2>/dev/null; then
      return 1
    fi
    code=$(curl -s -o /dev/null -w '%{http_code}' "http://localhost:$port/" 2>/dev/null || true)
    if [ -n "$code" ] && [ "$code" != "000" ]; then
      return 0
    fi
    sleep 2
    waited=$((waited + 2))
  done
  return 2
}

find_service_jar() {
  service=$1

  for candidate in "$SCRIPT_DIR/$service/target/$service-"*.jar; do
    [ -f "$candidate" ] || continue

    case "$candidate" in
      *.original|*-sources.jar|*-javadoc.jar)
        continue
        ;;
    esac

    printf '%s\n' "$candidate"
    return 0
  done

  return 1
}

if ! command -v curl >/dev/null 2>&1; then
  echo "Error: curl is required to check service readiness." >&2
  exit 1
fi

if ! command -v java >/dev/null 2>&1; then
  echo "Error: Java is not available in PATH." >&2
  exit 1
fi

# Check all build outputs before starting any service.
for service in $SERVICES; do
  if ! find_service_jar "$service" >/dev/null; then
    echo "Error: JAR not found for $service. Run sh build-all-jar.sh first." >&2
    exit 1
  fi
done

# Secrets have no defaults in application.yaml any more: the root .env is required.
if [ ! -f "$SCRIPT_DIR/.env" ]; then
  echo "Error: $SCRIPT_DIR/.env not found. Copy .env.example to .env and fill it in." >&2
  exit 1
fi
set -a
. "$SCRIPT_DIR/.env"
set +a

for service in $SERVICES; do
  service_dir="$SCRIPT_DIR/$service"
  jar_file=$(find_service_jar "$service")
  log_file="$service_dir/target/run-local.log"
  pid_file="$service_dir/target/run-local.pid"

  if [ -f "$pid_file" ]; then
    previous_pid=$(cat "$pid_file")
    if kill -0 "$previous_pid" 2>/dev/null; then
      echo "$service is already running with PID $previous_pid."
      continue
    fi
  fi

  echo "========================================"
  echo "Starting $service"
  echo "JAR: $jar_file"
  echo "Log: $log_file"
  echo "========================================"

  (
    cd "$service_dir"
    nohup java -jar "$jar_file" >"$log_file" 2>&1 &
    printf '%s\n' "$!" >"$pid_file"
  )

  service_pid=$(cat "$pid_file")
  status=0
  wait_until_ready "$service" "$service_pid" || status=$?
  if [ "$status" -eq 1 ]; then
    echo "Error: $service stopped during startup. Check $log_file." >&2
    rm -f "$pid_file"
    exit 1
  fi
  if [ "$status" -eq 2 ]; then
    echo "Error: $service did not answer on port $(service_port "$service") within ${STARTUP_TIMEOUT_SECONDS}s. Check $log_file." >&2
    exit 1
  fi

  echo "$service started with PID $service_pid."
done

echo "========================================"
echo "All backend services started locally."
echo "========================================"
