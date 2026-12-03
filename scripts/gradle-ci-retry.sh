#!/usr/bin/env bash
# Retry only transient network failures, never compilation errors or failed tests.
set -euo pipefail

for attempt in 1 2 3; do
  log="$(mktemp)"
  set +e
  ./gradlew "$@" --no-daemon --stacktrace 2>&1 | tee "$log"
  status=${PIPESTATUS[0]}
  set -e
  if [[ "$status" -eq 0 ]]; then
    rm -f "$log"
    exit 0
  fi
  if [[ "$attempt" -eq 3 ]] || ! grep -Eiq 'Received status code (429|502|503|504)|Too Many Requests|Connection reset|Read timed out|Connect timed out|Temporary failure in name resolution' "$log"; then
    rm -f "$log"
    exit "$status"
  fi
  rm -f "$log"
  delay=$((attempt * 45))
  echo "::warning::Transient dependency download failure; retrying in ${delay}s (attempt $((attempt + 1))/3)"
  sleep "$delay"
done
