#!/usr/bin/env bash
# Lance le serveur de reservation. Sur un reseau : scripts/run-server.sh --host 192.168.1.10
cd "$(dirname "$0")/.."
exec java -jar backend/target/espacelib.jar server --host 127.0.0.1 "$@"
