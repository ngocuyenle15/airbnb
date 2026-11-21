#!/bin/sh
# Creates one database AND one owner user per service (review S1: all services shared one owner account).
# Runs once, on the first start of an empty postgres volume.
set -eu
for name in activity booking listing payment rating user wishlist keycloak; do
  psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" <<SQL
CREATE USER ${name}_svc WITH PASSWORD '${LOCAL_DB_PASSWORD}';
CREATE DATABASE ${name}_db OWNER ${name}_svc;
REVOKE ALL ON DATABASE ${name}_db FROM PUBLIC;
SQL
done
