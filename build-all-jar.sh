#!/usr/bin/env sh

set -eu

SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)

SERVICES="
activity-service
api-gateway
booking-service
discovery-service
listing-service
notification-service
payment-service
rating-service
user-service
wishlist-service
"

for service in $SERVICES; do
  echo "========================================"
  echo "Building $service"
  echo "========================================"
  sh "$SCRIPT_DIR/$service/build-jar.sh"
done

echo "========================================"
echo "All backend services built successfully."
echo "========================================"
