#!/usr/bin/env bash
# Downloads the Java runtime and PostgreSQL that the Mac app bundles (Apple Silicon builds)
# into desktop/resources/ (or the directory given as the first argument).
set -euo pipefail

PG_VERSION="16.16.0"   # io.zonky embedded-postgres-binaries
JRE_URL="https://api.adoptium.net/v3/binary/latest/17/ga/mac/aarch64/jre/hotspot/normal/eclipse"
PG_URL="https://repo1.maven.org/maven2/io/zonky/test/postgres/embedded-postgres-binaries-darwin-arm64v8/${PG_VERSION}/embedded-postgres-binaries-darwin-arm64v8-${PG_VERSION}.jar"

DEST="${1:-$(cd "$(dirname "$0")/.." && pwd)/resources}"
mkdir -p "$DEST"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

echo "Downloading Java 17 runtime (Eclipse Temurin)…"
curl -fsSL -o "$tmp/jre.tar.gz" "$JRE_URL"
mkdir "$tmp/jre" && tar -xzf "$tmp/jre.tar.gz" -C "$tmp/jre"
rm -rf "$DEST/jre" && cp -R "$tmp"/jre/*/Contents/Home "$DEST/jre"

echo "Downloading PostgreSQL ${PG_VERSION%.0}…"
curl -fsSL -o "$tmp/pg.jar" "$PG_URL"
unzip -q -o "$tmp/pg.jar" -d "$tmp/pg"
rm -rf "$DEST/pgsql" && mkdir "$DEST/pgsql"
tar -xJf "$tmp"/pg/postgres-darwin-*.txz -C "$DEST/pgsql"

"$DEST/jre/bin/java" -version 2>&1 | head -1
"$DEST/pgsql/bin/postgres" --version
