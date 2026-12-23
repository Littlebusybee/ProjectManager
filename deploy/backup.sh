#!/usr/bin/env bash
# One-command SQLite backup (PostgreSQL: see deploy/backup-pg.sh)
#
# Install: chmod +x /opt/pmb/deploy/backup.sh
# Requires: apt install -y sqlite3 openssl
# Schedule: crontab -e, add one line (daily at 02:30)
#           30 2 * * * PMB_BACKUP_KEY_FILE=/etc/pmb/backup.key /opt/pmb/deploy/backup.sh >> /var/log/pmb-backup.log 2>&1
#
# Encryption: put a strong passphrase in /etc/pmb/backup.key (chmod 600) and the script encrypts with AES-256
#             before writing; without that variable it only gzips plaintext, which suits hosts whose disk is
#             already encrypted (LUKS).

set -euo pipefail

DB="${PMB_DB:-/var/lib/pmb/prjmngbom.db}"
DIR="${PMB_BACKUP_DIR:-/var/backups/pmb}"
KEEP_DAYS="${PMB_BACKUP_KEEP:-14}"
STAMP="$(date +%F_%H%M%S)"

[ -f "$DB" ] || { echo "[$(date -Is)] database not found: $DB" >&2; exit 1; }
command -v sqlite3 >/dev/null || { echo "sqlite3 is missing, run: apt install -y sqlite3" >&2; exit 1; }
mkdir -p "$DIR"

TMP="$(mktemp)"; trap 'rm -f "$TMP"' EXIT
# .backup is SQLite's online hot backup: consistent even under writes, and safer than cp (it handles WAL too)
sqlite3 "$DB" ".backup '$TMP'"

if [ -n "${PMB_BACKUP_KEY_FILE:-}" ] && [ -f "${PMB_BACKUP_KEY_FILE}" ]; then
  OUT="$DIR/pmb-$STAMP.db.enc"
  openssl enc -aes-256-cbc -pbkdf2 -iter 200000 -salt \
    -in "$TMP" -out "$OUT" -pass "file:$PMB_BACKUP_KEY_FILE"
else
  OUT="$DIR/pmb-$STAMP.db.gz"
  gzip -c "$TMP" > "$OUT"
fi

chmod 600 "$OUT"
# Integrity check on the way out
sqlite3 "$TMP" "PRAGMA quick_check;" | grep -q '^ok$' || echo "[warn] quick_check did not pass" >&2

echo "[$(date -Is)] backup finished $(du -h "$OUT" | cut -f1)  $OUT"

find "$DIR" -type f \( -name 'pmb-*.db.gz' -o -name 'pmb-*.db.enc' \) -mtime +"$KEEP_DAYS" -print -delete
