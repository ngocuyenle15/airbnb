#!/usr/bin/env sh

set -eu

SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
cd "$SCRIPT_DIR"

if [ -f "./mvnw" ]; then
  sh ./mvnw clean package -DskipTests
elif command -v mvn >/dev/null 2>&1; then
  mvn clean package -DskipTests
else
  echo "Error: Maven Wrapper and Maven are not available." >&2
  exit 1
fi
