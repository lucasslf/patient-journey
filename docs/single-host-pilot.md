# Single-host pilot — cutover, rollback, teardown

Decision (user, 2026-12-11): pilot runs on one EC2 host in sa-east-1
with Postgres on the host — not RDS, not Aurora. Ideal (ECS/ALB/RDS/NAT)
infrastructure returns only at production launch, after a fresh
affordability reanalysis. Production stays undeployed/gated throughout.

## What runs where

| Piece | Single-host pilot |
|---|---|
| API + doctor web | arm64 containers on the host (same Dockerfiles, `<sha>-arm64` ECR tags) |
| Patient PWA | static export synced to the host nginx; CloudFront default behavior still serves it from S3 (same content) |
| Postgres 16 | container on the host, data on a separate encrypted EBS volume, TLS on, published only on the host private IP; SG allows 5432 only from the extraction worker SG |
| Documents / reports | existing S3 buckets (unchanged) |
| Extraction | existing SQS + Lambda worker (unchanged); after cutover it writes to host Postgres and egresses via the host as NAT |
| Entry point | existing CloudFront distribution; origin switches ALB → host nginx at cutover |
| Secrets | Secrets Manager (existing JWT secret reused; new host DB secret, same JSON shape as RDS master) fetched to root-only `/opt/pj/.env` |
| Access to host | SSM only. No SSH, no key pair. SG ingress: 80 from CloudFront prefix list only, 5432 + 443 from worker SG only (443 = NAT transit for the worker's HTTPS egress; forwarded packets hit host SG ingress, so this rule is required or Secrets Manager/Gemini/S3 time out) |

Accepted pilot trade-offs: single-host availability; host doubles as NAT
for the private subnets; OS patching is ours; DB backups are 6-hourly
`pg_dump` (RPO ≤ 6h, **no PITR** — a real regression vs RDS, accepted
for pilot cost); origin CloudFront → host is HTTP inside AWS until a
domain/ACM exists (same as today's ALB origin), mitigated by the
CloudFront prefix-list SG + optional `X-Origin-Verify` header check in
nginx when `ORIGIN_VERIFY_SECRET` is set.

## Cost estimate (sa-east-1, USD/month)

| Item | Estimate |
|---|---:|
| EC2 t4g.medium on-demand ($0.0536/h) | ~39 |
| EBS gp3 root 20 GB + data 20 GB | ~4 |
| EIP / public IPv4 | ~4 |
| S3 (documents, PWA, backups) + KMS | ~1–2 |
| CloudFront, SQS, Lambda, Secrets Manager, ECR, logs | ~2 |
| Bedrock extraction @ 250 exams | ~7 |
| **Total** | **~55–58** |

Versus ~165 today. A 1-year Savings Plan would cut the instance line by
roughly a third; decide after the pilot proves out. Deleted at teardown:
NAT gateway (~68), ALB (~25), ECS Fargate (~30), RDS (~29), extra IPv4.

## Gates (nothing happens on merge)

Merging this PR changes no live infrastructure. Two **repository**
variables (Settings → Secrets and variables → Actions → Variables;
repository-level so job `if:` can read them) drive everything:

1. `ENABLE_SINGLE_HOST_PILOT=true` — next staging deploy stands the host
   up **beside** current staging (new EC2/EBS/EIP/SG/IAM/backup bucket/
   KMS/secret/log group/DLM). CloudFront, worker and routes unchanged.
   The same deploy builds/pushes arm64 images and SSM-deploys them to
   the host. Verify on the host via SSM: `docker compose ps`,
   `curl 127.0.0.1/api/health`, doctor login against the host DB
   (empty schema until migration), `/opt/pj/backup.sh`,
   `/opt/pj/restore-drill.sh`.
2. `PILOT_CUTOVER=true` — only after the DB migration below. One apply
   switches CloudFront origin → host, worker DB → host Postgres, and
   the private route table → host NAT.

Before step 1, confirm the staging deploy role can create EC2/EIP/EBS/
KMS/S3/DLM/IAM resources (the codified additions in `infra/iam/` do not
cover these; check the role's managed policy live).

AMI: standard AL2023 only (`al2023-ami-2023.*-kernel-*-arm64`), never
minimal — minimal images ship without the SSM agent, and deploys reach
the host only via SSM (bootstrap also installs/enables
`amazon-ssm-agent` explicitly). An AMI change replaces the host
(user_data drift is ignored, ami is not); replacement is safe because
Postgres data is on the separate `prevent_destroy` EBS volume, which
reattaches in the same AZ, and the EIP re-associates. Staging pins
`pilot_ami_id` in `infra/terraform/envs/staging/main.tf` since
2026-12-20, when an unpinned apply picked up a new AL2023 release,
replaced the host mid-deploy, and took the pilot down. Upgrading the
AMI is deliberate: bump the pinned ID in its own PR, merge in a quiet
window, and confirm the deploy workflow's host deploy (SSM) and
`/api/health` wait pass — the fresh host has no API/web until
`deploy-pilot-host` runs, which now precedes the health wait.

## DB migration (RDS → host Postgres)

Freeze window, minutes at pilot size:

1. Announce/choose a quiet window. Pause extraction: disable the SQS
   event source mapping (or accept queued messages replaying after
   cutover — they are idempotent by document_id, but the worker DB
   switch must not split writes; pausing is cleaner).
2. Snapshot RDS manually; confirm it completes. This is the pre-cutover
   restore point.
3. Dump: from a host/operator session with VPC access,
   `pg_dump -Fc` the RDS database (credentials from Secrets Manager,
   never pasted into chat/tickets).
4. Restore into host Postgres (`pg_restore --no-owner`), then verify:
   Flyway history, aggregate counts (users/doctors/patients/documents),
   last `audit_log` timestamp. Counts only in logs — no clinical content.
5. Run `/opt/pj/backup.sh` + `/opt/pj/restore-drill.sh` on the migrated
   data. Do not cut over on an unproven backup.
6. Set `PILOT_CUTOVER=true`, run the staging deploy, re-enable the SQS
   event source mapping.
7. Verify through CloudFront: `/api/health`, doctor login (demo +
   Emilia Carol + Lais accounts), patient timeline, document
   view/download, invite flow, one extraction upload end to end.
8. Soak with the old stack still running (hours; it burns ~$5.50/day).

Writes after cutover land only on the host DB. Rollback after writes
have happened means re-migrating host → RDS first, or accepting loss of
post-cutover writes — decide explicitly, never silently.

## Rollback

Before teardown: set `PILOT_CUTOVER=false`, re-run staging deploy.
CloudFront origin, worker DB and NAT route return to ALB/RDS/NAT
gateway in one apply. (Mind the post-cutover-writes note above.)
`ENABLE_SINGLE_HOST_PILOT=false` additionally plans the host stack for
destruction — the Postgres EBS volume has `prevent_destroy`, so that
apply fails until a human deliberately removes the guard. That is
intentional.

## Teardown (separate PR, after soak)

Done in staging 2026-12-12 (user go-ahead after overnight soak; PR
teardown/single-host-old-stack). The legacy stack is gated, not deleted
from the shared root module: `enable_legacy_stack = false` in staging
only, production keeps `true` (its ideal stack is the launch shape).

1. Removed in staging: ECS services/cluster, ALB, NAT gateway + its EIP,
   RDS instance (final snapshot kept, `skip_final_snapshot = false`;
   automated backups retained, `delete_automated_backups = false` per
   M20). The RDS master secret is destroyed with the RDS module — the
   worker already reads the pilot host DB secret after cutover.
2. Kept: VPC/subnets/route tables (private route now only via the host
   ENI; the route table has a precondition failing the plan if neither
   route exists), S3 buckets, SQS/Lambda, CloudFront, Secrets Manager,
   ECR repositories + JWT secret, host stack. The ALB/api/web/RDS
   security groups remain (unused, costless) to keep the VPC module
   churn small.
3. Alarms reworked to host alarms: EC2 status check, CPU, disk
   (CloudWatch agent `disk_used_percent` on `/` and
   `/var/lib/pj-postgres`), memory, and backup-timer failure
   (`BackupSuccess` metric published by `backup.sh`, missing data =
   breaching). The agent is installed by host bootstrap, so disk/memory
   alarms report from the next host replacement; until then they sit in
   INSUFFICIENT_DATA and do not fire. A budget resource was dropped
   from the PR: the deploy role has no `budgets:ModifyBudget` and the
   existing $60 billing alarm already watches estimated charges.
4. Cost Explorer check (post-merge operator step, not verified in the
   PR — no live AWS session at PR time): confirm the run rate drops to
   the ~55–58 estimate after the old stack is gone. Rollback after
   teardown is no longer a flag flip: the
   old stack is gone, so recovery is re-enabling the legacy stack
   (`enable_legacy_stack = true` + `pilot_cutover = false`) and
   re-migrating host Postgres → RDS from a backup/snapshot.

## Backups and restore drill

- `pj-backup.timer` runs `backup.sh` every 6h: `pg_dump -Fc`, verified
  with `pg_restore --list`, SHA-256 manifest, uploaded SSE-KMS with the
  pilot CMK to `intraday/` (3-day lifecycle) and once daily to `daily/`
  (35-day lifecycle + Object Lock governance 35 days). Bucket policy
  denies non-KMS uploads and non-TLS access.
- DLM snapshots the Postgres EBS volume daily, retain 7
  (crash-consistent second layer).
- `restore-drill.sh` downloads the newest daily backup, verifies the
  checksum, restores into a scratch database, checks Flyway/users
  counts, drops the scratch DB. Run before cutover and monthly after;
  log date/duration/result below. A backup that has never restored is
  a hope, not a backup.
- Real restore: freeze writes, restore the chosen dump into a fresh
  database/volume, verify counts/audit tail, point the stack at it,
  reconcile S3 documents vs DB rows (see docs/backup-restore.md order).
  LGPD purge note: purged patient data remains in backups until they
  expire (≤35 days in the backup bucket — Object Lock default retention applies to intraday objects too, lifecycle expiry only bites after lock expiry — and ≤7 days in EBS snapshots) — the
  same caveat class as RDS snapshots; record it in the privacy docs.

### Restore drill log

| Date | Backup key | Duration | Result | By |
|---|---|---|---|---|
| 2026-12-11 | `daily/2026-12-11.dump` | 3s | success (flyway=16, users=4) | |
