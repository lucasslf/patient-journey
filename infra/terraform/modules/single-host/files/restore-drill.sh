#!/usr/bin/env bash
# Restore drill: download the newest daily backup, verify its checksum,
# restore into a scratch database on this host, and check the schema is
# usable. Never touches the live database. Run before cutover and then
# monthly; record date/duration/result in docs/single-host-pilot.md log.
#
# Usage: restore-drill.sh [s3-key]   (default: newest daily/*.dump)
set -euo pipefail
cd /opt/pj
# shellcheck disable=SC1091
set -a; . ./.env; set +a

key="${1:-}"
if [ -z "$key" ]; then
  # Filter to *.dump: each backup also uploads a .sha256 manifest, which
  # can be the newest daily/* object and is not restorable.
  key="$(aws s3api list-objects-v2 --bucket "$BACKUP_BUCKET" \
    --prefix daily/ \
    --query 'sort_by(Contents[?ends_with(Key, `.dump`)],&LastModified)[-1].Key' \
    --output text)"
fi
[ -n "$key" ] && [ "$key" != "None" ] || { echo "no daily backup found" >&2; exit 1; }

tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
start="$(date +%s)"
aws s3 cp "s3://$BACKUP_BUCKET/$key" "$tmp/backup.dump" --only-show-errors
aws s3 cp "s3://$BACKUP_BUCKET/$key.sha256" "$tmp/backup.dump.sha256" --only-show-errors
(cd "$tmp" && sha256sum -c backup.dump.sha256)

scratch="pj_restore_drill"
docker compose exec -T db psql -U "$DB_USERNAME" -d postgres \
  -c "DROP DATABASE IF EXISTS $scratch" -c "CREATE DATABASE $scratch"
docker compose exec -T db pg_restore -U "$DB_USERNAME" -d "$scratch" \
  --no-owner --exit-on-error < "$tmp/backup.dump"
# Schema sanity: Flyway history present and core tables queryable.
# Counts only; no clinical content is printed.
docker compose exec -T db psql -U "$DB_USERNAME" -d "$scratch" -Atc \
  "SELECT 'flyway=' || count(*) FROM flyway_schema_history"
docker compose exec -T db psql -U "$DB_USERNAME" -d "$scratch" -Atc \
  "SELECT 'users=' || count(*) FROM users"
docker compose exec -T db psql -U "$DB_USERNAME" -d postgres \
  -c "DROP DATABASE $scratch"
echo "restore drill ok key=$key duration_s=$(( $(date +%s) - start ))"
