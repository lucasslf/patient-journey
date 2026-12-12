#!/usr/bin/env bash
# Encrypted Postgres backup to S3. Runs from pj-backup.timer (every 6h).
# The bucket enforces SSE-KMS with the pilot CMK; uploads also request it
# explicitly. Layout:
#   intraday/<utc>.dump + .sha256   (lifecycle: 3 days)
#   daily/<date>.dump + .sha256     (lifecycle + Object Lock: 35 days,
#                                    written by the first run of the day)
# RPO is therefore <=6h, not RDS-style PITR. See docs/single-host-pilot.md.
set -euo pipefail
cd /opt/pj
# shellcheck disable=SC1091
set -a; . ./.env; set +a

stamp="$(date -u +%Y%m%dT%H%M%SZ)"
day="$(date -u +%Y-%m-%d)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

docker compose exec -T db pg_dump -U "$DB_USERNAME" -d "$DB_NAME" \
  --format=custom --compress=9 > "$tmp/backup.dump"
# A dump pg_restore cannot list is not a backup.
docker compose exec -T db pg_restore --list < "$tmp/backup.dump" > /dev/null
(cd "$tmp" && sha256sum backup.dump > backup.dump.sha256)

upload() {
  local key="$1"
  aws s3 cp "$tmp/backup.dump" "s3://$BACKUP_BUCKET/$key" \
    --sse aws:kms --sse-kms-key-id "$BACKUP_KMS_KEY_ID" --only-show-errors
  aws s3 cp "$tmp/backup.dump.sha256" "s3://$BACKUP_BUCKET/$key.sha256" \
    --sse aws:kms --sse-kms-key-id "$BACKUP_KMS_KEY_ID" --only-show-errors
}

upload "intraday/$stamp.dump"
if ! aws s3api head-object --bucket "$BACKUP_BUCKET" \
      --key "daily/$day.dump" > /dev/null 2>&1; then
  upload "daily/$day.dump"
fi
# Success signal for the backup-missing alarm (alarms module):
# one point per successful backup; no point in 6h = breaching.
aws cloudwatch put-metric-data --namespace PatientJourney/Pilot \
  --metric-name BackupSuccess --value 1 \
  --dimensions "Environment=$ENVIRONMENT" --only-show-errors
echo "backup ok intraday/$stamp.dump"
