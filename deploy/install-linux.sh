#!/usr/bin/env bash
# ============================================================
#  PrjMngBOM one-command install (Linux: Ubuntu / Debian / CentOS / Rocky)
#  SQLite + port 8080 + sample data by default, installed as a systemd service
#
#  Usage (as root):
#    sudo ./install-linux.sh                       # default install
#    sudo ./install-linux.sh --port 9090           # different port
#    sudo ./install-linux.sh --jar ./pmb.jar       # explicit jar (defaults to the script directory)
#    sudo ./install-linux.sh --no-demo             # no sample data (clean database)
#    sudo ./install-linux.sh --host 127.0.0.1      # loopback only (behind nginx)
#    sudo ./install-linux.sh --profile postgres \
#         --pg-url jdbc:postgresql://127.0.0.1:5432/pmb \
#         --pg-user pmb --pg-pass yourpass
#    sudo ./install-linux.sh --uninstall           # remove the service (keep data)
#    sudo ./install-linux.sh --uninstall --remove-data   # remove data as well
#
#  Idempotent: run it again with a new jar to upgrade, data is untouched.
# ============================================================
set -euo pipefail

PORT=8080
HOST=0.0.0.0
INSTALL_DIR=/opt/pmb
DATA_DIR=/var/lib/pmb
SVC_USER=pmb
XMX=320m
PROFILE=sqlite
DEMO=true
PG_URL=""
PG_USER=""
PG_PASS=""
JAR_SRC=""
JAVA_BIN=""
DO_FIREWALL=1
ACTION=install

c_red=$'\033[31m'; c_grn=$'\033[32m'; c_ylw=$'\033[33m'; c_off=$'\033[0m'
info() { echo "${c_grn}[OK]${c_off} $*"; }
warn() { echo "${c_ylw}[!]${c_off} $*"; }
die()  { echo "${c_red}[X]${c_off} $*" >&2; exit 1; }

while [ $# -gt 0 ]; do
  case "$1" in
    --port)        PORT="$2"; shift 2 ;;
    --host)        HOST="$2"; shift 2 ;;
    --install-dir) INSTALL_DIR="$2"; shift 2 ;;
    --data-dir)    DATA_DIR="$2"; shift 2 ;;
    --xmx)         XMX="$2"; shift 2 ;;
    --profile)     PROFILE="$2"; shift 2 ;;
    --pg-url)      PG_URL="$2"; shift 2 ;;
    --pg-user)     PG_USER="$2"; shift 2 ;;
    --pg-pass)     PG_PASS="$2"; shift 2 ;;
    --jar)         JAR_SRC="$2"; shift 2 ;;
    --java)        JAVA_BIN="$2"; shift 2 ;;
    --no-demo)     DEMO=false; shift ;;
    --no-firewall) DO_FIREWALL=0; shift ;;
    --uninstall)   ACTION=uninstall; shift ;;
    --remove-data) REMOVE_DATA=1; shift ;;
    -h|--help)     sed -n '2,24p' "$0"; exit 0 ;;
    *) die "Unknown option: $1 (see --help)" ;;
  esac
done

[ "$(id -u)" = "0" ] || die "Run as root: sudo $0 $*"
UNIT=/etc/systemd/system/pmb.service
HAS_SYSTEMD=0
[ "$(ps -p 1 -o comm= 2>/dev/null)" = "systemd" ] && HAS_SYSTEMD=1

# ---------- uninstall ----------
if [ "$ACTION" = "uninstall" ]; then
  if [ "$HAS_SYSTEMD" = "1" ]; then
    systemctl stop pmb 2>/dev/null || true
    systemctl disable pmb 2>/dev/null || true
  else
    pkill -f "$INSTALL_DIR/pmb.jar" 2>/dev/null || true
  fi
  rm -f "$UNIT"; [ "$HAS_SYSTEMD" = "1" ] && systemctl daemon-reload
  rm -rf "$INSTALL_DIR"
  if [ "${REMOVE_DATA:-0}" = "1" ]; then
    rm -rf "$DATA_DIR"; warn "data directory $DATA_DIR deleted"
  else
    warn "data kept in $DATA_DIR (add --remove-data to delete it)"
  fi
  info "uninstalled"
  exit 0
