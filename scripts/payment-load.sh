#!/usr/bin/env bash
# No target URL or existing database accepted. Run as an unprivileged user.
set -euo pipefail
cd "$(dirname "$0")/.."
case ${1:-baseline} in
  smoke) export LOAD_SAMPLES=32 LOAD_REPEATS=1 ;;
  baseline) export LOAD_SAMPLES=128 LOAD_REPEATS=3 ;;
  full) export LOAD_SAMPLES=1024 LOAD_REPEATS=3 ;;
  *) echo "Usage: $0 [smoke|baseline|full] [payments|faults]" >&2; exit 2 ;;
esac

case ${2:-payments} in
  payments) task=paymentLoad; suite=payment-load ;;
  faults) task=faultLoad; suite=fault-load ;;
  *) echo "Expected payments or faults" >&2; exit 2 ;;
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
"$bin/pg_ctl" -D "$tmp/data" -l "$tmp/log" -w start \
  -o "-h 127.0.0.1 -p $LOAD_PORT -c unix_socket_directories='' -c shared_buffers=128MB -c max_connections=24 -c shared_preload_libraries=pg_stat_statements" \
  || { cat "$tmp/log" >&2; exit 1; }

export LOAD_REVISION
LOAD_REVISION=$(git rev-parse HEAD)
export LOAD_DIR="$PWD/finsim-api/build/$suite/${1:-baseline}"
mkdir -p "$LOAD_DIR"
rm -f "$LOAD_DIR/summary.json"
./gradlew ":finsim-api:$task"
if [[ "$task" == paymentLoad ]]; then
  python3 scripts/payment-load-report.py "$LOAD_DIR"
fi
