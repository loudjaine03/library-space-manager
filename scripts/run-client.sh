#!/usr/bin/env bash
# Lance un client. Usage : scripts/run-client.sh <ws-port> <ui-port> [--server http://IP:8090]
cd "$(dirname "$0")/.."
WS=${1:-7001}; UI=${2:-8001}; shift $(( $# < 2 ? $# : 2 ))
exec java -jar backend/target/espacelib.jar client --ws-port "$WS" --ui-port "$UI" --ui-dir frontend/dist "$@"