fi

# ---------- Java ----------
if [ -z "$JAVA_BIN" ]; then
  JAVA_BIN=$(command -v java || true)
  [ -x "$JAVA_BIN" ] || die "java not found. Install it: apt install -y openjdk-17-jre-headless   or pass --java /path/to/java"
fi
JVER=$("$JAVA_BIN" -version 2>&1 | head -1 | sed -E 's/.*"([0-9]+).*/\1/')
[ -n "$JVER" ] && [ "$JVER" -ge 17 ] 2>/dev/null || die "Java $JVER is older than 17: $JAVA_BIN"

case "$PROFILE" in
  postgres) [ -n "$PG_URL" ] || die "postgres mode needs --pg-url" ;;
  sqlite) : ;;
  *) die "--profile accepts only sqlite or postgres" ;;
esac

# ---------- jar ----------
if [ -z "$JAR_SRC" ]; then
  for c in ./pmb.jar "$(dirname "$0")/pmb.jar" "$INSTALL_DIR/pmb.jar"; do
    [ -f "$c" ] && { JAR_SRC="$c"; break; }
  done
fi
[ -n "$JAR_SRC" ] && [ -f "$JAR_SRC" ] || die "jar not found, point at it with --jar /path/to/pmb.jar"

# ---------- user and directories ----------
id "$SVC_USER" >/dev/null 2>&1 || { useradd -r -s /usr/sbin/nologin -d "$DATA_DIR" "$SVC_USER"; info "created service user $SVC_USER"; }
mkdir -p "$INSTALL_DIR" "$DATA_DIR/logs" "$DATA_DIR/backup"
if [ "$(readlink -f "$JAR_SRC")" != "$(readlink -f "$INSTALL_DIR/pmb.jar" 2>/dev/null || echo x)" ]; then
  install -o "$SVC_USER" -g "$SVC_USER" -m 640 "$JAR_SRC" "$INSTALL_DIR/pmb.jar"
fi
chown -R "$SVC_USER:$SVC_USER" "$INSTALL_DIR" "$DATA_DIR"
chmod 750 "$DATA_DIR"
info "program: $INSTALL_DIR/pmb.jar    data: $DATA_DIR"
# Port occupancy hint (a running old instance is expected and will be replaced by the restart below)
if command -v ss >/dev/null 2>&1 && ss -ltn 2>/dev/null | grep -q ":$PORT " ; then
  warn "port $PORT is already listening (an old instance will be replaced; another program means you should use --port)"
fi

