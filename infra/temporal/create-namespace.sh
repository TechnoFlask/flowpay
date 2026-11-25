#!/bin/sh
# Registers the "default" namespace, which the services' workers use. The server image has no
# auto-setup, so a fresh cluster has no namespace. Safe to re-run.
# POSIX sh: the admin-tools image has no bash.
set -eu

if temporal operator namespace describe --namespace default > /dev/null 2>&1; then
  echo "Namespace default already exists"
else
  # Closed workflows' histories stay visible in the UI for this long, then the server deletes them.
  temporal operator namespace create --namespace default --retention 72h
fi
