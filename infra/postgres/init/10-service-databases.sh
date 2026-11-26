#!/usr/bin/env bash
# Creates one database per service with its roles, and Temporal's two databases.
# Runs once, when the postgres container starts with an empty data volume.
#
#   <svc>_migrator  owns the schema; used only by the migrate-* jobs, never by a running service.
#   <svc>_app       DML only; table-level grants come with each migration.
#   <svc>_debezium  REPLICATION; SELECT on outbox is granted by the migration that creates it. Only
#                   for services with an outbox: payment-service and reporting-service have none.
#
# Every role can connect only to its own service's database.
set -euo pipefail

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres <<'SQL'
-- PUBLIC can connect to every database by default; service roles must not reach these.
REVOKE CONNECT ON DATABASE postgres FROM PUBLIC;
REVOKE CONNECT ON DATABASE template1 FROM PUBLIC;
SQL

# create_service_database <svc> <migrator password> <app password> [<debezium password>]
create_service_database() {
  local svc=$1 migrator_password=$2 app_password=$3 debezium_password=${4:-}

  psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres \
    -v svc="$svc" \
    -v migrator_password="$migrator_password" \
    -v app_password="$app_password" <<'SQL'
\set migrator :svc _migrator
\set app :svc _app

CREATE ROLE :"migrator" LOGIN PASSWORD :'migrator_password';
CREATE ROLE :"app" LOGIN PASSWORD :'app_password';

CREATE DATABASE :"svc";
REVOKE ALL ON DATABASE :"svc" FROM PUBLIC;
GRANT CONNECT ON DATABASE :"svc" TO :"migrator", :"app";
-- CREATE PUBLICATION needs CREATE on the database; the migration that creates the outbox runs it.
GRANT CREATE ON DATABASE :"svc" TO :"migrator";

\connect :"svc"
ALTER SCHEMA public OWNER TO :"migrator";
GRANT USAGE ON SCHEMA public TO :"app";
SQL

  if [[ -n "$debezium_password" ]]; then
    psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$svc" \
      -v svc="$svc" \
      -v debezium_password="$debezium_password" <<'SQL'
\set debezium :svc _debezium

CREATE ROLE :"debezium" LOGIN REPLICATION PASSWORD :'debezium_password';
GRANT CONNECT ON DATABASE :"svc" TO :"debezium";
GRANT USAGE ON SCHEMA public TO :"debezium";
SQL
  fi
}

create_service_database kyc \
  "$KYC_MIGRATOR_PASSWORD" "$KYC_APP_PASSWORD" "$KYC_DEBEZIUM_PASSWORD"
create_service_database wallet \
  "$WALLET_MIGRATOR_PASSWORD" "$WALLET_APP_PASSWORD" "$WALLET_DEBEZIUM_PASSWORD"
create_service_database notification \
  "$NOTIFICATION_MIGRATOR_PASSWORD" "$NOTIFICATION_APP_PASSWORD" "$NOTIFICATION_DEBEZIUM_PASSWORD"
# No outbox (nothing consumes payment-service's facts yet), so no Debezium role.
create_service_database payment \
  "$PAYMENT_MIGRATOR_PASSWORD" "$PAYMENT_APP_PASSWORD"
# Reads events, publishes none: no outbox, so no Debezium role.
create_service_database reporting \
  "$REPORTING_MIGRATOR_PASSWORD" "$REPORTING_APP_PASSWORD"

# Temporal's persistence (ADR-0013): its own role owning its two databases. The temporal-schema job
# creates the tables with Temporal's schema tool; the server then connects as the same role.
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres \
  -v temporal_password="$TEMPORAL_DB_PASSWORD" <<'SQL'
CREATE ROLE temporal LOGIN PASSWORD :'temporal_password';

CREATE DATABASE temporal OWNER temporal;
CREATE DATABASE temporal_visibility OWNER temporal;
REVOKE ALL ON DATABASE temporal FROM PUBLIC;
REVOKE ALL ON DATABASE temporal_visibility FROM PUBLIC;
GRANT CONNECT ON DATABASE temporal, temporal_visibility TO temporal;

-- PG 15+: public is owned by pg_database_owner, i.e. temporal, in both databases.
SQL
