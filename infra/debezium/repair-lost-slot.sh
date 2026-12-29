#!/usr/bin/env bash
# Repairs a connector whose replication slot Postgres has invalidated (see infra/README.md):
#   infra/debezium/repair-lost-slot.sh wallet
# Drops the dead slot and restarts the connector, which then takes a new snapshot: every event still
# in the outbox is published again, and consumers skip the ones they already have. Refuses a slot
# that isn't lost, because dropping a working one is what loses its place.
set -euo pipefail

if [[ $# -ne 1 || ! -f "$(dirname "$0")/$1.json" ]]; then
  echo "Usage: $0 kyc|wallet|payment" >&2
  exit 2
fi

slot="$1_outbox_slot"
connector="http://localhost:8083/connectors/$1-outbox"
compose=(docker compose -f "$(cd "$(dirname "$0")/.." && pwd)/compose.yaml")

sql() { "${compose[@]}" exec -T postgres psql -U postgres -v ON_ERROR_STOP=1 -tAc "$1"; }
connect() { "${compose[@]}" exec -T kafka-connect curl -fsS -X PUT "$connector/$1"; }

status="$(sql "SELECT wal_status FROM pg_replication_slots WHERE slot_name = '$slot'")"
if [[ "$status" != "lost" ]]; then
  echo "$slot is not lost (wal_status: ${status:-no such slot}); nothing changed" >&2
  exit 1
fi

connect stop
# However it ends, the connector runs again.
trap 'connect resume' EXIT

# The connector may hold the slot for a few seconds after it is told to stop.
for _ in $(seq 30); do
  dropped="$(sql "SELECT count(pg_drop_replication_slot(slot_name)) FROM pg_replication_slots
                  WHERE slot_name = '$slot' AND wal_status = 'lost' AND NOT active")"
  if [[ "$dropped" == "1" ]]; then
    echo "Dropped $slot; $1-outbox now publishes its outbox again"
    exit 0
  fi
  sleep 1
done
echo "$slot is still in use after 30 s; nothing dropped" >&2
exit 1
