#!/usr/bin/env bash
set -euo pipefail

# F5 Backup & Restore DR Drill Script (PostgreSQL 17)
PG_BIN="${PG_BIN:-/Volumes/SSD_APFS/sdk/opt/pg17/bin}"
PG_HOST="${PG_HOST:-localhost}"
PG_PORT="${PG_PORT:-5439}"
PG_USER="${PG_USER:-g1_owner}"
SOURCE_DB="${SOURCE_DB:-g1_dev}"
DRILL_DB="${DRILL_DB:-g1_dr_drill}"
DUMP_FILE="${DUMP_FILE:-/tmp/g1_dr_drill.dump}"

START_MS=$(python3 -c 'import time; print(int(time.time()*1000))')

"$PG_BIN/pg_dump" -h "$PG_HOST" -p "$PG_PORT" -U "$PG_USER" -Fc -f "$DUMP_FILE" "$SOURCE_DB"
DUMP_END_MS=$(python3 -c 'import time; print(int(time.time()*1000))')

"$PG_BIN/psql" -h "$PG_HOST" -p "$PG_PORT" -U postgres -c "DROP DATABASE IF EXISTS $DRILL_DB;"
"$PG_BIN/psql" -h "$PG_HOST" -p "$PG_PORT" -U postgres -c "CREATE DATABASE $DRILL_DB OWNER $PG_USER;"
"$PG_BIN/pg_restore" -h "$PG_HOST" -p "$PG_PORT" -U "$PG_USER" -d "$DRILL_DB" --no-owner "$DUMP_FILE"
RESTORE_END_MS=$(python3 -c 'import time; print(int(time.time()*1000))')

SRC_TABLES=$("$PG_BIN/psql" -h "$PG_HOST" -p "$PG_PORT" -U "$PG_USER" -tAc "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='public'" "$SOURCE_DB")
DST_TABLES=$("$PG_BIN/psql" -h "$PG_HOST" -p "$PG_PORT" -U "$PG_USER" -tAc "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='public'" "$DRILL_DB")
SRC_TENANTS=$("$PG_BIN/psql" -h "$PG_HOST" -p "$PG_PORT" -U "$PG_USER" -tAc "SELECT COUNT(*) FROM tenants" "$SOURCE_DB")
DST_TENANTS=$("$PG_BIN/psql" -h "$PG_HOST" -p "$PG_PORT" -U "$PG_USER" -tAc "SELECT COUNT(*) FROM tenants" "$DRILL_DB")

# Cleanup drill database & dump
"$PG_BIN/psql" -h "$PG_HOST" -p "$PG_PORT" -U postgres -c "DROP DATABASE IF EXISTS $DRILL_DB;"
rm -f "$DUMP_FILE"

DUMP_MS=$((DUMP_END_MS - START_MS))
RESTORE_MS=$((RESTORE_END_MS - DUMP_END_MS))
TOTAL_MS=$((RESTORE_END_MS - START_MS))

echo "DR_DRILL_RESULT dump_ms=$DUMP_MS restore_ms=$RESTORE_MS total_rto_ms=$TOTAL_MS tables_src=$SRC_TABLES tables_dst=$DST_TABLES tenants_src=$SRC_TENANTS tenants_dst=$DST_TENANTS"
if [ "$SRC_TABLES" != "$DST_TABLES" ] || [ "$SRC_TENANTS" != "$DST_TENANTS" ]; then
  echo "DR_DRILL_FAILED: integrity mismatch" >&2
  exit 1
fi
