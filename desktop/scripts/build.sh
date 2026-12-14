#!/usr/bin/env bash
# Builds AlgoRecall.app and the DMG into desktop/dist/.
# Needs: macOS on Apple Silicon, Node.js 20+, and Docker (or Maven with JDK 17/21).
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
RES="$ROOT/desktop/resources"

[ -x "$RES/jre/bin/java" ] && [ -x "$RES/pgsql/bin/postgres" ] || "$ROOT/desktop/scripts/fetch-runtimes.sh"

echo "Building the server…"
if command -v docker >/dev/null && docker info >/dev/null 2>&1; then
  docker build -q -t algorecall-server "$ROOT/server" >/dev/null
  cid="$(docker create algorecall-server)"
  docker cp -q "$cid:/app/app.jar" "$RES/algorecall-server.jar"
  docker rm "$cid" >/dev/null
else
  (cd "$ROOT/server" && mvn -q -B -DskipTests package)
  cp "$ROOT"/server/target/algorecall-server-*.jar "$RES/algorecall-server.jar"
fi

echo "Building the interface…"
(cd "$ROOT/ui" && npm ci --silent && npx tsc -b && npx vite build --outDir "$RES/ui" --emptyOutDir --logLevel warn)

echo "Packaging the app…"
(cd "$ROOT/desktop" && npm ci --silent && rm -rf dist && npm run dist >/dev/null)
ls -lh "$ROOT"/desktop/dist/*.dmg
