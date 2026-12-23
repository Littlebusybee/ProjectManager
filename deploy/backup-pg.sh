#!/usr/bin/env bash
# PostgreSQL backup (custom -Fc format, supporting parallel restore and per-table extraction)
#
# Schedule (daily at 02:30):
#   30 2 * * * PGPASSWORD=xxx /opt/pmb/deploy/backup-pg.sh >> /var/log/pmb-backup.log 2>&1
#
# Restore:
#   pg_restore -h 127.0.0.1 -U pmb -d pmb --clean --if-exists /var/backups/pmb/pmb-pg-xxx.dump

set -euo pipefail

DB="${PMB_PG_DB:-pmb}"
USER="${PMB_PG_USER:-pmb}"
HOST="${PMB_PG_HOST:-127.0.0.1}"
DIR="${PMB_BACKUP_DIR:-/var/backups/pmb}"
KEEP_DAYS="${PMB_BACKUP_KEEP:-14}"
STAMP="$(date +%F_%H%M%S)"

command -v pg_dump >/dev/null || { echo "pg_dump is missing, install postgresql-client" >&2; exit 1; }
mkdir -p "$DIR"

OUT="$DIR/pmb-pg-$STAMP.dump"
pg_dump -h "$HOST" -U "$USER" -d "$DB" -Fc -f "$OUT"
chmod 600 "$OUT"
echo "[$(date -Is)] backup finished $(du -h "$OUT" | cut -f1)  $OUT"

find "$DIR" -type f -name 'pmb-pg-*.dump' -mtime +"$KEEP_DAYS" -print -delete
