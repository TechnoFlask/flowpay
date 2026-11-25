#!/bin/sh
# Creates or upgrades Temporal's tables in the temporal and temporal_visibility databases, which
# infra/postgres/init creates and the temporal role owns. Safe to re-run: setup-schema only adds
# the version table, and update-schema applies the versions not yet applied.
# POSIX sh: the admin-tools image has no bash.
set -eu

schema_dir=/etc/temporal/schema/postgresql/v12

setup() {
  database=$1 schema=$2
  echo "Temporal schema: $database"
  temporal-sql-tool --plugin postgres12 --database "$database" setup-schema --version 0.0
  temporal-sql-tool --plugin postgres12 --database "$database" \
    update-schema --schema-dir "$schema_dir/$schema/versioned"
}

setup temporal temporal
setup temporal_visibility visibility
