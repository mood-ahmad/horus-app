#!/usr/bin/env bash
# Live check that the deployed relay actually answers the routes this build calls.
#
# The worker checks the key before it routes, so without a key every path answers 401 and a missing
# route is invisible. With the key, a route that exists answers anything but 404; a route that does
# not exist answers 404. Bodies are deliberately empty so a route that validates its input rejects
# the call instead of recording anything.
set -uo pipefail
: "${HORUS_RELAY_URL:?relay url is required}"
: "${HORUS_RELAY_KEY:?relay key is required}"

BASE="${HORUS_RELAY_URL%/}"
FAILED=0
: > /tmp/gate_relay.txt

for path in /api/device/heartbeat /api/device/ack /api/device/removal-request /api/device/alert /api/device/ready /api/device/links; do
  code="$(curl -s -o /dev/null -m 20 -w '%{http_code}' \
    -X POST -H 'Content-Type: application/json' \
    -H "Authorization: Bearer ${HORUS_RELAY_KEY}" \
    -d '{}' "${BASE}${path}")"
  if [ "$code" = "404" ] || [ "$code" = "000" ]; then
    echo "FAIL relay ${path} - HTTP ${code}" | tee -a /tmp/gate_relay.txt
    FAILED=1
  else
    echo "PASS relay ${path} - HTTP ${code}" | tee -a /tmp/gate_relay.txt
  fi
done

# A wrong key must be refused, otherwise the routes are open to anyone.
wrong="$(curl -s -o /dev/null -m 20 -w '%{http_code}' \
  -X POST -H 'Content-Type: application/json' \
  -H "Authorization: Bearer definitely-not-the-key" \
  -d '{}' "${BASE}/api/device/alert")"
if [ "$wrong" = "401" ]; then
  echo "PASS relay rejects a wrong key - HTTP ${wrong}" | tee -a /tmp/gate_relay.txt
else
  echo "FAIL relay rejects a wrong key - HTTP ${wrong}" | tee -a /tmp/gate_relay.txt
  FAILED=1
fi

if [ "$FAILED" -ne 0 ]; then
  echo "" | tee -a /tmp/gate_relay.txt
  echo "GATE FAIL" | tee -a /tmp/gate_relay.txt
  exit 1
fi
echo "" | tee -a /tmp/gate_relay.txt
echo "GATE PASS" | tee -a /tmp/gate_relay.txt
