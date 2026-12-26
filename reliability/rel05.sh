#!/usr/bin/env bash
set -euo pipefail

project="${COMPOSE_PROJECT_NAME:-crowdinvest}"
db="${project}-ledger-db-1"
out="${1:?output directory}"
image="postgres:16.16-alpine"
work="$(mktemp -d)"
mkdir -p "$out"

psql_db() { docker exec -i "$db" psql -U ledger -d ledger -At -c "$1"; }

started=$(date +%s)
docker exec "$db" sh -c 'rm -rf /tmp/base /tmp/wal && mkdir -p /tmp/wal && pg_basebackup -U ledger -D /tmp/base -X stream -c fast'
base_done=$(date +%s)

psql_db "CREATE TABLE IF NOT EXISTS pitr_marker (id int PRIMARY KEY, note text, created_at timestamptz DEFAULT now())"
psql_db "INSERT INTO pitr_marker VALUES (1, 'before target') ON CONFLICT DO NOTHING"
entries_at_target=$(psql_db "SELECT count(*) FROM journal_entries")
sleep 2
target=$(psql_db "SELECT now()")
sleep 2
psql_db "INSERT INTO pitr_marker VALUES (2, 'after target, simulated accident') ON CONFLICT DO NOTHING"
psql_db "SELECT pg_switch_wal()" > /dev/null
docker exec "$db" sh -c 'cp /var/lib/postgresql/data/pg_wal/0000* /tmp/wal/ 2>/dev/null || true'

docker cp "$db:/tmp/base" "$work/base"
docker cp "$db:/tmp/wal" "$work/wal"
cat >> "$work/base/postgresql.auto.conf" <<CONF
restore_command = 'cp /wal/%f %p'
recovery_target_time = '$target'
recovery_target_action = 'promote'
CONF
touch "$work/base/recovery.signal"
chmod 700 "$work/base"

restore_started=$(date +%s)
container=$(docker run -d --rm -v "$work/base:/var/lib/postgresql/data" -v "$work/wal:/wal:ro" -e POSTGRES_PASSWORD=unused "$image")
for _ in $(seq 1 120); do
  if docker exec "$container" psql -U ledger -d ledger -At -c "SELECT NOT pg_is_in_recovery()" 2>/dev/null | grep -q t; then
    break
  fi
  sleep 1
done
restored=$(date +%s)

markers=$(docker exec "$container" psql -U ledger -d ledger -At -c "SELECT string_agg(id::text, ',' ORDER BY id) FROM pitr_marker")
entries=$(docker exec "$container" psql -U ledger -d ledger -At -c "SELECT count(*) FROM journal_entries")
unbalanced=$(docker exec "$container" psql -U ledger -d ledger -At -c "SELECT count(*) FROM (SELECT entry_id FROM postings GROUP BY entry_id HAVING sum(amount_minor) <> 0) x")
postings_sum=$(docker exec "$container" psql -U ledger -d ledger -At -c "SELECT coalesce(sum(amount_minor), 0) FROM postings")
docker stop "$container" > /dev/null
psql_db "DROP TABLE pitr_marker"
rm -rf "$work"

cat > "$out/rel05-pitr.csv" <<CSV
metric,value
basebackup_seconds,$((base_done - started))
recovery_target_time,$target
restore_to_promotion_seconds,$((restored - restore_started))
markers_after_restore,"$markers"
journal_entries_at_target,$entries_at_target
journal_entries_after_restore,$entries
unbalanced_entries,$unbalanced
postings_sum,$postings_sum
CSV
cat "$out/rel05-pitr.csv"
