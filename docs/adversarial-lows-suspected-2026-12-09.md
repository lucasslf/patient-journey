# Adversarial lows (#60) + suspected (#61) — verdicts 2026-12-09

## Fixed in this PR
- Deploy concurrency is job-level per environment (waiting production no
  longer blocks staging); deploy build jobs no longer restore CI caches
  (suspected 10, cache-poisoning path PR→main removed).
- Auth: dummy BCrypt cost 12 (matches real); IPv6 limiter bucket per /64,
  not per source port; deletion password check throttled; patient password
  policy 12–72 (login no longer rejects legacy shorter passwords); invite
  creation/reissue responses `Cache-Control: no-store`; PUBLIC_URL wired in
  ECS from the configured origin (invite links no longer `.local` in
  staging); API JDBC `sslmode=require` in deployed environments
  (suspected 5: worker already required TLS; API now matches — live
  verification still needs a staging deploy + log/parameter check).
- Worker/alerts: future printed date drops the date instead of failing the
  extraction; upload quota 50/patient/day; Lambda reserved concurrency 5
  (cost cap) + managed log group with 30-day retention.
- LGPD: purge batch 20→100/day run.
- UX/a11y: sexo no longer defaults to feminino; consent checkbox states AI
  reading + possible processing outside Brazil; clipboard failure is
  visible; "selo vermelho" copy replaced; patient skip-link + aria-current;
  larger checkboxes; registration password hints 12–72.

## Suspected verdicts
1. Bedrock retention/global profile: NOT verified live (no AWS changes in
   this batch); deploy already fails unless account retention mode is
   `none` in sa-east-1. Destination-region coverage + invocation logging
   remain owner/AWS-verification items. Keep #61 open for this.
2. Prompt injection: structural paths (H3 objective policy, H4 code
   derivation) are tested; model reliability itself untested — needs
   red-team fixtures against the live model. Keep open.
3. Viewer-address spoofing via attacker CloudFront: not tested (needs a
   second account); origin-verify header (#37) is the mitigation path.
   Keep open.
4. Live deploy-role/OIDC/state-bucket/SNS/CloudTrail: not verified live in
   this batch. Keep open.
5. RDS force_ssl vs JDBC: code fixed (sslmode=require API+worker); live
   TLS verification after deploy remains. Keep open until verified.
6. Slot count 6 via resurrection+invite: H1/H2 fixes + db tests cover the
   trigger/optimistic-lock paths; no dedicated concurrency IT added.
   Keep open as test-gap only.
7. Alert-reconcile unique-index race: one-open-alert index exists; a race
   loser can still 500/retry and re-pay the model. Not fixed here.
   Keep open.
8. Derived-ANC / bands / %-only / conservative comparators: clinical
   intent, needs doctor sign-off. Thresholds unchanged. Keep open.
9. iPhone HEIC/PDF preview/contrast/phase names: needs device testing.
   Keep open.
10. CI cache poisoning: fixed for deploy builds (no cache restore).
    Stale untracked tfplan: preserved per owner instruction; delete only
    on owner say-so.

## Lows remainder (owner/live/decision, #60 stays open)
Cross-role session minting, targeted/shared-IP lockout trade-off, unsalted
limiter hashes (salt needs secret management), invite token in URI (link
format change), access-token survival ≤15 min, refresh absolute cap,
403/404 oracles, race-loser 409 mapping beyond optimistic lock, magic-byte
depth, queue-expiry sweeper, badge/search alert-count gaps >50, alert list
cap 100, updatedAt timing, profile-correction endpoint, consent v1→v2
upgrade flow, discharged/revoked retention policy, patient writes after
revocation decision, export/revoke step-up, shared-device surface, alarm
notification when alert_email empty, ALB/CloudFront/VPC/CloudTrail logging,
all-egress SGs, single NAT/task (cost), password recovery/support channel,
upload-resume/empty-vs-filtered/search load-more, registration refresh
dead-end, privacy disabled-button dead-ends, report disclaimer/filenames,
mobile profile order, phone tel: links, error focus management.
