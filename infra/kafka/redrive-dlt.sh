#!/usr/bin/env bash
# Re-drives a dead-letter topic to its original topic (see infra/README.md):
#   infra/kafka/redrive-dlt.sh flowpay.kyc.application.DLT --dry-run
#   infra/kafka/redrive-dlt.sh flowpay.kyc.application.DLT
# Runs RedriveDlt.java in the topic-init container, on the compose network. Fix the cause first:
# a record that fails again goes back to the DLT.
set -euo pipefail

if [[ $# -lt 1 ]]; then
  echo "Usage: $0 <topic>.DLT [--dry-run]" >&2
  exit 2
fi

compose_file="$(cd "$(dirname "$0")/.." && pwd)/compose.yaml"
exec docker compose -f "$compose_file" run --rm --no-deps --entrypoint java topic-init \
  -cp '/kafka/libs/*' /init/RedriveDlt.java "$@"
