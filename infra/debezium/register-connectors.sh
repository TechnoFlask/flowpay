#!/usr/bin/env bash
# Registers one Debezium connector per *.json in this directory, named <file>-outbox.
# PUT /connectors/<name>/config creates or updates, so this is safe on every `compose up`.
# Passwords stay out of the files: ${env:...} is resolved by the Connect worker's EnvVarConfigProvider.
set -euo pipefail

for config in /init/*.json; do
  name="$(basename "$config" .json)-outbox"
  echo "Registering $name"
  curl -fsS -X PUT \
    -H "Content-Type: application/json" \
    --data "@$config" \
    "$CONNECT_URL/connectors/$name/config"
  echo
done
