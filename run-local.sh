#!/usr/bin/env sh

set -eu

SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
START_DELAY_SECONDS=${START_DELAY_SECONDS:-5}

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

# Export variables from the root .env file when it exists.
if [ -f "$SCRIPT_DIR/.env" ]; then
  set -a
  . "$SCRIPT_DIR/.env"
  set +a
fi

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
  sleep "$START_DELAY_SECONDS"

  if ! kill -0 "$service_pid" 2>/dev/null; then
    echo "Error: $service stopped during startup. Check $log_file." >&2
    rm -f "$pid_file"
    exit 1
  fi

  echo "$service started with PID $service_pid."
done

echo "========================================"
echo "All backend services started locally."
echo "========================================"
