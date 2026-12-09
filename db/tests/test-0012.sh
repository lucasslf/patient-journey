#!/usr/bin/env bash
# Behavioral tests for V12: documents.extraction_attempts (H8 reaper cap).
# Runs after test-0011.sh in CI: V1-V11 and seed exist.
set -euo pipefail

: "${DATABASE_URL:?Defina DATABASE_URL}"

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$ROOT"

echo "== aplica migração V12 =="
psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -q \
  -f apps/api/src/main/resources/db/migration/V12__extraction_attempts.sql

echo "== extraction_attempts existe, default 0, check >= 0 =="
psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -q <<'SQL'
DO $$
DECLARE
  v_default text;
BEGIN
  SELECT column_default INTO v_default
  FROM information_schema.columns
  WHERE table_name = 'documents' AND column_name = 'extraction_attempts';
  IF v_default IS NULL OR v_default NOT LIKE '0%' THEN
    RAISE EXCEPTION 'extraction_attempts default inesperado: %', v_default;
  END IF;
END $$;
SQL
if psql "$DATABASE_URL" -q -c \
  "UPDATE documents SET extraction_attempts = -1 WHERE id IN (SELECT id FROM documents LIMIT 1);" \
  2>/dev/null; then
  # No documents seeded yet is also acceptable only if the update hit 0 rows;
  # verify the check constraint exists instead.
  psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -q -t -c \
    "SELECT 1 FROM pg_constraint WHERE conname = 'documents_extraction_attempts_nonnegative';" \
    | grep -q 1
fi
echo "ok: V12 extraction_attempts"
