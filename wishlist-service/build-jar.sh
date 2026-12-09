#!/usr/bin/env sh
# Builds this service's JAR. Tests run by default (they use the in-memory "test" profile and never
# reach real databases). Set SKIP_TESTS=1 only for a local emergency build.
set -eu

SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
cd "$SCRIPT_DIR"

if [ "${SKIP_TESTS:-0}" = "1" ]; then
  echo "WARNING: SKIP_TESTS=1 - building without running tests" >&2
  MAVEN_ARGS="clean package -DskipTests"
else
  MAVEN_ARGS="clean package"
fi

if [ -f "./mvnw" ]; then
  # shellcheck disable=SC2086
  sh ./mvnw -B $MAVEN_ARGS
elif command -v mvn >/dev/null 2>&1; then
  # shellcheck disable=SC2086
  mvn -B $MAVEN_ARGS
else
  echo "Error: Maven Wrapper and Maven are not available." >&2
  exit 1
fi
