#!/usr/bin/env bash
# Creates one database per service with three roles each.
# Runs once, when the postgres container starts with an empty data volume.
#
#   <svc>_migrator  owns the schema; used only by the migrate-* jobs, never by a running service.
#   <svc>_app       DML only; table-level grants come with each migration.
#   <svc>_debezium  REPLICATION; SELECT on outbox is granted by the migration that creates it.
#
# Every role can connect only to its own service's database.
set -euo pipefail

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres <<'SQL'
-- PUBLIC can connect to every database by default; service roles must not reach these.
REVOKE CONNECT ON DATABASE postgres FROM PUBLIC;
REVOKE CONNECT ON DATABASE template1 FROM PUBLIC;
SQL

create_service_database() {
  local svc=$1 migrator_password=$2 app_password=$3 debezium_password=$4

  psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres \
    -v svc="$svc" \
    -v migrator_password="$migrator_password" \
    -v app_password="$app_password" \
    -v debezium_password="$debezium_password" <<'SQL'
\set migrator :svc _migrator
\set app :svc _app
\set debezium :svc _debezium

CREATE ROLE :"migrator" LOGIN PASSWORD :'migrator_password';
CREATE ROLE :"app" LOGIN PASSWORD :'app_password';
CREATE ROLE :"debezium" LOGIN REPLICATION PASSWORD :'debezium_password';

CREATE DATABASE :"svc";
REVOKE ALL ON DATABASE :"svc" FROM PUBLIC;
GRANT CONNECT ON DATABASE :"svc" TO :"migrator", :"app", :"debezium";
-- CREATE PUBLICATION needs CREATE on the database; the migration that creates the outbox runs it.
GRANT CREATE ON DATABASE :"svc" TO :"migrator";

\connect :"svc"
ALTER SCHEMA public OWNER TO :"migrator";
GRANT USAGE ON SCHEMA public TO :"app", :"debezium";
SQL
}

create_service_database kyc \
  "$KYC_MIGRATOR_PASSWORD" "$KYC_APP_PASSWORD" "$KYC_DEBEZIUM_PASSWORD"
create_service_database wallet \
  "$WALLET_MIGRATOR_PASSWORD" "$WALLET_APP_PASSWORD" "$WALLET_DEBEZIUM_PASSWORD"
create_service_database notification \
  "$NOTIFICATION_MIGRATOR_PASSWORD" "$NOTIFICATION_APP_PASSWORD" "$NOTIFICATION_DEBEZIUM_PASSWORD"
