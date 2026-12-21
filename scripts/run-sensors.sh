#!/usr/bin/env bash
# Lance les capteurs de comptage simules. A lancer APRES le serveur.
cd "$(dirname "$0")/.."
exec java -jar backend/target/espacelib.jar sensor --server http://127.0.0.1:8090 --key-file data/server/sensors.key "$@"
