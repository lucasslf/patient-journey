#!/usr/bin/env bash
# Behavioral tests for V14: alert correctness columns (M5-M9).
# Runs after test-0013.sh in CI: V1-V13 and seed exist.
set -euo pipefail

: "${DATABASE_URL:?Defina DATABASE_URL}"

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$ROOT"

echo "== aplica migração V14 =="
psql "$DATABASE_URL" -v ON_ERROR_STOP=1 \
  -f apps/api/src/main/resources/db/migration/V14__alert_correctness.sql

echo "== colunas existem com defaults =="
psql "$DATABASE_URL" -v ON_ERROR_STOP=1 <<'SQL'
DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM information_schema.columns
      WHERE table_name = 'documents' AND column_name = 'extraction_legibility') THEN
    RAISE EXCEPTION 'documents.extraction_legibility ausente';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.columns
      WHERE table_name = 'lab_alerts' AND column_name = 'needs_doctor_review'
        AND is_nullable = 'NO') THEN
    RAISE EXCEPTION 'lab_alerts.needs_doctor_review ausente/nullable';
  END IF;
  IF EXISTS (SELECT 1 FROM lab_alerts WHERE needs_doctor_review IS NULL) THEN
    RAISE EXCEPTION 'needs_doctor_review com nulos apos backfill';
  END IF;
END $$;
SQL
echo "ok: V14 alert correctness"