# ---------- unit ----------
PROTECT_HOME=true
case "$DATA_DIR" in /home/*) PROTECT_HOME=false ;; esac

cat > "$UNIT" <<UNIT_EOF
[Unit]
Description=PrjMngBOM project management with BOM cost accounting
After=network-online.target
Wants=network-online.target

[Service]
Type=simple
User=$SVC_USER
Group=$SVC_USER
WorkingDirectory=$INSTALL_DIR
Environment="PMB_PORT=$PORT"
Environment="PMB_HOST=$HOST"
Environment="PMB_DATA_DIR=$DATA_DIR"
Environment="PMB_PROFILE=$PROFILE"
Environment="PMB_DEMO=$DEMO"
Environment="PMB_PG_URL=$PG_URL"
Environment="PMB_PG_USER=$PG_USER"
Environment="PMB_PG_PASS=$PG_PASS"
Environment="TZ=Asia/Shanghai"
ExecStart=$JAVA_BIN -Xms64m -Xmx$XMX -XX:+UseSerialGC \\
  -Dfile.encoding=UTF-8 -Duser.timezone=Asia/Shanghai \\
  -Dlogging.file.name=$DATA_DIR/logs/pmb.log \\
  -jar $INSTALL_DIR/pmb.jar
Restart=always
RestartSec=5
SuccessExitStatus=143
StandardOutput=journal
StandardError=journal
NoNewPrivileges=true
PrivateTmp=true
ProtectSystem=strict
ProtectHome=$PROTECT_HOME
ReadWritePaths=$DATA_DIR

[Install]
WantedBy=multi-user.target
UNIT_EOF
chmod 644 "$UNIT"
info "wrote $UNIT"

# ---------- start ----------
if [ "$HAS_SYSTEMD" = "1" ]; then
  systemctl daemon-reload
  systemctl enable pmb >/dev/null 2>&1
  systemctl restart pmb
  info "systemd service started (enabled at boot)"
else
  warn "PID 1 is not systemd (container), starting a background process instead"
  pkill -f "$INSTALL_DIR/pmb.jar" 2>/dev/null || true
  sleep 1
  install -o "$SVC_USER" -g "$SVC_USER" -m 640 /dev/null "$DATA_DIR/logs/console.log"
  setpriv --reuid="$SVC_USER" --regid="$SVC_USER" --init-groups \
    env HOME="$DATA_DIR" TZ=Asia/Shanghai PMB_PORT="$PORT" PMB_HOST="$HOST" \
        PMB_DATA_DIR="$DATA_DIR" PMB_PROFILE="$PROFILE" PMB_DEMO="$DEMO" \
        PMB_PG_URL="$PG_URL" PMB_PG_USER="$PG_USER" PMB_PG_PASS="$PG_PASS" \
    "$JAVA_BIN" -Xms64m -Xmx"$XMX" -XX:+UseSerialGC -Dfile.encoding=UTF-8 \
    -Duser.timezone=Asia/Shanghai -Dlogging.file.name="$DATA_DIR/logs/pmb.log" \
    -jar "$INSTALL_DIR/pmb.jar" >> "$DATA_DIR/logs/console.log" 2>&1 &
  info "started in the background as $SVC_USER (no systemd in this container, so rerun after a reboot)"
fi

# ---------- health check ----------
printf "waiting for readiness"
ok=0
for i in $(seq 1 40); do
  sleep 2; printf "."
  if command -v curl >/dev/null 2>&1; then
    code=$(curl -s -o /dev/null -m 2 -w '%{http_code}' "http://127.0.0.1:$PORT/" || true)
    [ "$code" = "200" ] && { ok=1; break; }
  else
    wget -q -T 2 -O /dev/null "http://127.0.0.1:$PORT/" && { ok=1; break; }
  fi
done
echo ""
[ "$ok" = "1" ] || die "health check failed within 80 seconds, see: tail -50 $DATA_DIR/logs/pmb.log"
info "health check passed: HTTP 200"

# ---------- firewall ----------
if [ "$DO_FIREWALL" = "1" ] && [ "$HOST" != "127.0.0.1" ]; then
  if command -v ufw >/dev/null 2>&1 && ufw status 2>/dev/null | grep -qi active; then
    ufw allow "$PORT"/tcp >/dev/null && info "ufw allowed $PORT/tcp"
  elif command -v firewall-cmd >/dev/null 2>&1 && firewall-cmd --state >/dev/null 2>&1; then
    firewall-cmd --permanent --add-port="$PORT"/tcp >/dev/null && firewall-cmd --reload >/dev/null && info "firewalld allowed $PORT/tcp"
  else
    warn "no active firewall detected, skipped (on a cloud host open $PORT/tcp in the security group)"
  fi
fi

# ---------- summary ----------
IP=$(hostname -I 2>/dev/null | awk '{print $1}')
echo ""
echo "============================================================"
echo " installed"
echo "   local:      http://127.0.0.1:$PORT"
[ -n "${IP:-}" ] && echo "   LAN:        http://$IP:$PORT"
echo "   account:    admin / admin123 (password change forced on first sign-in)"
echo "   data:       $DATA_DIR    backups: $DATA_DIR/backup"
echo "   log:        $DATA_DIR/logs/pmb.log"
echo ""
if [ "$HAS_SYSTEMD" = "1" ]; then
  echo "   service:    systemctl {status|stop|start|restart} pmb"
else
  echo "   stop:       pkill -f $INSTALL_DIR/pmb.jar"
fi
echo "   uninstall:  sudo $0 --uninstall"
echo "============================================================"
