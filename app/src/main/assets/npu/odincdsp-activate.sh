#!/system/bin/sh
# Fixed Odin 3 Portal cDSP activation for enable_cdsp_own.ko.
# Launched only by the app through the OEM PServerBinder service (uid 0).
# The caller supplies only an 8-digit hex run id used to tag log lines.
set -u
DIR=${0%/*}
SCRIPT=$0
LOG=$DIR/odincdsp-result.log
PATH=/system/bin:/vendor/bin:/system/xbin:$PATH
export PATH
umask 022

validate_nonce(){
  case "$1" in
    ''|*[!0-9a-f]*) exit 2;;
  esac
  [ "${#1}" -eq 8 ] || exit 2
}

if [ "${1:-}" != "run" ]; then
  # PServer entry: detach the real worker, then return immediately.
  NONCE=${1:-}
  validate_nonce "$NONCE"
  : > "$LOG" 2>/dev/null || exit 1
  chmod 0644 "$LOG" 2>/dev/null
  nohup setsid /system/bin/sh "$SCRIPT" run "$NONCE" </dev/null >> "$LOG" 2>&1 &
  exit 0
fi

# Worker mode: only root may touch the module or the device.
NONCE=${2:-}
validate_nonce "$NONCE"
KO_SHA=a06279d165713227cb8ee0e36967ccb83309278d814de34979953e5253815c1c
MODEL=CQ8725S
KERNEL=6.6.87-android15-8-maybe-dirty-4k
WORK=/data/local/tmp/odincdsp
LOCK=$WORK/active
ATTEMPT=$WORK/attempt.boot
NODE=/dev/fastrpc-cdsp
RPCDIR=/sys/class/remoteproc
ACQUIRED=0

log(){ printf '%s %s\n' "$(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null || echo '-')" "$*" >> "$LOG"; }
release(){ if [ "$ACQUIRED" = 1 ]; then rm -rf "$LOCK"; fi; }
finish(){
  log "RESULT FAIL $1 nonce=$NONCE ${2:-}"
  exit 0
}
trap 'release' EXIT

if [ "$(id -u 2>/dev/null)" != "0" ]; then
  log "RESULT FAIL NOT_ROOT nonce=$NONCE"
  exit 0
fi

BOOT_ID=$(cat /proc/sys/kernel/random/boot_id 2>/dev/null || true)
if [ -z "$BOOT_ID" ]; then
  log "RESULT FAIL NO_BOOT_ID nonce=$NONCE"
  exit 0
fi

log "BEGIN nonce=$NONCE boot=$BOOT_ID uid=$(id -u)"

if [ "$(getprop ro.soc.model 2>/dev/null || true)" != "$MODEL" ]; then
  finish WRONG_MODEL "model=$(getprop ro.soc.model 2>/dev/null || true)"
fi
if [ "$(uname -r 2>/dev/null || true)" != "$KERNEL" ]; then
  finish WRONG_KERNEL "kernel=$(uname -r 2>/dev/null || true)"
fi

if [ -e "$WORK" ] || [ -L "$WORK" ]; then
  [ -L "$WORK" ] && finish WORKDIR "symlink"
  [ -d "$WORK" ] || finish WORKDIR "not-dir"
  [ "$(stat -c '%u' "$WORK" 2>/dev/null || echo x)" = "0" ] || finish WORKDIR "owner"
  case "$(stat -c '%a' "$WORK" 2>/dev/null || echo x)" in
    700|0700) ;;
    *) finish WORKDIR "perm";;
  esac
else
  mkdir "$WORK" 2>/dev/null || finish WORKDIR "mkdir"
  chmod 0700 "$WORK" 2>/dev/null || finish WORKDIR "chmod"
fi

if ! mkdir "$LOCK" 2>/dev/null; then
  LBOOT=$(cat "$LOCK/boot" 2>/dev/null || true)
  LPID=$(cat "$LOCK/pid" 2>/dev/null || true)
  if [ -n "$LPID" ] && kill -0 "$LPID" 2>/dev/null; then finish BUSY "pid=$LPID"; fi
  if [ -n "$LBOOT" ] && [ "$LBOOT" = "$BOOT_ID" ]; then finish BUSY "boot"; fi
  rm -rf "$LOCK"
  mkdir "$LOCK" 2>/dev/null || finish BUSY "race"
fi
ACQUIRED=1
printf '%s\n' "$BOOT_ID" > "$LOCK/boot"
printf '%s\n' "$$" > "$LOCK/pid"

cdsp_state(){
  for d in "$RPCDIR"/remoteproc*; do
    [ -r "$d/name" ] || continue
    [ "$(cat "$d/name" 2>/dev/null || true)" = "32300000.remoteproc-cdsp" ] || continue
    cat "$d/state" 2>/dev/null || echo absent
    return
  done
  echo absent
}

STATE=$(cdsp_state)
log "state before: $STATE"
if [ "$STATE" != "running" ]; then
  # Never insmod twice on one boot, including after a failed start.
  if grep -q '^enable_cdsp_kcfi ' /proc/modules 2>/dev/null; then
    finish MODULE_LOADED "state=$STATE"
  fi
  if [ "$(cat "$ATTEMPT" 2>/dev/null || true)" = "$BOOT_ID" ]; then
    finish ALREADY_TRIED "state=$STATE"
  fi
  [ -f "$DIR/enable_cdsp_own.ko" ] || finish MISSING_MODULE "asset"
  SUM=$(sha256sum "$DIR/enable_cdsp_own.ko" 2>/dev/null | awk '{print $1}')
  [ "$SUM" = "$KO_SHA" ] || finish BAD_HASH "asset"
  cp -f "$DIR/enable_cdsp_own.ko" "$WORK/enable_cdsp_kcfi.ko" 2>/dev/null || finish COPY_FAILED "cp"
  chmod 0600 "$WORK/enable_cdsp_kcfi.ko" 2>/dev/null
  SUM=$(sha256sum "$WORK/enable_cdsp_kcfi.ko" 2>/dev/null | awk '{print $1}')
  [ "$SUM" = "$KO_SHA" ] || finish COPY_HASH "work"
  printf '%s\n' "$BOOT_ID" > "$ATTEMPT" 2>/dev/null || true
  log "loading module"
  if ! /system/bin/insmod "$WORK/enable_cdsp_kcfi.ko" >> "$LOG" 2>&1; then
    finish INSMOD_FAILED "insmod"
  fi
  n=0
  STATE=absent
  while [ "$n" -le 30 ]; do
    STATE=$(cdsp_state)
    [ "$STATE" = "running" ] && break
    n=$((n+1))
    [ "$n" -le 30 ] && sleep 1
  done
  log "state after insmod: $STATE (polls=$n)"
  [ "$STATE" = "running" ] || finish INSMOD_FAILED "state=$STATE"
fi

[ -e "$NODE" ] || finish NODE_MISSING "$NODE"
if ! chmod 0666 "$NODE" >> "$LOG" 2>&1; then
  finish CHMOD_FAILED "chmod"
fi
MODE=$(stat -c '%a' "$NODE" 2>/dev/null || echo '?')
log "node: $NODE mode=$MODE"
case "$MODE" in
  666|0666) ;;
  *) finish CHMOD_FAILED "mode=$MODE";;
esac

RPCD=$(getprop init.svc.vendor.cdsprpcd 2>/dev/null || true)
if [ "$RPCD" != "running" ]; then
  if ! /system/bin/start vendor.cdsprpcd >> "$LOG" 2>&1; then
    finish RPCD_NOT_RUNNING "start"
  fi
  i=0
  while [ "$i" -lt 5 ]; do
    RPCD=$(getprop init.svc.vendor.cdsprpcd 2>/dev/null || true)
    [ "$RPCD" = "running" ] && break
    i=$((i+1))
    [ "$i" -lt 5 ] && sleep 1
  done
fi
[ "$RPCD" = "running" ] || finish RPCD_NOT_RUNNING "state=$RPCD"

STATE=$(cdsp_state)
MODE=$(stat -c '%a' "$NODE" 2>/dev/null || echo '?')
log "RESULT OK nonce=$NONCE state=$STATE mode=$MODE rpcd=$RPCD"
exit 0
