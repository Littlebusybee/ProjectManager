#!/usr/bin/env sh
# Quick start for Linux/macOS. Build once first: mvn -DskipTests package
set -eu
cd "$(dirname "$0")"

[ -f target/pmb.jar ] || { echo "target/pmb.jar not found. Run: mvn -DskipTests package" >&2; exit 1; }

PMB_PORT="${PMB_PORT:-8080}"
PMB_DATA_DIR="${PMB_DATA_DIR:-./data}"
PMB_DEMO="${PMB_DEMO:-true}"
export PMB_PORT PMB_DATA_DIR PMB_DEMO

echo "Starting... open http://127.0.0.1:${PMB_PORT}"
echo "Default account admin / admin123 (a password change is required on first sign-in)"
exec java -Xmx320m -Dfile.encoding=UTF-8 -jar target/pmb.jar
