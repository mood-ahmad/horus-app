#!/usr/bin/env bash
# Live check that the deployed relay actually answers the routes this build calls.
#
# The worker checks the key before it routes, so without a key every path answers 401 and a missing
# route is invisible. With the key, a route that exists answers anything but a missing-route body.
# A handler that rejects our input is still a route that exists: /api/device/ack answers 404 with
# {"error":"unknown device"} when the body names a device it does not know, and that is a pass.
# What fails is a missing-route body ({"error":"not found"}), a 5xx, or an unreachable worker.
#
# Bodies are deliberately empty and never carry a real device id: posting an ack for his device would
# change command state on his phone.
set -uo pipefail
: "${HORUS_RELAY_URL:?relay url is required}"
: "${HORUS_RELAY_KEY:?relay key is required}"

BASE="${HORUS_RELAY_URL%/}"
FAILED=0
: > /tmp/gate_relay.txt

probe() {
  local path="$1" auth="$2"
  local resp code body
  resp="$(curl -s -m 20 -w '\n%{http_code}' \
    -X POST -H 'Content-Type: application/json' \
    -H "Authorization: Bearer ${auth}" \
    -d '{}' "${BASE}${path}")"
  code="$(printf '%s' "$resp" | tail -n 1)"
  body="$(printf '%s' "$resp" | sed '$d')"
  printf '%s\t%s\t%s\n' "$path" "$code" "$body"
}

for path in /api/device/heartbeat /api/device/ack /api/device/removal-request /api/device/alert /api/device/ready /api/device/links; do
  out="$(probe "$path" "${HORUS_RELAY_KEY}")"
  code="$(printf '%s' "$out" | cut -f2)"
  body="$(printf '%s' "$out" | cut -f3-)"
  lower="$(printf '%s' "$body" | tr '[:upper:]' '[:lower:]')"
  if [ "${code:0:1}" = "5" ] || [ "$code" = "000" ]; then
    echo "FAIL relay ${path} - HTTP ${code}" | tee -a /tmp/gate_relay.txt
    FAILED=1
  elif printf '%s' "$lower" | grep -q 'not found'; then
    echo "FAIL relay ${path} - missing route, HTTP ${code} ${body}" | tee -a /tmp/gate_relay.txt
    FAILED=1
  elif printf '%s' "$lower" | grep -q 'unknown device'; then
    echo "PASS relay ${path} - route present, rejected an unknown device (HTTP ${code})" | tee -a /tmp/gate_relay.txt
  else
    echo "PASS relay ${path} - HTTP ${code}" | tee -a /tmp/gate_relay.txt
  fi
done

# Control: a path that certainly does not exist must be reported as missing. Without this, a worker
# that answered everything with a friendly error would pass the gate above.
control="$(probe /api/device/nonexistent "${HORUS_RELAY_KEY}")"
control_code="$(printf '%s' "$control" | cut -f2)"
control_body="$(printf '%s' "$control" | cut -f3- | tr '[:upper:]' '[:lower:]')"
if printf '%s' "$control_body" | grep -q 'not found'; then
  echo "PASS relay control - a made-up path is reported missing (HTTP ${control_code})" | tee -a /tmp/gate_relay.txt
else
  echo "FAIL relay control - a made-up path did not look missing (HTTP ${control_code} ${control_body})" | tee -a /tmp/gate_relay.txt
  FAILED=1
fi

# Worker version 27 validates the bodies: an empty body on an event route must be refused with a
# 400 that says what is missing, not stored. A route that stores an empty entry is the bug that made
# the first version of this gate report 200 on all four.
for path in /api/device/removal-request /api/device/alert /api/device/ready /api/device/links; do
  out="$(probe "$path" "${HORUS_RELAY_KEY}")"
  code="$(printf '%s' "$out" | cut -f2)"
  body="$(printf '%s' "$out" | cut -f3-)"
  if [ "$code" = "400" ]; then
    echo "PASS relay ${path} rejects an empty body - HTTP ${code} ${body}" | tee -a /tmp/gate_relay.txt
  else
    echo "FAIL relay ${path} accepted an empty body - HTTP ${code} ${body}" | tee -a /tmp/gate_relay.txt
    FAILED=1
  fi
done

# A wrong key must be refused, otherwise the routes are open to anyone.
wrong="$(probe /api/device/alert definitely-not-the-key)"
wrong_code="$(printf '%s' "$wrong" | cut -f2)"
if [ "$wrong_code" = "401" ] || [ "$wrong_code" = "403" ]; then
  echo "PASS relay rejects a wrong key - HTTP ${wrong_code}" | tee -a /tmp/gate_relay.txt
else
  echo "FAIL relay rejects a wrong key - HTTP ${wrong_code}" | tee -a /tmp/gate_relay.txt
  FAILED=1
fi

echo "" | tee -a /tmp/gate_relay.txt
if [ "$FAILED" -ne 0 ]; then
  echo "GATE FAIL" | tee -a /tmp/gate_relay.txt
  exit 1
fi
echo "GATE PASS" | tee -a /tmp/gate_relay.txt
