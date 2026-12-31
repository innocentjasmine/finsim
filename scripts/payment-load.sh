#!/usr/bin/env bash
# No target URL or existing database accepted. Run as an unprivileged user.
set -euo pipefail
cd "$(dirname "$0")/.."
case ${1:-baseline} in
  smoke) export LOAD_SAMPLES=32 LOAD_REPEATS=1 ;;
  baseline) export LOAD_SAMPLES=128 LOAD_REPEATS=3 ;;
  full) export LOAD_SAMPLES=1024 LOAD_REPEATS=3 ;;
  *) echo "Usage: $0 [smoke|baseline|full] [payments|faults|lifecycle]" >&2; exit 2 ;;
esac

case ${2:-payments} in
  payments) task=paymentLoad; suite=payment-load ;;
  faults) task=faultLoad; suite=fault-load ;;
  lifecycle)
    task=lifecycleLoad; suite=lifecycle-load
    case ${1:-baseline} in
      smoke) export LOAD_SAMPLES=2 ;;
      baseline) export LOAD_SAMPLES=100 ;;
      full) export LOAD_SAMPLES=200 ;;
    esac ;;
  *) echo "Expected payments, faults or lifecycle" >&2; exit 2 ;;
esac

bin=${PG_BIN:-$(pg_config --bindir)}
"$bin/postgres" --version | grep -q 'PostgreSQL) 17\.' || { echo "Set PG_BIN to PostgreSQL 17 bin" >&2; exit 1; }
tmp=$(mktemp -d)
cleanup() {
  if [[ -f "$tmp/data/postmaster.pid" ]]; then
    "$bin/pg_ctl" -D "$tmp/data" -m fast -w stop || return 1
  fi
  rm -rf "$tmp"
}
trap cleanup EXIT
export LOAD_PORT=$(( 20000 + RANDOM ))
export LOAD_PASSWORD
LOAD_PASSWORD=$(python3 -c 'import secrets; print(secrets.token_hex(24))')
printf '%s\n' "$LOAD_PASSWORD" > "$tmp/password"
"$bin/initdb" -D "$tmp/data" -U benchmark -A scram-sha-256 --pwfile="$tmp/password" --locale=C -E UTF8 >/dev/null
if [[ "$task" == lifecycleLoad ]]; then
  printf '%s\n' 'track_functions = pl' 'log_lock_waits = on' 'deadlock_timeout = 1ms' >> "$tmp/data/postgresql.conf"
fi
"$bin/pg_ctl" -D "$tmp/data" -l "$tmp/log" -w start \
  -o "-h 127.0.0.1 -p $LOAD_PORT -c unix_socket_directories='' -c shared_buffers=128MB -c max_connections=24 -c shared_preload_libraries=pg_stat_statements" \
  || { cat "$tmp/log" >&2; exit 1; }

export LOAD_REVISION
LOAD_REVISION=$(git rev-parse HEAD)
export LOAD_DIR="$PWD/finsim-api/build/$suite/${1:-baseline}"
mkdir -p "$LOAD_DIR"
rm -f "$LOAD_DIR/summary.json"
if [[ "$task" == lifecycleLoad ]]; then
  rm -f "$LOAD_DIR/summary.csv" "$LOAD_DIR/lock-waits.log"
fi
./gradlew ":finsim-api:$task"
if [[ "$task" == lifecycleLoad ]]; then
  grep -E 'still waiting for|acquired .* after' "$tmp/log" > "$LOAD_DIR/lock-waits.log" || [[ $? == 1 ]]
  python3 scripts/lifecycle-report.py "$LOAD_DIR"
fi
if [[ "$task" == paymentLoad ]]; then
  python3 scripts/payment-load-report.py "$LOAD_DIR"
fi
