#!/usr/bin/env bash
# Behavioral tests for V13: refresh_tokens.family_id (M11 reuse revocation).
# Runs after test-0012.sh in CI: V1-V12 and seed exist.
set -euo pipefail

: "${DATABASE_URL:?Defina DATABASE_URL}"

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$ROOT"

echo "== aplica migração V13 =="
psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -q \
  -f apps/api/src/main/resources/db/migration/V13__refresh_token_family.sql

echo "== family_id NOT NULL, backfilled, indexed =="
psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -q <<'SQL'
DO $$
DECLARE
  v_nullable text;
  v_nulls bigint;
BEGIN
  SELECT is_nullable INTO v_nullable
  FROM information_schema.columns
  WHERE table_name = 'refresh_tokens' AND column_name = 'family_id';
  IF v_nullable IS DISTINCT FROM 'NO' THEN
    RAISE EXCEPTION 'family_id deveria ser NOT NULL, is_nullable=%', v_nullable;
  END IF;
  SELECT count(*) INTO v_nulls FROM refresh_tokens WHERE family_id IS NULL;
  IF v_nulls <> 0 THEN
    RAISE EXCEPTION 'family_id com % linhas nulas apos backfill', v_nulls;
  END IF;
  IF NOT EXISTS (
    SELECT 1 FROM pg_indexes
    WHERE tablename = 'refresh_tokens'
      AND indexname = 'refresh_tokens_family_id_idx') THEN
    RAISE EXCEPTION 'indice refresh_tokens_family_id_idx ausente';
  END IF;
END $$;
SQL
echo "ok: V13 refresh token family"
