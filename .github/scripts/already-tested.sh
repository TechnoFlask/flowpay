#!/usr/bin/env bash
# Whether a pull request's CI run already passed on exactly the code of this merge to main.
# Writes tested=true or tested=false to $GITHUB_OUTPUT. Anything unclear counts as not tested.
#
# Needs GH_TOKEN with actions: read, and a checkout deep enough for the merge's parents.
set -uo pipefail

tested=false
if merged=$(git rev-parse --verify --quiet 'HEAD^2'); then
  # The same tree means the same files, byte for byte: main had nothing the branch lacked.
  if [ "$(git rev-parse 'HEAD^{tree}')" = "$(git rev-parse "$merged^{tree}")" ]; then
    passed=$(gh run list --repo "$GITHUB_REPOSITORY" --workflow ci.yml --event pull_request \
      --commit "$merged" --status success --json databaseId --jq length) || passed=0
    if [ "${passed:-0}" -gt 0 ]; then tested=true; fi
  fi
fi

echo "Already tested in its pull request: $tested"
echo "tested=$tested" >> "$GITHUB_OUTPUT"
