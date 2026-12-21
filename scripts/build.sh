#!/usr/bin/env bash
# Construit l'interface web et le programme Java (lance aussi les tests).
set -euo pipefail
cd "$(dirname "$0")/.."
(cd frontend && npm install && npm run build)
(cd backend && mvn package)
echo "Termine : backend/target/espacelib.jar et frontend/dist/"
