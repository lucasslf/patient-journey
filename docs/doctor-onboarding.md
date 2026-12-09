# Doctor onboarding runbook

Operator-only process for creating doctor accounts. There is no doctor
self-registration or admin role in the MVP, and this runbook must not be
used to create fake users.

> **Production hold:** do not create production doctor accounts, send
> production invites, or approve the production deploy until the doctors
> have seen the product and the owner explicitly lifts the hold. Staging
> and production have separate databases, secrets, buckets, and users;
> never copy a staging password/hash or invite link into production.

## Before starting

1. Confirm the environment out loud from the AWS account, cluster/service,
   RDS identifier, and database name. Stop if any label says production
   while the hold is in place.
2. Confirm the doctor's legal name, login email, CRM number, and CRM UF
   through the agreed onboarding channel. Do not put the initial password
   in email, chat, tickets, shell history, or a committed file.
3. Generate the initial password in a password manager (at least 12
   characters) and share it only through the agreed secure channel. The
   The account is seeded with `must_change_password = TRUE`: the API
   allows only password change/logout/refresh/health until the doctor
   replaces it on first login. There is still no email reset.
4. Check for an existing login/CRM before inserting:

```sql
SELECT u.id, u.email, u.papel, u.ativo, d.nome, d.crm, d.crm_uf
FROM users u
LEFT JOIN doctors d ON d.user_id = u.id
WHERE lower(u.email) = lower(:doctor_email)
   OR (d.crm = :crm AND d.crm_uf = :crm_uf);
```

If a row exists, stop and resolve whether this is the same doctor, a
disabled account, or a data error. Do not create a second login.

## Generate the password hash

From `apps/` on a trusted operator machine:

```bash
mvn -q -pl api exec:java \
  -Dexec.mainClass="br.com.oncotimeline.common.BCryptHashGenerator"
```

The tool prompts on the console (or reads one stdin line from a password
manager) and prints only the BCrypt hash. Never pass the password as a
command argument. Treat the hash as sensitive operational data even though
it is not the password.

## Insert the account in one transaction

Use the approved database access path for the environment. Do not save a
filled-in copy of this SQL. Replace placeholders interactively and keep
`ON_ERROR_STOP` enabled in `psql`.

```sql
BEGIN;

WITH new_user AS (
  INSERT INTO users (email, senha_hash, papel, ativo, must_change_password)
  VALUES (lower(:doctor_email), :bcrypt_hash, 'MEDICO', TRUE, TRUE)
  RETURNING id
)
INSERT INTO doctors (user_id, nome, crm, crm_uf)
SELECT id, :doctor_name, :crm, upper(:crm_uf)
FROM new_user
RETURNING id, user_id, nome, crm, crm_uf;

COMMIT;
```

If either insert fails, the transaction rolls back; do not retry with a
partial user row. Record only the environment, doctor name/CRM, operator,
and timestamp in the operational log — never the password or hash.

## Verify

1. Query the account and slot usage:

```sql
SELECT d.id AS doctor_id, u.email, u.papel, u.ativo, u.must_change_password,
       (SELECT count(*) FROM patients p
         WHERE p.doctor_id = d.id AND p.discharged_at IS NULL)
         AS linked_patients,
       (SELECT count(*) FROM invite_tokens i
         WHERE i.doctor_id = d.id
           AND i.status = 'PENDENTE'
           AND i.expira_em > now()) AS pending_invites
FROM doctors d
JOIN users u ON u.id = d.user_id
WHERE lower(u.email) = lower(:doctor_email);
```

Expected for a new doctor: `papel = MEDICO`, `ativo = true`,
`must_change_password = true`,
`linked_patients = 0`, `pending_invites = 0`. Occupied slots are linked
patients plus unexpired pending invites; the pilot limit is 5. Discharged
(archived) patients free their slot immediately and can only be relinked by
the same doctor when a slot is free and consent is active. Revoked or
deletion-requested patients who were not discharged first keep occupying a
slot until account purge, and discharge is refused for them.

2. Do **not** log in as the doctor with the initial password to verify:
   that password is operator-known until the doctor replaces it. Verify
   by SQL above and `/api/health` only. The doctor's first login must
   land on the forced password-change card; clinical endpoints return
   `403 password_change_required` until the change succeeds, which
   clears the flag and revokes other refresh sessions.
3. Confirm the same credentials are rejected by the patient app. Do not
   create a test patient to verify this.
4. Log out. Confirm `/api/health` is still `{"status":"ok"}`.

## First patient invite

Create an invite only when the doctor is ready to send it. In the doctor
dashboard, create one invite and copy the link immediately: it is shown
once, is single-use, and only its hash is stored. Send it through the
agreed channel to the intended patient only. If it goes to the wrong
person or is not used, revoke it and issue a fresh link; never reuse a
link for a replacement patient. Re-check slot usage after creation
(1 pending invite) and after patient registration (1 linked patient).

## Password rotation / reset limitations

Authenticated password change exists (doctor dashboard / patient privacy)
and forced change is enforced server-side for seeded accounts
(`users.must_change_password`, V16). There is still no forgot-password
e-mail flow, so assisted reset remains an operator procedure:
- For a suspected compromise, disable the account first
  (`users.ativo = FALSE`) and revoke refresh tokens for that user, then
  generate a new hash with the tool above and, in one transaction,
  update `users.senha_hash`, set `must_change_password = TRUE`, and only
  then re-enable. The replacement is again operator-known until the
  doctor changes it. Already-issued access tokens can
  remain valid for up to their short lifetime unless the user stays
  disabled; the API checks active status on authenticated requests.
- Never email a reset link or password from an unmonitored mailbox, and
  never reset a production account while the production hold is in place
  without explicit owner direction.

## Rollback

If the wrong doctor was created and no patient has registered, disable the
user immediately, revoke refresh tokens, and escalate before deleting any
row: audit history must not be edited. Do not delete a doctor with linked
patients or invites as a shortcut.
