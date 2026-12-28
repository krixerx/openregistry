#!/bin/sh
# Creates the GELF UDP input Graylog needs before it accepts logs (docs/logging.md). Safe
# to repeat: an input with the same title is skipped.
set -eu

GRAYLOG_API="${GRAYLOG_API:-http://graylog:9000/api}"
GRAYLOG_USER="${GRAYLOG_USER:-admin}"
GRAYLOG_PASSWORD="${GRAYLOG_PASSWORD:-admin}"

# Graylog refuses a write without this header; the value is only logged.
REQUESTED_BY="openregistry-graylog-init"

log() { echo "[graylog-init] $*"; }

# 200 only once migrations and index setup are done, minutes on an empty volume.
log "waiting for Graylog at ${GRAYLOG_API} ..."
attempt=0
until curl -fsS -u "${GRAYLOG_USER}:${GRAYLOG_PASSWORD}" "${GRAYLOG_API}/system/lbstatus" >/dev/null 2>&1; do
  attempt=$((attempt + 1))
  if [ "${attempt}" -ge 120 ]; then
    log "ERROR: Graylog did not become ready within 10 minutes — giving up."
    log "       check 'docker compose logs graylog' (usually OpenSearch or MongoDB)."
    exit 1
  fi
  sleep 5
done
log "Graylog is up."

existing=$(curl -fsS -u "${GRAYLOG_USER}:${GRAYLOG_PASSWORD}" "${GRAYLOG_API}/system/inputs")

# create_input <title> <input class> <configuration json>
create_input() {
  title="$1"
  type="$2"
  configuration="$3"

  if echo "${existing}" | grep -q "\"title\":\"${title}\""; then
    log "input '${title}' already exists — skipping."
    return 0
  fi

  log "creating input '${title}' (${type}) ..."
  response=$(
    curl -sS -u "${GRAYLOG_USER}:${GRAYLOG_PASSWORD}" \
      -H 'Content-Type: application/json' \
      -H "X-Requested-By: ${REQUESTED_BY}" \
      -X POST "${GRAYLOG_API}/system/inputs" \
      -d "{\"title\":\"${title}\",\"type\":\"${type}\",\"global\":true,\"configuration\":${configuration}}"
  )
  log "  -> ${response}"
  echo "${response}" | grep -q '"id"' || {
    log "ERROR: creating '${title}' failed."
    return 1
  }
}

create_input 'GELF UDP' 'org.graylog2.inputs.gelf.udp.GELFUDPInput' '{
  "bind_address": "0.0.0.0",
  "port": 12201,
  "recv_buffer_size": 262144,
  "number_worker_threads": 2,
  "decompress_size_limit": 8388608
}'

log "done — input provisioned."
