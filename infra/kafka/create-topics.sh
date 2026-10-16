#!/usr/bin/env bash
# Creates every topic listed in topics.txt. Idempotent, so it is safe on every `compose up`.
set -euo pipefail

while read -r topic; do
  [[ -z "$topic" || "$topic" == \#* ]] && continue
  /kafka/bin/kafka-topics.sh --bootstrap-server "$BOOTSTRAP_SERVERS" \
    --create --if-not-exists \
    --topic "$topic" \
    --partitions "$TOPIC_PARTITIONS" \
    --replication-factor "$TOPIC_REPLICATION_FACTOR"
done < /init/topics.txt
